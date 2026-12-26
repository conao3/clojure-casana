(ns conao3.casana.api-test
  (:require
   [cheshire.core :as json]
   [clj-http.client :as http]
   [clojure.string :as str]
   [clojure.test :as t]
   [conao3.casana.api :as api]))


(def ^:private test-config {:access-token "test-token"})


(t/deftest get!-test
  (t/testing "calls GET with correct URL and auth header"
    (let [captured (atom nil)]
      (with-redefs [http/get (fn [url opts]
                               (reset! captured {:url url :opts opts})
                               {:status 200 :body {:data []}})]
        (api/get! test-config "/workspaces")
        (t/is (= "https://app.asana.com/api/1.0/workspaces" (:url @captured)))
        (t/is (= "Bearer test-token"
                 (get-in @captured [:opts :headers "Authorization"])))))))


(t/deftest post!-test
  (t/testing "calls POST with correct URL and JSON body"
    (let [captured (atom nil)]
      (with-redefs [http/post (fn [url opts]
                                (reset! captured {:url url :opts opts})
                                {:status 200 :body {:data {:gid "1"}}})]
        (api/post! test-config "/tasks" {:name "new task"})
        (t/is (= "https://app.asana.com/api/1.0/tasks" (:url @captured)))
        (t/is (str/includes? (get-in @captured [:opts :body]) "new task"))
        (t/is (= "Bearer test-token"
                 (get-in @captured [:opts :headers "Authorization"]))))))
  (t/testing "wraps body in :data envelope"
    (let [captured (atom nil)]
      (with-redefs [http/post (fn [_ opts]
                                (reset! captured opts)
                                {:status 200 :body {:data {}}})]
        (api/post! test-config "/tasks" {:name "task"})
        (t/is (= {:data {:name "task"}} (json/parse-string (:body @captured) true)))))))


(t/deftest put!-test
  (t/testing "calls PUT with correct URL"
    (let [captured (atom nil)]
      (with-redefs [http/put (fn [url opts]
                               (reset! captured {:url url :opts opts})
                               {:status 200 :body {:data {:gid "1" :completed true}}})]
        (api/put! test-config "/tasks/1" {:completed true})
        (t/is (= "https://app.asana.com/api/1.0/tasks/1" (:url @captured)))))))


(t/deftest delete!-test
  (t/testing "calls DELETE with correct URL"
    (let [captured (atom nil)]
      (with-redefs [http/delete (fn [url opts]
                                  (reset! captured {:url url :opts opts})
                                  {:status 200 :body {:data {}}})]
        (api/delete! test-config "/tasks/1")
        (t/is (= "https://app.asana.com/api/1.0/tasks/1" (:url @captured)))))))


(t/deftest rate-limit-test
  (t/testing "only a GET with a usable Retry-After is retried"
    (let [responses (atom [{:status 429 :headers {"rEtRy-AfTeR" "2"}}
                           {:status 429 :headers {:retry-after "3"}}
                           {:status 200 :body "{\"data\":{\"gid\":\"111\"}}"}])
          waits (atom [])]
      (with-redefs-fn
        {#'api/pause! #(swap! waits conj %)
         #'http/get (fn [_ _]
                      (let [response (first @responses)]
                        (swap! responses subvec 1)
                        response))}
        (fn []
          (t/is (= {:gid "111"} (api/get! test-config "/tasks/111")))
          (t/is (= [2 3] @waits))))))
  (t/testing "retries stop after three attempts or before exceeding the wait budget"
    (doseq [[delays expected] [[["0" "0" "0"] 3]
                               [["25" "9"] 2]
                               [["31"] 1]
                               [["bad"] 1]]]
      (let [calls (atom 0)]
        (with-redefs-fn
          {#'api/pause! (constantly nil)
           #'http/get (fn [_ _]
                        (let [wait-value (nth delays @calls)]
                          (swap! calls inc)
                          {:status 429 :headers {"Retry-After" wait-value}}))}
          (fn []
            (t/is (thrown-with-msg? clojure.lang.ExceptionInfo #"HTTP 429.*rate limited"
                    (api/get! test-config "/workspaces")))
            (t/is (= expected @calls)))))))
  (t/testing "mutations are not retried and give an actionable wait time"
    (let [calls (atom 0)]
      (with-redefs [http/post (fn [_ _]
                                (swap! calls inc)
                                {:status 429 :headers {"Retry-After" "2"}})]
        (t/is (thrown-with-msg? clojure.lang.ExceptionInfo #"retry after 2 seconds"
                (api/post! test-config "/tasks" {:name "Sample"})))
        (t/is (= 1 @calls))))))


