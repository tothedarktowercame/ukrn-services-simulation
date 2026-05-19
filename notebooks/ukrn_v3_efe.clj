(ns notebooks.ukrn-v3-efe
  "Belief-aware expected free energy terms for the v3 runner.

   This namespace is additive-only for HO-05. It does not replace the live
   v2 scorer; HO-08 will decide how to wire these terms into the runtime path."
  (:require [notebooks.ukrn-v2-dynamics :as dyn]
            [notebooks.ukrn-v2-substrate :as sub]
            [notebooks.ukrn-v3-forward :as forward]
            [notebooks.ukrn-v3-kernel :as kernel]))

(def DEFAULT-DISCRIMINABILITY-FLOOR
  "Default abstain threshold on G-spread / tau."
  1.0)

(def DEFAULT-PATTERN-EFE-WEIGHT
  "Per-pattern contribution to the pattern-EFE term."
  -0.05)

(def DEFAULT-BUDGET-PENALTY-LAMBDA
  "Per-institution penalty weight for projected budget exhaustion."
  0.5)

(def DEFAULT-BUDGET-PROJECTION-HORIZON
  "K-tick budget projection horizon."
  4)

(def DEFAULT-LAMBDA-PRAGMATIC
  "Weight on the pragmatic risk term."
  1.0)

(def DEFAULT-LAMBDA-EPISTEMIC
  "Weight on the ambiguity term."
  0.1)

(def DEFAULT-LAMBDA-PATTERN
  "Weight on the pattern-EFE term."
  1.0)

(def DEFAULT-LAMBDA-ALIGNMENT
  "Weight on the priority-alignment term."
  1.0)

(def DEFAULT-IL-RISK-MODULATION
  "Maximum multiplicative effect of routed IL delivery readiness on risk."
  0.1)

(def DEFAULT-IL-AMBIGUITY-MODULATION
  "Maximum multiplicative effect of routed IL observability on ambiguity."
  0.1)

(def DEFAULT-IL-ALIGNMENT-MODULATION
  "Maximum multiplicative effect of routed IL sector alignment on priority alignment."
  0.1)

(def DEFAULT-R-A-ATTENTION-DAMPING-RELIEF
  "Default relief from ambiguity damping once R/A-attention is active.
   0.3 means multiply the ambiguity term by 0.7 for affected institutions."
  0.3)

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

(def ^:private variance-epsilon
  "Lower bound to keep entropy computation finite."
  1.0e-12)

(def ^:private pattern-region-modes
  "Light v3 mapping from patterns to D/A mode regions for R-3.

   The five morphological patterns from assumptions-v3 get explicit mode
   regions. The three diagnostic patterns present in v2's capability-gated
   scorer but absent from the assumptions-v3 pattern model are treated as
   capability-only (:all) so R-3 remains comparable to v2/R-1."
  {:confident-adaptation #{:multiplied :absorbed}
   :protected-interaction #{:multiplied :absorbed}
   :shared-maintenance #{:multiplied :latent}
   :contribution-pathways #{:multiplied :latent}
   :visible-impact #{:multiplied}
   :diagnose-before-prescribing :all
   :measure-where-least-sure :all
   :treat-design-as-evidence :all})

(defn- normalized-candidate
  [candidate]
  (or (:candidate candidate) candidate))

(defn- candidate-band
  [candidate opts]
  (or (:band (normalized-candidate candidate))
      (:band opts)))

(defn- distribution-by-tag
  [next-state-distribution]
  (into {} (map (juxt :tag identity) next-state-distribution)))

