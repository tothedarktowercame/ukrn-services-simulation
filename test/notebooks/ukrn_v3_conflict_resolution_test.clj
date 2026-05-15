(ns notebooks.ukrn-v3-conflict-resolution-test
  (:require [clojure.test :refer [deftest is testing]]
            [notebooks.ukrn-v2-dynamics :as dyn]
            [notebooks.ukrn-v2-engagement :as eng]
            [notebooks.ukrn-v2-substrate :as sub]
            [notebooks.ukrn-v3-efe :as efe]
            [notebooks.ukrn-v3-kernel :as kernel]))

(defn- approx=
  ([x y] (approx= x y 1.0e-9))
  ([x y epsilon]
   (<= (Math/abs (- (double x) (double y))) epsilon)))

(defn- action
  [promote emphasize]
  {:candidate {:promote promote :emphasize emphasize}})

(defn- applied-setup-spend
  [resolution]
  (reduce + 0.0 (map :charged-setup-cost (:resolution-trace resolution))))

(defn- low-budget-band-population
  [band budget]
  (let [population (sub/make-population-empirical)]
    (update population :institution-states
            (fn [states]
              (mapv (fn [inst]
                      (if (= band (:band inst))
                        (assoc inst :budget budget)
                        inst))
                    states)))))

(deftest resolve-band-conflicts-is-pure-and-conserves-setup-budget
  (let [population (sub/make-population-empirical)
        selections {:high (action :training-delivery [:preregistration :stem])
                    :middle (action :sector-translation [:preregistration :stem])
                    :thin (action :in-flight-eval-loops-ukrns [:preregistration :stem])}
        opts-fit (assoc eng/DEFAULT-THRESHOLDS :setup-budget-per-tick 38.0)
        opts-exact (assoc eng/DEFAULT-THRESHOLDS :setup-budget-per-tick 30.0)
        opts-tight (assoc eng/DEFAULT-THRESHOLDS :setup-budget-per-tick 28.0)
        fit-a (kernel/resolve-band-conflicts population selections opts-fit)
        fit-b (kernel/resolve-band-conflicts population selections opts-fit)
        exact (kernel/resolve-band-conflicts population selections opts-exact)
        tight (kernel/resolve-band-conflicts population selections opts-tight)]
    (is (= fit-a fit-b))
    (is (<= (applied-setup-spend fit-a) (:setup-budget-per-tick opts-fit)))
    (is (<= (applied-setup-spend exact) (:setup-budget-per-tick opts-exact)))
    (is (<= (applied-setup-spend tight) (:setup-budget-per-tick opts-tight)))
    (is (approx= 38.0 (applied-setup-spend fit-a)))
    (is (approx= 30.0 (applied-setup-spend exact)))
    (is (approx= 28.0 (applied-setup-spend tight)))))

(deftest resolve-band-conflicts-prioritises-high-then-middle-then-thin
  (let [population (sub/make-population-empirical)
        selections {:high (action :training-delivery [:preregistration :stem])
                    :middle (action :in-flight-eval-loops-ukrns [:preregistration :stem])
                    :thin (action :sector-translation [:preregistration :stem])}
        resolution (kernel/resolve-band-conflicts population selections
                                                  (assoc eng/DEFAULT-THRESHOLDS :setup-budget-per-tick 28.0))
        resolved (:resolved-band-actions resolution)]
    (is (= :training-delivery (get-in resolved [:high :candidate :promote])))
    (is (= :in-flight-eval-loops-ukrns (get-in resolved [:middle :candidate :promote])))
    (is (nil? (get-in resolved [:thin :candidate :promote])))))

