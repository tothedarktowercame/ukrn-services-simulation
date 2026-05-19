(ns scripts.ingest-orp-survey-2025
  "Deterministically ingest the public 2025 ORP survey into reduced-spec
   survey priors for IL-signal blending. The published dataset is pooled across
   institutions, so sector content is shared; only observation precision and
   evaluation-loop-depth vary per institution."
  (:require [clojure.data.csv :as csv]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.pprint :as pprint]
            [clojure.string :as str])
  (:import [java.nio.file Files LinkOption Path StandardCopyOption]
           [java.time Instant ZoneOffset]
           [java.time.format DateTimeFormatter]
           [java.util.zip ZipFile]))

(def ^:private default-zip-path
  "/home/joe/Downloads/3sd9cppbcp2fd20w7zhi7xk2mw.zip")

(def ^:private default-inst-data-path
  "/home/joe/ORP-survey-2025/data/_inst_data.csv")

(def ^:private default-assumptions-v3-path
  "assumptions-v3.edn")

(def ^:private default-output-path
  "assumptions-v4-survey.edn")

(def ^:private default-kappa
  100.0)

(def ^:private curiosity-floor
  0.2)

;; Matching is intentionally conservative. First normalize obvious surface-form
;; noise, then allow a small alias table for cases where normalization alone
;; still would not recover the same institution string.
(def ^:private survey-name-aliases
  {})

(def ^:private date-formatter
  (.withZone DateTimeFormatter/ISO_INSTANT ZoneOffset/UTC))

(def ^:private awareness-prefix
  "Awareness_")

(def ^:private use-prefix
  "Use_")

(defn- format-instant
  [^Instant instant]
  (.format date-formatter instant))

(defn- deterministic-generated-at
  [source-paths]
  (->> source-paths
       (map #(-> (io/file %)
                 .toPath
                 (Files/getLastModifiedTime (make-array LinkOption 0))
                 .toInstant))
       (reduce #(if (.isAfter ^Instant %1 ^Instant %2) %1 %2))
       format-instant))

