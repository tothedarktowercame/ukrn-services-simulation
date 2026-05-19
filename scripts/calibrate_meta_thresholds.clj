(ns scripts.calibrate-meta-thresholds
  "Passive meta-monitor calibration over historical v3 trace artifacts.

   Important artifact note:
   - `*_v3_trace.csv` stores `abstained?` directly.
   - The historical CSVs do not store raw `free-energy`, `:var-D`, or `:var-A`
     in the same file. We therefore pair each trace with its sibling
     `*_trajectories.csv`.
   - Belief-variance calibration uses the emitted `mu_var_D` / `mu_var_A`
     trajectories directly.
   - Free-energy calibration uses a deterministic proxy reconstructed from the
     previous tick's posterior belief against the current tick's observation.
     This is the closest read-only approximation available from the historical
     artifacts; it is intentionally documented as a proxy rather than passed off
     as a stored ground-truth column."
  (:require [clojure.data.csv :as csv]
            [clojure.java.io :as io]
            [clojure.string :as str]))

(def ^:private default-notebooks-dir
  "notebooks")

(def ^:private default-report-path
  "notebooks/v3_meta_calibration_report.csv")

(def ^:private default-rolling-window
  5)

(def ^:private belief-precision-D
  1.0)

(def ^:private belief-precision-A
  1.0)

;; These are the candidate settings that Theme 2.2 should read by default.
;; They are intentionally conservative on baseline runs and primarily separate
;; institutional/composite stress from baseline; the historical aperiodic traces
;; do not separate cleanly on the currently emitted surfaces.
(def DEFAULT-ABSTAIN-RATE-THRESHOLD
  1.0)

(def DEFAULT-ABSTAIN-MIN-STREAK
  9)

(def DEFAULT-BELIEF-VARIANCE-THRESHOLD
  0.0506)

(def DEFAULT-BELIEF-VARIANCE-MIN-STREAK
  5)

(def DEFAULT-FREE-ENERGY-THRESHOLD
  0.0004)

(def DEFAULT-FREE-ENERGY-MIN-STREAK
  5)

(def ^:private candidate-thresholds
  {:abstain-rate
   {:conservative {:threshold 1.0 :min-streak 9}
    :middle {:threshold 0.95 :min-streak 9}
    :aggressive {:threshold 0.90 :min-streak 9}}
   :belief-variance
   {:conservative {:threshold 0.0507 :min-streak 5}
    :middle {:threshold 0.0506 :min-streak 5}
    :aggressive {:threshold 0.05055 :min-streak 5}}
   :free-energy-floor
   {:conservative {:threshold 0.0004 :min-streak 5}
    :middle {:threshold 0.00038 :min-streak 5}
    :aggressive {:threshold 0.00032 :min-streak 5}}})

(def ^:private recommended-profile
  {:abstain-rate :conservative
   :belief-variance :middle
   :free-energy-floor :conservative})

(def ^:private summary-config-order
  ["figure-3-baseline"
   "figure-3-survey-priors"
   "figure-3-per-course"
   "figure-3-institutional"
   "figure-3-composite"
   "figure-3-aperiodic"
   "rosy"])

(def ^:private report-columns
  ["config_id"
   "seed"
   "criterion"
   "profile"
   "threshold"
   "min_streak"
   "max_signal"
   "fire_count"
   "first_fire_tick"
   "run_fired"
   "trace_file"
   "trajectory_file"])

(defn- read-csv-maps
  [path]
  (with-open [reader (io/reader path)]
    (let [[header & rows] (csv/read-csv reader)
          ks (mapv identity header)]
      (mapv (fn [row] (zipmap ks row)) rows))))

