(ns conao3.casana.cmd.tasks
  (:require
   [clojure.string :as str]
   [conao3.casana.api :as api]
   [conao3.casana.config :as config]
   [conao3.casana.output :as output])
  (:import
   (java.time
    OffsetDateTime)
   (java.time.format
    DateTimeParseException)))

(set! *warn-on-reflection* true)

(def ^:private columns [:gid :name :due_on :assignee :completed])
(def ^:private list-opt-fields "gid,name,due_on,assignee.name,completed")


(defn- check-completed-since!
  [value]
  (when (and value (not= "now" value))
    (try
      (OffsetDateTime/parse value)
      (catch DateTimeParseException _
        (throw (ex-info "--completed-since must be 'now' or an ISO 8601 timestamp with an offset." {:exit-code 2}))))))


(defn list-cmd
  [{:keys [opts]}]
  (let [{:keys [project section assignee completed-since]} opts]
    (when (and project section)
      (throw (ex-info "--project and --section are mutually exclusive." {:exit-code 2})))
    (when-not (or project section assignee)
      (throw (ex-info "Specify --project, --section, or --assignee (with a workspace)." {:exit-code 2})))
    (check-completed-since! completed-since)
    (let [cfg (config/load-config (:profile opts :default))
          within-section? (and section (not assignee))
          path (if within-section? (str "/sections/" section "/tasks") "/tasks")
          params (cond-> {:opt_fields list-opt-fields}
                   project (assoc :project project)
                   (and section assignee) (assoc :section section)
                   assignee (assoc :assignee assignee :workspace (config/workspace! opts cfg))
                   completed-since (assoc :completed_since completed-since))]
      (output/display (:output opts :table) columns (api/list! cfg path params)))))


(def ^:private get-opt-fields
  (str "gid,name,due_on,assignee,assignee.name,completed"
       ",custom_fields,custom_fields.gid,custom_fields.name,custom_fields.display_value"))


(defn get-cmd
  [{:keys [opts]}]
  (let [cfg (config/load-config (:profile opts :default))
        task (api/get! cfg (str "/tasks/" (:gid opts)) {:opt_fields get-opt-fields})
        fmt (:output opts :table)
        attachments (when (not= :text fmt)
                      (api/list! cfg "/attachments" {:parent (:gid opts)
                                                     :opt_fields "gid,name,resource_subtype,view_url"}))
        task+att (assoc task :attachments attachments)]
    (case fmt
      :json (output/display-one :json columns task+att)
      :text (output/display-one :text columns task)
      (do
        (output/display-one :table columns task)
        (when (seq (:custom_fields task))
          (println)
          (println "Custom fields:")
          (doseq [{field-name :name field-value :display_value} (:custom_fields task)]
            (println (str "  " (output/cell-str field-name) ": " (output/cell-str field-value)))))
        (when (seq attachments)
          (println)
          (println "Attachments:")
          (doseq [{att-name :name att-url :view_url} attachments]
            (println (str "  " (output/cell-str att-name) ": " (output/cell-str att-url)))))))))


(defn- with-error-context
  "Call f, prefixing the message of any command error with context when it is non-nil."
  [context f]
  (try
    (f)
    (catch clojure.lang.ExceptionInfo e
      (throw (if context
               (ex-info (str context " " (ex-message e)) (ex-data e))
               e)))))


