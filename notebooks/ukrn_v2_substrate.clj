(ns notebooks.ukrn-v2-substrate
  "v2 simulation substrate — no dynamics, just data structures and accessors.

   Closes (in part) Sorries 1, 2, 3 from M-simulating-or-training-as-learning-system.
   Time anchoring per D-A3: tick = 1 quarter; horizon = 20 ticks (5 years).
   Institution set parameterised per D-A5.
   Anonymised band-rank tags per session work (no institution names).

   Companion modules:
     ukrn_v2_dynamics.clj    — capability transitions + AIF agent
     ukrn_v2_engagement.clj  — path-integral willingness-to-pay
     ukrn_v2_runner.clj      — multi-seed orchestration
     ukrn_v2_analysis.clj    — cross-seed aggregation + reporting"
  (:require [clojure.string :as str]
            [clojure.edn :as edn]
            [clojure.java.io :as io]))

;; ============================================================
;; v3 modelling assumptions (decoupled D and A)
;; ============================================================
;;
;; D is now derived from cumulative T1 throughput per institution (sigmoid
;; normalisation); A from A-side and shared NPT factors only (SM, CP, VI
;; pattern strengths combined per :a-projection.shape).
;;
;; D-side NPT factors are retained per institution (they no longer compute
;; the D coordinate but feed delivery-rate per tick — see
;; delivery-rate-from-npt).

(def assumptions-v3
  "v3 priors and modelling config — empirical T1 anchors, rescored A-side
   NPT, retags. See assumptions-v3.edn for full provenance."
  (with-open [r (io/reader "assumptions-v3.edn")]
    (edn/read (java.io.PushbackReader. r))))

(def ^:private assumptions-v4-survey
  "Reduced-spec public survey priors. Loaded lazily so the handoff 1.1 default
   path remains unchanged unless :use-survey-priors? is explicitly enabled."
  (delay
    (with-open [r (io/reader "assumptions-v4-survey.edn")]
      (edn/read (java.io.PushbackReader. r)))))

(def T1-NORMALISATION-SCALE
  (get-in assumptions-v3 [:t1-normalisation :scale] 100.0))

(def MODE-THRESHOLD-V3
  (double (get-in assumptions-v3 [:t1-normalisation :threshold] 0.5)))

(def A-PROJECTION-SHAPE
  (get-in assumptions-v3 [:a-projection :shape] :min))

(defn t1-to-d
  "Hyperbolic normalisation: D = T1 / (T1 + scale). Saturating, in [0, 1],
   with heavier tails than the 1 - exp(-T1/scale) sigmoid: scale = T1 at
   D = 0.5, but D approaches 1.0 only asymptotically. Chosen over the
   sigmoid form to provide trajectory headroom — under sigmoid scale=100,
   high-T1 institutions saturate to D≈0.999 by tick 1 and lever differences
   on the D axis become visually invisible. Scale is read from
   assumptions-v3.edn :t1-normalisation.scale (default 100)."
  ([t1] (t1-to-d t1 T1-NORMALISATION-SCALE))
  ([t1 scale]
   (let [t1' (max 0.0 (double t1))
         s (double scale)]
     (/ t1' (+ t1' s)))))

(def D-ONLY-FACTORS-V3
  (set (get-in assumptions-v3 [:npt-axis-assignment :d-only])))

(def A-ONLY-FACTORS-V3
  (set (get-in assumptions-v3 [:npt-axis-assignment :a-only])))

(def SHARED-FACTORS-V3
  (set (get-in assumptions-v3 [:npt-axis-assignment :shared])))