(defn- extract-entry!
  [^ZipFile zipfile ^Path temp-dir entry-name]
  (let [entry (.getEntry zipfile entry-name)
        target (.resolve temp-dir (str/replace entry-name #".*/" ""))]
    (Files/createDirectories (.getParent target)
                             (make-array java.nio.file.attribute.FileAttribute 0))
    (with-open [in (.getInputStream zipfile entry)]
      (Files/copy in target (into-array StandardCopyOption [StandardCopyOption/REPLACE_EXISTING])))
    (.toFile target)))

(defn- extract-survey-files!
  [zip-path]
  (let [temp-dir (Files/createTempDirectory "orp-survey-2025" (make-array java.nio.file.attribute.FileAttribute 0))]
    (.deleteOnExit (.toFile temp-dir))
    (with-open [zipfile (ZipFile. zip-path)]
      {:csv (extract-entry! zipfile temp-dir
                            "3sd9cppbcp2fd20w7zhi7xk2mw/2025 UKRN Open Research Programme survey - aggregated anonymised responses.csv")
       :codebook (extract-entry! zipfile temp-dir
                                 "3sd9cppbcp2fd20w7zhi7xk2mw/2025 UKRN Open Research Programme survey - codebook.md")
       :readme (extract-entry! zipfile temp-dir
                               "3sd9cppbcp2fd20w7zhi7xk2mw/Readme.txt")})))

(defn- read-csv-maps
  [path]
  (with-open [reader (io/reader path :encoding "ISO-8859-1")]
    (let [[header & rows] (csv/read-csv reader)
          ks (mapv identity header)]
      (mapv (fn [row] (zipmap ks row)) rows))))

(defn- practice-keyword
  [column prefix]
  (-> column
      (subs (count prefix))
      str/lower-case
      (str/replace #"[^a-z0-9]+" "-")
      (str/replace #"^-|-$" "")
      keyword))

(defn- parse-awareness
  [value]
  (case value
    "Yes" 1.0
    "No" 0.0
    "NA" nil
    "" nil
    nil nil
    nil))

(defn- parse-use
  [value]
  (case value
    "I have NOT used it" 0.0
    "I have used it" 0.5
    "I use it often" 1.0
    "Not applicable to my research" nil
    "NA" nil
    "" nil
    nil nil
    nil))

(defn- mean
  [xs]
  (let [values (seq xs)]
    (when values
      (/ (reduce + 0.0 values) (double (count values))))))

(defn- weighted-aggregate
  [weights]
  (let [pairs (seq weights)
        numerator (reduce + 0.0 (map (fn [[_ w]] (* (double w) (double w))) pairs))
        denominator (reduce + 0.0 (map (comp double val) pairs))]
    (if (pos? denominator)
      (/ numerator denominator)
      0.0)))

(defn- sector-practice-observability
  [use-weights]
  (let [values (map (fn [[_ w]] (min 1.0 (* 2.0 (double w)))) use-weights)]
    (or (mean values) 0.0)))

(defn- practice-means
  [rows prefix parser]
  (let [header-keys (-> rows first keys)
        columns (->> header-keys
                     (filter #(str/starts-with? % prefix))
                     sort)]
    (into (sorted-map)
          (for [column columns
                :let [parsed (keep parser (map #(get % column) rows))
                      avg (or (mean parsed) 0.0)]]
            [(practice-keyword column prefix) avg]))))

(defn- parse-loose-int
  [value]
  (let [trimmed (some-> value str/trim)]
    (when (and trimmed
               (not (str/blank? trimmed))
               (not (#{"NA" "?"} trimmed)))
      (some->> (re-find #"\d+" trimmed)
               Long/parseLong
               int))))

(defn- normalize-institution-name
  [name]
  (some-> name
          str/lower-case
          (str/replace #"\s*\([^)]*\)" "")
          (str/replace #"^university of\s+" "")
          (str/replace #"^university\s+" "")
          (str/replace #"\suniversity$" "")
          (str/replace #"['’]" "")
          (str/replace #"[^a-z0-9]+" " ")
          str/trim))

(defn- build-name-mapping
  [survey-names sim-names]
  (let [sim-by-normalized
        (reduce (fn [acc sim-name]
                  (update acc (normalize-institution-name sim-name) (fnil conj []) sim-name))
                {}
                sim-names)]
    (->> survey-names
         (keep (fn [survey-name]
                 (let [normalized (or (get survey-name-aliases survey-name)
                                      (normalize-institution-name survey-name))
                       matches (distinct (get sim-by-normalized normalized))]
                   (when (= 1 (count matches))
                     [survey-name (first matches)]))))
         (into (sorted-map)))))

(defn- read-inst-data
  [path]
  (->> (read-csv-maps path)
       (mapv (fn [row]
               {:institution (get row "Institution")
                :n (or (parse-loose-int (get row "n")) 0)
                :n-surveyed (parse-loose-int (get row "n_surveyed"))
                :n-staff (parse-loose-int (get row "n_staff"))
                :n-pgr (parse-loose-int (get row "n_pgr"))}))))

(defn- response-rate-denominator
  [{:keys [n-surveyed n-staff n-pgr]}]
  (cond
    (pos? (or n-surveyed 0)) (double n-surveyed)
    (and (pos? (or n-staff 0)) (pos? (or n-pgr 0))) (double (+ n-staff n-pgr))
    :else nil))

(defn- response-rate
  [inst-row]
  (when-let [denominator (response-rate-denominator inst-row)]
    (-> (/ (double (:n inst-row)) denominator)
        (max 0.0)
        (min 1.0))))

(defn- observation-precision
  [n kappa]
  (let [n' (double (or n 0))
        k' (double kappa)]
    (if (zero? (+ n' k'))
      0.0
      (/ n' (+ n' k')))))

(defn- load-assumptions-v3
  [path]
  (with-open [r (io/reader path)]
    (edn/read (java.io.PushbackReader. r))))

(defn- simulation-institution-names
  [assumptions-v3]
  (->> (concat (map :institution-name (:institutions assumptions-v3))
               (map :institution-name
                    (get-in assumptions-v3 [:synthetic-population :anchor-institutions])))
       distinct
       sort
       vec))

(defn- institution-entry
  [survey-row kappa]
  (let [rate (when survey-row (response-rate survey-row))
        n (or (:n survey-row) 0)]
    (array-map
     :n n
     :n-surveyed (:n-surveyed survey-row)
     :n-staff (:n-staff survey-row)
     :n-pgr (:n-pgr survey-row)
     :response-rate rate
     :observation-precision (observation-precision n kappa)
     :overrides {}
     :il-signal-overrides
     (if (number? rate)
       {:to-evaluator {:evaluation-loop-depth rate}}
       {}))))

(defn build-assumptions-v4-survey
  "Pure-ish builder for the reduced-spec public-data survey priors.
   `:generated-at` is intentionally derived from input file mtimes rather than
   wall clock so that reruns over unchanged inputs are bit-identical."
  [{:keys [zip-path inst-data-path assumptions-v3-path kappa]
    :or {zip-path default-zip-path
         inst-data-path default-inst-data-path
         assumptions-v3-path default-assumptions-v3-path
         kappa default-kappa}}]
  (let [{:keys [csv]} (extract-survey-files! zip-path)
        survey-rows (read-csv-maps csv)
        use-weights (practice-means survey-rows use-prefix parse-use)
        awareness-weights (practice-means survey-rows awareness-prefix parse-awareness)
        sector-use (weighted-aggregate use-weights)
        sector-awareness (weighted-aggregate awareness-weights)
        sector-observability (sector-practice-observability use-weights)
        sector-gap (max 0.0 (- sector-awareness sector-use))
        assumptions-v3 (load-assumptions-v3 assumptions-v3-path)
        sim-names (simulation-institution-names assumptions-v3)
        survey-rows-by-name (into {} (map (juxt :institution identity) (read-inst-data inst-data-path)))
        survey-names (-> survey-rows-by-name keys sort vec)
        name-mapping (build-name-mapping survey-names sim-names)
        mapped-sim-names (set (vals name-mapping))
        per-institution
        (into (sorted-map)
              (for [sim-name sim-names
                    :let [survey-name (some (fn [[survey sim]]
                                              (when (= sim-name sim) survey))
                                            name-mapping)
                          survey-row (get survey-rows-by-name survey-name)]]
                [sim-name (institution-entry survey-row kappa)]))
        unmatched-survey (->> survey-names
                              (remove #(contains? name-mapping %))
                              vec)
        unmatched-simulation (->> sim-names
                                  (remove mapped-sim-names)
                                  vec)]
    (array-map
     :metadata
     (array-map
      :source-files [zip-path inst-data-path]
      :script-version 1
      :scope :reduced-public-data
      :kappa (double kappa)
      :curiosity-floor curiosity-floor
      :generated-at (deterministic-generated-at [zip-path inst-data-path]))
     :sector
     (array-map
      :practice-weights
      (array-map
       :use use-weights
       :awareness awareness-weights)
      :aggregates
      (array-map
       :use-aggregate sector-use
       :awareness-aggregate sector-awareness
       :practice-observability sector-observability
       :gap sector-gap)
      :il-signal-priors
      (array-map
       :to-tm
       (array-map
        :local-capacity sector-awareness
        :delivery-readiness (+ curiosity-floor (* (- 1.0 curiosity-floor) sector-gap))
        :attendance-signal :synthetic)
       :to-evaluator
       (array-map
        :local-evidence-readiness sector-use
        :practice-observability sector-observability
        :evaluation-loop-depth :per-institution)
       :to-convener :synthetic))
     :per-institution per-institution
     :name-mapping name-mapping
     :unmatched-survey-institutions unmatched-survey
     :unmatched-simulation-institutions unmatched-simulation)))

(defn render-assumptions-v4-survey
  [data]
  (binding [*print-namespace-maps* false]
    (with-out-str
      (pprint/pprint data))))

(defn write-assumptions-v4-survey!
  [{:keys [output-path] :as opts}]
  (let [target (or output-path default-output-path)
        data (build-assumptions-v4-survey opts)
        rendered (render-assumptions-v4-survey data)]
    (spit target rendered)
    {:output-path target
     :data data}))

(defn -main
  [& _args]
  (let [{:keys [output-path data]} (write-assumptions-v4-survey! {})]
    (println "Wrote" output-path)
    (println "Survey scope:" (get-in data [:metadata :scope]))
    (println "Institutions:" (count (:per-institution data)))))