(defn- band-distributions
  [next-state-distribution band-institutions]
  (let [by-tag (distribution-by-tag next-state-distribution)]
    (into [] (keep #(get by-tag (:tag %)) band-institutions))))

(defn- mean
  [xs]
  (if (seq xs)
    (/ (reduce + 0.0 xs) (double (count xs)))
    0.0))

(defn- institution-key
  [inst]
  (or (:institution-name inst)
      (:tag inst)
      (str "inst-" (hash inst))))

(defn- pattern-efe-weight
  [opts]
  (double (or (:pattern-efe-weight opts) DEFAULT-PATTERN-EFE-WEIGHT)))

(defn- clamp-unit
  [x]
  (-> (double (or x 0.5))
      (max 0.0)
      (min 1.0)))

(defn- il-centered-factor
  [signal amplitude direction]
  (let [centered (* 2.0 (- (clamp-unit signal) 0.5))
        amp (double amplitude)]
    (case direction
      :high-lowers (- 1.0 (* amp centered))
      :high-raises (+ 1.0 (* amp centered)))))

(defn- il-delivery-risk-factor
  [opts]
  (il-centered-factor (get-in opts [:il-bundle :tm-bundle :delivery-readiness])
                      (or (:il-risk-modulation opts) DEFAULT-IL-RISK-MODULATION)
                      :high-lowers))

(defn- il-observability-factor
  [opts]
  (il-centered-factor (get-in opts [:il-bundle :evaluator-bundle :practice-observability])
                      (or (:il-ambiguity-modulation opts) DEFAULT-IL-AMBIGUITY-MODULATION)
                      :high-lowers))

(defn- il-sector-alignment-factor
  [opts]
  (il-centered-factor (get-in opts [:il-bundle :convener-bundle :sector-alignment])
                      (or (:il-alignment-modulation opts) DEFAULT-IL-ALIGNMENT-MODULATION)
                      :high-raises))

(defn- budget-thresholds
  [opts]
  (merge default-thresholds opts))

(defn- clamp-relief
  [x]
  (-> (double (or x DEFAULT-R-A-ATTENTION-DAMPING-RELIEF))
      (max 0.0)
      (min 1.0)))

(defn- r-a-trigger-institution
  [trigger]
  (or (:institution trigger)
      (get-in trigger [:details :institution])))

(defn- r-a-attention-activations
  [pop band-institutions ext-state opts]
  (let [capability-depth (get-in pop [:ukrns-capabilities :r-a-attention] 0)
        relief (clamp-relief (or (:r-a-attention-damping-relief ext-state)
                                 (:r-a-attention-damping-relief opts)))
        multiplier (- 1.0 relief)
        band-inst-names (mapv institution-key band-institutions)]
    (if (or (not (:enable-meta-monitor? ext-state))
            (not (pos? capability-depth)))
      []
      (->> (dyn/current-r-a-attention-triggers pop)
           (keep (fn [trigger]
                   (let [named-inst (r-a-trigger-institution trigger)
                         affected (cond
                                    named-inst
                                    (when (some #(= named-inst %) band-inst-names)
                                      [named-inst])

                                    :else
                                    band-inst-names)]
                     (when (seq affected)
                       {:reason (:reason trigger)
                        :tick (:tick trigger)
                        :institutions (vec affected)
                        :multiplier multiplier}))))
           vec))))

(defn- r-a-activation-multiplier
  [activations inst-name]
  (if (some #(some (fn [affected-inst] (= affected-inst inst-name))
                   (:institutions %))
            activations)
    (double (:multiplier (first activations)))
    1.0))

(defn- lambda-opts
  [opts]
  {:lambda-pragmatic (double (or (:lambda-pragmatic opts) DEFAULT-LAMBDA-PRAGMATIC))
   :lambda-epistemic (double (or (:lambda-epistemic opts) DEFAULT-LAMBDA-EPISTEMIC))
   :lambda-pattern (double (or (:lambda-pattern opts) DEFAULT-LAMBDA-PATTERN))
   :lambda-budget (double (or (:lambda-budget opts) DEFAULT-BUDGET-PENALTY-LAMBDA))
   :lambda-alignment (double (or (:lambda-alignment opts) DEFAULT-LAMBDA-ALIGNMENT))})

(defn- candidate-ukrns-cap-state
  [candidate pop]
  (let [candidate' (normalized-candidate candidate)]
    (cond-> (:ukrns-capabilities pop)
      (:promote candidate') (assoc (:promote candidate') 1))))

(defn- gated-pattern-ids
  [ukrns-cap-state]
  (filter #(dyn/pattern-capability-gate-met? % ukrns-cap-state)
          (keys dyn/pattern-capability-requirements)))

(defn- region-probability
  [pattern-id predicted-mode-probs]
  (let [region (get pattern-region-modes pattern-id :all)]
    (if (= :all region)
      1.0
      (reduce + 0.0 (map #(get predicted-mode-probs % 0.0) region)))))

(defn risk-term-v3
  "Belief-aware risk term. Pure function.

   For each institution in the band, penalises squared deviation of predicted
   D and A means from the preference priors plus predictive variance on both
   coordinates. Returns the average over institutions in the band."
  [next-state-distribution band-institutions opts]
  (let [prior-D (double (or (:prior-D opts) dyn/AIF-PRIOR-D))
        prior-A (double (or (:prior-A opts) dyn/AIF-PRIOR-A))
        delivery-risk-factor (il-delivery-risk-factor opts)
        dists (band-distributions next-state-distribution band-institutions)]
    (mean
     (map (fn [{:keys [mean-D mean-A var-D var-A]}]
            (let [delivery-risk (+ (Math/pow (- (double mean-D) prior-D) 2.0)
                                   (double var-D))
                  architecture-risk (+ (Math/pow (- (double mean-A) prior-A) 2.0)
                                       (double var-A))]
              (+ (* delivery-risk-factor delivery-risk)
                 architecture-risk)))
          dists))))

(defn ambiguity-term-v3
  "Predictive entropy of the diagonal Gaussian over (D, A), averaged over the
   institutions in the band.

   HO-05 drops the additive Gaussian constants because they do not affect
   candidate ranking; the returned comparable form is 0.5 * log(var-D * var-A)."
  [next-state-distribution band-institutions opts]
  (let [dists (band-distributions next-state-distribution band-institutions)
        observability-factor (il-observability-factor opts)
        activations (or (:r-a-attention-activations opts) [])]
    (mean
     (map (fn [inst {:keys [var-D var-A]}]
            (* (r-a-activation-multiplier activations (institution-key inst))
               observability-factor
               0.5
               (Math/log (* (max variance-epsilon (double var-D))
                            (max variance-epsilon (double var-A))))))
          band-institutions
          dists))))

(defn- project-budget-path
  [inst-state initial-status current-tick thresholds horizon]
  (let [min-budget (double (:min-budget thresholds))
        engagement-cost (double (:engagement-cost-per-tick thresholds))
        replenish-cycle (long (:replenish-cycle thresholds))
        replenish-amount (double (:replenish-amount thresholds))]
    (loop [budget (double (:budget inst-state))
           status initial-status
           tick (long current-tick)
           remaining (long horizon)
           projected-truncate? false
           active-ticks 0]
      (if (zero? remaining)
        {:projected-budget budget
         :final-status status
         :predicted-to-truncate? projected-truncate?
         :active-ticks active-ticks}
        (let [status' (cond
                        (= status :truncated) :truncated
                        (< budget min-budget) :truncated
                        :else status)
              projected-truncate?' (or projected-truncate?
                                       (and (not= status :truncated)
                                            (= status' :truncated)))
              budget-after-engagement (if (= status' :active)
                                        (- budget engagement-cost)
                                        budget)
              active-ticks' (if (= status' :active) (inc active-ticks) active-ticks)
              next-tick (inc tick)
              budget-after-replenish
              (if (and (not= status' :truncated)
                       (pos? replenish-cycle)
                       (pos? next-tick)
                       (zero? (mod next-tick replenish-cycle)))
                (+ budget-after-engagement replenish-amount)
                budget-after-engagement)]
          (recur budget-after-replenish
                 status'
                 next-tick
                 (dec remaining)
                 projected-truncate?'
                 active-ticks'))))))

(defn budget-feasibility-assessment
  "Projected budget-feasibility trace for the candidate's target band.

   Uses a K-tick projection with constant non-budget engagement status
   (active/paused/truncated) determined under the candidate-induced capability
   state at the current tick. Budget can still force a transition to
   :truncated during the projection."
  [_next-state-distribution band-institutions candidate opts]
  (let [thresholds (budget-thresholds opts)
        lambda-budget (double (:lambda-budget (lambda-opts opts)))
        horizon (long (or (:budget-projection-horizon opts) DEFAULT-BUDGET-PROJECTION-HORIZON))
        current-tick (long (or (:current-tick opts) 0))
        ukrns-cap-state (or (:ukrns-cap-state opts) {})
        ukrns-cap-state' (candidate-ukrns-cap-state candidate {:ukrns-capabilities ukrns-cap-state})
        trace (mapv (fn [inst]
                      (let [[status cause] (kernel/determine-engagement inst ukrns-cap-state' current-tick thresholds)
                            projection (project-budget-path inst status current-tick thresholds horizon)]
                        {:tag (:tag inst)
                         :initial-status status
                         :initial-cause cause
                         :starting-budget (:budget inst)
                         :projected-budget (:projected-budget projection)
                         :active-ticks (:active-ticks projection)
                         :predicted-to-truncate? (:predicted-to-truncate? projection)}))
                    band-institutions)
        at-risk (filterv :predicted-to-truncate? trace)
        at-risk-count (count at-risk)]
    {:budget-feasibility-penalty (* lambda-budget at-risk-count)
     :budget-at-risk-count at-risk-count
     :budget-feasibility-trace trace}))

(defn budget-feasibility-penalty
  "Per-institution budget projection over K ticks under candidate action.

   Returns lambda_budget * count(predicted-to-truncate institutions)."
  [next-state-distribution band-institutions candidate opts]
  (:budget-feasibility-penalty
   (budget-feasibility-assessment next-state-distribution band-institutions candidate opts)))

(defn pattern-efe-r1
  "Capability-gated pattern-EFE (R-1).

   Mirrors v2's pattern-efe-term exactly: count every pattern whose capability
   gate is met under the candidate-induced UKRN-S capability state and multiply
   by the per-pattern weight."
  [candidate pop opts]
  (let [weight (pattern-efe-weight opts)
        ukrns-cap-state' (candidate-ukrns-cap-state candidate pop)
        n-fire (count (gated-pattern-ids ukrns-cap-state'))]
    (* weight n-fire)))

(defn pattern-efe-r3
  "Compound pattern-EFE (R-3).

   For each capability-gated pattern, average the probability mass that the
   predicted (D, A) lands in the pattern's mapped mode region across the
   institutions in the target band, then multiply by the per-pattern weight.

   Requires the target band via candidate :band or opts :band."
  [candidate pop next-state-distribution opts]
  (let [band (candidate-band candidate opts)]
    (when-not band
      (throw (ex-info "pattern-efe-r3 requires :band in candidate or opts"
                      {:candidate candidate
                       :opts opts})))
    (let [weight (pattern-efe-weight opts)
          ukrns-cap-state' (candidate-ukrns-cap-state candidate pop)
          band-insts (dyn/institutions-in-band pop band)
          dists (band-distributions next-state-distribution band-insts)]
      (reduce + 0.0
              (for [pattern-id (gated-pattern-ids ukrns-cap-state')]
                (* weight
                   (mean (map #(region-probability pattern-id (:predicted-mode-probs %))
                              dists))))))))

(defn abstain?
  "Returns true when the top-K candidates are insufficiently discriminated by
   their G scores relative to tau."
  [scored-candidates opts]
  (let [tau (double (or (:tau opts) dyn/DEFAULT-TAU))
        floor (double (or (:discriminability-floor opts)
                          DEFAULT-DISCRIMINABILITY-FLOOR))
        top-k (long (or (:top-k opts) 3))
        ranked (->> scored-candidates
                    (sort-by :G)
                    (take top-k)
                    vec)]
    (if (< (count ranked) 2)
      true
      (let [spread (- (double (:G (last ranked)))
                      (double (:G (first ranked))))
            discriminability (/ spread tau)]
        (<= discriminability floor)))))

(defn- baseline-competitive?
  "Returns true when the no-promote baseline is close enough to the best
   scored candidate that abstaining to baseline is defensible.

   This guards against the deadlock case where several promotive candidates
   tie with each other, trigger abstain?, and the selector then routes to a
   materially worse baseline that keeps the stack inert."
  [baseline best opts]
  (let [tau (double (or (:tau opts) dyn/DEFAULT-TAU))
        floor (double (or (:discriminability-floor opts)
                          DEFAULT-DISCRIMINABILITY-FLOOR))
        spread (Math/abs (- (double (:G baseline))
                            (double (:G best))))
        discriminability (/ spread tau)]
    (<= discriminability floor)))

(defn- baseline-abstention-allowed?
  "Abstaining to a no-promote baseline is only meaningful once there is an
   instantiated capability posture to hold. When the stack is still empty,
   routing to baseline creates a permanent no-offer deadlock."
  [baseline pop]
  (let [candidate (normalized-candidate baseline)
        online-count (count (filter pos? (vals (dissoc (:ukrns-capabilities pop)
                                                       :r-a-attention))))]
    (or (:promote candidate)
        (pos? online-count))))

(defn- default-band-actions
  [candidate band]
  (let [baseline {:candidate {:promote nil
                              :emphasize (first (keys (sub/empty-facet-vector)))}}]
    {:high (if (= band :high) {:candidate candidate} baseline)
     :middle (if (= band :middle) {:candidate candidate} baseline)
     :thin (if (= band :thin) {:candidate candidate} baseline)}))

(def ^:private score-breakdown-keys
  [:raw-risk
   :raw-ambiguity
   :raw-pattern-efe
   :raw-priority-alignment
   :risk
   :ambiguity
   :pattern-efe
   :budget-feasibility-penalty
   :budget-at-risk-count
   :priority-alignment
   :G])

(defn zero-score-breakdown
  "Neutral score contribution, used for no-op evaluators and composite folds."
  [candidate]
  {:candidate (normalized-candidate candidate)
   :raw-risk 0.0
   :raw-ambiguity 0.0
   :raw-pattern-efe 0.0
   :raw-priority-alignment 0.0
   :risk 0.0
   :ambiguity 0.0
   :pattern-efe 0.0
   :budget-feasibility-penalty 0.0
   :budget-at-risk-count 0
   :budget-feasibility-trace []
   :r-a-attention-activations []
   :priority-alignment 0.0
   :G 0.0})

(defn- default-band-institutions
  [pop band]
  (dyn/institutions-in-band pop band))

(defn- sum-score-breakdowns
  [candidate contributions]
  (let [candidate' (normalized-candidate candidate)
        zero (zero-score-breakdown candidate')
        summed (reduce (fn [acc contribution]
                         (reduce (fn [a k]
                                   (update a k (fnil + 0.0)
                                           (double (or (get contribution k) 0.0))))
                                 acc
                                 score-breakdown-keys))
                       zero
                       contributions)]
    (assoc summed
           :budget-at-risk-count (int (or (:budget-at-risk-count summed) 0))
           :budget-feasibility-trace (vec (mapcat :budget-feasibility-trace contributions))
           :r-a-attention-activations (vec (distinct (mapcat :r-a-attention-activations contributions)))
           :evaluator-contributions (vec contributions)
           :eval-locus-composite-rule :sum
           :no-op? (every? :no-op? contributions))))

(defn score-candidate-central-contribution
  "Compose belief-aware HO-05/06/07/08 terms for one evaluator contribution.

   Requires the target band via candidate :band or opts :band.
   Returns {:candidate :risk :ambiguity :pattern-efe :budget-feasibility-penalty
            :budget-at-risk-count :priority-alignment :G}."
  [candidate pop ext-state opts]
  (let [candidate' (normalized-candidate candidate)
        band (candidate-band candidate opts)]
    (when-not band
      (throw (ex-info "score-candidate-belief-aware requires :band in candidate or opts"
                      {:candidate candidate
                       :opts opts})))
    (let [{:keys [lambda-pragmatic lambda-epistemic lambda-pattern lambda-alignment]} (lambda-opts opts)
          opts' (assoc opts :lambda-budget (:lambda-budget (lambda-opts opts)))
          seed (long (or (:seed opts') 42))
          band-actions (default-band-actions candidate' band)
          next-state-distribution (forward/predict-engagement-step pop ext-state seed opts' band-actions)
          band-insts (or (:band-institutions opts')
                         (default-band-institutions pop band))
          attention-activations (r-a-attention-activations pop band-insts ext-state opts')
          raw-risk (risk-term-v3 next-state-distribution band-insts opts')
          raw-ambiguity (ambiguity-term-v3 next-state-distribution
                                            band-insts
                                            (assoc opts'
                                                   :r-a-attention-activations attention-activations))
          budget-assessment (if (get opts' :include-budget-feasibility? true)
                              (budget-feasibility-assessment next-state-distribution
                                                             band-insts
                                                             candidate'
                                                             (assoc opts'
                                                                    :ukrns-cap-state (:ukrns-capabilities pop)
                                                                    :current-tick (:tick pop)))
                              {:budget-feasibility-penalty 0.0
                               :budget-at-risk-count 0
                               :budget-feasibility-trace []})
          raw-pattern-efe (case (or (:pattern-efe-variant opts') :r1)
                            :r1 (pattern-efe-r1 candidate' pop opts')
                            :r3 (pattern-efe-r3 candidate' pop next-state-distribution opts')
                            (throw (ex-info "Unknown :pattern-efe-variant"
                                            {:variant (:pattern-efe-variant opts')})))
          base-priority-alignment (if (empty? band-insts)
                                    0.0
                                    (/ (reduce + 0.0
                                               (map #(dyn/priority-alignment-score
                                                      % (:ukrns-capabilities pop) (:promote candidate'))
                                                    band-insts))
                                       (double (count band-insts))))
          raw-priority-alignment (* (il-sector-alignment-factor opts')
                                    base-priority-alignment)
          risk (* lambda-pragmatic raw-risk)
          ambiguity (* lambda-epistemic raw-ambiguity)
          pattern-efe (* lambda-pattern raw-pattern-efe)
          priority-alignment (* lambda-alignment raw-priority-alignment)
          budget-penalty (:budget-feasibility-penalty budget-assessment)
          G (+ risk ambiguity pattern-efe budget-penalty (- priority-alignment))]
      {:candidate candidate'
       :evaluator-id (or (:evaluator-id opts') :ukrn-s-central)
       :eval-locus (or (:eval-locus opts') :ukrn-s-central)
       :raw-risk raw-risk
       :raw-ambiguity raw-ambiguity
       :raw-pattern-efe raw-pattern-efe
       :raw-priority-alignment raw-priority-alignment
       :risk risk
       :ambiguity ambiguity
       :pattern-efe pattern-efe
       :budget-feasibility-penalty budget-penalty
       :budget-at-risk-count (:budget-at-risk-count budget-assessment)
       :budget-feasibility-trace (:budget-feasibility-trace budget-assessment)
       :r-a-attention-activations attention-activations
       :priority-alignment priority-alignment
       :G G})))

(defn score-candidate-belief-aware
  "Compose belief-aware HO-05/06/07/08 terms with evaluator-locus support.

   With no explicit evaluators, preserves the single central evaluator path.
   With evaluator maps supplied in opts :evaluators, each evaluator contributes
   a score breakdown and the composite is the sum over contributions."
  [candidate pop ext-state opts]
  (let [candidate' (normalized-candidate candidate)
        evaluators (seq (:evaluators opts))]
    (if-not evaluators
      (score-candidate-central-contribution candidate' pop ext-state opts)
      (let [composite-rule (or (:eval-locus-composite-rule opts) :sum)
            contributions (mapv (fn [{:keys [observation-filter scoring-fn] :as evaluator}]
                                  (let [observation (when observation-filter
                                                      (observation-filter pop
                                                                          (candidate-band candidate' opts)
                                                                          ext-state
                                                                          opts))]
                                    (scoring-fn candidate'
                                                pop
                                                ext-state
                                                (assoc opts
                                                       :evaluator-id (:id evaluator)
                                                       :eval-locus (:locus evaluator))
                                                observation)))
                                evaluators)]
        (case composite-rule
          :sum (sum-score-breakdowns candidate' contributions)
          (throw (ex-info "Unknown eval locus composite rule"
                          {:composite-rule composite-rule
                           :candidate candidate'
                           :opts opts})))))))

(defn v3-G-of-candidate
  "v3 belief-aware composer. Replaces v2's G-of-candidate in the live path."
  [candidate pop ext-state opts]
  (score-candidate-belief-aware candidate pop ext-state opts))

(defn v3-select-band-action
  "v3 band-level action selection.

   Enumerates candidates, scores with v3-G-of-candidate, applies abstain?, and
   otherwise softmax-samples at tau. Abstain only falls back to the no-promote
   baseline when that baseline is itself competitively close to the best
   promotive option. Returns the selected scored candidate map augmented with
   the ranked scored-candidate list for HO-09 trace emission."
  [pop band ext-state rng opts]
  (let [opts' (assoc opts :band band)
        candidates (dyn/generate-candidates pop band ext-state)
        scored (mapv #(v3-G-of-candidate % pop ext-state opts') candidates)
        ranked (vec (sort-by :G scored))
        baseline (or (first (filter #(nil? (get-in % [:candidate :promote])) scored))
                     (first scored))
        best (when (seq ranked) (first ranked))
        annotate-trace (fn [selected]
                         (assoc selected
                                :scored-candidates ranked
                                :pattern-efe-variant (or (:pattern-efe-variant opts') :r1)))]
    (if (or (empty? ranked)
            (and (abstain? ranked opts')
                 baseline
                 best
                 (baseline-abstention-allowed? baseline pop)
                 (baseline-competitive? baseline best opts')))
      (-> baseline
          (assoc :abstained? true)
          annotate-trace)
      (annotate-trace
       (dyn/select-action ranked (double (or (:tau opts') dyn/DEFAULT-TAU)) rng)))))
