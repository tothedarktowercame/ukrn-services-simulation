(ns notebooks.ukrn-v3-forward
  "Predictive forward model for the v3 runner.

   This wraps the shared step-kernel with a Gaussian observation model to
   produce per-institution NextStateDistribution maps for HO-05's EFE terms."
  (:require [notebooks.ukrn-v2-dynamics :as dyn]
            [notebooks.ukrn-v2-substrate :as sub]
            [notebooks.ukrn-v3-kernel :as kernel]))

(def ^:private default-thresholds
  {:min-priority-alignment 0.04
   :pause-priority-alignment 0.02
   :min-competitor-gap 0.20
   :min-budget 8.0
   :engagement-cost-per-tick 8.0
   :setup-budget-per-tick 30.0
   :sensor-variance sub/DEFAULT-SENSOR-VARIANCE
   :replenish-cycle 4
   :replenish-amount 30.0})

(def DEFAULT-K-CAP
  "Predictive noise coefficient for capability-portfolio uncertainty.
   See tech_note_v12_v3_runner_aif_completion.md §4 Pass B."
  0.01)

(def DEFAULT-K-FACET
  "Predictive noise coefficient for facet-emphasis specificity.
   See tech_note_v12_v3_runner_aif_completion.md §4 Pass B."
  0.005)

(def DEFAULT-K-THRESHOLD
  "Predictive noise coefficient for proximity to a mode boundary.
   See tech_note_v12_v3_runner_aif_completion.md §4 Pass B."
  0.02)

(def DEFAULT-THRESHOLD-EPSILON
  "Distance from the mode threshold counted as 'near boundary' for predictive noise.
   See tech_note_v12_v3_runner_aif_completion.md §4 Pass B."
  0.05)

(def ^:private sqrt-two
  (Math/sqrt 2.0))

(defn- forward-opts
  [opts]
  {:k-cap (double (or (:k-cap opts) DEFAULT-K-CAP))
   :k-facet (double (or (:k-facet opts) DEFAULT-K-FACET))
   :k-threshold (double (or (:k-threshold opts) DEFAULT-K-THRESHOLD))
   :threshold-epsilon (double (or (:threshold-epsilon opts) DEFAULT-THRESHOLD-EPSILON))})

(defn- normal-cdf
  "Standard normal CDF using the Abramowitz-Stegun erf approximation."
  [x]
  (let [z (/ (double x) sqrt-two)
        sign (if (neg? z) -1.0 1.0)
        az (Math/abs z)
        t (/ 1.0 (+ 1.0 (* 0.3275911 az)))
        poly (+ 0.254829592
                (* t (+ -0.284496736
                        (* t (+ 1.421413741
                                (* t (+ -1.453152027
                                        (* t 1.061405429))))))))
        erf-approx (- 1.0 (* poly t (Math/exp (- (* az az)))))
        erf (* sign erf-approx)]
    (* 0.5 (+ 1.0 erf))))

(defn mode-probabilities
  "Probability that (D, A) ∼ N([mean-D, mean-A], diag(var-D, var-A)) lands
   in each of the four mode quadrants. Returns map keyed by mode keyword."
  [mean-D mean-A var-D var-A]
  (let [theta sub/MODE-THRESHOLD
        sd-D (Math/sqrt (max 1.0e-12 (double var-D)))
        sd-A (Math/sqrt (max 1.0e-12 (double var-A)))
        pD-low (normal-cdf (/ (- theta (double mean-D)) sd-D))
        pA-low (normal-cdf (/ (- theta (double mean-A)) sd-A))
        pD-high (- 1.0 pD-low)
        pA-high (- 1.0 pA-low)]
    {:multiplied (* pD-high pA-high)
     :absorbed (* pD-high pA-low)
     :latent (* pD-low pA-high)
     :mismatch (* pD-low pA-low)}))

(defn- operational-capability-specs
  []
  (remove #(= :meta-monitor (:activation-mode %))
          sub/ukrns-capabilities))

(defn- operational-ukrns-cap-state
  [ukrns-cap-state]
  (dissoc ukrns-cap-state :r-a-attention))

