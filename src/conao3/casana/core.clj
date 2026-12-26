(ns conao3.casana.core
  (:gen-class)
  (:require
   [babashka.cli :as cli]
   [clojure.string :as str]
   [conao3.casana.cmd.attachments :as attachments]
   [conao3.casana.cmd.comments :as comments]
   [conao3.casana.cmd.configure :as configure]
   [conao3.casana.cmd.projects :as projects]
   [conao3.casana.cmd.sections :as sections]
   [conao3.casana.cmd.tasks :as tasks]
   [conao3.casana.cmd.users :as users]
   [conao3.casana.cmd.workspaces :as workspaces])
  (:import
   (java.time
    LocalDate)
   (java.time.format
    DateTimeParseException)))

(set! *warn-on-reflection* true)


(defn- value-opt
  [description & {:keys [required? allow-empty?]}]
  {:desc description
   :coerce :string
   :require required?
   :validate #(and (string? %) (or allow-empty? (not (str/blank? %))))})


(defn- gid-opt
  [description & {:keys [required? allow-me?]}]
  (assoc (value-opt description :required? required?)
         :validate #(and (string? %)
                         (or (re-matches #"[0-9]+" %)
                             (and allow-me? (= "me" %))))))


(defn- date-opt
  [description]
  (assoc (value-opt description)
         :validate #(and (string? %)
                         (re-matches #"[0-9]{4}-[0-9]{2}-[0-9]{2}" %)
                         (try
                           (LocalDate/parse %)
                           true
                           (catch DateTimeParseException _ false)))))


(def ^:private global-spec
  {:output {:desc "Output format (json|table|text)" :default :table
            :coerce :keyword :validate #{:json :table :text}}
   :profile {:desc "Configuration profile" :default "default"
             :coerce :string :validate #(and (string? %) (re-matches #"[\p{L}\p{N}_.-]+" %))}
   :workspace (gid-opt "Workspace GID override")})


(def ^:private dispatch-table
  [{:cmds ["configure"]
    :fn configure/run}
   {:cmds ["workspaces" "list"]
    :fn workspaces/list-cmd}
   {:cmds ["users" "list"]
    :fn users/list-cmd}
   {:cmds ["projects" "list"]
    :fn projects/list-cmd}
   {:cmds ["projects" "get"]
    :fn projects/get-cmd
    :spec {:gid (gid-opt "Project GID" :required? true)}}
   {:cmds ["sections" "list"]
    :fn sections/list-cmd
    :spec {:project (gid-opt "Project GID" :required? true)}}
   {:cmds ["sections" "get"]
    :fn sections/get-cmd
    :spec {:gid (gid-opt "Section GID" :required? true)}}
   {:cmds ["tasks" "list"]
    :fn tasks/list-cmd
    :spec {:assignee (gid-opt "Assignee GID or 'me' (requires a workspace)" :allow-me? true)
           :completed-since (value-opt "Include incomplete tasks and tasks completed since this timestamp, or 'now'")
           :project (gid-opt "Project GID (mutually exclusive with --section)")
           :section (gid-opt "Section GID (mutually exclusive with --project)")}}
   {:cmds ["tasks" "get"]
    :fn tasks/get-cmd
    :spec {:gid (gid-opt "Task GID" :required? true)}}
   {:cmds ["tasks" "create"]
    :fn tasks/create-cmd
    :spec {:assignee (gid-opt "Assignee GID or 'me'" :allow-me? true)
           :due (date-opt "Due date (YYYY-MM-DD)")
           :name (value-opt "Task name" :required? true)
           :notes (value-opt "Task notes (body text)" :allow-empty? true)
           :project (gid-opt "Project GID")
           :section (gid-opt "Section GID")}}
   {:cmds ["tasks" "update"]
    :fn tasks/update-cmd
    :spec {:assignee (gid-opt "New assignee GID or 'me'" :allow-me? true)
           :dependencies (value-opt "Dependency task GIDs (comma-separated; empty string clears all)" :allow-empty? true)
           :due (date-opt "New due date (YYYY-MM-DD)")
           :field (value-opt "Custom field value as name=value (empty value clears the field)")
           :gid (gid-opt "Task GID" :required? true)
           :name (value-opt "New task name")
           :notes (value-opt "New task notes (body text)" :allow-empty? true)}}
   {:cmds ["tasks" "complete"]
    :fn tasks/complete-cmd
    :spec {:gid (gid-opt "Task GID" :required? true)}}
   {:cmds ["tasks" "move"]
    :fn tasks/move-cmd
    :spec {:gid (gid-opt "Task GID" :required? true)
           :section (gid-opt "Destination section GID" :required? true)}}
   {:cmds ["tasks" "delete"]
    :fn tasks/delete-cmd
    :spec {:gid (gid-opt "Task GID" :required? true)}}
   {:cmds ["comments" "list"]
    :fn comments/list-cmd
    :spec {:task (gid-opt "Task GID" :required? true)}}
   {:cmds ["comments" "create"]
    :fn comments/create-cmd
    :spec {:task (gid-opt "Task GID" :required? true)
           :text (value-opt "Comment text" :required? true)}}
   {:cmds ["attachments" "list"]
    :fn attachments/list-cmd
    :spec {:task (gid-opt "Task GID" :required? true)}}
   {:cmds ["attachments" "create"]
    :fn attachments/create-cmd
    :spec {:name (value-opt "Display name")
           :task (gid-opt "Task GID" :required? true)
           :url (value-opt "URL to link" :required? true)}}
   {:cmds ["attachments" "delete"]
    :fn attachments/delete-cmd
    :spec {:gid (gid-opt "Attachment GID" :required? true)}}
   {:cmds ["attachments" "link-github-pr"]
    :fn attachments/link-github-pr-cmd
    :spec {:task (gid-opt "Task GID" :required? true)
           :url (value-opt "GitHub pull request URL" :required? true)}}])


(defn- argument-error
  [{:keys [cause option]}]
  (let [flag (when option (str "--" (name option)))
        message (case cause
                  :no-match "Unknown resource or action."
                  :input-exhausted "Specify a resource and action."
                  :restrict "Unknown option."
                  :restrict-args "Unexpected positional argument."
                  :duplicate (str "Duplicate option " flag ".")
                  :require (str "Missing required option " flag ".")
                  (str "Missing or invalid value for " (or flag "an option") "."))]
    (throw (ex-info (str message " Run 'casana --help' for usage.") {:exit-code 2}))))


(def ^:private scalar-collectors
  (into {}
        (for [spec (cons global-spec (map :spec dispatch-table))
              [k {:keys [coerce collect]}] spec
              :when (and (not collect) (#{:string :keyword} coerce))]
          [k []])))


(defn- check-duplicates!
  [args]
  ;; Parse each group of options between command words without applying defaults.
  (loop [remaining (seq (take-while #(not= "--" %) args))
         seen #{}]
    (when remaining
      (let [{:keys [opts args]} (cli/parse-args remaining {:collect scalar-collectors
                                                           :repeated-opts true})]
        (doseq [[k values] opts
                :when (and (contains? scalar-collectors k)
                           (or (contains? seen k) (> (count values) 1)))]
          (argument-error {:cause :duplicate :option k}))
        (recur (next args) (into seen (keys opts)))))))


(defn run
  "Run the CLI with explicit arguments and return its exit code."
  [args]
  (let [args (if (= "--" (first args)) (rest args) args)]
    (try
      (check-duplicates! args)
      (cli/dispatch (mapv #(assoc % :restrict-args true) dispatch-table)
                    (or (seq args) ["--help"])
                    {:spec global-spec
                     :restrict true
                     :help true
                     :prog "casana"
                     :error-fn argument-error})
      0
      (catch clojure.lang.ExceptionInfo e
        (binding [*out* *err*]
          (println (str "Error: " (ex-message e))))
        (:exit-code (ex-data e) 1))
      (catch Exception _
        (binding [*out* *err*]
          (println "Error: Could not complete the command."))
        1))))


(defn -main
  [& args]
  (let [code (run args)]
    (when (pos? code)
      (System/exit code))))
