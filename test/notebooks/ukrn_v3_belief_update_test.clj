(ns notebooks.ukrn-v3-belief-update-test
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [notebooks.ukrn-v2-engagement :as eng]
            [notebooks.ukrn-v2-runner :as run]
            [notebooks.ukrn-v2-substrate :as sub]
            [notebooks.ukrn-v3-belief :as belief]))

(defn- approx=
  ([x y] (approx= x y 1.0e-9))
  ([x y epsilon]
   (<= (Math/abs (- (double x) (double y))) epsilon)))

(defn- belief-smoke-config
  ([] (belief-smoke-config {}))
  ([threshold-overrides]
   (assoc run/DEFAULT-CONFIG
          :config-id "belief-update-smoke"
          :horizon 5
          :seeds [0]
          :thresholds (merge eng/DEFAULT-THRESHOLDS threshold-overrides))))

(defn- trajectory-rows-by-institution
  [result]
  (let [temp-dir (.toFile (java.nio.file.Files/createTempDirectory "ukrn-v3-belief-update"
                                                                   (make-array java.nio.file.attribute.FileAttribute 0)))
        traj-path (.getAbsolutePath (io/file temp-dir "trajectories.csv"))]
    (run/write-trajectories-csv! result traj-path)
    (let [lines (str/split-lines (slurp traj-path))
          header (str/split (first lines) #"," -1)
          idx-map (zipmap header (range))
          rows (map #(str/split % #"," -1) (rest lines))]
      {:header header
       :rows rows
       :idx idx-map
       :by-inst (group-by #(nth % (idx-map "institution")) rows)})))

(deftest mean-update-direction-and-magnitude
  (let [mu {:mean-D 0.3 :mean-A 0.5 :var-D 0.04 :var-A 0.04}
        updated (belief/update-mu mu 0.8 0.5)]
    (is (> (:mean-D updated) (:mean-D mu)))
    (is (< (:mean-D updated) 0.8))
    (is (approx= 0.5 (:mean-D updated)))
    (is (approx= 0.5 (:mean-A updated)))))

(deftest variance-exact-hand-computed-case
  (let [mu {:mean-D 0.3 :mean-A 0.5 :var-D 0.04 :var-A 0.04}
        updated (belief/update-mu mu 0.8 0.5 {:sensor-variance 0.02})]
    (is (approx= 0.08 (:var-D updated)))
    (is (approx= 0.044 (:var-A updated)))))

(deftest variance-shrinks-under-informative-observation
  (let [mu {:mean-D 0.4 :mean-A 0.6 :var-D 0.10 :var-A 0.10}
        updated (belief/update-mu mu 0.41 0.59 {:sensor-variance 0.02})]
    (is (< (:var-D updated) (:var-D mu)))
    (is (< (:var-A updated) (:var-A mu)))))

(deftest variance-grows-under-surprising-observation
  (let [mu {:mean-D 0.3 :mean-A 0.4 :var-D 0.04 :var-A 0.04}
        updated (belief/update-mu mu 0.9 0.95 {:sensor-variance 0.02})]
    (is (> (:var-D updated) (:var-D mu)))
    (is (> (:var-A updated) (:var-A mu)))))

(deftest noiseless-perfect-prediction-decays-variance
  (let [mu {:mean-D 0.3 :mean-A 0.5 :var-D 0.04 :var-A 0.04}
        updated (belief/update-mu mu 0.3 0.5 {:sensor-variance 0.0})]
    (is (approx= 0.024 (:var-D updated)))
    (is (approx= 0.024 (:var-A updated)))))

(deftest truncated-institutions-keep-beliefs-paused-institutions-update
  ;; HO-08b semantic refinement: :truncated freezes beliefs (the agent's
  ;; engagement with the institution has ended; no further observations are
  ;; meaningful for the simulation's purpose). :paused still receives
  ;; observations each tick (the dynamics produces post-step :current-D /
  ;; :current-A; only the NPT factors are rolled back), so beliefs update.
  ;; Without this, the abstain cascade at tick 0 causes all institutions to
  ;; go :paused and beliefs never evolve over a run — surfaced as the HO-08
  ;; integration-test failures (trajectory-csv-shows-belief-movement;
  ;; noiseless-sensor-variance-decays).
  (let [population (sub/make-population-empirical)
        [inst0 inst1 & rest-insts] (:institution-states population)
        truncated-inst (assoc inst0
                              :engagement-status :truncated
                              :truncation-tick 0
                              :truncation-cause :budget-exhaust)
        paused-inst (assoc inst1
                           :engagement-status :active
                           :priorities {:civic-engagement 1.0})
        custom-pop (assoc population :institution-states (vec (concat [truncated-inst paused-inst] rest-insts)))
        stepped (eng/engagement-step custom-pop {} 42)
        [stepped-truncated stepped-paused] (:institution-states stepped)]
    (is (= :truncated (:engagement-status stepped-truncated)))
    (is (= :paused (:engagement-status stepped-paused)))
    ;; truncated: belief frozen
    (is (= (:mu truncated-inst) (:mu stepped-truncated)))
    ;; paused: belief well-formed and reflects the post-step observation
    (let [pre-mu (:mu paused-inst)
          post-mu (:mu stepped-paused)]
      (is (every? #(contains? post-mu %) [:mean-D :mean-A :var-D :var-A])
          "stepped-paused has a well-formed BeliefState")
      ;; variance picks up at least the sensor-variance contribution
      (is (> (:var-D post-mu) (:var-D pre-mu))
          "variance under :paused grows by at least sensor-variance"))))

(deftest free-energy-matches-hand-computed-cases
  (let [mu {:mean-D 0.3 :mean-A 0.5 :var-D 0.04 :var-A 0.04}]
    (is (approx= 0.0 (belief/free-energy mu 0.3 0.5 {})))
    (is (>= (belief/free-energy mu 0.8 0.1 {}) 0.0))
    (is (approx= 0.1025 (belief/free-energy mu 0.8 0.1 {})))))

(deftest trajectory-csv-shows-belief-movement-by-tick-five
  (let [result (run/run-config (belief-smoke-config))
        {:keys [header idx by-inst]} (trajectory-rows-by-institution result)
        moved-count (reduce
                     (fn [acc [_ rows]]
                       (let [tick0 (first (filter #(= "0" (nth % (idx "tick"))) rows))
                             tick5 (first (filter #(= "5" (nth % (idx "tick"))) rows))
                             start-d (Double/parseDouble (nth tick0 (idx "D")))
                             start-a (Double/parseDouble (nth tick0 (idx "A")))
                             mu-d-5 (Double/parseDouble (nth tick5 (idx "mu_mean_D")))
                             mu-a-5 (Double/parseDouble (nth tick5 (idx "mu_mean_A")))]
                         (+ acc (if (or (not (approx= start-d mu-d-5 1.0e-6))
                                        (not (approx= start-a mu-a-5 1.0e-6)))
                                  1
                                  0))))
                     0
                     by-inst)
        tick5-vars (mapcat (fn [[_ rows]]
                             (let [tick5 (first (filter #(= "5" (nth % (idx "tick"))) rows))]
                               [(Double/parseDouble (nth tick5 (idx "mu_var_D")))
                                (Double/parseDouble (nth tick5 (idx "mu_var_A")))]))
                           by-inst)]
    (is (= run/TRAJECTORY-CSV-HEADER header))
    (is (>= moved-count 14))
    (doseq [v tick5-vars]
      (is (> v 0.0))
      (is (< v 0.10)))))

(deftest noiseless-sensor-variance-trajectory-decays-faster
  (let [default-run (run/run-config (belief-smoke-config))
        noiseless-run (run/run-config (belief-smoke-config {:sensor-variance 0.0}))
        default-data (trajectory-rows-by-institution default-run)
        noiseless-data (trajectory-rows-by-institution noiseless-run)
        idx (:idx default-data)
        final-mean-var (fn [rows]
                         (let [tick5 (first (filter #(= "5" (nth % (idx "tick"))) rows))
                               var-d (Double/parseDouble (nth tick5 (idx "mu_var_D")))
                               var-a (Double/parseDouble (nth tick5 (idx "mu_var_A")))]
                           (/ (+ var-d var-a) 2.0)))
        default-avg (/ (reduce + 0.0 (map (comp final-mean-var second) (:by-inst default-data)))
                       (count (:by-inst default-data)))
        noiseless-avg (/ (reduce + 0.0 (map (comp final-mean-var second) (:by-inst noiseless-data)))
                         (count (:by-inst noiseless-data)))]
    (is (< noiseless-avg default-avg))))