(t/deftest malformed-response-and-redaction-test
  (let [cfg {:access-token "pass-test" :ticket "ticket-test" :session-auth-token "session-test"}
        message (str "Rejected " (:access-token cfg) " " (:ticket cfg) "\n" (:session-auth-token cfg))]
    (with-redefs [http/get (fn [_ _]
                             {:status 403 :body (json/generate-string {:errors [{:message message}]})})]
      (t/is (thrown-with-msg? clojure.lang.ExceptionInfo
                              #"HTTP 403: Rejected \[redacted\] \[redacted\] \[redacted\]"
              (api/get! cfg "/workspaces"))))
    (with-redefs [http/get (fn [_ _] {:status 400 :body {:errors [{:message "Bad\u009b2Jvalue"}]}})]
      (t/is (thrown-with-msg? clojure.lang.ExceptionInfo #"HTTP 400: Bad 2Jvalue$"
              (api/get! cfg "/workspaces"))))
    (with-redefs [http/get (fn [_ _] {:status 502 :body (str "<html>" message)})]
      (t/is (thrown-with-msg? clojure.lang.ExceptionInfo #"HTTP 502$"
              (api/get! cfg "/workspaces"))))
    (with-redefs [http/get (fn [_ _] {:status 200 :body "<html>invalid</html>"})]
      (t/is (thrown-with-msg? clojure.lang.ExceptionInfo #"invalid JSON"
              (api/get! cfg "/workspaces"))))
    (with-redefs [http/get (fn [_ _] (throw (ex-info message {:headers {:authorization message}})))]
      (let [failure (try
                      (api/get! cfg "/workspaces")
                      (catch clojure.lang.ExceptionInfo e e))]
        (t/is (= "Could not connect to Asana or read its response." (ex-message failure)))
        (t/is (= {} (ex-data failure)))
        (t/is (nil? (ex-cause failure)))))
    (with-redefs [http/delete (fn [_ _] {:status 204})]
      (t/is (nil? (api/delete! cfg "/tasks/111"))))))


(t/deftest list!-test
  (t/testing "pages use encoded query parameters and ignore server-provided URLs"
    (let [calls (atom [])
          page-token "opaque+/=& value"]
      (with-redefs [http/get (fn [url opts]
                               (swap! calls conj [url (:query-params opts)])
                               (if (= page-token (get-in opts [:query-params :offset]))
                                 {:status 200 :body {:data [{:gid "222"}] :next_page nil}}
                                 {:status 200 :body {:data [{:gid "111"}]
                                                     :next_page {:offset page-token
                                                                 :uri "https://example.invalid/skip"}}}))]
        (t/is (= [{:gid "111"} {:gid "222"}]
                 (api/list! test-config "/tasks" {:project "333" :opt_fields "gid,name"})))
        (t/is (= [["https://app.asana.com/api/1.0/tasks" {:project "333" :opt_fields "gid,name" :limit 100}]
                  ["https://app.asana.com/api/1.0/tasks" {:project "333" :opt_fields "gid,name"
                                                          :limit 100 :offset page-token}]]
                 @calls)))))
  (t/testing "empty intermediate pages do not truncate results"
    (let [calls (atom 0)]
      (with-redefs [http/get (fn [_ _]
                               (if (= 1 (swap! calls inc))
                                 {:status 200 :body {:data [] :next_page {:offset "next"}}}
                                 {:status 200 :body {:data [{:gid "222"}]}}))]
        (t/is (= [{:gid "222"}] (api/list! test-config "/workspaces"))))))
  (t/testing "malformed result, missing offsets and repeated cursors fail explicitly"
    (doseq [[body expected calls-expected] [[{:data {}} #"invalid collection" 1]
                                            [{:data [] :next_page {}} #"pagination offset" 1]
                                            [{:data [] :next_page {:offset "same"}} #"pagination offset" 2]]]
      (let [calls (atom 0)]
        (with-redefs [http/get (fn [_ _]
                                 (swap! calls inc)
                                 {:status 200 :body body})]
          (t/is (thrown-with-msg? clojure.lang.ExceptionInfo expected
                  (api/list! test-config "/workspaces")))
          (t/is (= calls-expected @calls)))))))
