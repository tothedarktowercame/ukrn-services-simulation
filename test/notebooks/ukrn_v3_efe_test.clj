(ns notebooks.ukrn-v3-efe-test
  (:require [clojure.test :refer [deftest is testing]]
            [notebooks.ukrn-v2-engagement :as eng]
            [notebooks.ukrn-v2-dynamics :as dyn]
            [notebooks.ukrn-v2-substrate :as sub]
            [notebooks.ukrn-v3-efe :as efe]))

(defn- approx=
  ([x y] (approx= x y 1.0e-9))
  ([x y epsilon]
   (<= (Math/abs (- (double x) (double y))) epsilon)))

(defn- band-slice
  [population band]
  (dyn/institutions-in-band population band))

(deftest risk-term-v3-has-prior-and-variance-properties
  (let [population (sub/make-population-empirical)
        band-insts (band-slice population :high)]
    (testing "zero risk at the preference prior with zero variance"
      (let [at-prior (mapv (fn [{:keys [tag]}]
                             {:tag tag :mean-D 0.85 :mean-A 0.85 :var-D 0.0 :var-A 0.0})
                           band-insts)]
        (is (approx= 0.0 (efe/risk-term-v3 at-prior band-insts {})))))
    (testing "both D and A contribute to the bias term"
      (let [one-off-prior [{:tag (:tag (first band-insts))
                            :mean-D 0.0
                            :mean-A 0.0
                            :var-D 0.0
                            :var-A 0.0}]]
        (is (approx= 1.445 (efe/risk-term-v3 one-off-prior [(first band-insts)] {})
                     1.0e-12))))
    (testing "variance contributions are additive"
      (let [base [{:tag (:tag (first band-insts))
                   :mean-D 0.85
                   :mean-A 0.85
                   :var-D 0.0
                   :var-A 0.0}]
            noisy [{:tag (:tag (first band-insts))
                    :mean-D 0.85
                    :mean-A 0.85
                    :var-D 0.02
                    :var-A 0.03}]]
        (is (< (efe/risk-term-v3 base [(first band-insts)] {})
               (efe/risk-term-v3 noisy [(first band-insts)] {})))
        (is (approx= 0.05 (efe/risk-term-v3 noisy [(first band-insts)] {})
                     1.0e-12))))))

(deftest ambiguity-term-v3-is-monotonic-and-finite
  (let [population (sub/make-population-empirical)
        inst (first (band-slice population :high))
        low [{:tag (:tag inst) :var-D 0.01 :var-A 0.02}]
        high-D [{:tag (:tag inst) :var-D 0.02 :var-A 0.02}]
        high-A [{:tag (:tag inst) :var-D 0.01 :var-A 0.03}]
        tiny [{:tag (:tag inst) :var-D 1.0e-9 :var-A 1.0e-9}]]
    (is (< (efe/ambiguity-term-v3 low [inst] {})
           (efe/ambiguity-term-v3 high-D [inst] {})))
    (is (< (efe/ambiguity-term-v3 low [inst] {})
           (efe/ambiguity-term-v3 high-A [inst] {})))
    (let [tiny-amb (efe/ambiguity-term-v3 tiny [inst] {})]
      (is (number? tiny-amb))
      (is (not (Double/isNaN tiny-amb)))
      (is (< tiny-amb -10.0)))))

(deftest abstain-fires-only-under-low-discriminability
  (let [well-separated [{:G -1.2} {:G -0.5} {:G 0.3}]
        weakly-separated [{:G -1.0} {:G -0.96} {:G -0.95}]
        threshold [{:G -1.0} {:G -0.95} {:G -0.925}]
        just-over [{:G -1.0} {:G -0.95} {:G -0.924999}]
        opts {:discriminability-floor 0.5}]
    (is (false? (efe/abstain? well-separated opts)))
    (is (true? (efe/abstain? weakly-separated opts)))
    (is (true? (efe/abstain? threshold opts)))
    (is (false? (efe/abstain? just-over opts)))))

(deftest score-candidate-belief-aware-smoke
  (let [population (sub/make-population-empirical)
        candidate (or (second (dyn/generate-candidates population :high {}))
                      (first (dyn/generate-candidates population :high {})))
        breakdown (efe/score-candidate-belief-aware candidate population {} {:band :high :seed 42})]
    (println "HO-05 smoke breakdown:" (select-keys breakdown [:risk :ambiguity :pattern-efe :priority-alignment :G]))
    (is (contains? breakdown :risk))
    (is (contains? breakdown :ambiguity))
    (is (contains? breakdown :pattern-efe))
    (is (contains? breakdown :priority-alignment))
    (is (contains? breakdown :G))
    (is (number? (:risk breakdown)))
    (is (number? (:ambiguity breakdown)))
    (is (number? (:pattern-efe breakdown)))
    (is (number? (:priority-alignment breakdown)))
    (is (number? (:G breakdown)))))

(deftest il-bundle-delivery-readiness-modulates-g
  (let [population (sub/make-population-empirical)
        candidate (or (second (dyn/generate-candidates population :high {}))
                      (first (dyn/generate-candidates population :high {})))
        base-opts {:band :high :seed 42}
        low-readiness (assoc-in eng/neutral-il-signal-bundle
                                [:tm-bundle :delivery-readiness]
                                0.2)
        high-readiness (assoc-in eng/neutral-il-signal-bundle
                                 [:tm-bundle :delivery-readiness]
                                 0.8)
        low (efe/score-candidate-belief-aware candidate population {} (assoc base-opts :il-bundle low-readiness))
        high (efe/score-candidate-belief-aware candidate population {} (assoc base-opts :il-bundle high-readiness))]
    (is (not= (:G low) (:G high)))
    (is (> (:risk low) (:risk high)))))

(deftest neutral-il-bundle-is-bit-equivalent-to-no-bundle
  (let [population (sub/make-population-empirical)
        candidate (or (second (dyn/generate-candidates population :high {}))
                      (first (dyn/generate-candidates population :high {})))
        opts {:band :high :seed 42}
        baseline (efe/score-candidate-belief-aware candidate population {} opts)
        neutral (efe/score-candidate-belief-aware candidate population {} (assoc opts :il-bundle eng/neutral-il-signal-bundle))]
    (is (= baseline neutral))))
