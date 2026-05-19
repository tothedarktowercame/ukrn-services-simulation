(ns notebooks.ukrn-v2-dynamics
  "v2 simulation dynamics — capability transitions, pattern firing under
   capability gating, hierarchical AIF agent (per-band-first per D-A7).

   Closes (in part) Sorries 2, 3, 8 from M-simulating-or-training-as-learning-system.

   Design decisions worth noting:
   - RNG is passed explicitly, never via a global var. Multi-seed runs must
     reset cleanly (per pattern single-seed-results-need-multi-seed-validation).
   - Dynamics is decomposed into pure functions per AIF subroutine (observe,
     score, select, apply) so VERIFY can substitute components.
   - Per-band agents share a population-level prior; band-specific policy
     refinement happens in `score-candidate`.

   Companion modules:
     ukrn_v2_substrate.clj   — data structures
     ukrn_v2_engagement.clj  — path-integral willingness-to-pay (composes here)
     ukrn_v2_runner.clj      — multi-seed orchestration
     ukrn_v2_analysis.clj    — cross-seed aggregation"
  (:require [clojure.string :as str]
            [notebooks.ukrn-v2-substrate :as sub]))

;; ============================================================
;; RNG plumbing
;; ============================================================

(defn make-rng
  "Returns a fresh java.util.Random from a seed."
  [seed]
  (java.util.Random. seed))

(defn urand
  "Sample uniform [0, 1) using the given rng."
  ^double [^java.util.Random rng]
  (.nextDouble rng))

(defn gauss
  "Sample from N(0, sigma^2) using the given rng."
  ^double [^double sigma ^java.util.Random rng]
  (* sigma (.nextGaussian rng)))

