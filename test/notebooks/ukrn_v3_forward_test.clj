(ns notebooks.ukrn-v3-forward-test
  (:require [clojure.test :refer [deftest is testing]]
            [notebooks.ukrn-v2-engagement :as eng]
            [notebooks.ukrn-v2-substrate :as sub]
            [notebooks.ukrn-v3-forward :as forward]
            [notebooks.ukrn-v3-kernel :as kernel]))

(defn- approx=
  ([x y] (approx= x y 1.0e-9))
  ([x y epsilon]
   (<= (Math/abs (- (double x) (double y))) epsilon)))

(defn- sample-band-actions
  []
  {:high {:candidate {:promote :cross-institutional-analysis
                      :emphasize [:preregistration :stem]}}
   :middle {:candidate {:promote :cross-institutional-analysis
                        :emphasize [:preregistration :stem]}}
   :thin {:candidate {:promote :cross-institutional-analysis
                      :emphasize [:preregistration :stem]}}})

(defn- ukrns-state-with-n-online
  [n]
  (let [cap-ids (map :id sub/ukrns-capabilities)
        online (set (take n cap-ids))]
    (into {} (map (fn [cap-id] [cap-id (if (contains? online cap-id) 1 0)]) cap-ids))))

(deftest predict-engagement-step-is-pure
  (let [population (sub/make-population-empirical)
        band-actions (sample-band-actions)
        result-a (forward/predict-engagement-step population {} 42 {} band-actions)
        result-b (forward/predict-engagement-step population {} 42 {} band-actions)]
    (is (= result-a result-b))))

(deftest deterministic-means-match-step-kernel-point-output
  (let [population (sub/make-population-empirical)
        band-actions (sample-band-actions)
        predicted (forward/predict-engagement-step population {} 42 {} band-actions)
        kernel-pop (kernel/step-kernel population {} 42 eng/DEFAULT-THRESHOLDS band-actions)]
    (doseq [[dist inst] (map vector predicted (:institution-states kernel-pop))]
      (is (approx= (:mean-D dist) (:current-D inst)))
      (is (approx= (:mean-A dist) (:current-A inst))))))

(deftest noise-variance-orders-by-portfolio-facet-and-threshold
  (let [candidate-good {:candidate {:promote nil :emphasize [:preregistration :stem]}}
        candidate-bad {:candidate {:promote nil :emphasize [:open-peer-review :stem]}}
        inst-far {:tag "X" :current-D 0.80 :current-A 0.80}
        inst-near {:tag "X" :current-D 0.51 :current-A 0.80}
        pop-low {:ukrns-capabilities (ukrns-state-with-n-online 1)}
        pop-mid {:ukrns-capabilities (ukrns-state-with-n-online 5)}
        pop-high {:ukrns-capabilities (ukrns-state-with-n-online 10)}
        low-noise (forward/prediction-noise-variance inst-far pop-low candidate-good {})
        mid-noise (forward/prediction-noise-variance inst-far pop-mid candidate-good {})
        high-noise (forward/prediction-noise-variance inst-far pop-high candidate-good {})
        bad-facet-noise (forward/prediction-noise-variance inst-far pop-mid candidate-bad {})
        near-threshold-noise (forward/prediction-noise-variance inst-near pop-mid candidate-good {})]
    (is (> (:noise-var-D low-noise) (:noise-var-D mid-noise)))
    (is (> (:noise-var-D mid-noise) (:noise-var-D high-noise)))
    (is (> (:noise-var-A low-noise) (:noise-var-A mid-noise)))
    (is (> (:noise-var-A mid-noise) (:noise-var-A high-noise)))
    (is (< (:noise-var-D mid-noise) (:noise-var-D bad-facet-noise)))
    (is (< (:noise-var-A mid-noise) (:noise-var-A bad-facet-noise)))
    (is (> (:noise-var-D near-threshold-noise) (:noise-var-D mid-noise)))
    (is (> (:noise-var-A near-threshold-noise) (:noise-var-A mid-noise)))))

(deftest mode-probabilities-sum-to-one-across-grid
  (doseq [mean-D [0.1 0.3 0.7 0.9]
          mean-A [0.1 0.3 0.7 0.9]
          :let [probs (forward/mode-probabilities mean-D mean-A 0.02 0.03)
                total (reduce + 0.0 (vals probs))]]
    (is (approx= 1.0 total 1.0e-6))
    (doseq [p (vals probs)]
      (is (<= 0.0 p 1.0)))))

(deftest mode-probabilities-collapse-to-delta-with-tiny-variance
  (let [probs (forward/mode-probabilities 0.8 0.2 1.0e-9 1.0e-9)]
    (is (> (:absorbed probs) 0.999999))
    (is (< (:multiplied probs) 1.0e-6))
    (is (< (:latent probs) 1.0e-6))
    (is (< (:mismatch probs) 1.0e-6))))

(deftest predictive-forward-smoke-produces-next-state-distributions
  (let [population (sub/make-population-empirical)
        predicted (forward/predict-engagement-step population {} 42 {} (sample-band-actions))]
    (is (= 16 (count predicted)))
    (doseq [dist predicted]
      (is (contains? dist :tag))
      (is (contains? dist :mean-D))
      (is (contains? dist :mean-A))
      (is (contains? dist :var-D))
      (is (contains? dist :var-A))
      (is (contains? dist :predicted-mode-probs))
      (is (contains? dist :variance-components)))))
