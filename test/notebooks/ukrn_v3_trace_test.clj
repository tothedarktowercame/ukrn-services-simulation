(ns notebooks.ukrn-v3-trace-test
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [notebooks.ukrn-v2-engagement :as eng]
            [notebooks.ukrn-v2-runner :as run]
            [notebooks.ukrn-v2-substrate :as sub]
            [notebooks.ukrn-v3-trace :as trace]))

(defn- trace-config
  []
  (assoc run/DEFAULT-CONFIG
         :config-id "trace-smoke"
         :horizon 5
         :seeds [0]))

(defn- read-csv
  [path]
  (let [lines (str/split-lines (slurp path))
        header (str/split (first lines) #"," -1)
        rows (mapv #(str/split % #"," -1) (rest lines))
        idx (zipmap header (range))]
    {:header header
     :rows rows
     :idx idx}))

(defn- write-trace-and-read
  [result]
  (let [temp-dir (.toFile (java.nio.file.Files/createTempDirectory "ukrn-v3-trace"
                                                                   (make-array java.nio.file.attribute.FileAttribute 0)))
        trace-path (.getAbsolutePath (io/file temp-dir "trace.csv"))]
    (run/write-v3-trace-csv! result trace-path)
    (assoc (read-csv trace-path) :path trace-path)))

(deftest trace-csv-header-and-row-count
  (let [result (run/run-config (trace-config))
        {:keys [header rows]} (write-trace-and-read result)]
    (is (= trace/TRACE-CSV-HEADER header))
    (is (= (* 5 3 trace/TRACE-TOP-K) (count rows)))))

(deftest trace-groups-have-one-chosen-row-and-consistent-resolution-fields
  (let [result (run/run-config (trace-config))
        {:keys [rows idx]} (write-trace-and-read result)
        groups (vals (group-by (fn [row]
                                 [(nth row (idx "seed"))
                                  (nth row (idx "tick"))
                                  (nth row (idx "band"))])
                               rows))]
    (doseq [group groups]
      (is (= trace/TRACE-TOP-K (count group)))
      (let [chosen-rows (filter #(= "true" (nth % (idx "chosen?"))) group)
            chosen-row (first chosen-rows)
            non-chosen (remove #(= "true" (nth % (idx "chosen?"))) group)]
        (is (= 1 (count chosen-rows)))
        (is (= "0" (nth chosen-row (idx "candidate_rank"))))
        (is (every? #(not= "0" (nth % (idx "candidate_rank"))) non-chosen))
        (is (every? #(= "" (nth % (idx "applied?"))) non-chosen))
        (is (every? #(= "" (nth % (idx "charged_setup_cost"))) non-chosen))
        (is (every? #(= "" (nth % (idx "remaining_setup_budget"))) non-chosen))
        (is (contains? #{"true" "false"} (nth chosen-row (idx "applied?"))))
        (is (not= "" (nth chosen-row (idx "charged_setup_cost"))))
        (is (not= "" (nth chosen-row (idx "remaining_setup_budget"))))))))

(deftest trace-extraction-is-pure
  (let [result (run/run-config (trace-config))
        rows-a (vec (trace/run-result-trace-rows result))
        rows-b (vec (trace/run-result-trace-rows result))]
    (is (= rows-a rows-b))))

(deftest abstained-band-trace-row-shows_baseline_choice
  (let [population (assoc (sub/make-population-empirical)
                          :ukrns-capabilities
                          (assoc (sub/empty-ukrns-capability-state)
                                 :training-delivery 1))
        stepped (eng/engagement-step population {} 42
                                     (assoc eng/DEFAULT-THRESHOLDS
                                            :discriminability-floor 1000.0))
        rows (vec (trace/trajectory-trace-rows "forced-abstain" 42 [population stepped]))
        high-chosen (first (filter #(and (= "high" (nth % 3))
                                         (= 0 (nth % 4)))
                                  rows))]
    (is (= "true" (nth high-chosen 6)))
    (is (= "" (nth high-chosen 7)))
    (is (= "true" (nth high-chosen 21)))))

(deftest trace-csv-smoke-first-band-rows-present
  (let [result (run/run-config (trace-config))
        {:keys [rows idx]} (write-trace-and-read result)
        tick0-high (filter #(and (= "0" (nth % (idx "tick")))
                                 (= "high" (nth % (idx "band"))))
                           rows)]
    (is (= trace/TRACE-TOP-K (count tick0-high)))
    (doseq [row tick0-high]
      (is (not= "" (nth row (idx "pattern_efe_variant"))))
      (is (not= "" (nth row (idx "G"))))
      (is (not= "" (nth row (idx "risk"))))
      (is (not= "" (nth row (idx "ambiguity")))))))
