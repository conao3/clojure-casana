(ns conao3.casana.api
  (:require
   [cheshire.core :as json]
   [clj-http.client :as http]
   [clojure.string :as str]))

(set! *warn-on-reflection* true)


(def ^:private base-url "https://app.asana.com/api/1.0")
(def ^:private max-retries 2)
(def ^:private max-retry-wait-seconds 30)


(defn- auth-opts
  [token]
  (when-not (and (string? token) (not (str/blank? token)))
    (throw (ex-info "No Asana access token configured. Run 'casana configure'." {})))
  {:headers {"Authorization" (str "Bearer " token)}})


(defn- credential-values
  [config]
  (vals (select-keys config [:access-token :ticket :session-auth-token])))


(defn- sanitize-message
  [message secrets]
  (let [secrets (->> secrets
                     (filter string?)
                     (remove str/blank?)
                     (sort-by count >))]
    (-> (reduce #(str/replace %1 %2 "[redacted]") message secrets)
        (str/replace #"[\p{Cc}\p{Zl}\p{Zp}]+" " ")
        str/trim)))


(defn- decode-body
  [body]
  (cond
    (map? body) body
    (string? body) (try
                     (json/parse-string-strict body true)
                     (catch Exception _ nil))))


(defn- retry-after-seconds
  [headers]
  (some (fn [[k v]]
          (when (and (= "retry-after" (str/lower-case (name k))) (string? v))
            (let [value (str/trim v)]
              (when (re-matches #"[0-9]+" value)
                (parse-long value)))))
        headers))


(defn- http-error
  [status body wait-seconds secrets]
  (let [errors (:errors (decode-body body))
        messages (->> (when (sequential? errors) errors)
                      (keep :message)
                      (filter string?)
                      (map #(sanitize-message % secrets))
                      (remove str/blank?))]
    (ex-info (str "Asana API returned HTTP " status
                  (when (= 429 status)
                    (if wait-seconds
                      (str " (rate limited; retry after " wait-seconds " seconds)")
                      " (rate limited)"))
                  (when (seq messages) (str ": " (str/join "; " messages))))
             {:status status})))


(defn- pause!
  [seconds]
  (try
    (Thread/sleep (long (* seconds 1000)))
    (catch InterruptedException _
      (.interrupt (Thread/currentThread))
      (throw (ex-info "Asana request interrupted." {})))))


(defn- request!
  [send-request url opts secrets retry?]
  (let [opts (merge {:as :text
                     :throw-exceptions false
                     :redirect-strategy :none
                     :retry-handler (constantly false)
                     :connection-timeout 10000
                     :socket-timeout 30000}
                    opts)]
    (loop [retries 0
           wait-left max-retry-wait-seconds]
      (let [{:keys [status headers body]}
            (try
              (send-request url opts)
              (catch InterruptedException _
                (.interrupt (Thread/currentThread))
                (throw (ex-info "Asana request interrupted." {})))
              (catch Exception _
                ;; Transport exceptions may include the request URL, headers or body.
                (throw (ex-info "Could not connect to Asana or read its response." {}))))
            wait-seconds (when (= 429 status) (retry-after-seconds headers))]
        (cond
          (and (integer? status) (<= 200 status 299))
          (when-not (= 204 status)
            (let [decoded (decode-body body)]
              (if (map? decoded)
                decoded
                (throw (ex-info "Asana API returned an invalid JSON response." {})))))

          (and retry? wait-seconds (<= wait-seconds wait-left) (< retries max-retries))
          (do
            (pause! wait-seconds)
            (recur (inc retries) (- wait-left wait-seconds)))

          (integer? status)
          (throw (http-error status body wait-seconds secrets))

          :else
          (throw (ex-info "Asana API response is missing an HTTP status." {})))))))


(defn- api-request!
  [send-request config path opts retry?]
  (request! send-request (str base-url path)
            (merge (auth-opts (:access-token config)) opts)
            (credential-values config) retry?))


(defn- response-data
  [response]
  (when (nil? (:data response))
    (throw (ex-info "Asana API response is missing data." {})))
  (:data response))


(defn get!
  ([config path]
   (get! config path {}))
  ([config path params]
   (response-data (api-request! http/get config path {:query-params params} true))))


(defn list!
  "Fetch a collection in order, using only the opaque offset from each response."
  ([config path]
   (list! config path {}))
  ([config path params]
   (loop [params (assoc params :limit 100)
          seen #{}
          results []]
     (let [{:keys [data next_page]} (api-request! http/get config path {:query-params params} true)
           offset (:offset next_page)]
       (cond
         (not (vector? data))
         (throw (ex-info "Asana API returned an invalid collection." {}))

         (nil? next_page) (into results data)

         (or (not (string? offset)) (str/blank? offset) (contains? seen offset))
         (throw (ex-info "Asana API returned a missing or repeated pagination offset." {}))

         :else
         (recur (assoc params :offset offset) (conj seen offset) (into results data)))))))


(defn- json-request!
  [send-request config path body]
  (response-data (api-request! send-request config path
                               {:content-type :json
                                :body (json/generate-string {:data body})}
                               false)))


(defn post!
  [config path body]
  (json-request! http/post config path body))


(defn put!
  [config path body]
  (json-request! http/put config path body))


(defn delete!
  [config path]
  (:data (api-request! http/delete config path {} false)))


(defn post-form!
  [config path params]
  (response-data (api-request! http/post config path
                               {:multipart (mapv (fn [[k v]] {:name (name k) :content (str v)}) params)}
                               false)))


(def ^:private github-app-identifier "1200852897934381")


(defn sign-attach!
  [config task-gid pr-url attachment-gid]
  (let [user-gid (:gid (get! config "/users/me"))
        cookie (str "user=" user-gid
                    "; ticket=" (:ticket config)
                    "; auth_token=" (:session-auth-token config))]
    (request! http/post "https://app.asana.com/-/sign_attach_request"
              {:headers {"Content-Type" "text/plain;charset=UTF-8"
                         "Cookie" cookie
                         "Origin" "https://app.asana.com"}
               :query-params {:task task-gid :appIdentifier github-app-identifier}
               :body (json/generate-string {:task task-gid
                                            :query pr-url
                                            :attachment (str attachment-gid)
                                            :asset (str attachment-gid)})}
              (credential-values config) false)))


(defn github-widget!
  [sign-result]
  (request! http/post "https://github.integrations.asana.plus/widget"
            {:headers {"Content-Type" "application/json"
                       "Accept-Language" "en"
                       "Origin" "https://app.asana.com"
                       "X-Asana-Request-Signature" (:token sign-result)}
             :body (json/generate-string {:data (response-data sign-result)})}
            [(:token sign-result)] false))
