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
                             [["tasks" "delete" "--gid" "111" "--gid" "222"] #"Duplicate option --gid"]
                             [["--profile=one" "tasks" "list" "--profile" "two"] #"Duplicate option --profile"]
                             [["tasks" "create" "--name=A" "--name=A"] #"Duplicate option --name"]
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


(t/deftest task-detail-table-escapes-server-text-test
  (with-redefs [config/load-config (constantly {:access-token "synthetic-token"})
                http/get (fn [url _]
                           {:status 200
                            :body {:data (if (str/ends-with? url "/attachments")
                                           [{:name "file\u001b[2J" :view_url "https://example.com/\nspoofed"}]
                                           {:gid "111"
                                            :custom_fields [{:name "Field\tname" :display_value "value\nspoofed"}
                                                            {:name "Empty" :display_value nil}]})}})]
    (let [{:keys [out code]} (invoke "tasks" "get" "--gid" "111")]
      (t/is (zero? code))
      (t/is (str/includes? out "  Field\\tname: value\\nspoofed\n"))
      (t/is (str/includes? out "  Empty: -\n"))
      (t/is (str/includes? out "  file\\u001b[2J: https://example.com/\\nspoofed\n")))))


(t/deftest partial-task-create-reports-gid-test
  (with-redefs [config/load-config (constantly {:access-token "synthetic-token" :workspace "555"})
                http/post (fn [url _]
                            (if (str/ends-with? url "/addTask")
                              {:status 403 :body {:errors [{:message "Forbidden"}]}}
                              {:status 201 :body {:data {:gid "999"}}}))]
    (let [{:keys [code out err]} (invoke "tasks" "create" "--name" "Sample" "--section" "222")]
      (t/is (= 1 code))
      (t/is (= "" out))
      (t/is (= (str "Error: Task 999 was created, but adding it to section 222 failed. "
                    "Asana API returned HTTP 403: Forbidden\n")
               err)))))


(t/deftest partial-task-update-reports-applied-steps-test
  (let [puts (atom 0)
        update-task (fn [failing-path & args]
                      (reset! puts 0)
                      (let [respond (fn [url body]
                                      (if (str/ends-with? url failing-path)
                                        {:status 400}
                                        {:status 200 :body {:data body}}))]
                        (with-redefs [config/load-config (constantly {:access-token "synthetic-token"})
                                      http/get (fn [url _]
                                                 (respond url (if (str/ends-with? url "/dependencies")
                                                                [{:gid "333"}]
                                                                {:gid "111"})))
                                      http/post (fn [url _] (respond url {}))
                                      http/put (fn [url _]
                                                 (swap! puts inc)
                                                 (respond url {:gid "111"}))]
                          (apply invoke "tasks" "update" "--gid" "111" args))))]
    (t/testing "the error names every change that was applied"
      (doseq [[failing-path args expected]
              [["/addDependencies" ["--name" "New" "--dependencies" "222"] "(fields)"]
               ["/removeDependencies" ["--name" "New" "--dependencies" "222"] "(fields, added dependencies)"]
               ["/removeDependencies" ["--dependencies" "222"] "(added dependencies)"]
               ["/tasks/111" ["--dependencies" "222"] "(added dependencies, removed dependencies)"]]]
        (let [{:keys [code out err]} (apply update-task failing-path args)]
          (t/is (= 1 code))
          (t/is (= "" out))
          (t/is (= (str "Error: The command stopped after updating task 111 " expected
                        ". Asana API returned HTTP 400\n")
                   err)))))
    (t/testing "a failure before any change is reported as a plain error"
      (doseq [[failing-path args] [["/dependencies" ["--name" "New" "--dependencies" "222"]]
                                   ["/addDependencies" ["--dependencies" "222"]]]]
        (let [{:keys [code err]} (apply update-task failing-path args)]
          (t/is (= 1 code))
          (t/is (= "Error: Asana API returned HTTP 400\n" err))
          (t/is (zero? @puts)))))))


(t/deftest link-github-pr-missing-profile-test
  (with-redefs [config/load-config (constantly nil)
                http/get (fn [& _] (throw (AssertionError. "Unexpected GET")))
                http/post (fn [& _] (throw (AssertionError. "Unexpected POST")))]
    (let [{:keys [code out err]} (invoke "attachments" "link-github-pr"
                                         "--task" "111" "--url" "https://github.com/a/b/pull/1")]
      (t/is (= 1 code))
      (t/is (= "" out))
      (t/is (str/includes? err "Missing config: ticket, session-auth-token"))
      (t/is (str/includes? err "casana configure")))))


(t/deftest missing-response-data-test
  (with-redefs [config/load-config (constantly {:access-token "synthetic-token"
                                                :workspace "555"
                                                :ticket "ticket"
                                                :session-auth-token "session"})]
    (let [link-pr ["attachments" "link-github-pr" "--task" "111" "--url" "https://github.com/a/b/pull/1"]]
      (doseq [[args get-body post-body expected-posts]
              [[["projects" "get" "--gid" "111"] {} {} []]
               [["tasks" "create" "--name" "Sample" "--section" "222"] {} {} ["/tasks"]]
               [link-pr {} {} []]
               [link-pr {:data {:gid "123"}} {:token "signature" :data nil} ["/sign_attach_request"]]]]
        (let [posts (atom [])]
          (with-redefs [http/get (fn [_ _] {:status 200 :body get-body})
                        http/post (fn [url _]
                                    (swap! posts conj (subs url (str/last-index-of url "/")))
                                    {:status 200 :body post-body})]
            (let [{:keys [code out err]} (apply invoke args)]
              (t/is (= 1 code))
              (t/is (= "" out))
              (t/is (str/includes? err "missing data"))
              (t/is (= expected-posts @posts)))))))))
