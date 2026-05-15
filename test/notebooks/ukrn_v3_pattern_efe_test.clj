(ns notebooks.ukrn-v3-pattern-efe-test
  (:require [clojure.test :refer [deftest is]]
            [notebooks.ukrn-v2-dynamics :as dyn]
            [notebooks.ukrn-v2-substrate :as sub]
            [notebooks.ukrn-v3-efe :as efe]
            [notebooks.ukrn-v3-forward :as forward]))

(defn- approx=
  ([x y] (approx= x y 1.0e-9))
  ([x y epsilon]
   (<= (Math/abs (- (double x) (double y))) epsilon)))

(defn- sample-band-actions
  [candidate band]
  {:high {:candidate (if (= band :high) candidate {:promote nil :emphasize [:preregistration :stem]})}
   :middle {:candidate (if (= band :middle) candidate {:promote nil :emphasize [:preregistration :stem]})}
   :thin {:candidate (if (= band :thin) candidate {:promote nil :emphasize [:preregistration :stem]})}})

(defn- candidate-distribution
  [population candidate band]
  (forward/predict-engagement-step population
                                   {}
                                   42
                                   {}
                                   (sample-band-actions candidate band)))

(defn- pattern-ready-population
  []
  (let [population (sub/make-population-empirical)
        required-caps (reduce into #{} (vals dyn/pattern-capability-requirements))]
    (assoc population
           :ukrns-capabilities
           (reduce (fn [acc cap-id] (assoc acc cap-id 1))
                   (:ukrns-capabilities population)
                   required-caps))))

(defn- delta-distribution
  [population band mode-probs]
  (mapv (fn [{:keys [tag]}]
          {:tag tag
           :predicted-mode-probs mode-probs})
        (dyn/institutions-in-band population band)))

(deftest pattern-efe-r1-matches-v2-semantically
  (let [population (sub/make-population-empirical)
        candidates (take 5 (dyn/generate-candidates population :high {}))]
    (doseq [candidate candidates]
      (is (approx= (dyn/pattern-efe-term candidate population :high)
                   (efe/pattern-efe-r1 candidate population {}))))))

(deftest pattern-efe-r3-differs-from-r1-for-typical-candidates
  (let [population (sub/make-population-empirical)
        candidates (take 3 (dyn/generate-candidates population :high {}))]
    (doseq [candidate candidates
            :let [r1 (efe/pattern-efe-r1 candidate population {:band :high})
                  r3 (efe/pattern-efe-r3 candidate population
                                         (candidate-distribution population candidate :high)
                                         {:band :high})]]
      (is (not (approx= r1 r3 1.0e-6))))))

(deftest pattern-efe-r3-collapses-to-r1-at-high-high-delta
  (let [population (pattern-ready-population)
        candidate {:promote nil :emphasize [:preregistration :stem]}
        r1 (efe/pattern-efe-r1 candidate population {:band :high})
        r3 (efe/pattern-efe-r3 candidate
                               population
                               (delta-distribution population :high {:multiplied 1.0
                                                                     :absorbed 0.0
                                                                     :latent 0.0
                                                                     :mismatch 0.0})
                               {:band :high})]
    (is (approx= r1 r3 1.0e-12))))

(deftest pattern-efe-r3-respects-region-mapping-at-mismatch-delta
  (let [population (pattern-ready-population)
        candidate {:promote nil :emphasize [:preregistration :stem]}
        r3 (efe/pattern-efe-r3 candidate
                               population
                               (delta-distribution population :high {:multiplied 0.0
                                                                     :absorbed 0.0
                                                                     :latent 0.0
                                                                     :mismatch 1.0})
                               {:band :high})]
    ;; Only the capability-only diagnostic patterns contribute under a full mismatch.
    (is (approx= -0.15 r3 1.0e-12))))

(deftest score-candidate-belief-aware-dispatches-pattern-variant
  (let [population (sub/make-population-empirical)
        candidate (or (second (dyn/generate-candidates population :high {}))
                      (first (dyn/generate-candidates population :high {})))
        breakdown-r1 (efe/score-candidate-belief-aware candidate population {} {:band :high :seed 42})
        breakdown-r3 (efe/score-candidate-belief-aware candidate population {} {:band :high :seed 42 :pattern-efe-variant :r3})]
    (is (approx= (:pattern-efe breakdown-r1)
                 (efe/pattern-efe-r1 candidate population {:band :high})))
    (is (approx= (:pattern-efe breakdown-r3)
                 (efe/pattern-efe-r3 candidate population
                                     (candidate-distribution population candidate :high)
                                     {:band :high})))
    (is (not (approx= (:G breakdown-r1) (:G breakdown-r3) 1.0e-6)))))

(deftest pattern-efe-smoke
  (let [population (sub/make-population-empirical)
        candidate (or (second (dyn/generate-candidates population :high {}))
                      (first (dyn/generate-candidates population :high {})))
        breakdown-r1 (efe/score-candidate-belief-aware candidate population {} {:band :high :seed 42})
        breakdown-r3 (efe/score-candidate-belief-aware candidate population {} {:band :high :seed 42 :pattern-efe-variant :r3})]
    (println "HO-06 smoke R1:" (select-keys breakdown-r1 [:risk :ambiguity :pattern-efe :priority-alignment :G]))
    (println "HO-06 smoke R3:" (select-keys breakdown-r3 [:risk :ambiguity :pattern-efe :priority-alignment :G]))
    (is (number? (:pattern-efe breakdown-r1)))
    (is (number? (:pattern-efe breakdown-r3)))))