(deftest resolve-band-conflicts-falls-back-to-no-promote-and-populates-trace
  (let [population (sub/make-population-empirical)
        selections {:high (action :training-delivery [:preregistration :stem])
                    :middle (action :training-delivery [:fair-data :stem])
                    :thin (action :sector-translation [:preregistration :stem])}
        resolution (kernel/resolve-band-conflicts population selections
                                                  (assoc eng/DEFAULT-THRESHOLDS :setup-budget-per-tick 20.0))
        thin-action (get-in resolution [:resolved-band-actions :thin :candidate])
        thin-trace (first (filter #(= :thin (:band %)) (:resolution-trace resolution)))
        middle-trace (first (filter #(= :middle (:band %)) (:resolution-trace resolution)))]
    (is (nil? (:promote thin-action)))
    ;; duplicate high/middle promotion charges only once and still applies middle
    (is (= :training-delivery (:promote (:resolved middle-trace))))
    (is (= 0.0 (:charged-setup-cost middle-trace)))
    (is (= :setup-budget-exceeded (:drop-reason thin-trace)))
    (is (= 3 (count (:resolution-trace resolution))))))

(deftest budget-feasibility-penalty-projects-linear-risk
  (let [safe-pop (low-budget-band-population :high 100.0)
        risky-pop-1 (low-budget-band-population :high 20.0)
        candidate-safe (or (second (dyn/generate-candidates safe-pop :high {}))
                           (first (dyn/generate-candidates safe-pop :high {})))
        candidate-risk (or (second (dyn/generate-candidates risky-pop-1 :high {}))
                           (first (dyn/generate-candidates risky-pop-1 :high {})))
        band-safe (dyn/institutions-in-band safe-pop :high)
        band-risk-1 (dyn/institutions-in-band risky-pop-1 :high)
        opts-base (assoc eng/DEFAULT-THRESHOLDS :current-tick 0 :ukrns-cap-state (:ukrns-capabilities safe-pop))
        safe-assessment (efe/budget-feasibility-assessment [] band-safe candidate-safe opts-base)
        risk-assessment-1 (efe/budget-feasibility-assessment [] band-risk-1 candidate-risk
                                                             (assoc opts-base :ukrns-cap-state (:ukrns-capabilities risky-pop-1)))
        risky-tags-2 (set (take 2 (map :tag (filter :predicted-to-truncate? (:budget-feasibility-trace risk-assessment-1)))))
        risky-pop-2 (-> (sub/make-population-empirical)
                        (update :institution-states
                                (fn [states]
                                  (mapv (fn [inst]
                                          (if (contains? risky-tags-2 (:tag inst))
                                            (assoc inst :budget 20.0)
                                            inst))
                                        states))))
        band-risk-2 (dyn/institutions-in-band risky-pop-2 :high)
        risk-assessment-2 (efe/budget-feasibility-assessment [] band-risk-2 candidate-risk
                                                             (assoc opts-base :ukrns-cap-state (:ukrns-capabilities risky-pop-2)))]
    (is (zero? (:budget-feasibility-penalty safe-assessment)))
    (is (zero? (:budget-at-risk-count safe-assessment)))
    (is (> (:budget-feasibility-penalty risk-assessment-1) 0.0))
    (is (= 6 (:budget-at-risk-count risk-assessment-1)))
    (is (= 2 (:budget-at-risk-count risk-assessment-2)))
    (is (approx= 3.0 (:budget-feasibility-penalty risk-assessment-1)))
    (is (approx= 1.0 (:budget-feasibility-penalty risk-assessment-2)))))

(deftest score-candidate-belief-aware-includes-or-excludes-budget-penalty
  (let [population (low-budget-band-population :high 20.0)
        candidate (or (second (dyn/generate-candidates population :high {}))
                      (first (dyn/generate-candidates population :high {})))
        with-penalty (efe/score-candidate-belief-aware candidate population {} {:band :high :seed 42})
        without-penalty (efe/score-candidate-belief-aware candidate population {} {:band :high :seed 42 :include-budget-feasibility? false})]
    (is (> (:budget-feasibility-penalty with-penalty) 0.0))
    (is (pos? (:budget-at-risk-count with-penalty)))
    (is (zero? (:budget-feasibility-penalty without-penalty)))
    (is (zero? (:budget-at-risk-count without-penalty)))
    (is (> (:G with-penalty) (:G without-penalty)))))

(deftest v9-setup-budget-conservation-holds-across-sample-run
  (loop [population (sub/make-population-empirical)
         tick 0]
    (when (< tick 6)
      (let [rng (dyn/make-rng (+ 42 (:tick population)))
            selections (dyn/select-band-actions population {} rng)
            resolution (kernel/resolve-band-conflicts population selections eng/DEFAULT-THRESHOLDS)]
        (is (<= (applied-setup-spend resolution) (:setup-budget-per-tick eng/DEFAULT-THRESHOLDS)))
        (recur (eng/engagement-step population {} 42 eng/DEFAULT-THRESHOLDS)
               (inc tick))))))

(deftest conflict-resolution-smoke
  (let [population (low-budget-band-population :high 20.0)
        candidate (or (second (dyn/generate-candidates population :high {}))
                      (first (dyn/generate-candidates population :high {})))
        breakdown (efe/score-candidate-belief-aware candidate population {} {:band :high :seed 42})]
    (println "HO-07 smoke breakdown:" (select-keys breakdown [:risk :ambiguity :pattern-efe :budget-feasibility-penalty :budget-at-risk-count :priority-alignment :G]))
    (is (contains? breakdown :budget-feasibility-penalty))
    (is (contains? breakdown :budget-at-risk-count))))
