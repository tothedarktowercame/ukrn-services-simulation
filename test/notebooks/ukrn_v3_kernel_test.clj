(ns notebooks.ukrn-v3-kernel-test
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is]]
            [notebooks.ukrn-v2-engagement :as eng]
            [notebooks.ukrn-v2-runner :as run]
            [notebooks.ukrn-v2-substrate :as sub]
            [notebooks.ukrn-v3-kernel :as kernel]
            [scripts.run-v11-panels :as panels]))

(def ^:private ho03-baseline-path
  "test/fixtures/ho03_v11_headline_trajectory_baseline.csv")

(defn- baseline-headline-config
  []
  (let [cfg (some #(when (= "baseline" (:config-id %)) %) (panels/panel-configs))]
    (assoc cfg :seeds (:traj-seeds cfg))))

(deftest step-kernel-is-pure-and-repeatable
  (let [population (sub/make-population-empirical)
        result-a (kernel/step-kernel population {} 42 eng/DEFAULT-THRESHOLDS)
        result-b (kernel/step-kernel population {} 42 eng/DEFAULT-THRESHOLDS)]
    (is (= result-a result-b))))
