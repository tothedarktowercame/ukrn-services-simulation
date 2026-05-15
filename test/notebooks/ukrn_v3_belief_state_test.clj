(ns notebooks.ukrn-v3-belief-state-test
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [malli.core :as m]
            [notebooks.ukrn-v2-contracts :as contracts]
            [notebooks.ukrn-v2-engagement :as eng]
            [notebooks.ukrn-v2-runner :as run]
            [notebooks.ukrn-v2-substrate :as sub]))

(defn- approx=
  ([x y] (approx= x y 1.0e-9))
  ([x y epsilon]
   (<= (Math/abs (- (double x) (double y))) epsilon)))

(defn- small-config
  []
  (assoc run/DEFAULT-CONFIG
         :config-id "belief-smoke"
         :horizon 1
         :seeds [0]))

(deftest empirical-population-has-well-formed-belief-state
  (let [population (sub/make-population-empirical)]
    (testing "every institution carries a valid :mu map"
      (doseq [inst (:institution-states population)]
        (is (m/validate contracts/BeliefState (:mu inst)))
        (is (m/validate contracts/InstitutionState inst))))))

(deftest initial-belief-means-match-starting-coordinates
  (let [population (sub/make-population-empirical)]
    (doseq [inst (:institution-states population)
            :let [mu (:mu inst)]]
      (is (approx= (:starting-D inst) (:mean-D mu)))
      (is (approx= (:starting-A inst) (:mean-A mu))))))

(deftest initial-belief-variances-start-wide
  (let [population (sub/make-population-empirical)]
    (doseq [inst (:institution-states population)
            :let [mu (:mu inst)]]
      (is (approx= sub/DEFAULT-BELIEF-VARIANCE (:var-D mu)))
      (is (approx= sub/DEFAULT-BELIEF-VARIANCE (:var-A mu))))))

(deftest belief-state-remains-well-formed-after-engagement-step
  (let [population (sub/make-population-empirical)
        stepped (eng/engagement-step population {} 42)]
    (doseq [inst (:institution-states stepped)]
      (is (m/validate contracts/BeliefState (:mu inst)))
      (is (m/validate contracts/InstitutionState inst)))))

(deftest trajectory-csv-includes-belief-columns-and-tick-zero-values
  (let [result (run/run-config (small-config))
        temp-dir (.toFile (java.nio.file.Files/createTempDirectory "ukrn-v3-belief"
                                                                   (make-array java.nio.file.attribute.FileAttribute 0)))
        traj-path (.getAbsolutePath (io/file temp-dir "trajectories.csv"))]
    (run/write-trajectories-csv! result traj-path)
    (let [lines (str/split-lines (slurp traj-path))
          header (str/split (first lines) #"," -1)
          idx-map (zipmap header (range))
          tick0-rows (->> (rest lines)
                          (map #(str/split % #"," -1))
                          (filter #(= "0" (nth % (idx-map "tick")))))]
      (is (= run/TRAJECTORY-CSV-HEADER header))
      (doseq [row tick0-rows]
        (is (= (nth row (idx-map "D")) (nth row (idx-map "mu_mean_D"))))
        (is (= (nth row (idx-map "A")) (nth row (idx-map "mu_mean_A"))))
        (is (= "0.0400" (nth row (idx-map "mu_var_D"))))
        (is (= "0.0400" (nth row (idx-map "mu_var_A"))))))))
