(ns conao3.casana.cmd.configure
  (:require
   [clojure.string :as str]
   [conao3.casana.config :as config]))

(set! *warn-on-reflection* true)


(defn- parse-cookie
  [cookie-str]
  (->> (str/split (str/replace cookie-str #"(?i)^\s*cookie:" "") #";\s*")
       (map #(let [[k v] (str/split % #"=" 2)]
               [(str/trim k) (some-> v str/trim not-empty)]))
       (into {})))


(defn- update-config
  "Merge the answers into an existing profile. Blank answers keep existing values."
  [existing {:keys [token workspace cookie]}]
  (let [token (some-> token str/trim not-empty)
        workspace (some-> workspace str/trim not-empty)
        {:strs [ticket auth_token]} (some-> cookie parse-cookie)
        config (cond-> (or existing {})
                 token (assoc :access-token token)
                 workspace (assoc :workspace (config/check-workspace! workspace))
                 ticket (assoc :ticket ticket)
                 auth_token (assoc :session-auth-token auth_token))]
    (when-not (:access-token config)
      (throw (ex-info "An Asana access token is required." {})))
    config))


(defn run
  [{:keys [opts]}]
  (let [profile (:profile opts :default)
        existing (config/load-config profile)
        console (System/console)
        token (if console
                (String. (.readPassword console "Asana Access Token: " (object-array 0)))
                (do (print "Asana Access Token: ")
                    (flush)
                    (read-line)))
        _ (print "Default Workspace GID (optional): ")
        _ (flush)
        workspace (read-line)
        _ (print "Browser Cookie String (optional, for GitHub PR widgets): ")
        _ (flush)
        cookie (read-line)]
    (config/save-config profile (update-config existing {:token token :workspace workspace :cookie cookie}))
    (println "Configuration saved.")))
