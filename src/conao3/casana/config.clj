(ns conao3.casana.config
  (:require
   [clojure.edn :as edn]
   [clojure.java.io :as io]
   [clojure.string :as str]))

(set! *warn-on-reflection* true)

(defn- config-path
  [profile]
  (str (System/getProperty "user.home")
       "/.config/casana/"
       (name profile)
       ".edn"))


(defn load-config
  [profile]
  (let [f (io/file (config-path profile))]
    (when (.exists f)
      (try
        (let [cfg (edn/read-string (slurp f))]
          (if (map? cfg)
            cfg
            (throw (IllegalArgumentException.))))
        (catch Exception _
          (throw (ex-info "Could not read the selected profile. Check its EDN configuration." {})))))))


(defn save-config
  [profile config]
  (let [f (io/file (config-path profile))]
    (try
      (io/make-parents f)
      (spit f (pr-str config))
      (catch Exception _
        (throw (ex-info "Could not save the selected profile." {}))))))


(defn workspace!
  [opts config]
  (let [workspace (or (:workspace opts) (:workspace config))]
    (when (or (nil? workspace) (and (string? workspace) (str/blank? workspace)))
      (throw (ex-info "Specify --workspace or configure a default workspace." {})))
    (when-not (and (string? workspace) (re-matches #"[0-9]+" workspace))
      (throw (ex-info "Workspace GID must contain only digits." {})))
    workspace))
