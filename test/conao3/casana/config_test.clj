(ns conao3.casana.config-test
  (:require
   [clojure.test :as t]
   [conao3.casana.config :as config])
  (:import
   (java.io
    File)
   (java.nio.file
    Files
    LinkOption)
   (java.nio.file.attribute
    FileAttribute
    PosixFilePermissions)))

(set! *warn-on-reflection* true)

(defn- create-tmp-dir
  []
  (str (Files/createTempDirectory "casana-test" (make-array FileAttribute 0))))


(t/deftest save-and-load-config-test
  (t/testing "save and load roundtrip"
    (let [tmp (create-tmp-dir)]
      (with-redefs-fn {#'config/config-path
                       (fn [profile] (str tmp "/" (name profile) ".edn"))}
        (fn []
          (config/save-config :default {:access-token "tok123" :workspace "ws456"})
          (t/is (= {:access-token "tok123" :workspace "ws456"}
                   (config/load-config :default)))))))
  (t/testing "different profiles are independent"
    (let [tmp (create-tmp-dir)]
      (with-redefs-fn {#'config/config-path
                       (fn [profile] (str tmp "/" (name profile) ".edn"))}
        (fn []
          (config/save-config :work {:access-token "work-tok"})
          (config/save-config :personal {:access-token "personal-tok"})
          (t/is (= "work-tok" (:access-token (config/load-config :work))))
          (t/is (= "personal-tok" (:access-token (config/load-config :personal)))))))))


(t/deftest load-missing-config-test
  (t/testing "returns nil when config file does not exist"
    (with-redefs-fn {#'config/config-path
                     (fn [_] "/nonexistent/path/config.edn")}
      (fn []
        (t/is (nil? (config/load-config :default)))))))


(t/deftest saved-config-is-owner-only-test
  (let [file (File. ^String (create-tmp-dir) "nested/work.edn")
        permissions #(PosixFilePermissions/toString
                      (Files/getPosixFilePermissions (.toPath file) (make-array LinkOption 0)))]
    (with-redefs-fn {#'config/config-path (constantly (str file))}
      (fn []
        (t/testing "a new profile is readable only by its owner"
          (config/save-config :work {:access-token "first"})
          (t/is (= "rw-------" (permissions))))
        (t/testing "saving tightens an existing profile"
          (Files/setPosixFilePermissions (.toPath file) (PosixFilePermissions/fromString "rw-r--r--"))
          (config/save-config :work {:access-token "second"})
          (t/is (= "rw-------" (permissions)))
          (t/is (= {:access-token "second"} (config/load-config :work))))))))
