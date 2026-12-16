(ns conao3.casana.core-test
  (:require
   [cheshire.core :as json]
   [clj-http.client :as http]
   [clojure.string :as str]
   [clojure.test :as t]
   [conao3.casana.config :as config]
   [conao3.casana.core :as core])
  (:import
   (java.io
    StringWriter)))


(set! *warn-on-reflection* true)


(defn- invoke
  [& args]
  (let [err (StringWriter.)
        code (atom nil)
        out (binding [*err* err]
              (with-out-str (reset! code (core/run args))))]
    {:code @code :out out :err (str err)}))


(t/deftest help-and-cli-validation-test
  (with-redefs [config/load-config (fn [_] (throw (AssertionError. "Unexpected configuration read")))
                http/get (fn [& _] (throw (AssertionError. "Unexpected GET")))
                http/post (fn [& _] (throw (AssertionError. "Unexpected POST")))
                http/delete (fn [& _] (throw (AssertionError. "Unexpected DELETE")))]
    (doseq [[args expected] [[[] #"Usage: casana"]
                             [["--" "tasks" "-h"] #"Usage: casana tasks"]
                             [["tasks" "move" "--help"] #"--section"]
                             [["tasks" "list" "--help"] #"--completed-since"]]]
      (let [{:keys [code out err]} (apply invoke args)]
        (t/is (zero? code))
        (t/is (re-find expected out))
        (t/is (= "" err))))
    (doseq [[args expected] [[["typo"] #"Unknown resource or action"]
                             [["tasks"] #"Specify a resource and action"]
                             [["tasks" "delete"] #"required option --gid"]
                             [["tasks" "delete" "--gid"] #"invalid value for --gid"]
                             [["tasks" "delete" "--gid" "111/attachments"] #"invalid value for --gid"]
                             [["tasks" "delete" "--gid" "111" "extra"] #"Unexpected positional argument"]
                             [["tasks" "delete" "--gi" "111"] #"Unknown option"]
                             [["tasks" "create" "--name" "A" "--due" "2026-02-30"] #"invalid value for --due"]
                             [["tasks" "list" "--output" "yaml"] #"invalid value for --output"]
                             [["--profile" "../work" "workspaces" "list"] #"invalid value for --profile"]
                             [["tasks" "list" "--project" "111" "--section" "222"] #"mutually exclusive"]]]
      (let [{:keys [code out err]} (apply invoke args)]
        (t/is (= 2 code) (pr-str args))
        (t/is (= "" out))
        (t/is (re-find expected err))))))


(t/deftest lists-filtered-pages-as-json-test
  (let [calls (atom [])
        profiles (atom [])]
    (with-redefs [config/load-config (fn [profile]
                                       (swap! profiles conj profile)
                                       {:access-token "synthetic-token" :workspace "555"})
                  http/get (fn [url opts]
                             (let [{:keys [offset] :as params} (:query-params opts)]
                               (swap! calls conj [url params])
                               (if offset
                                 {:status 200 :body {:data [{:gid "222"}]}}
                                 {:status 200 :body {:data [{:gid "111"}]
                                                     :next_page {:offset "second"}}})))]
      (let [{:keys [code out err]}
            (invoke "--" "--profile" "fake-work" "--output" "json" "tasks" "list"
                    "--assignee" "me" "--workspace" "000333"
                    "--completed-since" "2026-12-01T12:00:00+09:00")]
        (t/is (= 0 code))
        (t/is (= "" err))
        (t/is (= [{:gid "111"} {:gid "222"}] (json/parse-string out true)))
        (t/is (= ["fake-work"] @profiles))
        (t/is (= ["https://app.asana.com/api/1.0/tasks"
                  "https://app.asana.com/api/1.0/tasks"] (mapv first @calls)))
        (t/is (= [{:assignee "me" :workspace "000333" :limit 100
                   :completed_since "2026-12-01T12:00:00+09:00"}
                  {:assignee "me" :workspace "000333" :limit 100
                   :completed_since "2026-12-01T12:00:00+09:00" :offset "second"}]
                 (mapv #(dissoc (second %) :opt_fields) @calls)))))))


(t/deftest successful-write-status-and-errors-test
  (with-redefs [config/load-config (constantly {:access-token "synthetic-token"})]
    (with-redefs [http/delete (fn [url _]
                                (t/is (str/ends-with? url "/tasks/000111"))
                                {:status 204})]
      (let [{:keys [code out err]} (invoke "tasks" "delete" "--gid" "000111" "--output" "json")]
        (t/is (zero? code))
        (t/is (= {:gid "000111" :message "Task deleted."} (json/parse-string out true)))
        (t/is (= "" err))))
    (with-redefs [http/get (fn [_ _] {:status 401 :body {:errors [{:message "Bad synthetic-token"}]}})]
      (let [{:keys [code out err]} (invoke "tasks" "get" "--gid" "111" "--output" "json")]
        (t/is (= 1 code))
        (t/is (= "" out))
        (t/is (= "Error: Asana API returned HTTP 401: Bad [redacted]\n" err))))
    (with-redefs [http/get (fn [& _] (throw (AssertionError. "Unexpected GET")))
                  config/load-config (constantly nil)]
      (let [{:keys [code out err]} (invoke "workspaces" "list")]
        (t/is (= 1 code))
        (t/is (= "" out))
        (t/is (str/includes? err "No Asana access token configured"))))))


(t/deftest task-detail-and-comment-collection-test
  (let [calls (atom [])]
    (with-redefs [config/load-config (constantly {:access-token "synthetic-token"})
                  http/get (fn [url {:keys [query-params]}]
                             (swap! calls conj [url query-params])
                             {:status 200
                              :body {:data (cond
                                             (str/ends-with? url "/attachments") [{:name "Sample attachment"}]
                                             (str/ends-with? url "/stories") [{:text "Sample comment"}]
                                             :else {:gid "111" :name "Sample task"})}})]
      (let [{:keys [out err code]} (invoke "tasks" "get" "--gid" "111" "--output" "json")]
        (t/is (zero? code))
        (t/is (= "" err))
        (t/is (= {:gid "111" :name "Sample task" :attachments [{:name "Sample attachment"}]}
                 (json/parse-string out true))))
      (let [{:keys [out err code]} (invoke "comments" "list" "--task" "111" "--output" "json")]
        (t/is (zero? code))
        (t/is (= "" err))
        (t/is (= [{:text "Sample comment"}] (json/parse-string out true))))
      (t/is (= ["https://app.asana.com/api/1.0/attachments" {:parent "111" :limit 100}]
               (update (second @calls) 1 dissoc :opt_fields)))
      (t/is (= ["https://app.asana.com/api/1.0/tasks/111/stories" {:resource_subtype "comment_added" :limit 100}]
               (update (nth @calls 2) 1 dissoc :opt_fields))))))