(defn create-cmd
  [{:keys [opts]}]
  (let [cfg (config/load-config (:profile opts :default))
        workspace (if (:project opts) (:workspace opts) (config/workspace! opts cfg))
        body (cond-> {:name (:name opts)}
               workspace (assoc :workspace workspace)
               (:project opts) (assoc :projects [(:project opts)])
               (and (:project opts) (:section opts)) (assoc :memberships [{:project (:project opts)
                                                                           :section (:section opts)}])
               (:notes opts) (assoc :notes (:notes opts))
               (:due opts) (assoc :due_on (:due opts))
               (:assignee opts) (assoc :assignee (:assignee opts)))
        task (api/post! cfg "/tasks" body)]
    (when (and (:section opts) (not (:project opts)))
      (with-error-context (str "Task " (output/cell-str (:gid task)) " was created, but adding it to section "
                               (:section opts) " failed.")
        #(api/post! cfg (str "/sections/" (:section opts) "/addTask") {:task (:gid task)})))
    (output/display-one (:output opts :table) columns task)))


(defn- parse-field-opt
  [s]
  (let [[field-name field-value] (str/split s #"=" 2)]
    (when (or (str/blank? field-name) (nil? field-value))
      (throw (ex-info "--field must be in name=value form." {:exit-code 2})))
    {:name field-name :value field-value}))


(defn- resolve-custom-field
  [cfg task-gid field-name]
  (let [task (api/get! cfg (str "/tasks/" task-gid)
                       {:opt_fields "custom_fields,custom_fields.gid,custom_fields.name"})
        matches (filter #(= (:name %) field-name) (:custom_fields task))]
    (case (count matches)
      0 (throw (ex-info "No custom field matches the given name." {}))
      1 (:gid (first matches))
      (throw (ex-info "More than one custom field matches the given name." {})))))


(defn- parse-dependencies
  [value]
  (when (some? value)
    (if (empty? value)
      []
      (let [gids (mapv str/trim (str/split value #"," -1))]
        (when-not (every? #(re-matches #"[0-9]+" %) gids)
          (throw (ex-info "--dependencies must contain comma-separated GIDs or be empty to clear them." {:exit-code 2})))
        (distinct gids)))))


(defn- dependency-changes
  "Return the [label path-suffix gids] writes needed to reach new-deps."
  [cfg gid new-deps]
  (let [current (mapv :gid (api/list! cfg (str "/tasks/" gid "/dependencies")))]
    (->> [["added dependencies" "/addDependencies" (vec (remove (set current) new-deps))]
          ["removed dependencies" "/removeDependencies" (vec (remove (set new-deps) current))]]
         (filter (comp seq peek)))))


(defn- applied-context
  [gid applied]
  (when (seq applied)
    (str "The command stopped after updating task " gid " (" (str/join ", " applied) ").")))


(defn update-cmd
  [{:keys [opts]}]
  (let [deps (parse-dependencies (:dependencies opts))
        field (some-> (:field opts) parse-field-opt)
        body (cond-> {}
               (:name opts) (assoc :name (:name opts))
               (:notes opts) (assoc :notes (:notes opts))
               (:due opts) (assoc :due_on (:due opts))
               (:assignee opts) (assoc :assignee (:assignee opts)))]
    (when-not (or (seq body) field deps)
      (throw (ex-info "Specify at least one task update option." {:exit-code 2})))
    (let [cfg (config/load-config (:profile opts :default))
          gid (:gid opts)
          path (str "/tasks/" gid)
          body (if field
                 (let [field-gid (resolve-custom-field cfg gid (:name field))]
                   (assoc body :custom_fields {field-gid (not-empty (:value field))}))
                 body)
          changes (when deps (dependency-changes cfg gid deps))
          task (when (seq body) (api/put! cfg path body))
          applied (reduce (fn [applied [label suffix gids]]
                            (with-error-context (applied-context gid applied)
                              #(api/post! cfg (str path suffix) {:dependencies gids}))
                            (conj applied label))
                          (if task ["fields"] [])
                          changes)]
      (output/display-one (:output opts :table) columns
                          (or task
                              (with-error-context (applied-context gid applied)
                                #(api/get! cfg path {:opt_fields list-opt-fields})))))))


(defn complete-cmd
  [{:keys [opts]}]
  (let [cfg (config/load-config (:profile opts :default))]
    (output/display-one (:output opts :table) columns
                        (api/put! cfg (str "/tasks/" (:gid opts)) {:completed true}))))


(defn move-cmd
  [{:keys [opts]}]
  (let [cfg (config/load-config (:profile opts :default))]
    (api/post! cfg (str "/sections/" (:section opts) "/addTask") {:task (:gid opts)})
    (output/display-status (:output opts :table) "Task moved successfully." (:gid opts))))


(defn delete-cmd
  [{:keys [opts]}]
  (let [cfg (config/load-config (:profile opts :default))]
    (api/delete! cfg (str "/tasks/" (:gid opts)))
    (output/display-status (:output opts :table) "Task deleted." (:gid opts))))