(defn- a-pattern-strength
  "Pattern-strength formula identical to v2's notebooks.ukrn-phase-space
   pattern-strength, but local to this namespace so we don't depend on
   phase-space's v2-edn loader for the v3 path."
  [npt {:keys [gate support]}]
  (let [gate-vals    (mapv #(get npt % 0.4) gate)
        support-vals (mapv #(get npt % 0.4) support)
        gate-score   (if (empty? gate-vals)
                       0.5
                       (Math/pow (reduce * 1.0 gate-vals) (/ 1.0 (count gate-vals))))
        support-score (if (empty? support-vals)
                        0.0
                        (/ (reduce + 0.0 support-vals) (count support-vals)))]
    (-> (+ gate-score (* (- 1.0 gate-score) 0.3 support-score))
        (max 0.0)
        (min 1.0))))

(def ^:private a-side-patterns-v3
  (let [pm (get-in assumptions-v3 [:pattern-model :patterns])]
    (->> pm
         (filter #(#{:shared-maintenance :contribution-pathways :visible-impact} (:id %)))
         (mapv (fn [p] (select-keys p [:id :gate :support]))))))

(defn realised-a-from-npt
  "Compute A from a complete NPT factor map using the A-side patterns
   (Shared Maintenance, Contribution Pathways, Visible Impact). Combines
   pattern strengths per :a-projection.shape — :mean (average) or :min
   (binding-constraint reading; default per retrace OQ1)."
  ([npt] (realised-a-from-npt npt A-PROJECTION-SHAPE))
  ([npt shape]
   (let [strengths (mapv #(a-pattern-strength npt %) a-side-patterns-v3)]
     (case shape
       :mean (/ (reduce + 0.0 strengths) (count strengths))
       :min  (apply min strengths)))))

(def ^:private d-side-patterns-v3
  (let [pm (get-in assumptions-v3 [:pattern-model :patterns])]
    (->> pm
         (filter #(#{:confident-adaptation :protected-interaction} (:id %)))
         (mapv (fn [p] (select-keys p [:id :gate :support]))))))

(defn delivery-rate-multiplier
  "Per-tick multiplier on the institution's baseline delivery rate, derived
   from D-side pattern strengths. Implements retrace OQ2's
   :pattern-strength-shaped option:
     Δ = baseline-rate × pattern-strength(CA, PI from D-side NPT) × engagement.
   Returned in [0, ~1.3]: the mean of CA and PI both at 1.0 → 1.0; both at
   0.4 (default factor floor) → ~0.5; capability-depth-multiplier is applied
   separately by the caller."
  [npt]
  (let [strengths (mapv #(a-pattern-strength npt %) d-side-patterns-v3)
        m (/ (reduce + 0.0 strengths) (count strengths))]
    (-> m (max 0.0) (min 1.3))))

(defn t1-mode-of
  "Cell classification using the v3 threshold."
  ([d a] (t1-mode-of d a MODE-THRESHOLD-V3))
  ([d a theta]
   (cond
     (and (>= d theta) (>= a theta)) :multiplied
     (and (>= d theta) (<  a theta)) :absorbed
     (and (<  d theta) (>= a theta)) :latent
     :else                            :mismatch)))

;; ============================================================
;; Time anchoring (D-A3)
;; ============================================================

(def TICK-INTERVAL
  "Each tick represents one calendar quarter. Calibration choice defended
   in DERIVE D-A3: matches T1 reporting cadence and bootstrap milestones."
  :quarter)

(def HORIZON-TICKS
  "Default simulation horizon: 20 ticks = 5 years. Configurable per run."
  20)

(defn tick->calendar-quarter
  "Convert tick index to a YYYY-Qn label, given a starting quarter."
  [tick {:keys [start-year start-quarter] :or {start-year 2026 start-quarter 3}}]
  (let [total-quarter (+ (dec start-quarter) tick)
        years-fwd (quot total-quarter 4)
        q (inc (mod total-quarter 4))]
    (format "%d-Q%d" (+ start-year years-fwd) q)))

;; ============================================================
;; Strategic priority taxonomy
;; ============================================================

(def priority-categories
  "Eight institutional strategic-priority categories. Locally-specific (visible
   in public roadmaps) priorities are populated directly. Sector-driven
   priorities (REF cycle, UKRI policy) are flagged :unknown until documents land."
  [:ref-readiness            ; REF assessment cycle preparation
   :commercialisation        ; Income from research IP, KTPs, partnerships
   :reputation               ; Sector positioning, rankings, brand
   :research-quality         ; Internal research culture, methodology
   :compliance               ; Regulatory + funder requirements
   :operational-efficiency   ; Cost reduction, process improvement
   :civic-engagement         ; Local/regional impact, community
   :education-quality])      ; Teaching infrastructure, student outcomes

;; ============================================================
;; Reach facets (closes Sorry 1)
;; ============================================================

(def topic-facets
  "Training topics actually delivered or deliverable. Drawn from ORP training
   schema (https://www.ukrn.org/training-schema/) plus WP02/WP09 indicator areas.
   The simulation operates on (topic × audience) cells as native unit."
  [:preregistration
   :fair-data
   :open-code
   :credit-taxonomy
   :open-access
   :open-peer-review
   :reproducibility-methods
   :qualitative-methods])

(def audience-communities
  "Audience-community split. Coarse three-way; can be refined as data permits."
  [:stem :ahss :mixed])

(defn empty-facet-vector
  "Returns a fresh facet vector: map of [topic audience] → {:reach 0.0 :uptake 0.0}."
  []
  (into {} (for [t topic-facets a audience-communities]
             [[t a] {:reach 0.0 :uptake 0.0}])))

(defn aggregate-reach
  "Aggregate reach across a facet vector (interpretively-defensible only
   when needed; per facet-before-aggregating the primary unit is the facet)."
  [facet-vec]
  (reduce + 0.0 (map :reach (vals facet-vec))))

;; ============================================================
;; Institutional population (anonymised; closes part of D-A5)
;; ============================================================
;;
;; Three reach bands derived from corrected ORP reachability per
;; reachability_corrected_from_orp_survey.md. Tags H1-H6 / M1-M4 / T1-T6 are
;; ranked by reach within band (descending). Reachability values are real
;; numerical inputs but institution identities are not surfaced in this code
;; or any downstream output.

(def institutions
  "16 institutions. Reachability values from
   /home/joe/npt/working-paper/reachability_corrected_from_orp_survey.md."
  [{:tag "H1" :band :high   :reach 0.2040}
   {:tag "H2" :band :high   :reach 0.0958}
   {:tag "H3" :band :high   :reach 0.0929}
   {:tag "H4" :band :high   :reach 0.0800}
   {:tag "H5" :band :high   :reach 0.0760}
   {:tag "H6" :band :high   :reach 0.0619}
   {:tag "M1" :band :middle :reach 0.0447}
   {:tag "M2" :band :middle :reach 0.0374}
   {:tag "M3" :band :middle :reach 0.0325}
   {:tag "M4" :band :middle :reach 0.0262}
   {:tag "T1" :band :thin   :reach 0.0146}
   {:tag "T2" :band :thin   :reach 0.0124}
   {:tag "T3" :band :thin   :reach 0.0112}
   {:tag "T4" :band :thin   :reach 0.0024}
   {:tag "T5" :band :thin   :reach 0.0019}
   {:tag "T6" :band :thin   :reach 0.0007}])

(def band-d-ranges
  "Mapping band → starting D range. Identical to ukrn_reachability_landscape.clj."
  {:high   [0.55 0.85]
   :middle [0.30 0.55]
   :thin   [0.05 0.30]})

(defn d-from-band-rank
  "Place an institution within its band's D range by descending reach rank.
   Highest reach in band → top of range; lowest → bottom."
  [{:keys [band] :as inst} all-institutions]
  (let [[d-lo d-hi] (band-d-ranges band)
        same-band (filter #(= band (:band %)) all-institutions)
        n (count same-band)
        rank (.indexOf (vec (sort-by :reach > same-band)) inst)
        position (if (= n 1) 0.5 (/ rank (dec n)))]
    (+ d-lo (* (- d-hi d-lo) (- 1.0 position)))))

;; ============================================================
;; Per-institution priority vector (cross-cutting concern)
;; ============================================================

(def DEFAULT-PRIORITY-WEIGHT
  "Placeholder weight per priority while public-roadmap-derived priorities
   remain partial. 0.5 = neutral. Sector-driven priorities can be flagged :unknown."
  0.5)

(defn default-priority-vector
  "Returns a uniform priority vector. Replaced per institution when public
   roadmap data is available. Sector-driven priorities marked :unknown until
   REF / UKRI documents land."
  []
  (zipmap priority-categories (repeat DEFAULT-PRIORITY-WEIGHT)))

(def example-priority-vector-roadmap-2030
  "Example: priority vector derived from a published institutional roadmap
   (Brookes Roadmap 2030). Provided as illustration of how locally-specific
   priorities populate the vector when visible. Not assigned to any actual
   institution in the simulation by default."
  {:education-quality 0.85    ; Educational Excellence pillar
   :research-quality 0.70     ; Understand and build research strengths
   :commercialisation 0.75    ; Diversified portfolio + income generation
   :reputation 0.60           ; Strength of educational identity, global brand
   :civic-engagement 0.65     ; Strengthen civic and regional connections
   :operational-efficiency 0.70 ; Financial sustainability pillar
   :ref-readiness :unknown     ; sector-driven; awaits REF docs
   :compliance 0.50})         ; baseline weight

;; ============================================================
;; Per-institution budget
;; ============================================================

(def DEFAULT-BUDGET 100.0)

(def DEFAULT-BELIEF-VARIANCE
  "Initial wide prior variance for the v3 per-institution AIF belief state."
  0.04)

(def DEFAULT-OBS-PRECISION-D
  "Default predictive-coding observation precision for the D coordinate.
   Settled by reference to D3 in tech_note_v12_v3_runner_aif_completion.md."
  1.0)

(def DEFAULT-OBS-PRECISION-A
  "Default predictive-coding observation precision for the A coordinate.
   Settled by reference to D3 in tech_note_v12_v3_runner_aif_completion.md."
  1.0)

(def DEFAULT-LEARNING-RATE
  "Default predictive-coding learning rate alpha for belief updates.
   Settled by reference to D3 in tech_note_v12_v3_runner_aif_completion.md."
  0.4)

(def DEFAULT-SENSOR-VARIANCE
  "Default sensor variance sigma^2 for the observation model.
   Settled by D2 Option 2 in tech_note_v12_v3_runner_aif_completion.md."
  0.02)

(defn initial-belief-state
  "Initial v3 AIF belief state for one institution.
   mean-D / mean-A start at the deterministic tick-0 coordinates; variances
   start wide and are updated in HO-02."
  [starting-D starting-A]
  {:mean-D (double starting-D)
   :mean-A (double starting-A)
   :var-D DEFAULT-BELIEF-VARIANCE
   :var-A DEFAULT-BELIEF-VARIANCE})
(def BUDGET-REPLENISH-CYCLE
  "Ticks between budget replenishments. 4 = annual."
  4)
(def ENGAGEMENT-COST-PER-TICK
  "Cost in budget units per tick of active engagement with UKRN-S."
  8.0)
(def DEFAULT-REPLENISH-AMOUNT 40.0)

;; ============================================================
;; Institutional abilities schema (closes Sorry 3)
;; ============================================================
;;
;; Five capabilities, drawn from v9 §3 institutional-condition signals.
;; Each is an entity that can come online (per institution per tick) and
;; persist; the simulation tracks state per institution per capability.

(declare capability-by-id)

(def institutional-capabilities
  [{:id :role-ownership-or
    :description "Named institutional role with explicit responsibility for open research."
    :entry-conditions {:institutional-decision true :allocated-fte 0.1}
    :depth-gradient :scaled-1-3   ; 0=no role, 1=role exists, 2=role+budget, 3=role+team
    :observable-signs ["job description" "committee membership" "institutional contact list"]
    :priority-tags #{:research-quality :compliance}}
   {:id :in-flight-eval-loops-inst
    :description "Local evaluation loops feeding back into local practice."
    :entry-conditions {:institutional-process true :data-culture true}
    :depth-gradient :binary
    :observable-signs ["evaluation reports" "service-change tracebacks"]
    :priority-tags #{:research-quality :education-quality}}
   {:id :pro-services-coordination
    :description "Coordination across professional services for open research."
    :entry-conditions {:cross-team-agreement true :senior-sponsorship true}
    :depth-gradient :scaled-1-3
    :observable-signs ["joint-team outputs" "coordinated calendar"]
    :priority-tags #{:operational-efficiency :research-quality}}
   {:id :leadership-support
    :description "Senior leadership visibly endorsing open-research priorities."
    :entry-conditions {:strategy-doc-inclusion true :named-senior-sponsor true}
    :depth-gradient :binary
    :observable-signs ["strategy text" "public statements"]
    :priority-tags #{:reputation :research-quality}}
   {:id :reward-recognition
    :description "Open research counted in promotion / appraisal / reward."
    :entry-conditions {:policy-update true :evidence-of-operation true}
    :depth-gradient :scaled-1-3
    :observable-signs ["promotion criteria" "PDR templates" "reward case studies"]
    :priority-tags #{:research-quality :reputation}}])

(defn empty-inst-capability-state
  "Per-institution capability state: map of capability id → depth (0 = not online)."
  []
  (into {} (for [c institutional-capabilities] [(:id c) 0])))

;; ============================================================
;; Institutional Lead per-tick signal
;; ============================================================
;;
;; Handoff 1.1 adds a structured Institutional Leads signal to each
;; institution-state. The signal is emitted on three channels:
;; - :to-tm        delivery scheduling context (capacity / attendance)
;; - :to-evaluator local evaluation evidence
;; - :to-convener  sector-facing posture (REF / RDM / coordination context)
;;
;; Projection rules are table-driven so later rounds can retune weights
;; without changing the projector's code path. Every rule is a weighted mean
;; over existing 0..1 channels:
;; - NPT factors are already on [0,1]
;; - institutional capability depths are normalised by their declared
;;   depth gradient (:binary => 1.0, :scaled-1-3 => 3.0)
;; - priority weights contribute when numeric (:unknown is treated as 0.0)
;; - ext-state booleans become 0.0 / 1.0 contextual gates
;; - engagement-status can contribute an explicit scalar if a rule wants it
;;
;; The intent is not to settle the perfect IL semantics in code here; it is to
;; expose a stable, tunable shape that downstream handoffs (1.2+) can route
;; and aggregate.

(defn- capability-depth-max
  "Maximum depth for a capability spec's declared depth gradient."
  [{:keys [depth-gradient]}]
  (case depth-gradient
    :binary 1.0
    :scaled-1-3 3.0
    :scaled-1-5 5.0
    1.0))

(defn- capability-depth-fraction
  "Normalise a capability depth to [0,1] using its declared depth gradient."
  [cap-id depth]
  (let [spec (capability-by-id cap-id)
        max-depth (capability-depth-max spec)
        d (double (or depth 0.0))]
    (-> (/ d max-depth)
        (max 0.0)
        (min 1.0))))

(def IL-SIGNAL-PROJECTION-RULES
  "Table-driven projection rules for the Institutional Leads per-tick signal.

  Each nested metric entry is a weighted mean over source families:
  {:npt {...} :capabilities {...} :priorities {...} :ext-state {...}
   :engagement-status {...}}"
  {:to-tm
   {:local-capacity
    {:npt {:contextual-integ 0.35
           :skill-set-work 0.25
           :interactional-work 0.20
           :legitimation 0.20}
     :capabilities {:role-ownership-or 0.45
                    :pro-services-coordination 0.35
                    :leadership-support 0.20}}
    :attendance-signal
    {:npt {:initiation 0.25
           :activation 0.25
           :enrolment 0.20
           :internalisation 0.15
           :communal-spec 0.15}
     :capabilities {:leadership-support 0.40
                    :role-ownership-or 0.35
                    :reward-recognition 0.25}
     :engagement-status {:active 1.0
                         :paused 0.4
                         :truncated 0.0}}
    :delivery-readiness
    {:npt {:interactional-work 0.25
           :skill-set-work 0.25
           :contextual-integ 0.25
           :legitimation 0.25}
     :capabilities {:role-ownership-or 0.40
                    :pro-services-coordination 0.40
                    :leadership-support 0.20}}}

   :to-evaluator
   {:local-evidence-readiness
    {:npt {:systematisation 0.35
           :communal-appraisal 0.25
           :individual-appraisal 0.20
           :reconfiguration 0.20}
     :capabilities {:in-flight-eval-loops-inst 0.60
                    :reward-recognition 0.40}}
    :practice-observability
    {:npt {:systematisation 0.30
           :communal-appraisal 0.30
           :individual-appraisal 0.25
           :interactional-work 0.15}
     :capabilities {:in-flight-eval-loops-inst 0.40
                    :pro-services-coordination 0.35
                    :role-ownership-or 0.25}}
    :evaluation-loop-depth
    {:capabilities {:in-flight-eval-loops-inst 1.0}}}

   :to-convener
   {:ref-posture
    {:priorities {:ref-readiness 0.50
                  :research-quality 0.30
                  :reputation 0.20}
     :capabilities {:leadership-support 0.35
                    :reward-recognition 0.35
                    :role-ownership-or 0.30}
     :ext-state {:ukri-ref-docs-available 0.40}}
    :rdm-ref-context
    {:npt {:systematisation 0.25
           :contextual-integ 0.25
           :relational-integ 0.20
           :reconfiguration 0.15
           :communal-appraisal 0.15}
     :capabilities {:pro-services-coordination 0.45
                    :in-flight-eval-loops-inst 0.30
                    :reward-recognition 0.25}
     :ext-state {:indicators-substrate-mature 0.20}}
    :sector-alignment
    {:priorities {:ref-readiness 0.40
                  :reputation 0.30
                  :compliance 0.30}
     :capabilities {:leadership-support 0.35
                    :pro-services-coordination 0.25
                    :reward-recognition 0.20
                    :role-ownership-or 0.20}
     :ext-state {:ukri-ref-docs-available 0.25
                 :indicators-substrate-mature 0.25}}}})

(defn- weighted-rule-score
  "Evaluate one IL-signal rule against an institution-state and ext-state."
  [inst-state ext-state {:keys [npt capabilities priorities engagement-status]
                         :as rule}]
  (let [inst-caps (:inst-capabilities inst-state)
        inst-priorities (:priorities inst-state)
        active-status (:engagement-status inst-state)
        ext-rules (:ext-state rule)
        weighted-values
        (concat
         (for [[k w] npt]
           [w (double (get inst-state k 0.0))])
         (for [[k w] capabilities]
           [w (capability-depth-fraction k (get inst-caps k 0))])
         (for [[k w] priorities
               :let [v (get inst-priorities k 0.0)]
               :when (number? v)]
           [w (double v)])
         (for [[status value] engagement-status
               :when (= status active-status)]
           [1.0 (double value)])
         (for [[k w] ext-rules]
           [w (if (boolean (get ext-state k false)) 1.0 0.0)]))
        total-weight (reduce + 0.0 (map first weighted-values))]
    (if (pos? total-weight)
      (-> (/ (reduce + 0.0 (map (fn [[w v]] (* w v)) weighted-values))
             total-weight)
          (max 0.0)
          (min 1.0))
      0.0)))

(def ^:private il-survey-blend-paths
  [[:to-tm :local-capacity]
   [:to-tm :delivery-readiness]
   [:to-evaluator :local-evidence-readiness]
   [:to-evaluator :practice-observability]
   [:to-evaluator :evaluation-loop-depth]])

(defn- synthetic-il-signal-from-state
  [inst-state ext-state]
  {:to-tm {:local-capacity
           (weighted-rule-score inst-state ext-state
                                (get-in IL-SIGNAL-PROJECTION-RULES
                                        [:to-tm :local-capacity]))
           :attendance-signal
           (weighted-rule-score inst-state ext-state
                                (get-in IL-SIGNAL-PROJECTION-RULES
                                        [:to-tm :attendance-signal]))
           :delivery-readiness
           (weighted-rule-score inst-state ext-state
                                (get-in IL-SIGNAL-PROJECTION-RULES
                                        [:to-tm :delivery-readiness]))
           :engagement-status (:engagement-status inst-state)}
   :to-evaluator {:local-evidence-readiness
                  (weighted-rule-score inst-state ext-state
                                       (get-in IL-SIGNAL-PROJECTION-RULES
                                               [:to-evaluator :local-evidence-readiness]))
                  :practice-observability
                  (weighted-rule-score inst-state ext-state
                                       (get-in IL-SIGNAL-PROJECTION-RULES
                                               [:to-evaluator :practice-observability]))
                  :evaluation-loop-depth
                  (weighted-rule-score inst-state ext-state
                                       (get-in IL-SIGNAL-PROJECTION-RULES
                                               [:to-evaluator :evaluation-loop-depth]))}
   :to-convener {:ref-posture
                 (weighted-rule-score inst-state ext-state
                                      (get-in IL-SIGNAL-PROJECTION-RULES
                                              [:to-convener :ref-posture]))
                 :rdm-ref-context
                 (weighted-rule-score inst-state ext-state
                                      (get-in IL-SIGNAL-PROJECTION-RULES
                                              [:to-convener :rdm-ref-context]))
                 :sector-alignment
                 (weighted-rule-score inst-state ext-state
                                      (get-in IL-SIGNAL-PROJECTION-RULES
                                              [:to-convener :sector-alignment]))
                 :ukri-ref-docs-available? (boolean (:ukri-ref-docs-available ext-state))
                 :indicators-substrate-mature? (boolean (:indicators-substrate-mature ext-state))}})

(defn- current-survey-priors
  [ext-state]
  (or (:survey-priors ext-state)
      @assumptions-v4-survey))

(defn- lookup-survey-prior
  [survey-priors inst-name path]
  (let [missing ::missing
        inst-entry (get-in survey-priors [:per-institution inst-name])
        override (get-in inst-entry (into [:il-signal-overrides] path) missing)
        future-override (get-in inst-entry (into [:overrides] path) missing)
        sector (get-in survey-priors (into [:sector :il-signal-priors] path) missing)]
    (cond
      (not= override missing) override
      (not= future-override missing) future-override
      (not= sector missing) sector
      :else missing)))

(defn- blend-survey-value
  [synthetic survey observation-precision]
  (-> (+ (* (double observation-precision) (double survey))
         (* (- 1.0 (double observation-precision)) (double synthetic)))
      (max 0.0)
      (min 1.0)))

(defn- blend-il-signal-with-survey
  [synthetic inst-state ext-state]
  (let [survey-priors (current-survey-priors ext-state)
        inst-name (:institution-name inst-state)
        observation-precision (double
                               (get-in survey-priors
                                       [:per-institution inst-name :observation-precision]
                                       0.0))]
    (reduce
     (fn [signal path]
       (let [survey-value (lookup-survey-prior survey-priors inst-name path)]
         (if (number? survey-value)
           (assoc-in signal path
                     (blend-survey-value (get-in signal path)
                                         survey-value
                                         observation-precision))
           signal)))
     synthetic
     il-survey-blend-paths)))

(defn il-signal-from-state
  "Project an institution-state into the structured Institutional Leads signal.
   The survey overlay is opt-in via ext-state :use-survey-priors?. When the
   flag is absent or false, the handoff 1.1 synthetic projection is returned
   bit-for-bit."
  ([inst-state] (il-signal-from-state inst-state {}))
  ([inst-state ext-state]
   (let [synthetic (synthetic-il-signal-from-state inst-state ext-state)]
     (if (:use-survey-priors? ext-state)
       (blend-il-signal-with-survey synthetic inst-state ext-state)
       synthetic))))

;; ============================================================
;; UKRN-S abilities schema (closes Sorry 2.1)
;; ============================================================
;;
;; Ten capabilities. Sketched in DERIVE; refinement during VERIFY accretes
;; here. Each carries dependencies, value-proposition profile (which
;; institutional priorities it serves), entry conditions, depth gradient.

(def ukrns-capabilities
  [{:id :training-delivery
    :description "Sustained training-product delivery at network scale."
    :entry-conditions {:tm-fte 1.0 :existing-t3-cohort true}
    :depth-gradient :scaled-1-5
    :dependencies #{}
    :priority-profile {:education-quality 0.8 :research-quality 0.4
                       :compliance 0.3}
    :cost {:setup 20 :maintenance-per-tick 4}}
   {:id :cross-institutional-analysis
    :description "Aggregating evidence across institutions for comparative findings."
    :entry-conditions {:evaluator-fte 0.5 :data-handoff-channel true}
    :depth-gradient :scaled-1-5
    :dependencies #{:training-delivery}
    :priority-profile {:ref-readiness 0.7 :research-quality 0.6
                       :reputation 0.4}
    :cost {:setup 15 :maintenance-per-tick 3}}
   {:id :sector-translation
    :description "Converting analytical findings into sector-facing commitments."
    :entry-conditions {:convener-fte 0.3 :osmi-uuk-access true}
    :depth-gradient :binary
    :dependencies #{:cross-institutional-analysis}
    :priority-profile {:reputation 0.8 :ref-readiness 0.5
                       :commercialisation 0.4}
    :cost {:setup 10 :maintenance-per-tick 2}}
   {:id :pattern-induction
    :description "Inducing patterns from qualitative + quantitative evidence."
    :entry-conditions {:researcher-advisor :consultancy-bandwidth}
    :depth-gradient :scaled-1-5
    :dependencies #{:cross-institutional-analysis}
    :priority-profile {:research-quality 0.7 :reputation 0.3}
    :cost {:setup 12 :maintenance-per-tick 2}}
   {:id :verification-harness
    :description "Multi-seed simulation + tautology audit infrastructure."
    :entry-conditions {:researcher-advisor :consultancy-bandwidth
                       :simulation-maintained true}
    :depth-gradient :binary
    :dependencies #{:pattern-induction}
    :priority-profile {:research-quality 0.6 :compliance 0.4}
    :cost {:setup 25 :maintenance-per-tick 3}}
   {:id :in-flight-eval-loops-ukrns
    :description "Evidence flowing back into design while work is happening."
    :entry-conditions {:cross-inst-analysis-online-quarters 3}
    :depth-gradient :scaled-1-5
    :dependencies #{:cross-institutional-analysis}
    :priority-profile {:research-quality 0.7 :education-quality 0.5}
    :cost {:setup 8 :maintenance-per-tick 2}}
   {:id :osmi-uuk-relationships
    :description "Sustained sector-level partnerships."
    :entry-conditions {:sector-translation-online-quarters 4}
    :depth-gradient :scaled-1-5
    :dependencies #{:sector-translation}
    :priority-profile {:reputation 0.9 :ref-readiness 0.6}
    :cost {:setup 15 :maintenance-per-tick 3}}
   {:id :indicators-track-operationalisation
    :description "WP09 pilots scaled to per-institution monitoring."
    :entry-conditions {:indicators-substrate-mature true}
    :depth-gradient :scaled-1-5
    :dependencies #{:cross-institutional-analysis :osmi-uuk-relationships}
    :priority-profile {:ref-readiness 0.8 :commercialisation 0.5
                       :research-quality 0.5}
    :cost {:setup 30 :maintenance-per-tick 5}}
   {:id :topic-faceted-specialism
    :description "Recognised expertise in a specific topic-audience facet."
    :entry-conditions {:tm-fte 1.0 :researcher-advisor :consultancy-bandwidth
                       :facet-uptake-evidence true}
    :depth-gradient :binary
    :dependencies #{:pattern-induction}
    :priority-profile {:commercialisation 0.7 :reputation 0.6
                       :research-quality 0.5}
    :cost {:setup 18 :maintenance-per-tick 3}}
   {:id :ref-cycle-alignment
    :description "Translating offerings to current REF assessment expectations."
    :entry-conditions {:ukri-ref-docs-available true
                       :convener-co-authorship true
                       :researcher-advisor-co-authorship true}
    :depth-gradient :binary
   :dependencies #{:sector-translation :cross-institutional-analysis}
   :priority-profile {:ref-readiness 0.95}
    :cost {:setup 20 :maintenance-per-tick 4}}
   {:id :r-a-attention
    :description "Meta-monitor-driven permission to revisit priors on the next tick."
    :entry-conditions {}
    :depth-gradient :binary
    :dependencies #{}
    :priority-profile {}
    :activation-mode :meta-monitor
    :cost {:setup 0 :maintenance-per-tick 0}}])

(defn empty-ukrns-capability-state
  "UKRN-S capability state: map of capability id → depth (0 = not online)."
  []
  (into {} (for [c ukrns-capabilities] [(:id c) 0])))

(defn capability-by-id
  "Lookup a capability spec (institutional or UKRN-S) by id."
  [id]
  (or (first (filter #(= id (:id %)) ukrns-capabilities))
      (first (filter #(= id (:id %)) institutional-capabilities))))

;; ============================================================
;; Competitor coverage table
;; ============================================================
;;
;; Two competitor clusters (research-development; consultancy) with categorical
;; coverage per priority. Used by the willingness-to-pay path integral to
;; compute competitor-gap scores.

(def competitor-clusters
  {:research-development
   {:providers ["Vitae" "ARMA" "in-house-provision" "OU-RED-Fund"
                "Digital-Research-Academy" "NCCPE" "Epigeum" "SpringerNature"]
    :coverage {:education-quality 0.7
               :research-quality 0.5
               :compliance 0.4
               :ref-readiness 0.3
               :commercialisation 0.2
               :reputation 0.3
               :operational-efficiency 0.4
               :civic-engagement 0.3}
    :note "In-house-provision is often the most acute competitor; institutions default to internal trainers when available and credible."}
   :consultancy
   {:providers ["Research-Consulting" "Shift-Insight" "Information-Power"
                "MoreBrains" "Evidence-to-Action" "Hadfield-Consultants"]
    :coverage {:reputation 0.6
               :commercialisation 0.7
               :ref-readiness 0.5
               :operational-efficiency 0.5
               :research-quality 0.4
               :education-quality 0.2
               :compliance 0.4
               :civic-engagement 0.3}
    :note "Consultancy competitors typically have stronger commercial track records and existing client relationships than UKRN-S."}})

(defn competitor-coverage-for
  "Compute aggregate competitor coverage for a given priority category."
  [priority]
  (let [coverages (for [[_ cluster] competitor-clusters]
                    (get-in cluster [:coverage priority] 0.0))]
    ;; Take max — if any competitor cluster covers it, that's the alternative
    ;; the institution will compare UKRN-S against.
    (apply max 0.0 coverages)))

;; ============================================================
;; NPT factor synthesis from target (D, A)
;; ============================================================
;;
;; Per ukrn_synth_landscape's npt-from-DA: invert pattern-strength to find a
;; uniform NPT-factor value that yields a target D (or A). Used to populate
;; institutions with NPT factors consistent with their band-derived D and a
;; default A (uniform 0.5 placeholder until indicators-track lands per Sorry 6).

(def D-ONLY-FACTORS
  #{:communal-spec :individual-spec :internalisation :differentiation
    :skill-set-work})

(def A-ONLY-FACTORS
  #{:relational-integ :activation :enrolment
    :systematisation :communal-appraisal
    :individual-appraisal :reconfiguration})

(def SHARED-FACTORS
  ;; v11 correction: interactional-work moved from D-ONLY to SHARED.
  ;; The realised-D and realised-A computations both consume it (PI on D-side,
  ;; SM on A-side); npt-from-DA now pins it by min(u_D, u_A) consistent with
  ;; that genuinely cross-axis role.
  #{:contextual-integ :legitimation :interactional-work})

(defn invert-pattern-strength
  "Solve 0.3 u^2 - 1.3 u + target = 0 for u in [0, 1].
   pattern-strength(u) = 1.3u - 0.3u^2 when all factors are u."
  [target]
  (let [disc (- 1.69 (* 1.2 target))]
    (if (neg? disc) 1.0
        (max 0.01 (min 1.0 (/ (- 1.3 (Math/sqrt disc)) 0.6))))))

(defn npt-from-DA
  "Build an NPT factor map producing approximately the target (D, A)."
  [target-D target-A]
  (let [u-D (invert-pattern-strength target-D)
        u-A (invert-pattern-strength target-A)
        u-shared (min u-D u-A)]
    (into {}
          (concat
           (for [f D-ONLY-FACTORS] [f u-D])
           (for [f A-ONLY-FACTORS] [f u-A])
           (for [f SHARED-FACTORS] [f u-shared])))))

;; ============================================================
;; Operational-mode partition (v11; four-cell)
;; ============================================================
;;
;; Restores companion-paper polarity for Absorbed and adds Latent for the
;; v10a-sense (low D, high A) cell that the prose introduced. The default
;; threshold (0.5) matches the existing :multiplied? predicate in
;; ukrn_v2_engagement.clj — this just extends the classification to all four
;; cells of the (D, A) plane rather than collapsing the non-Multiplied
;; complement into a single category.
;;
;; Multiplied : D ≥ θ AND A ≥ θ — both axes present at meaningful scale.
;; Absorbed   : D ≥ θ AND A < θ — delivery happens but no institutional
;;              architecture absorbs it; trainer effort fragile (companion
;;              paper, draft_paper.md:256).
;; Latent     : D < θ AND A ≥ θ — institutional readiness without enough
;;              delivery to act on; capacity awaiting realisation.
;; Mismatch   : D < θ AND A < θ — neither axis present.

(def MODE-THRESHOLD
  "Default cutoff for operational-mode classification on each axis. Sensitivity
   to ±0.1 perturbation is reported alongside cell counts."
  0.5)

(defn mode-of
  "Classify an institution by its (D, A) coordinates into one of four cells."
  ([d a] (mode-of d a MODE-THRESHOLD))
  ([d a theta]
   (cond
     (and (>= d theta) (>= a theta)) :multiplied
     (and (>= d theta) (<  a theta)) :absorbed
     (and (<  d theta) (>= a theta)) :latent
     :else                            :mismatch)))

(def MODE-CELLS
  [:multiplied :absorbed :latent :mismatch])

(def MODE-LABELS
  {:multiplied "Multiplied"
   :absorbed   "Absorbed"
   :latent     "Latent"
   :mismatch   "Mismatch"})

;; ============================================================
;; Per-institution full state vector
;; ============================================================

(def DEFAULT-STARTING-A
  "Placeholder uniform starting A — used only by the legacy band-derived
   population path. The empirical-prior path (default in v11) draws starting
   A heterogeneously from T3 transcript evidence."
  0.5)

(defn realised-da-from-npt
  "Compute realised (D, A) from a complete NPT factor map using the same
   pattern-strength formulas as the simulation's runtime base/d-and-a.
   Centralised here so make-institution-state and any empirical-prior
   builder use the same projection."
  [npt]
  (let [ca (+ (get npt :communal-spec 0.4)
              (* (- 1.0 (get npt :communal-spec 0.4)) 0.3
                 (/ (+ (get npt :individual-spec 0.4)
                       (get npt :internalisation 0.4)
                       (get npt :differentiation 0.4))
                    3.0)))
        pi (let [g (Math/sqrt (* (get npt :contextual-integ 0.4)
                                 (get npt :skill-set-work 0.4)))]
             (+ g (* (- 1.0 g) 0.3
                     (/ (+ (get npt :interactional-work 0.4)
                           (get npt :legitimation 0.4))
                        2.0))))
        sm (let [g (Math/sqrt (* (get npt :relational-integ 0.4)
                                 (get npt :contextual-integ 0.4)))]
             (+ g (* (- 1.0 g) 0.3
                     (/ (+ (get npt :enrolment 0.4)
                           (get npt :activation 0.4)
                           (get npt :interactional-work 0.4))
                        3.0))))
        cp (let [g (Math/pow (* (get npt :activation 0.4)
                                (get npt :enrolment 0.4)
                                (get npt :relational-integ 0.4))
                             (/ 1.0 3.0))]
             (+ g (* (- 1.0 g) 0.3
                     (/ (+ (get npt :legitimation 0.4)
                           (get npt :communal-appraisal 0.4))
                        2.0))))
        vi (let [g (Math/sqrt (* (get npt :systematisation 0.4)
                                 (get npt :communal-appraisal 0.4)))]
             (+ g (* (- 1.0 g) 0.3
                     (/ (+ (get npt :individual-appraisal 0.4)
                           (get npt :reconfiguration 0.4)
                           (get npt :relational-integ 0.4))
                        3.0))))]
    [(/ (+ ca pi) 2.0) (/ (+ sm cp vi) 3.0)]))

(defn institution-state-from-npt
  "Construct a per-institution state vector from a fully populated NPT factor
   map plus identification fields. v3 path: starting-D from t1-to-d(t1-cumulative),
   starting-A from realised-a-from-npt. T1 cumulative and quarterly baseline
   are carried as state so dynamics.clj can accumulate T1 per tick.

   ident keys: :tag, :band, :reach, :observed-mode, :description,
               :institution-name, :t1-cumulative, :t1-quarterly-baseline."
  [{:keys [tag band reach observed-mode description
           institution-name t1-cumulative t1-quarterly-baseline]
    :as _ident}
   npt]
  (let [t1-0 (or t1-cumulative 0.0)
        baseline-rate (or t1-quarterly-baseline 0.0)
        starting-D (t1-to-d t1-0)
        starting-A (realised-a-from-npt npt)
        state (merge
               npt
               {:tag tag
                :band band
                :reach reach
                :observed-mode observed-mode      ; companion-paper qualitative tag if known, else nil
                :description description          ; brief textual description if known, else nil
                :institution-name institution-name
                :t1-cumulative (double t1-0)
                :t1-cumulative-at-tick0 (double t1-0)  ; immutable; used to compute per-institution saturation ceiling
                :t1-quarterly-baseline (double baseline-rate)
                :starting-D starting-D
                :starting-A starting-A
                :current-D starting-D
                :current-A starting-A
                :mu (initial-belief-state starting-D starting-A)
                :target-D nil
                :target-A nil
                :facets (empty-facet-vector)
                :priorities (default-priority-vector)
                :inst-capabilities (empty-inst-capability-state)
                :budget DEFAULT-BUDGET
                :engagement-status :active
                :integrated-value 0
                :truncation-tick nil
                :truncation-cause nil
                :mode-history [(t1-mode-of starting-D starting-A)]})]
    (assoc state :il-signal (il-signal-from-state state))))

(defn make-institution-state
  "Constructs the full state vector for one institution at tick 0 via the
   legacy band-derived path: target D from the institution's reach band,
   target A pinned to DEFAULT-STARTING-A, NPT factors synthesised by
   npt-from-DA. v10a-era reproducibility — preserved for sensitivity sweeps;
   v11 default population uses the empirical-prior builder below."
  [inst]
  (let [target-D (d-from-band-rank inst institutions)
        target-A DEFAULT-STARTING-A
        npt (npt-from-DA target-D target-A)
        [realised-D realised-A] (realised-da-from-npt npt)
        state (merge
               npt
               {:tag (:tag inst)
                :band (:band inst)
                :reach (:reach inst)
                :observed-mode nil
                :description nil
                :starting-D realised-D
                :starting-A realised-A
                :current-D realised-D
                :current-A realised-A
                :mu (initial-belief-state realised-D realised-A)
                :target-D target-D
                :target-A target-A
                :facets (empty-facet-vector)
                :priorities (default-priority-vector)
                :inst-capabilities (empty-inst-capability-state)
                :budget DEFAULT-BUDGET
                :engagement-status :active
                :integrated-value 0
                :truncation-tick nil
                :truncation-cause nil
                :mode-history [(mode-of realised-D realised-A)]})]
    (assoc state :il-signal (il-signal-from-state state))))

(defn make-population
  "Initial population state — legacy band-derived path. Vector of
   per-institution states + UKRN-S capability state + competitor table
   reference. v11 default uses make-population-empirical."
  ([] (make-population institutions))
  ([insts]
   {:tick 0
    :institution-states (mapv make-institution-state insts)
    :ukrns-capabilities (empty-ukrns-capability-state)
    :ukrns-capability-onboarding-history []  ; vector of [tick capability-id] pairs
    :competitor-table competitor-clusters}))

;; ============================================================
;; Empirical-prior population (v11; T3 transcript-anchored)
;; ============================================================
;;
;; Source: assumptions-v2.edn. Ten T3 trainer profiles scored on the 16 NPT
;; factors using a five-point qualitative rubric (++=0.9 / +=0.7 / ±=0.4 /
;; -=0.2 / --=0.05) derived from focus-group transcripts. Each profile carries
;; an :observed-mode tag from the qualitative analysis.
;;
;; Important caveat: the geometric (D, A) cell computed from these NPT scores
;; does not reproduce the qualitative :observed-mode for every profile. The
;; companion paper's Absorbed mode is a fragility judgement (will the
;; practice outlast the trainer?) that depends on contextual textual cues —
;; "fragmented coordination", "no unified structure", "discovered CoP late" —
;; which an axis-summary projection like (D, A) under-determines. Most of the
;; observed-Absorbed profiles compute as Multiplied or Latent. We surface the
;; geometric/qualitative gap rather than reformulating the projection to
;; force agreement.

(def empirical-profiles
  "Ten T3 trainer profiles from focus-group transcript scoring. Mirrors
   assumptions-v2.edn :institutions exactly."
  [{:tag "FG1-P1"  :observed-mode :multiplied
    :description "Clinical academic/trainer. Colleagues, existing teaching structures, co-delivery."
    :npt {:differentiation 0.7   :communal-spec 0.7   :individual-spec 0.7   :internalisation 0.7
          :initiation 0.7        :enrolment 0.7       :legitimation 0.7      :activation 0.9
          :interactional-work 0.9 :relational-integ 0.7 :skill-set-work 0.7  :contextual-integ 0.9
          :systematisation 0.4   :communal-appraisal 0.7 :individual-appraisal 0.7 :reconfiguration 0.7}}
   {:tag "FG1-P2"  :observed-mode :absorbed
    :description "Academic with teaching background. Discovered CoP late, materials as enabler."
    :npt {:differentiation 0.4   :communal-spec 0.7   :individual-spec 0.7   :internalisation 0.7
          :initiation 0.7        :enrolment 0.4       :legitimation 0.7      :activation 0.7
          :interactional-work 0.7 :relational-integ 0.4 :skill-set-work 0.7  :contextual-integ 0.7
          :systematisation 0.4   :communal-appraisal 0.4 :individual-appraisal 0.7 :reconfiguration 0.4}}
   {:tag "FG2A-P1" :observed-mode :absorbed
    :description "Physics lecturer. Box-tick to genuine engagement, discussion format, OR network."
    :npt {:differentiation 0.4   :communal-spec 0.2   :individual-spec 0.4   :internalisation 0.4
          :initiation 0.4        :enrolment 0.7       :legitimation 0.7      :activation 0.7
          :interactional-work 0.7 :relational-integ 0.7 :skill-set-work 0.4  :contextual-integ 0.7
          :systematisation 0.4   :communal-appraisal 0.2 :individual-appraisal 0.4 :reconfiguration 0.4}}
   {:tag "FG2A-P2" :observed-mode :absorbed
    :description "Researcher at pro-OS centre. Local success BUT programme deeply fragmented."
    :npt {:differentiation 0.2   :communal-spec 0.05  :individual-spec 0.2   :internalisation 0.4
          :initiation 0.2        :enrolment 0.4       :legitimation 0.4      :activation 0.2
          :interactional-work 0.2 :relational-integ 0.2 :skill-set-work 0.2  :contextual-integ 0.05
          :systematisation 0.4   :communal-appraisal 0.2 :individual-appraisal 0.2 :reconfiguration 0.2}}
   {:tag "FG2A-P3" :observed-mode :mismatch
    :description "ORCA coordinator. Formal role but capacity-blocked, hasn't delivered."
    :npt {:differentiation 0.4   :communal-spec 0.4   :individual-spec 0.2   :internalisation 0.4
          :initiation 0.2        :enrolment 0.7       :legitimation 0.7      :activation 0.2
          :interactional-work 0.2 :relational-integ 0.4 :skill-set-work 0.2  :contextual-integ 0.2
          :systematisation 0.4   :communal-appraisal 0.2 :individual-appraisal 0.2 :reconfiguration 0.4}}
   {:tag "FG2B-P1" :observed-mode :absorbed
    :description "RSE at massive university. Team debriefs, 30-min online. Fragmented coordination."
    :npt {:differentiation 0.7   :communal-spec 0.4   :individual-spec 0.7   :internalisation 0.7
          :initiation 0.7        :enrolment 0.7       :legitimation 0.4      :activation 0.7
          :interactional-work 0.7 :relational-integ 0.2 :skill-set-work 0.7  :contextual-integ 0.4
          :systematisation 0.4   :communal-appraisal 0.7 :individual-appraisal 0.7 :reconfiguration 0.7}}
   {:tag "FG2B-P2" :observed-mode :absorbed
    :description "Research support. Didn't grasp full programme, bite-size adaptation."
    :npt {:differentiation 0.2   :communal-spec 0.2   :individual-spec 0.4   :internalisation 0.4
          :initiation 0.4        :enrolment 0.7       :legitimation 0.4      :activation 0.4
          :interactional-work 0.7 :relational-integ 0.4 :skill-set-work 0.4  :contextual-integ 0.4
          :systematisation 0.2   :communal-appraisal 0.7 :individual-appraisal 0.2 :reconfiguration 0.4}}
   {:tag "FG3-A"   :observed-mode :mismatch
    :description "Scholarly comms librarian. Solo, institution unsure about OR, new to role."
    :npt {:differentiation 0.4   :communal-spec 0.4   :individual-spec 0.2   :internalisation 0.4
          :initiation 0.4        :enrolment 0.2       :legitimation 0.05     :activation 0.4
          :interactional-work 0.4 :relational-integ 0.05 :skill-set-work 0.4 :contextual-integ 0.05
          :systematisation 0.2   :communal-appraisal 0.2 :individual-appraisal 0.7 :reconfiguration 0.4}}
   {:tag "FG3-B"   :observed-mode :absorbed
    :description "Library team, researcher-facing. Faculty relationships but no unified structure."
    :npt {:differentiation 0.4   :communal-spec 0.4   :individual-spec 0.7   :internalisation 0.7
          :initiation 0.7        :enrolment 0.4       :legitimation 0.7      :activation 0.4
          :interactional-work 0.7 :relational-integ 0.4 :skill-set-work 0.7  :contextual-integ 0.4
          :systematisation 0.7   :communal-appraisal 0.7 :individual-appraisal 0.7 :reconfiguration 0.7}}
   {:tag "FG3-C"   :observed-mode :absorbed
    :description "Research Integrity Office. Programme insider, inter-team meetings, niche topic."
    :npt {:differentiation 0.7   :communal-spec 0.7   :individual-spec 0.7   :internalisation 0.7
          :initiation 0.7        :enrolment 0.7       :legitimation 0.7      :activation 0.4
          :interactional-work 0.4 :relational-integ 0.7 :skill-set-work 0.7  :contextual-integ 0.4
          :systematisation 0.4   :communal-appraisal 0.7 :individual-appraisal 0.4 :reconfiguration 0.7}}])

(def NPT-FACTOR-KEYS
  "Stable order for the 16 NPT factors. Matches the canonical NPT layout."
  [:differentiation :communal-spec :individual-spec :internalisation
   :initiation :enrolment :legitimation :activation
   :interactional-work :relational-integ :skill-set-work :contextual-integ
   :systematisation :communal-appraisal :individual-appraisal :reconfiguration])

(def DEFAULT-N-EMPIRICAL 10)
(def DEFAULT-N-SAMPLED 6)

(defn- make-rng
  "Deterministic Java Random for reproducible bootstrap sampling."
  [seed]
  (java.util.Random. (long seed)))

(defn- gauss [^java.util.Random rng sigma]
  (* sigma (.nextGaussian rng)))

(defn- clip [x lo hi] (max lo (min hi x)))

(defn- bootstrap-profile
  "Sample one synthetic NPT profile by picking a random base profile and
   adding gaussian noise (σ on each factor), clipped to [0.05, 0.95]."
  [^java.util.Random rng base-profiles sigma]
  (let [base (nth base-profiles (.nextInt rng (count base-profiles)))]
    (into {} (for [k NPT-FACTOR-KEYS]
               [k (clip (+ (get-in base [:npt k] 0.4) (gauss rng sigma))
                        0.05 0.95)]))))

(defn band-from-D
  "Assign a reach-band label by starting-D tercile. Used for plotting and
   reporting continuity with v10a's H/M/T scheme even though the empirical
   population is no longer reach-derived."
  [d]
  (cond
    (>= d 0.55) :high
    (>= d 0.35) :middle
    :else       :thin))

(def BAND-PLACEHOLDER-REACH
  "Per-band placeholder reach values. The empirical population isn't
   reach-anchored; these supply something for budget-distribution and
   reporting code that expects a numerical reach."
  {:high 0.06 :middle 0.03 :thin 0.005})

(def empirical-profiles-v3
  "Ten T3 trainer profiles loaded from assumptions-v3.edn — rescored A-side
   NPT, retags applied, T1 anchors attached. The :npt key is the 16-NPT
   factor map; institution-level :t1-cumulative + :t1-quarterly-baseline are
   the D-axis evidence anchor."
  (mapv (fn [inst]
          {:tag (:label inst)
           :id (:id inst)
           :observed-mode (:observed-mode inst)
           :description (:description inst)
           :institution-name (:institution-name inst)
           :t1-cumulative (:t1-cumulative inst)
           :t1-quarterly-baseline (:t1-quarterly-baseline inst)
           :npt (:npt inst)})
        (:institutions assumptions-v3)))

(def synthetic-anchors-v3
  "Six SYN nodes anchored to real un-mapped TSV institutions; their NPT
   factor vectors are bootstrap-sampled from the 10 FG profiles at population
   construction time."
  (get-in assumptions-v3 [:synthetic-population :anchor-institutions]))

(defn build-empirical-population-states
  "Build the per-institution starting states for the empirical population.
   v3 path: 10 T3 profiles loaded from assumptions-v3.edn plus 6 SYN nodes
   each anchored to a real TSV institution (T1 from anchor; NPT bootstrap-
   sampled from the FG profiles)."
  ([] (build-empirical-population-states {:seed 0}))
  ([{:keys [seed n-empirical n-sampled bootstrap-sigma]
     :or {seed (get-in assumptions-v3 [:synthetic-population :seed] 42)
          n-empirical DEFAULT-N-EMPIRICAL
          n-sampled DEFAULT-N-SAMPLED
          bootstrap-sigma (get-in assumptions-v3
                                  [:synthetic-population :npt-noise-sigma]
                                  0.06)}}]
   (let [rng (make-rng seed)
         base (take n-empirical empirical-profiles-v3)
         empirical-states
         (mapv (fn [{:keys [tag id observed-mode description institution-name
                            t1-cumulative t1-quarterly-baseline npt]}]
                 (let [d (t1-to-d (or t1-cumulative 0))
                       band (band-from-D d)]
                   (institution-state-from-npt
                    {:tag tag
                     :id id
                     :band band
                     :reach (get BAND-PLACEHOLDER-REACH band)
                     :observed-mode observed-mode
                     :description description
                     :institution-name institution-name
                     :t1-cumulative t1-cumulative
                     :t1-quarterly-baseline t1-quarterly-baseline}
                    npt)))
               base)
         anchors (take n-sampled synthetic-anchors-v3)
         sampled-states
         (mapv (fn [{:keys [tag institution-name t1-cumulative t1-quarterly-baseline]}]
                 (let [npt (bootstrap-profile rng base bootstrap-sigma)
                       d (t1-to-d (or t1-cumulative 0))
                       band (band-from-D d)]
                   (institution-state-from-npt
                    {:tag (str/upper-case (name tag))
                     :band band
                     :reach (get BAND-PLACEHOLDER-REACH band)
                     :observed-mode :synthetic
                     :description (str "Bootstrap-sampled NPT anchored to "
                                       institution-name " T1 history.")
                     :institution-name institution-name
                     :t1-cumulative t1-cumulative
                     :t1-quarterly-baseline t1-quarterly-baseline}
                    npt)))
               anchors)
         all (vec (concat empirical-states sampled-states))]
     ;; Sort by descending starting-D so the 16 nodes are presented in a stable
     ;; order that resembles the reach-band ordering of the legacy population.
     (vec (reverse (sort-by :starting-D all))))))

(defn make-population-empirical
  "Initial population state — empirical-prior path (v11 default).
   10 T3 trainer profiles + 6 bootstrap-sampled extensions. Optional opts:
     :seed             — RNG seed for the bootstrap (default 0)
     :n-empirical      — how many T3 profiles to include (default 10, max 10)
     :n-sampled        — how many synthetic extensions (default 6)
     :bootstrap-sigma  — gaussian noise on each NPT factor (default 0.06)"
  ([] (make-population-empirical {}))
  ([opts]
   {:tick 0
    :institution-states (build-empirical-population-states opts)
    :ukrns-capabilities (empty-ukrns-capability-state)
    :ukrns-capability-onboarding-history []
    :competitor-table competitor-clusters}))

;; ============================================================
;; Sanity / verification helpers
;; ============================================================

(defn summarise-population
  "Quick text summary of an initial population state."
  [pop]
  (let [n (count (:institution-states pop))
        bands (frequencies (map :band (:institution-states pop)))
        total-reach (reduce + 0.0 (map :reach (:institution-states pop)))
        ukrns-online (count (filter pos? (vals (:ukrns-capabilities pop))))]
    (str "Population: " n " institutions ("
         (str/join ", " (for [[b c] bands] (str c " " (name b))))
         "). Total reach ≈ " (format "%.1f%%" (* 100 total-reach))
         ". UKRN-S capabilities online: " ukrns-online
         "/" (count ukrns-capabilities))))

(defn -main [& _]
  (println "v2 substrate loaded.")
  (println "Time anchor: tick =" (name TICK-INTERVAL) "; horizon =" HORIZON-TICKS "ticks ("
           (* HORIZON-TICKS 0.25) "years).")
  (println "Priority categories:" (count priority-categories))
  (println "Topic facets:" (count topic-facets))
  (println "Audience communities:" (count audience-communities))
  (println "Institutional capabilities:" (count institutional-capabilities))
  (println "UKRN-S capabilities:" (count ukrns-capabilities))
  (println "Competitor clusters:" (count competitor-clusters))
  (println)
  (println (summarise-population (make-population)))
  (println)
  (println "Sample tick→quarter mapping:")
  (doseq [t [0 4 8 12 16 20]]
    (println (format "  tick %2d → %s" t (tick->calendar-quarter t {})))))
