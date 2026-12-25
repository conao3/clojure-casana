(ns conao3.casana.output
  (:require
   [cheshire.core :as json]
   [clojure.string :as str])
  (:import
   (com.fasterxml.jackson.core.util
    DefaultIndenter
    DefaultPrettyPrinter
    Separators
    Separators$Spacing)))

(set! *warn-on-reflection* true)


(defn- escape-char
  [s]
  (case s
    "\\" "\\\\"
    "\n" "\\n"
    "\r" "\\r"
    "\t" "\\t"
    (format "\\u%04x" (int (first s)))))


(defn cell-str
  "Render a value on one line, escaping backslashes, control characters and Unicode line separators."
  [v]
  (-> (cond
        (map? v) (str (or (:name v) v))
        (nil? v) "-"
        :else (str v))
      (str/replace #"[\\\p{Cc}\p{Zl}\p{Zp}]" escape-char)))


(defn- col-widths
  [headers rows]
  (map (fn [h]
         (reduce (fn [w row]
                   (max w (count (cell-str (get row h)))))
                 (count (name h))
                 rows))
       headers))


(defn- format-row
  [values widths]
  (->> (map (fn [v w] (format (str "%-" w "s") v)) values widths)
       (str/join "  ")))


(defn- rows-seq
  [data]
  (cond
    (nil? data) []
    (sequential? data) data
    :else [data]))


(defn print-table
  [headers data]
  (let [rows (rows-seq data)
        widths (col-widths headers rows)]
    (println (format-row (map #(str/upper-case (name %)) headers) widths))
    (doseq [row rows]
      (println (format-row (map #(cell-str (get row %)) headers) widths)))))


(defn print-text
  [headers data]
  (doseq [row (rows-seq data)]
    (println (str/join "\t" (map #(cell-str (get row %)) headers)))))


(defn- make-pretty-printer []
  (let [nl DefaultIndenter/SYSTEM_LINEFEED_INSTANCE
        sep (-> (Separators/createDefaultInstance)
                (.withObjectFieldValueSpacing Separators$Spacing/AFTER))
        pp (-> (DefaultPrettyPrinter.)
               (.withSeparators sep)
               (.withArrayIndenter nl)
               (.withObjectIndenter nl))]
    pp))


(def ^:private pretty-printer (make-pretty-printer))


(defn display
  [fmt headers data]
  (case fmt
    :json (println (json/generate-string data {:pretty pretty-printer}))
    :text (print-text headers data)
    (print-table headers data)))


(defn display-one
  [fmt headers item]
  (case fmt
    :json (println (json/generate-string item {:pretty pretty-printer}))
    :text (print-text headers [item])
    (print-table headers [item])))


(defn display-status
  [fmt message gid]
  (if (= :json fmt)
    (display-one :json [] {:gid gid :message message})
    (println message)))
