(ns conao3.casana.config
  (:require
   [clojure.edn :as edn]
   [clojure.java.io :as io]
   [clojure.string :as str])
  (:import
   (java.io
    File)
   (java.nio.file
    Files)
   (java.nio.file.attribute
    PosixFilePermissions)))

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


(defn- restrict-to-owner!
  [^File f]
  (let [path (.toPath f)]
    (when (contains? (.supportedFileAttributeViews (.getFileSystem path)) "posix")
      (Files/setPosixFilePermissions path (PosixFilePermissions/fromString "rw-------")))))


(defn save-config
  [profile config]
  (let [f (io/file (config-path profile))]
    (try
      (io/make-parents f)
      ;; Restrict access before the credentials are written.
      (.createNewFile f)
      (restrict-to-owner! f)
      (spit f (pr-str config))
      (catch Exception _
        (throw (ex-info "Could not save the selected profile." {}))))))


(defn check-workspace!
  [workspace]
  (when-not (and (string? workspace) (re-matches #"[0-9]+" workspace))
    (throw (ex-info "Workspace GID must contain only digits." {})))
  workspace)


(defn workspace!
  [opts config]
  (let [workspace (or (:workspace opts) (:workspace config))]
    (when (or (nil? workspace) (and (string? workspace) (str/blank? workspace)))
      (throw (ex-info "Specify --workspace or configure a default workspace." {})))
    (check-workspace! workspace)))
