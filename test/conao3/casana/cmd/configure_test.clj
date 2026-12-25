(ns conao3.casana.cmd.configure-test
  (:require
   [clojure.test :as t]
   [conao3.casana.cmd.configure :as configure]))


(def ^:private update-config #'configure/update-config)


(t/deftest update-config-test
  (t/testing "answers are trimmed and cookie credentials are extracted"
    (doseq [cookie ["user=1; ticket=t=1; auth_token=a" "Cookie: ticket=t=1; auth_token=a\r"]]
      (t/is (= {:access-token "token" :workspace "123" :ticket "t=1" :session-auth-token "a"}
               (update-config {} {:token " token " :workspace " 123 " :cookie cookie})))))
  (t/testing "blank answers keep existing values"
    (let [existing {:access-token "token" :workspace "123" :ticket "t"}]
      (t/is (= existing (update-config existing {:token "" :workspace " " :cookie nil})))))
  (t/testing "unusable answers are rejected"
    (t/is (thrown-with-msg? clojure.lang.ExceptionInfo #"access token is required"
            (update-config {} {:token nil :workspace nil :cookie nil})))
    (t/is (thrown-with-msg? clojure.lang.ExceptionInfo #"only digits"
            (update-config {} {:token "token" :workspace "my-workspace" :cookie nil})))))