(defn weighted-choice
  "Sample one item from a vector of [item weight] pairs proportional to weight,
   using the given rng. Weights must be non-negative; total > 0."
  [items+weights rng]
  (let [total (reduce + 0.0 (map second items+weights))
        r (* total (urand rng))]
    (loop [acc 0.0
           [[item w] & rest-pairs] items+weights]
      (let [acc' (+ acc w)]
        (if (or (>= acc' r) (empty? rest-pairs))
          item
          (recur acc' rest-pairs))))))

;; ============================================================
;; Capability feasibility and transitions
;; ============================================================
;;
;; A UKRN-S capability becomes feasible when its entry conditions are met by
;; the current state. Bringing it online incurs setup cost; maintaining it
;; per tick incurs maintenance cost. These costs are paid from a UKRN-S budget
;; (separate from per-institution budgets).

(def UKRNS-DEFAULT-BUDGET-PER-TICK
  "UKRN-S' own per-tick budget for capability setup + maintenance. Calibrated
   so that bringing 2-3 capabilities online per year is sustainable, modelling
   modest CIC growth."
  20.0)

(defn capability-spec
  "Lookup a capability spec by id."
  [cap-id]
  (sub/capability-by-id cap-id))

(defn dependencies-met?
  "True iff all this capability's dependencies are at depth ≥ 1."
  [cap-id ukrns-cap-state]
  (let [spec (capability-spec cap-id)
        deps (or (:dependencies spec) #{})]
    (every? #(pos? (get ukrns-cap-state % 0)) deps)))

(defn capability-budget-ok?
  "True iff bringing this capability online would not exceed UKRN-S budget for the tick."
  [cap-id current-spend]
  (let [spec (capability-spec cap-id)
        cost (get-in spec [:cost :setup] 0)]
    (<= (+ current-spend cost) UKRNS-DEFAULT-BUDGET-PER-TICK)))

(defn time-condition-met?
  "Some capabilities have time-based entry conditions
   (e.g. cross-inst-analysis-online-quarters 3 — needs cross-inst-analysis
   to have been online for ≥3 quarters before this capability can come online).
   Counts ticks since onboarding, not number of onboarding events."
  [cap-id pop]
  (let [spec (capability-spec cap-id)
        ec (or (:entry-conditions spec) {})
        history (:ukrns-capability-onboarding-history pop)
        current-tick (:tick pop)
        ticks-since-onboarding
        (fn [target-cap-id]
          (when-let [[onboarded-tick _]
                     (first (filter #(= (second %) target-cap-id) history))]
            (- current-tick onboarded-tick)))]
    (cond
      (contains? ec :cross-inst-analysis-online-quarters)
      (let [required (:cross-inst-analysis-online-quarters ec)
            elapsed (ticks-since-onboarding :cross-institutional-analysis)]
        (and elapsed (>= elapsed required)))

      (contains? ec :sector-translation-online-quarters)
      (let [required (:sector-translation-online-quarters ec)
            elapsed (ticks-since-onboarding :sector-translation)]
        (and elapsed (>= elapsed required)))

      :else true)))

(defn external-condition-met?
  "Some capabilities depend on external events (e.g. UKRI/REF docs available;
   indicators-track substrate matured). For now these are configurable
   simulation inputs; default false until explicitly switched on."
  [cap-id ext-state]
  (let [spec (capability-spec cap-id)
        ec (or (:entry-conditions spec) {})]
    (cond
      (contains? ec :ukri-ref-docs-available)
      (boolean (:ukri-ref-docs-available ext-state false))

      (contains? ec :indicators-substrate-mature)
      (boolean (:indicators-substrate-mature ext-state false))

      :else true)))

(defn ukrns-capability-feasible?
  "All-conditions check: dependencies + budget + time + external + not disabled.
   :disabled-capabilities in ext-state is a set of capability ids that the
   simulation refuses to promote (used for lesion experiments — what happens
   when a role's capabilities are not available)."
  [cap-id pop tick-spend ext-state]
  (and (not (contains? (:disabled-capabilities ext-state #{}) cap-id))
       (zero? (get-in pop [:ukrns-capabilities cap-id] 0))
       (dependencies-met? cap-id (:ukrns-capabilities pop))
       (capability-budget-ok? cap-id tick-spend)
       (time-condition-met? cap-id pop)
       (external-condition-met? cap-id ext-state)))

(defn feasible-ukrns-capabilities
  "Ids of UKRN-S capabilities that could be promoted from depth 0 → 1 this tick."
  [pop ext-state]
  (let [tick-spend 0]
    (filterv #(ukrns-capability-feasible? % pop tick-spend ext-state)
             (->> sub/ukrns-capabilities
                  (remove #(= :meta-monitor (:activation-mode %)))
                  (map :id)))))

(defn promote-ukrns-capability
  "Bring a UKRN-S capability online (depth 0 → 1). Records onboarding tick."
  [pop cap-id]
  (-> pop
      (update :ukrns-capabilities assoc cap-id 1)
      (update :ukrns-capability-onboarding-history conj [(:tick pop) cap-id])))

;; ============================================================
;; Capability → lever mapping
;; ============================================================
;;
;; v9 had 5 levers; in v2 these become outputs of UKRN-S capabilities.
;; A capability online at depth ≥ 1 activates its associated levers at
;; weight = depth/max-depth.

(def capability->levers
  "Each UKRN-S capability activates a set of levers. Lever activation strength
   scales with capability depth.

   Note on Researcher-Advisor's role (pattern-induction + verification-harness):
   in this model the RA is an active curriculum-designer / Academic — they
   shape WHAT UKRN-S delivers based on demand signals from the evaluator.
   Their pattern-induction therefore contributes to publish-scaffold (the
   foundational curriculum), delivery-spine (the operational training
   pathway), and cop-infrastructure (community-of-practice). Without RA, the
   curriculum becomes static and the corresponding levers operate at
   training-delivery's contribution alone."
  {:training-delivery               #{:publish-scaffold :delivery-spine}
   :cross-institutional-analysis    #{:evaluation-integration}
   :sector-translation              #{}    ; sector-level effects, not lever-mediated
   :pattern-induction               #{:publish-scaffold :delivery-spine :cop-infrastructure}
   :verification-harness            #{}    ; methodological; affects design quality not NPT
   :in-flight-eval-loops-ukrns      #{:evaluation-integration}
   :osmi-uuk-relationships          #{:cop-infrastructure}
   :indicators-track-operationalisation #{:evaluation-integration :cop-infrastructure}
   :topic-faceted-specialism        #{:delivery-spine}
   :ref-cycle-alignment             #{:evaluation-integration}})

(defn current-r-a-attention-triggers
  "The meta-monitor records triggers after the tick's decision has already been
   made. For a population at tick N, the active trigger set is therefore the
   subset recorded for tick N-1."
  [pop]
  (let [active-trigger-tick (dec (int (or (:tick pop) 0)))]
    (if (neg? active-trigger-tick)
      []
      (->> (:r-a-attention pop [])
           (filter #(= active-trigger-tick (:tick %)))
           vec))))

(defn sync-r-a-attention-capability
  "Maintain the binary :r-a-attention capability from the carried trigger set.

   This is intentionally a one-tick carry-forward. The earliest causal effect
   of a trigger emitted on tick t is the scorer pass on tick t+1."
  [pop ext-state]
  (let [active? (and (:enable-meta-monitor? ext-state)
                     (seq (current-r-a-attention-triggers pop)))]
    (assoc-in pop
              [:ukrns-capabilities :r-a-attention]
              (if active? 1 0))))

(def DEFAULT-INST-EVAL-LOOPS-NETWORK-THRESHOLD
  "Default number of institutions that must have local eval loops online
   before the institutional-participation network effect starts to help
   A-side lever effectiveness."
  5)

(def ^:private INST-EVAL-LOOPS-NETWORK-BOOST-STEP
  "Per-adopter boost once the network threshold is met. Kept deliberately
   narrow so the new term perturbs but does not dominate the existing
   external-receptivity model."
  0.03)

(def ^:private INST-EVAL-LOOPS-NETWORK-MAX-BOOST
  "Hard cap on the institutional eval-loop network boost."
  0.15)

(def ^:private DEFAULT-INST-EVAL-LOOPS-UKRNS-DEPTH-THRESHOLD
  "Optional auto-adoption path: minimum UKRN-S in-flight eval-loop depth
   before institutions can absorb the local analogue."
  3)

(def ^:private DEFAULT-INST-EVAL-LOOPS-ADOPTION-LAG-QUARTERS
  "Optional auto-adoption path: minimum active quarters before local
   eval loops can come online. Since the model does not yet track a
   separate engagement-duration counter, the current tick is used as
   the coarse proxy when this opt-in path is enabled."
  3)

(defn- inst-eval-loops-network-multiplier
  "Thresholded multiplier for institution-level participation in evaluation.
   At the threshold itself the effect is already positive; each additional
   adopter adds another small step up to a hard cap."
  [ext-state adopter-count]
  (let [threshold (max 1 (int (or (:inst-eval-loops-network-threshold ext-state)
                                  DEFAULT-INST-EVAL-LOOPS-NETWORK-THRESHOLD)))
        extra-adopters (if (>= adopter-count threshold)
                         (inc (- adopter-count threshold))
                         0)
        boost (min INST-EVAL-LOOPS-NETWORK-MAX-BOOST
                   (* INST-EVAL-LOOPS-NETWORK-BOOST-STEP extra-adopters))]
    (+ 1.0 boost)))

(defn a-side-lever-effectiveness
  "Multiplier on cop-infrastructure and evaluation-integration lever weights,
   reflecting that institutional architectural change (reward structures,
   leadership endorsement, professional-services coordination) is gated by
   external conditions UKRN-S does not directly control. Three external
   conditions:
     :ukri-ref-docs-available       — REF / UKRI policy alignment exists
     :indicators-substrate-mature   — operational indicator infrastructure
     :funder-vouchers-available     — direct funder subsidy of OR training
   Without any: 30% (UKRN-S can publish comparative findings but cannot
   move institutional reward structures by direct authority). With UKRI/REF
   + indicators-substrate (the rosy default): 70% — meaningful but not full,
   because real institutional reward-structure change still requires
   institutional action UKRN-S cannot compel. Funder-vouchers — direct
   funder subsidy paying for OR training, not realistic in current funding
   landscape — is the only condition that pushes effectiveness to 100%.

   Handoff 1.3 adds a bounded network effect from institution-level
   participation in in-flight evaluation. When enough institutions have
   :in-flight-eval-loops-inst online, effectiveness is multiplied by a
   small factor in the [1.0, 1.15] band and still capped at 1.0 overall."
  ([ext-state] (a-side-lever-effectiveness ext-state 0))
  ([ext-state adopter-count]
   (let [base (+ 0.3
                 (* 0.2 (if (:ukri-ref-docs-available ext-state) 1.0 0.0))
                 (* 0.2 (if (:indicators-substrate-mature ext-state) 1.0 0.0))
                 (* 0.3 (if (:funder-vouchers-available ext-state) 1.0 0.0)))
         network-mult (inst-eval-loops-network-multiplier ext-state adopter-count)]
     (min 1.0 (* base network-mult)))))

(defn active-levers
  "Returns map of lever-id → raw activation strength based on UKRN-S
   capabilities currently online. Multiple capabilities activating the
   same lever sum (capped at 1.0). Undamped — caller is responsible for
   applying the a-side-lever-effectiveness damper at the apply-levers-to-npt
   site, where it reflects that A-side NPT factor changes require external
   receptivity. design-mult on per-tick T1 throughput uses these raw
   weights directly, since design-mult is about UKRN-S' capability stack
   breadth (which is unaffected by external receptivity)."
  ([ukrns-cap-state] (active-levers ukrns-cap-state 0))
  ([ukrns-cap-state _tick]
   (let [pairs (for [[cap-id depth] ukrns-cap-state
                     :when (pos? depth)
                     lever (get capability->levers cap-id #{})]
                 [lever (/ depth 5.0)])]
     (reduce (fn [acc [lever w]]
               (update acc lever (fnil + 0.0) w))
             {}
             pairs))))

(defn design-multiplier
  "Capability-stack-breadth multiplier on per-tick T1 throughput.
   Zero stack → 0.0; a full D-side + A-side lever stack saturates at 1.0."
  ([ukrns-cap-state] (design-multiplier ukrns-cap-state 0))
  ([ukrns-cap-state tick]
   (let [levers (active-levers ukrns-cap-state tick)
         d-lever-sum (+ (get levers :publish-scaffold 0.0)
                        (get levers :delivery-spine 0.0))
         a-lever-sum (+ (get levers :cop-infrastructure 0.0)
                        (get levers :evaluation-integration 0.0))]
     (+ (* 0.5 (min 1.0 d-lever-sum))
        (* 0.5 (min 1.0 a-lever-sum))))))

;; ============================================================
;; Lever → NPT factor mapping (faceted extension)
;; ============================================================
;;
;; v9's lever→NPT mapping is preserved. v2 extends it: each lever, when
;; activated, also raises engagement-depth on the targeted facets. Faceting
;; happens via the agent's choice (which facet to emphasize this tick).

(def lever->npt-deltas
  "From assumptions-v2.edn. Held here as Clojure data for clarity."
  {:publish-scaffold      {:communal-spec 0.3 :individual-spec 0.2 :differentiation 0.15}
   :delivery-spine        {:interactional-work 0.2 :skill-set-work 0.2 :contextual-integ 0.15}
   :cop-infrastructure    {:enrolment 0.2 :activation 0.25 :relational-integ 0.25}
   :evaluation-integration {:systematisation 0.3 :communal-appraisal 0.25 :reconfiguration 0.2}
   :orca-support          {:legitimation 0.15 :relational-integ 0.2
                           :contextual-integ 0.2 :skill-set-work 0.15}})

(defn apply-levers-to-npt
  "Apply active levers to an institution's NPT factors. Each lever contributes
   weighted deltas; deltas are scaled by alpha-base (small per-tick lift) and
   damped toward target. Decay toward 0.3 represents 'practices regress without
   reinforcement'. V9 decision: decay only applies when the institution is NOT
   :active — engagement IS the reinforcement that prevents regression. Gaussian
   noise per factor introduces cross-seed variance (V6). If rng is nil, no noise."
  [npt active-lever-map
   {:keys [alpha-base decay sigma engagement-status]
    :or {alpha-base 0.04 decay 0.01 sigma 0.012 engagement-status :active}}
   rng]
  (let [;; First pass: aggregate target deltas per factor, weighted by lever activation
        target-deltas (reduce-kv
                       (fn [acc lever weight]
                         (reduce-kv
                          (fn [a factor delta]
                            (update a factor (fnil + 0.0) (* weight delta)))
                          acc
                          (get lever->npt-deltas lever {})))
                       {}
                       active-lever-map)
        ;; Second pass: apply lever-driven lift
        with-levers (reduce-kv
                     (fn [acc factor target-delta]
                       (let [current (get acc factor 0.4)
                             target (min 1.0 (+ current target-delta))]
                         (assoc acc factor (+ current (* alpha-base (- target current))))))
                     npt
                     target-deltas)
        ;; Third pass: decay toward 0.3 + gaussian noise (if rng supplied).
        ;; Decay is suppressed for :active institutions — engagement is the
        ;; reinforcement (V9). For :paused / :truncated, full decay applies.
        effective-decay (if (= engagement-status :active) 0.0 decay)
        with-decay-and-noise
        (reduce-kv
         (fn [acc factor val]
           (if (number? val)
             (let [noise (if rng (gauss sigma rng) 0.0)]
               (assoc acc factor
                      (-> val
                          (+ noise)
                          (- (* effective-decay (- val 0.3)))
                          (max 0.0)
                          (min 1.0))))
             acc))
         with-levers
         with-levers)]
    with-decay-and-noise))

;; ============================================================
;; Faceted reach update
;; ============================================================
;;
;; When the agent chooses to emphasize a facet (topic, audience), the
;; institution's reach on that facet increases proportional to UKRN-S' active
;; capabilities that cover that facet.

(defn capability-covers-facet?
  "Heuristic: training-delivery and topic-faceted-specialism cover all facets
   in a basic way; pattern-induction adds depth; specialist capabilities
   target specific facets. First cut: any active capability contributes some
   coverage; topic-faceted-specialism adds a multiplier when matched."
  [cap-id facet-key]
  (let [[topic _aud] facet-key]
    (case cap-id
      :training-delivery true
      :topic-faceted-specialism true   ; targeted use; multiplier in update
      :pattern-induction (#{:reproducibility-methods :qualitative-methods
                            :preregistration} topic)
      :ref-cycle-alignment (#{:preregistration :credit-taxonomy :open-access} topic)
      :indicators-track-operationalisation (#{:fair-data :credit-taxonomy
                                              :preregistration} topic)
      false)))

(defn facet-reach-delta
  "How much reach a tick of UKRN-S engagement adds to one facet, given
   UKRN-S capability state and which facet the agent emphasized this tick."
  [ukrns-cap-state emphasized-facet target-facet]
  (let [active (filter (fn [[cap-id depth]]
                         (and (pos? depth)
                              (capability-covers-facet? cap-id target-facet)))
                       ukrns-cap-state)
        match-bonus (if (= emphasized-facet target-facet) 2.5 1.0)
        base 0.04
        depth-sum (reduce + 0.0 (map (fn [[_ d]] (/ d 5.0)) active))]
    (* base match-bonus depth-sum)))

(defn update-facets
  "Update an institution's facet vector: emphasized facet gets a reach boost,
   other facets covered by active capabilities get smaller boosts."
  [facets ukrns-cap-state emphasized-facet]
  (reduce-kv
   (fn [acc facet-key {:keys [reach uptake]}]
     (let [delta (facet-reach-delta ukrns-cap-state emphasized-facet facet-key)
           new-reach (min 1.0 (+ reach delta))
           ;; Uptake lags reach with simple smoothing
           new-uptake (+ uptake (* 0.3 (- new-reach uptake)))]
       (assoc acc facet-key {:reach new-reach :uptake new-uptake})))
   {}
   facets))

;; ============================================================
;; Pattern firing under capability gating
;; ============================================================
;;
;; v9 patterns fire based on NPT factor gates. v2 extends: some patterns also
;; require specific capabilities to be online before they fire substantively.
;; This is the explicit coupling between capability state and dynamics.

(def pattern-capability-requirements
  "For each v9 pattern, any UKRN-S capability that must be online (depth ≥ 1)
   for the pattern to fire substantively. Empty set = no capability required
   (pattern fires from NPT factors alone, as in v9)."
  {:confident-adaptation       #{}
   :protected-interaction      #{:training-delivery}
   :shared-maintenance         #{:training-delivery :cross-institutional-analysis}
   :contribution-pathways      #{:cross-institutional-analysis}
   :visible-impact             #{:in-flight-eval-loops-ukrns}
   :diagnose-before-prescribing #{:cross-institutional-analysis}
   :measure-where-least-sure   #{:cross-institutional-analysis :in-flight-eval-loops-ukrns}
   :treat-design-as-evidence   #{:in-flight-eval-loops-ukrns :pattern-induction}})

(defn pattern-capability-gate-met?
  "True iff all UKRN-S capabilities required by this pattern are online."
  [pattern-id ukrns-cap-state]
  (let [reqs (get pattern-capability-requirements pattern-id #{})]
    (every? #(pos? (get ukrns-cap-state % 0)) reqs)))

;; ============================================================
;; AIF agent — per-band hierarchical
;; ============================================================
;;
;; Per D-A7: hierarchical agent with population-level prior + per-band policy
;; refinement. Each band (high/middle/thin) gets its own scoring of candidates.
;; Candidates are: (capability-to-promote, facet-to-emphasize) pairs, drawn
;; from currently feasible capabilities crossed with all 24 facets, plus a
;; "no-promote" option.

(def AIF-PRIOR-D 0.85)
(def AIF-PRIOR-A 0.85)

(defn band-of
  "Return the band of an institution by tag."
  [tag]
  (cond
    (str/starts-with? tag "H") :high
    (str/starts-with? tag "M") :middle
    (str/starts-with? tag "T") :thin))

(defn institutions-in-band
  "Subset of institution states for a given band."
  [pop band]
  (filterv #(= band (:band %)) (:institution-states pop)))

(defn observe-band
  "Structured observation vector for a band. Captures band's aggregate D, A,
   per-facet reach mean, and capability state."
  [pop band]
  (let [band-insts (institutions-in-band pop band)
        n (count band-insts)
        Ds (map :starting-D band-insts)             ; for tick 0; later use current
        mean-D (if (zero? n) 0.0 (/ (reduce + Ds) n))]
    {:band band
     :n n
     :mean-D mean-D
     :ukrns-cap-state (:ukrns-capabilities pop)}))

(defn generate-candidates
  "Bounded action space: (capability-to-promote × facet-to-emphasize) +
   maintain-only option."
  [pop _band ext-state]
  (let [feasible (feasible-ukrns-capabilities pop ext-state)
        all-facets (keys (sub/empty-facet-vector))]
    (vec
     (concat
      [{:promote nil :emphasize (first all-facets)}]   ; do-nothing baseline
      (for [cap-id feasible
            facet all-facets]
        {:promote cap-id :emphasize facet})))))

(defn priority-alignment-score
  "How well UKRN-S' active + would-be-active capabilities align with this
   institution's strategic priorities. Used in G computation."
  [inst-state ukrns-cap-state pending-promote]
  (let [active-caps (-> ukrns-cap-state
                        (cond-> pending-promote (assoc pending-promote 1)))
        priorities (:priorities inst-state)
        ;; Sum priority-profile contributions across active capabilities,
        ;; weighted by institution's own priority weight
        score (reduce
               +
               0.0
               (for [[cap-id depth] active-caps
                     :when (pos? depth)
                     :let [profile (:priority-profile (capability-spec cap-id))]
                     [priority pro-weight] profile
                     :let [inst-weight (get priorities priority 0)
                           inst-num (if (number? inst-weight) inst-weight 0)]]
                 (* (/ depth 5.0) pro-weight inst-num)))]
    (max 0.0 (min 1.0 (/ score 5.0)))))                  ; normalise

(defn risk-term
  "Distance from prior preference (D_target, A_target). Squared deviation,
   averaged over band."
  [band-insts]
  (let [n (count band-insts)
        Ds (map :starting-D band-insts)
        mean-D (if (zero? n) 0.0 (/ (reduce + Ds) n))]
    (Math/pow (- AIF-PRIOR-D mean-D) 2)))

(defn ambiguity-term
  "Inverse of capability-portfolio breadth. When many UKRN-S capabilities are
   online, ambiguity is low (the agent has more visibility into how its actions
   propagate). Encourages capability promotion as a reduction-of-ambiguity move."
  [ukrns-cap-state]
  (let [operational-state (-> ukrns-cap-state
                              (dissoc :r-a-attention))
        n-online (count (filter pos? (vals operational-state)))
        max-caps (count (remove #(= :meta-monitor (:activation-mode %))
                                sub/ukrns-capabilities))]
    (/ 0.6 (+ 0.5 (/ n-online max-caps)))))

(defn pattern-efe-term
  "Pattern-EFE adjustment: which patterns fire under the candidate's resulting
   capability state, summed over the band's institutions. Patterns that fire
   contribute negatively to G (favour the candidate)."
  [candidate pop _band]
  (let [pending (:promote candidate)
        ukrns-cap-state' (cond-> (:ukrns-capabilities pop)
                           pending (assoc pending 1))
        ;; Count patterns that fire under this state
        n-fire (count (filter #(pattern-capability-gate-met? % ukrns-cap-state')
                              (keys pattern-capability-requirements)))]
    (- (* 0.05 n-fire))))

(defn G-of-candidate
  "Total expected free energy: risk + ambiguity + pattern-EFE - priority-alignment.
   Multi-term scorecard per AIF expected-free-energy-scorecard pattern."
  [candidate pop band]
  (let [band-insts (institutions-in-band pop band)
        risk (risk-term band-insts)
        amb (ambiguity-term (cond-> (:ukrns-capabilities pop)
                              (:promote candidate) (assoc (:promote candidate) 1)))
        pat-efe (pattern-efe-term candidate pop band)
        ;; Average priority alignment across band — encourages capabilities
        ;; that serve the band's modal priorities
        align (if (empty? band-insts) 0.0
                  (/ (reduce + 0.0
                             (map #(priority-alignment-score
                                    % (:ukrns-capabilities pop) (:promote candidate))
                                  band-insts))
                     (count band-insts)))
        G (+ risk amb pat-efe (- align))]
    {:candidate candidate
     :G G
     :risk risk
     :ambiguity amb
     :pattern-efe pat-efe
     :priority-alignment align}))

(defn select-action
  "Softmax over Gs at temperature τ; sample using rng. Returns selected candidate."
  [scored tau rng]
  (let [Gs (map :G scored)
        m (apply min Gs)
        exps (mapv #(Math/exp (- (/ (- (:G %) m) tau))) scored)
        weighted (mapv vector scored exps)
        chosen (weighted-choice weighted rng)]
    chosen))

(def DEFAULT-TAU 0.15)

(defn step-band
  "One AIF step for one band: observe → generate → score → select → return action."
  [pop band ext-state rng]
  (let [candidates (generate-candidates pop band ext-state)
        scored (mapv #(G-of-candidate % pop band) candidates)
        selected (select-action scored DEFAULT-TAU rng)]
    selected))

(defn select-band-actions
  "Resolve one action per band using the live AIF agent.
   Pure given pop, ext-state, and the supplied rng."
  [pop ext-state rng]
  (into {} (for [band [:high :middle :thin]]
             [band (step-band pop band ext-state rng)])))

;; ============================================================
;; Composing one tick of dynamics
;; ============================================================

(def NPT-KEYS
  "Explicit set of NPT factor keys (16 from assumptions-v2.edn schema).
   Used to extract NPT factors from the full institution state."
  #{:differentiation :communal-spec :individual-spec :internalisation
    :initiation :enrolment :legitimation :activation
    :interactional-work :relational-integ :skill-set-work :contextual-integ
    :systematisation :communal-appraisal :individual-appraisal :reconfiguration})

(defn extract-npt
  "Pull just the NPT factor keys from an institution state."
  [inst-state]
  (select-keys inst-state NPT-KEYS))

(defn- next-inst-eval-loops-inst-depth
  "Returns the next depth for the institutional eval-loop capability.

   Two write paths are supported:
   - direct ext-state override for explicit scenario control / tests
   - optional capability-driven adoption, gated by
     :enable-inst-eval-loops-inst-adoption? so the default baseline path
     remains unchanged"
  [inst-state ukrns-cap-state tick ext-state]
  (let [current-depth (get-in inst-state [:inst-capabilities :in-flight-eval-loops-inst] 0)
        override-depth (get-in ext-state
                               [:inst-eval-loops-inst-adoption-overrides
                                (:institution-name inst-state)]
                               0)
        auto-adopt? (and (:enable-inst-eval-loops-inst-adoption? ext-state false)
                         (= :active (:engagement-status inst-state))
                         (>= (get ukrns-cap-state :in-flight-eval-loops-ukrns 0)
                             (or (:inst-eval-loops-ukrns-depth-threshold ext-state)
                                 DEFAULT-INST-EVAL-LOOPS-UKRNS-DEPTH-THRESHOLD))
                         (>= tick
                             (or (:inst-eval-loops-inst-adoption-lag-quarters ext-state)
                                 DEFAULT-INST-EVAL-LOOPS-ADOPTION-LAG-QUARTERS)))]
    (min 1 (max current-depth override-depth (if auto-adopt? 1 0)))))

(defn- next-inst-capabilities
  "Project the next institutional capability state for this tick.
   Handoff 1.3 currently adds only the in-flight local eval-loop write path."
  [inst-state ukrns-cap-state tick ext-state]
  (assoc (:inst-capabilities inst-state)
         :in-flight-eval-loops-inst
         (next-inst-eval-loops-inst-depth inst-state ukrns-cap-state tick ext-state)))

(defn- inst-eval-loops-inst-adopter-count
  "Count institutions whose projected local eval-loop capability is online."
  [inst-cap-states]
  (count (filter #(pos? (get % :in-flight-eval-loops-inst 0))
                 inst-cap-states)))

(defn step-institution
  "Apply this tick's lever activations and facet emphasis to one institution.
   Updates NPT factors (with gaussian noise per V6; engagement-gated decay per V9;
   generic-offer lever penalty after the differentiation grace period) and facet
   vector; recomputes T1 cumulative (delivery flow) and current D, A under the
   v3 decoupled model:
     ΔT1 = baseline-rate × delivery-rate-multiplier(D-side NPT) × engagement
     T1' = T1 + ΔT1
     D'  = t1-to-d(T1')
     A'  = realised-a-from-npt(NPT', shape=:min)
   D-side NPT factors no longer compute the D coordinate; they feed
   delivery-rate-multiplier (D-side pattern strength → per-tick T1 throughput
   multiplier). A continues to be projected from A-side + shared NPT factors."
  ([inst-state ukrns-cap-state emphasized-facet tick rng ext-state last-promo-tick]
   (let [inst-capabilities' (next-inst-capabilities inst-state ukrns-cap-state tick ext-state)
         adopter-count (if (pos? (get inst-capabilities' :in-flight-eval-loops-inst 0)) 1 0)]
     (step-institution inst-state
                       ukrns-cap-state
                       emphasized-facet
                       tick
                       rng
                       ext-state
                       last-promo-tick
                       inst-capabilities'
                       adopter-count)))
  ([inst-state ukrns-cap-state emphasized-facet tick rng ext-state last-promo-tick
    inst-capabilities' inst-eval-loops-adopter-count]
   (let [npt (extract-npt inst-state)
         ;; Raw lever weights (undamped). Used by design-mult (capability
         ;; stack breadth — about UKRN-S, not the institutions).
         levers (active-levers ukrns-cap-state tick)
         ;; Damped lever weights for A-side NPT factor evolution. A-side
         ;; lever effectiveness reflects external receptivity to
         ;; architectural change (UKRI/REF, indicators-substrate, funder-
         ;; vouchers) — UKRN-S' capability stack matters but external
         ;; receptivity gates whether A-side levers actually move
         ;; institutional NPT factors. Handoff 1.3 adds a bounded network
         ;; lift once enough institutions have local eval loops online.
         a-eff (a-side-lever-effectiveness ext-state inst-eval-loops-adopter-count)
         damped-levers (-> levers
                           (update :cop-infrastructure (fnil * 0.0) a-eff)
                           (update :evaluation-integration (fnil * 0.0) a-eff))
         engagement-status (:engagement-status inst-state :active)
         ;; Stagnation multiplier: once UKRN-S has stopped onboarding new
         ;; capabilities, growth on both axes slows by 25%. Applies to lever-
         ;; driven NPT factor changes (alpha damped 0.04 → 0.03) and to
         ;; per-tick T1 throughput (delta-t1 × 0.75). Models 'fully equipped
         ;; UKRN-S still has to keep doing new things to remain valuable':
         ;; even rosy can't run on autopilot indefinitely.
         stagnation-mult (if (> tick (or last-promo-tick 0)) 0.75 1.0)
         npt' (apply-levers-to-npt npt damped-levers
                                   {:engagement-status engagement-status
                                    :alpha-base (* 0.04 stagnation-mult)}
                                   rng)
         facets' (update-facets (:facets inst-state) ukrns-cap-state emphasized-facet)
         engaged? (= engagement-status :active)
         baseline-rate (or (:t1-quarterly-baseline inst-state) 0.0)
         delivery-mult (sub/delivery-rate-multiplier npt')
         ;; Capability-stack-breadth multiplier on per-tick T1 throughput.
         ;; Couples both D-side levers (direct delivery substrate) and A-side
         ;; meta-levers (curriculum-revision feedback, CoP infrastructure) to
         ;; throughput.
         ;;
         ;; The historical T1 throughput captured in :t1-quarterly-baseline
         ;; was a property of the ORP-era full design (cross-institutional
         ;; analysis, evaluation loops, pattern induction, differentiation
         ;; etc. all active). When the simulation projects forward under a
         ;; collapsed UKRN-S — e.g. Eval-lesion's dependency-cascade collapse
         ;; to training-delivery alone — the rate should not propagate at
         ;; ORP-era levels. design-mult expresses 'how close is UKRN-S' lever
         ;; stack to the full design that produced ORP-era rates'.
         ;;
         ;; Calibration:
         ;;   baseline    (D-lever 1.0, A-lever 0.8) → design-mult ≈ 0.90
         ;;   ra-lesion   (D-lever 0.4, A-lever 0.6) → design-mult ≈ 0.50
         ;;   eval-lesion (D-lever 0.4, A-lever 0.0) → design-mult ≈ 0.20
         ;;
         ;; Eval-lesion's 0.20 represents 'training-delivery alone' floor —
         ;; some delivery survives but at 20% of the full-design rate.
         ;; Without the lever stack, ORP-era throughput tapers off rather
         ;; than propagating indefinitely.
         design-mult (design-multiplier ukrns-cap-state tick)
         engagement-mult (if engaged? 1.0 0.0)
         ;; Saturation: hunger-style decay as cumulative T1 approaches a
         ;; per-institution ceiling proxy (4 × starting T1 + 200 — rough
         ;; stand-in for OR-relevant staff size, since we don't have actual
         ;; staff counts). Quadratic so saturation bites harder near the
         ;; ceiling. Floor at 0.05 — there's always some new-staff turnover,
         ;; new use cases. Aberdeen-like institutions (T1₀=0) have small
         ;; ceiling (200) but baseline-rate≈0 so the saturation factor
         ;; never matters; high-T1 institutions like Newcastle (T1₀=482,
         ;; ceiling=2128) saturate visibly over the 5-year horizon.
         t1-cum (or (:t1-cumulative inst-state) 0.0)
         t1-start (or (:t1-cumulative-at-tick0 inst-state) t1-cum)
         t1-ceiling (+ (* 4.0 t1-start) 200.0)
         sat-ratio (/ t1-cum t1-ceiling)
         saturation (max 0.05 (- 1.0 (* sat-ratio sat-ratio)))
         delta-t1 (* baseline-rate delivery-mult design-mult
                     engagement-mult saturation stagnation-mult)
         t1' (+ t1-cum delta-t1)
         d' (sub/t1-to-d t1')
         a' (sub/realised-a-from-npt npt')
         stepped-state (-> inst-state
                           (merge npt')
                           (assoc :facets facets')
                           (assoc :inst-capabilities inst-capabilities')
                           (assoc :t1-cumulative t1')
                           (assoc :current-D d')
                           (assoc :current-A a'))]
     (assoc stepped-state
            :il-signal (sub/il-signal-from-state stepped-state ext-state)))))

(defn apply-band-actions
  "Apply already-selected band actions to the population using the supplied rng.
   Pure given pop, band-actions, ext-state, and rng. The rng is shared across
   all institution updates to preserve the live cross-institution noise shape."
  [pop band-actions ext-state rng]
  (let [;; Promote any UKRN-S capability picked by ANY band (population-level effect).
        ;; Note: each band-actions value is the scored result, with :candidate nested.
        promotes (into #{} (keep #(:promote (:candidate (val %))) band-actions))
        pop1 (reduce promote-ukrns-capability pop promotes)
        ;; Apply lever activations + facet emphasis per band; rng threaded for noise
        ukrns-state' (:ukrns-capabilities pop1)
        last-promo-tick (let [history (:ukrns-capability-onboarding-history pop1)]
                          (if (empty? history) 0
                              (apply max (map first history))))
        projected-inst-capabilities
        (mapv #(next-inst-capabilities % ukrns-state' (:tick pop1) ext-state)
              (:institution-states pop1))
        inst-eval-loops-adopter-count
        (inst-eval-loops-inst-adopter-count projected-inst-capabilities)
        inst-states' (mapv (fn [inst inst-capabilities']
                             (let [b (:band inst)
                                   action (get band-actions b)
                                   ;; Each step-institution call advances rng state
                                   ;; (16 institutions × 16 NPT factors per tick).
                                   ;; The shared rng is fine: we want cross-institution
                                   ;; correlation under one tick's randomness.
                                   ]
                               (step-institution inst ukrns-state'
                                                 (:emphasize (:candidate action))
                                                 (:tick pop1)
                                                 rng
                                                 ext-state
                                                 last-promo-tick
                                                 inst-capabilities'
                                                 inst-eval-loops-adopter-count)))
                           (:institution-states pop1)
                           projected-inst-capabilities)]
    (-> pop1
        (assoc :institution-states inst-states')
        (update :tick inc))))

(defn step-with-band-actions
  "One full simulation tick with optional preselected band actions.
   When band-actions is nil, resolve actions via the live AIF agent using the
   same rng stream as the historical step path. When provided, reuse this
   deterministic application path directly."
  [pop ext-state seed band-actions]
  (let [rng (make-rng (+ seed (:tick pop)))   ; deterministic per (seed, tick)
        resolved-band-actions (or band-actions
                                  (select-band-actions pop ext-state rng))]
    (apply-band-actions pop resolved-band-actions ext-state rng)))

(defn step
  "One full simulation tick. Returns updated population.

   Process:
   1. For each band, run step-band to choose (capability-to-promote, facet-to-emphasize).
   2. Promote the chosen UKRN-S capability if any.
   3. Apply lever activations + facet emphasis to each institution in band.
   4. Increment tick.

   Engagement-gating (path-integral willingness-to-pay) is handled in
   ukrn_v2_engagement.clj which composes around step."
  [pop ext-state seed]
  (step-with-band-actions pop ext-state seed nil))

;; ============================================================
;; Sanity / smoke test
;; ============================================================

(defn current-D
  "Read the current D for an institution. After tick 0, :current-D is set;
   before any step, :starting-D is the D."
  [inst-state]
  (or (:current-D inst-state) (:starting-D inst-state)))

(defn -main [& _]
  (println "v2 dynamics loaded.")
  (let [pop (sub/make-population)
        ext {}
        seed 42]
    (println "Initial UKRN-S capabilities online:"
             (count (filter pos? (vals (:ukrns-capabilities pop)))) "/10")
    (println "Initial institution H1 D:"
             (format "%.3f" (current-D (first (:institution-states pop)))))
    (println)
    (println "Stepping 8 ticks (two years)...")
    (loop [pop pop t 1]
      (when (<= t 8)
        (let [pop' (step pop ext seed)
              h1 (first (:institution-states pop'))
              n-online (count (filter pos? (vals (:ukrns-capabilities pop'))))]
          (println (format "  tick %d (%s): UKRN-S caps=%d/10; H1 D=%.3f A=%.3f"
                           t
                           (sub/tick->calendar-quarter (:tick pop') {})
                           n-online
                           (current-D h1)
                           (or (:current-A h1) (:starting-A h1))))
          (recur pop' (inc t)))))
    (let [final-pop (loop [pop pop t 1]
                      (if (> t 8) pop
                          (recur (step pop ext seed) (inc t))))]
      (println)
      (println "UKRN-S capability onboarding history:")
      (doseq [[t cap] (:ukrns-capability-onboarding-history final-pop)]
        (println (format "  tick %d (%s): %s" t
                         (sub/tick->calendar-quarter t {})
                         cap))))))
