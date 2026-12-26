(ns conao3.casana.cmd.tasks-test
  (:require
   [clojure.string :as str]
   [clojure.test :as t]
   [conao3.casana.api :as api]
   [conao3.casana.cmd.tasks :as tasks]
   [conao3.casana.config :as config]))


(set! *warn-on-reflection* true)


(def ^:private test-cfg {:access-token "tok" :workspace "444"})


(t/deftest list-cmd-test
  (let [calls (atom [])]
    (with-redefs [config/load-config (fn [_] test-cfg)
                  api/list! (fn [_ path params] (swap! calls conj [path params]) [])]
      (doseq [opts [{:project "111"}
                    {:section "222"}
                    {:section "222" :assignee "me"}
                    {:assignee "333" :workspace "555" :completed-since "now"}]]
        (with-out-str (tasks/list-cmd {:opts (assoc opts :output :text)})))
      (t/is (= [["/tasks" {:project "111"}]
                ["/sections/222/tasks" {}]
                ["/tasks" {:section "222" :assignee "me" :workspace "444"}]
                ["/tasks" {:assignee "333" :workspace "555" :completed_since "now"}]]
               (mapv (fn [[path params]] [path (dissoc params :opt_fields)]) @calls)))
      (t/is (every? #(str/includes? ^String (:opt_fields (second %)) "assignee.name") @calls))))
  (t/testing "invalid selectors and timestamps are rejected before config is read"
    (with-redefs [config/load-config (fn [_] (throw (AssertionError. "Unexpected configuration read")))]
      (t/is (thrown-with-msg? clojure.lang.ExceptionInfo #"mutually exclusive"
              (tasks/list-cmd {:opts {:project "111" :section "222"}})))
      (t/is (thrown-with-msg? clojure.lang.ExceptionInfo #"Specify --project"
              (tasks/list-cmd {:opts {}})))
      (t/is (thrown-with-msg? clojure.lang.ExceptionInfo #"ISO 8601"
              (tasks/list-cmd {:opts {:project "111" :completed-since "soon"}}))))))


(t/deftest complete-cmd-test
  (t/testing "sends completed=true to the task endpoint"
    (let [captured (atom nil)]
      (with-redefs [config/load-config (fn [_] test-cfg)
                    api/put! (fn [_ path body]
                               (reset! captured {:path path :body body})
                               {:gid "1" :completed true})]
        (with-out-str (tasks/complete-cmd {:opts {:profile :default :output :text :gid "1"}}))
        (t/is (= "/tasks/1" (:path @captured)))
        (t/is (true? (:completed (:body @captured))))))))


(t/deftest move-cmd-test
  (t/testing "calls addTask on the section endpoint"
    (let [captured (atom nil)]
      (with-redefs [config/load-config (fn [_] test-cfg)
                    api/post! (fn [_ path body]
                                (reset! captured {:path path :body body})
                                {})]
        (with-out-str (tasks/move-cmd {:opts {:profile :default :gid "987" :section "456"}}))
        (t/is (= "/sections/456/addTask" (:path @captured)))
        (t/is (= {:task "987"} (:body @captured)))))))


(t/deftest delete-cmd-test
  (t/testing "calls DELETE on the task endpoint"
    (let [captured (atom nil)]
      (with-redefs [config/load-config (fn [_] test-cfg)
                    api/delete! (fn [_ path]
                                  (reset! captured path)
                                  {})]
        (with-out-str (tasks/delete-cmd {:opts {:profile :default :gid "1"}}))
        (t/is (= "/tasks/1" @captured))))))


(t/deftest update-cmd-test
  (t/testing "updates name and notes"
    (let [captured (atom nil)]
      (with-redefs [config/load-config (fn [_] test-cfg)
                    api/put! (fn [_ path body]
                               (reset! captured {:path path :body body})
                               {:gid "1" :name "New"})]
        (with-out-str (tasks/update-cmd {:opts {:profile :default :output :text
                                                :gid "1" :name "New" :notes "body"}}))
        (t/is (= "/tasks/1" (:path @captured)))
        (t/is (= "New" (get-in @captured [:body :name])))
        (t/is (= "body" (get-in @captured [:body :notes]))))))
  (t/testing "updates only changed dependencies without an empty PUT"
    (let [post-calls (atom [])]
      (with-redefs [config/load-config (fn [_] test-cfg)
                    api/list! (fn [_ _] [{:gid "111"} {:gid "222"}])
                    api/get! (fn [_ _ _] {:gid "100"})
                    api/put! (fn [& _] (throw (AssertionError. "Unexpected PUT")))
                    api/post! (fn [_ path body]
                                (swap! post-calls conj [path body])
                                {})]
        (with-out-str (tasks/update-cmd {:opts {:output :text :gid "100"
                                                :dependencies " 222,333,333 "}}))
        (t/is (= [["/tasks/100/addDependencies" {:dependencies ["333"]}]
                  ["/tasks/100/removeDependencies" {:dependencies ["111"]}]]
                 @post-calls)))))
  (t/testing "clears dependencies when --dependencies is empty"
    (let [post-calls (atom [])]
      (with-redefs [config/load-config (fn [_] test-cfg)
                    api/list! (fn [_ _] [{:gid "111"}])
                    api/get! (fn [_ _ _] {:gid "100"})
                    api/post! (fn [_ path body]
                                (swap! post-calls conj [path body])
                                {})]
        (with-out-str (tasks/update-cmd {:opts {:output :text :gid "100" :dependencies ""}}))
        (t/is (= [["/tasks/100/removeDependencies" {:dependencies ["111"]}]] @post-calls)))))
  (t/testing "does not touch dependencies when --dependencies is absent"
    (with-redefs [config/load-config (fn [_] test-cfg)
                  api/list! (fn [& _] (throw (AssertionError. "Unexpected list")))
                  api/put! (fn [_ _ _] {:gid "100"})]
      (with-out-str (tasks/update-cmd {:opts {:output :text :gid "100" :notes "Updated"}}))))
  (t/testing "sets custom field by name"
    (let [put-captured (atom nil)]
      (with-redefs [config/load-config (fn [_] test-cfg)
                    api/get! (fn [_ _ _] {:custom_fields [{:gid "cf1" :name "GitHub"}]})
                    api/put! (fn [_ path body]
                               (reset! put-captured {:path path :body body})
                               {:gid "1"})]
        (with-out-str (tasks/update-cmd {:opts {:profile :default :output :text
                                                :gid "1" :field "GitHub=https://example.com"}}))
        (t/is (= "https://example.com" (get-in @put-captured [:body :custom_fields "cf1"]))))))
  (t/testing "clears custom field when value is empty"
    (let [put-captured (atom nil)]
      (with-redefs [config/load-config (fn [_] test-cfg)
                    api/get! (fn [_ _ _] {:custom_fields [{:gid "cf1" :name "GitHub"}]})
                    api/put! (fn [_ path body]
                               (reset! put-captured [path body])
                               {:gid "1"})]
        (with-out-str (tasks/update-cmd {:opts {:profile :default :output :text
                                                :gid "1" :field "GitHub="}}))
        (t/is (= ["/tasks/1" {:custom_fields {"cf1" nil}}] @put-captured))))))


(t/deftest create-cmd-test
  (t/testing "sends name in body"
    (let [captured (atom nil)]
      (with-redefs [config/load-config (fn [_] test-cfg)
                    api/post! (fn [_ path body]
                                (reset! captured {:path path :body body})
                                {:gid "1" :name "New Task"})]
        (with-out-str (tasks/create-cmd {:opts {:profile :default :output :text :name "New Task"}}))
        (t/is (= "/tasks" (:path @captured)))
        (t/is (= "New Task" (get-in @captured [:body :name]))))))
  (t/testing "includes project when --project is given"
    (let [captured (atom nil)]
      (with-redefs [config/load-config (fn [_] test-cfg)
                    api/post! (fn [_ _ body]
                                (reset! captured body)
                                {:gid "1" :name "Task"})]
        (with-out-str (tasks/create-cmd {:opts {:profile :default :output :text
                                                :name "Task" :project "123"}}))
        (t/is (= ["123"] (:projects @captured)))))))


(t/deftest invalid-update-test
  (with-redefs [config/load-config (fn [_] test-cfg)
                api/get! (fn [_ _ _] {:custom_fields [{:gid "111" :name "Duplicate"}
                                                      {:gid "222" :name "Duplicate"}]})
                api/put! (fn [& _] (throw (AssertionError. "Unexpected PUT")))]
    (doseq [[opts expected] [[{} #"at least one"]
                             [{:field "missing-separator"} #"name=value"]
                             [{:field "Unknown=value" :name "Sample"} #"No custom field"]
                             [{:field "Duplicate=value"} #"More than one"]
                             [{:dependencies "111," :name "Sample"} #"comma-separated"]]]
      (t/is (thrown-with-msg? clojure.lang.ExceptionInfo expected
              (tasks/update-cmd {:opts (assoc opts :gid "100")}))))))


(t/deftest get-text-test
  (with-redefs [config/load-config (fn [_] test-cfg)
                api/get! (fn [_ _ _] {:gid "100" :name "Sample" :completed false})
                api/list! (fn [& _] (throw (AssertionError. "Unexpected attachments request")))]
    (t/is (= "100\tSample\t-\t-\tfalse\n"
             (with-out-str (tasks/get-cmd {:opts {:output :text :gid "100"}}))))))