(defn- capability-portfolio-fraction-online
  [ukrns-cap-state]
  (let [operational-state (operational-ukrns-cap-state ukrns-cap-state)
        total (double (count (operational-capability-specs)))
        online (double (count (filter pos? (vals operational-state))))]
    (if (zero? total) 0.0 (/ online total))))

(defn- facet-emphasis-coverage
  [ukrns-cap-state emphasized-facet]
  (let [active-cap-ids (->> (operational-ukrns-cap-state ukrns-cap-state)
                            (filter (fn [[_ depth]] (pos? depth)))
                            (map first)
                            vec)
        total (count active-cap-ids)]
    (if (or (nil? emphasized-facet) (zero? total))
      0.0
      (/ (double (count (filter #(dyn/capability-covers-facet? % emphasized-facet) active-cap-ids)))
         (double total)))))

(defn prediction-noise-variance
  "Per-coordinate noise variance to add to a candidate's deterministic
   (D, A) prediction. Pure function.

   Returns {:noise-var-D :noise-var-A :components {...}} reflecting spec §4
   Pass B variance contributions: capability-portfolio breadth, facet-emphasis
   specificity, and mode-transition proximity."
  [inst-post-step pop-post-step candidate opts]
  (let [{:keys [k-cap k-facet k-threshold threshold-epsilon]} (forward-opts opts)
        normalized-candidate (or (:candidate candidate) candidate)
        emphasized-facet (:emphasize normalized-candidate)
        ukrns-cap-state (:ukrns-capabilities pop-post-step)
        portfolio-frac (capability-portfolio-fraction-online ukrns-cap-state)
        facet-coverage (facet-emphasis-coverage ukrns-cap-state emphasized-facet)
        mean-D (double (or (:current-D inst-post-step) (:starting-D inst-post-step)))
        mean-A (double (or (:current-A inst-post-step) (:starting-A inst-post-step)))
        threshold-hit? (or (< (Math/abs (- mean-D sub/MODE-THRESHOLD)) threshold-epsilon)
                           (< (Math/abs (- mean-A sub/MODE-THRESHOLD)) threshold-epsilon))
        cap-component (* k-cap (- 1.0 portfolio-frac))
        facet-component (* k-facet (- 1.0 facet-coverage))
        threshold-component (if threshold-hit? k-threshold 0.0)
        total (+ cap-component facet-component threshold-component)]
    {:noise-var-D total
     :noise-var-A total
     :components {:capability cap-component
                  :facet facet-component
                  :threshold threshold-component
                  :capability-fraction-online portfolio-frac
                  :facet-coverage facet-coverage
                  :threshold-hit threshold-hit?}}))

(defn predict-engagement-step
  "Predictive forward model. Pure function.

   Given a population state, external state, candidate band-actions, and
   options, returns a vector of NextStateDistribution maps in institution order:
   {:tag :mean-D :mean-A :var-D :var-A :predicted-mode-probs {...}
    :variance-components {...}}

  The deterministic mean comes from step-kernel under the candidate.
  The predictive variance is the Gaussian noise contribution from §4 Pass B;
  belief variance remains separate and is not folded in at HO-04."
  [pop ext-state seed opts band-actions]
  (let [kernel-opts (merge default-thresholds opts)
        predicted-pop (kernel/step-kernel pop ext-state seed kernel-opts band-actions)]
    (mapv (fn [inst]
            (let [band-action (get band-actions (:band inst))
                  mean-D (double (or (:current-D inst) (:starting-D inst)))
                  mean-A (double (or (:current-A inst) (:starting-A inst)))
                  {:keys [noise-var-D noise-var-A components]}
                  (prediction-noise-variance inst predicted-pop band-action opts)]
              {:tag (:tag inst)
               :mean-D mean-D
               :mean-A mean-A
               :var-D noise-var-D
               :var-A noise-var-A
               :predicted-mode-probs (mode-probabilities mean-D mean-A noise-var-D noise-var-A)
               :variance-components components}))
          (:institution-states predicted-pop))))