(defn- csv-paths
  [notebooks-dir]
  (->> (file-seq (io/file notebooks-dir))
       (filter #(.isFile ^java.io.File %))
       (map #(.getPath ^java.io.File %))
       (filter #(str/ends-with? % "_v3_trace.csv"))
       sort
       vec))

(defn- trajectories-path-for
  [trace-path]
  (str/replace trace-path #"_v3_trace\.csv$" "_trajectories.csv"))

(defn- parse-int
  [s]
  (Integer/parseInt s))

(defn- parse-float
  [s]
  (Double/parseDouble s))

(defn- parse-bool
  [s]
  (= "true" (str/lower-case s)))

(defn- mean
  [xs]
  (if (seq xs)
    (/ (reduce + 0.0 xs) (double (count xs)))
    0.0))

(defn- rolling-mean
  [window xs]
  (mapv (fn [idx]
          (let [start (max 0 (- idx (dec window)))
                sample (subvec xs start (inc idx))]
            (mean sample)))
        (range (count xs))))

(defn- longest-streak
  [pred xs]
  (reduce (fn [{:keys [best current]} x]
            (if (pred x)
              (let [next-current (inc current)]
                {:best (max best next-current)
                 :current next-current})
              {:best best
               :current 0}))
          {:best 0
           :current 0}
          xs))

(defn- by-seed-then-tick
  [rows]
  (->> rows
       (sort-by (juxt #(parse-int (get % "seed"))
                      #(parse-int (get % "tick"))))
       vec))

(defn- seed->tick->rows
  [rows]
  (->> rows
       by-seed-then-tick
       (group-by #(parse-int (get % "seed")))
       (reduce-kv (fn [acc seed seed-rows]
                    (assoc acc seed
                           (->> seed-rows
                                (group-by #(parse-int (get % "tick")))
                                (into (sorted-map)))))
                  (sorted-map))))

(defn- abstain-series-by-seed
  [trace-rows]
  (reduce-kv
   (fn [acc seed tick->rows]
     (assoc acc seed
            (->> tick->rows
                 (mapv (fn [[tick rows]]
                         (let [chosen-rows (filter #(parse-bool (get % "chosen?")) rows)
                               tick-abstain-rate
                               (if (seq chosen-rows)
                                 (mean (map (comp #(if % 1.0 0.0) parse-bool #(get % "abstained?"))
                                            chosen-rows))
                                 0.0)]
                           {:tick tick
                            :signal tick-abstain-rate}))))))
   (sorted-map)
   (seed->tick->rows trace-rows)))

(defn- free-energy-proxy
  [prior-mean-D prior-mean-A observed-D observed-A]
  (let [epsilon-D (- observed-D prior-mean-D)
        epsilon-A (- observed-A prior-mean-A)
        terms [(double (* belief-precision-D epsilon-D epsilon-D))
               (double (* belief-precision-A epsilon-A epsilon-A))]]
    (* 0.5 (/ (reduce + 0.0 terms) (double (count terms))))))

(defn- tick-trajectory-signals
  [current-rows prior-by-key]
  (let [current-maxvar
        (reduce max 0.0
                (map (fn [row]
                       (max (parse-float (get row "mu_var_D"))
                            (parse-float (get row "mu_var_A"))))
                     current-rows))
        current-free-energy-max
        (reduce max 0.0
                (map (fn [row]
                       (let [k [(get row "institution") (get row "band")]
                             prior-row (get prior-by-key k row)
                             prior-mean-D (parse-float (get prior-row "mu_mean_D"))
                             prior-mean-A (parse-float (get prior-row "mu_mean_A"))
                             observed-D (parse-float (get row "D"))
                             observed-A (parse-float (get row "A"))]
                         (free-energy-proxy prior-mean-D prior-mean-A observed-D observed-A)))
                     current-rows))]
    {:belief-variance current-maxvar
     :free-energy-floor current-free-energy-max}))

(defn- trajectory-series-by-seed
  [trajectory-rows]
  (reduce-kv
   (fn [acc seed tick->rows]
     (assoc acc seed
            (loop [ticks (keys tick->rows)
                   prior-by-key {}
                   out []]
              (if-let [tick (first ticks)]
                (let [rows (get tick->rows tick)
                      {:keys [belief-variance free-energy-floor]}
                      (tick-trajectory-signals rows prior-by-key)
                      next-prior
                      (into {}
                            (map (fn [row]
                                   [[(get row "institution") (get row "band")] row]))
                            rows)]
                  (recur (rest ticks)
                         next-prior
                         (conj out {:tick tick
                                    :belief-variance belief-variance
                                    :free-energy-floor free-energy-floor})))
                (vec out)))))
   (sorted-map)
   (seed->tick->rows trajectory-rows)))

(defn- merge-series
  [abstain-series trajectory-series]
  (reduce-kv
   (fn [acc seed abstain-points]
     (let [trajectory-by-tick (->> (get trajectory-series seed [])
                                   (map (juxt :tick identity))
                                   (into {}))]
       (assoc acc seed
              (mapv (fn [{:keys [tick signal]}]
                      (let [{:keys [belief-variance free-energy-floor]}
                            (get trajectory-by-tick tick)]
                        {:tick tick
                         :abstain-rate signal
                         :belief-variance belief-variance
                         :free-energy-floor free-energy-floor}))
                    abstain-points))))
   (sorted-map)
   abstain-series))

(defn- rolling-signal
  [criterion window run-points]
  (let [raw-values (mapv #(double (or (get % criterion) 0.0)) run-points)
        rolled (rolling-mean window raw-values)]
    (mapv (fn [point signal]
            {:tick (:tick point)
             :signal signal})
          run-points
          rolled)))

(defn- criterion-report-row
  [trace-file trajectory-file config-id seed criterion profile {:keys [threshold min-streak]} rolled-points]
  (let [fire-points (filterv #(>= (double (or (:signal %) 0.0)) threshold) rolled-points)
        {:keys [best]} (longest-streak #(>= (double (or % 0.0)) threshold) (mapv :signal rolled-points))]
    {:config_id config-id
     :seed seed
     :criterion (name criterion)
     :profile (name profile)
     :threshold threshold
     :min_streak min-streak
     :max_signal (reduce max 0.0 (map #(double (or % 0.0)) (map :signal rolled-points)))
     :fire_count (count fire-points)
     :first_fire_tick (when-let [first-fire (first fire-points)]
                        (:tick first-fire))
     :run_fired (>= best min-streak)
     :trace_file (.getName (io/file trace-file))
     :trajectory_file (.getName (io/file trajectory-file))}))

(defn- trace-report-rows
  [window trace-file]
  (let [trajectory-file (trajectories-path-for trace-file)
        trace-rows (read-csv-maps trace-file)
        trajectory-rows (read-csv-maps trajectory-file)
        config-id (get (first trace-rows) "config_id")
        abstain-series (abstain-series-by-seed trace-rows)
        trajectory-series (trajectory-series-by-seed trajectory-rows)
        merged-series (merge-series abstain-series trajectory-series)]
    (mapcat (fn [[seed run-points]]
              (mapcat (fn [[criterion profile->opts]]
                        (let [rolled-points (rolling-signal criterion window run-points)]
                          (map (fn [[profile opts]]
                                 (criterion-report-row
                                  trace-file trajectory-file config-id seed criterion profile opts rolled-points))
                               profile->opts)))
                      candidate-thresholds))
            merged-series)))

(defn- build-report-rows
  [{:keys [notebooks-dir window]
    :or {notebooks-dir default-notebooks-dir
         window default-rolling-window}}]
  (->> (csv-paths notebooks-dir)
       (mapcat #(trace-report-rows window %))
       (sort-by (juxt :config_id :seed :criterion :profile))
       vec))

(defn- csv-row
  [m]
  (mapv (fn [k]
          (let [v (get m (keyword k))]
            (cond
              (true? v) "true"
              (false? v) "false"
              (nil? v) ""
              :else (str v))))
        report-columns))

(defn write-report!
  [{:keys [report-path] :as opts}]
  (let [target (or report-path default-report-path)
        rows (build-report-rows opts)]
    (with-open [writer (io/writer target)]
      (csv/write-csv writer
                     (into [report-columns]
                           (map csv-row rows))))
    {:report-path target
     :rows rows}))

(defn- recommended-rows
  [rows]
  (filterv (fn [row]
             (= (get recommended-profile (keyword (:criterion row)))
                (keyword (:profile row))))
           rows))

(defn- config-sort-key
  [config-id]
  (or (.indexOf summary-config-order config-id)
      Integer/MAX_VALUE))

(defn- summary-by-config
  [rows]
  (->> rows
       recommended-rows
       (group-by :config_id)
       (map (fn [[config-id config-rows]]
              (let [criterion->rows (group-by :criterion config-rows)]
                {:config_id config-id
                 :abstain-rate (count (filter :run_fired (get criterion->rows "abstain-rate")))
                 :belief-variance (count (filter :run_fired (get criterion->rows "belief-variance")))
                 :free-energy-floor (count (filter :run_fired (get criterion->rows "free-energy-floor")))})))
       (sort-by (comp config-sort-key :config_id))
       vec))

(defn- print-summary!
  [rows]
  (println "Recommended defaults")
  (println (format "  abstain-rate      threshold=%.5f min-streak=%d"
                   DEFAULT-ABSTAIN-RATE-THRESHOLD
                   DEFAULT-ABSTAIN-MIN-STREAK))
  (println (format "  belief-variance   threshold=%.5f min-streak=%d"
                   DEFAULT-BELIEF-VARIANCE-THRESHOLD
                   DEFAULT-BELIEF-VARIANCE-MIN-STREAK))
  (println (format "  free-energy-floor threshold=%.5f min-streak=%d"
                   DEFAULT-FREE-ENERGY-THRESHOLD
                   DEFAULT-FREE-ENERGY-MIN-STREAK))
  (println)
  (println "Recommended-profile run fires by config")
  (println "config_id,abstain_rate_runs,belief_variance_runs,free_energy_runs")
  (doseq [{:keys [config_id abstain-rate belief-variance free-energy-floor]}
          (summary-by-config rows)]
    (println (str config_id ","
                  abstain-rate ","
                  belief-variance ","
                  free-energy-floor))))

(defn -main
  [& _args]
  (let [{:keys [report-path rows]} (write-report! {})]
    (println "Wrote" report-path)
    (println "Trace files covered:" (count (csv-paths default-notebooks-dir)))
    (println)
    (print-summary! rows)))
