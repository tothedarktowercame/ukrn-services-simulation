(ns notebooks.ukrn-v3-evaluator
  "Cadence-aware evaluation control for the v3 runner.

   This namespace owns the decision of whether evaluation fires on a tick and,
   when it does not, reuses the last resolved band actions rather than routing
   through a fresh scorer call. That keeps cadence changes about evaluation
   timing, not about silently swapping in a different action policy."
  (:require [notebooks.ukrn-v2-dynamics :as dyn]
            [notebooks.ukrn-v2-substrate :as sub]
            [notebooks.ukrn-v3-efe :as efe]
            [notebooks.ukrn-v3-kernel :as kernel]
            [notebooks.ukrn-v3-trace :as trace]))

(def DEFAULT-EVAL-CADENCE
  "Default cadence: evaluate every quarter/tick."
  :per-quarter)

(def DEFAULT-EVAL-LOCUS
  "Default evaluation locus: a single central UKRN-S evaluator."
  :ukrn-s-central)

(def DEFAULT-PER-COURSE-THROUGHPUT-THRESHOLD
  "Default network-wide throughput delta required to trigger a per-course
   evaluation pass."
  10.0)

(def DEFAULT-APERIODIC-VARIANCE-THRESHOLD
  "Default uncertainty threshold for aperiodic evaluation. Initial belief
   variance starts at 0.04, so 0.05 means 'evaluate once uncertainty has
   drifted meaningfully above the starting state'."
  0.05)

(def DEFAULT-EVAL-LOCUS-COMPOSITE-RULE
  "Composite rule for combining multiple evaluator contributions."
  :sum)

(defn- baseline-band-actions
  []
  (zipmap [:high :middle :thin]
          (repeat {:candidate {:promote nil
                               :emphasize (first (keys (sub/empty-facet-vector)))}})))

(defn- inst-key
  [inst]
  (or (:tag inst)
      (:institution-name inst)
      (str "inst-" (hash inst))))

(defn- total-t1
  [pop]
  (reduce + 0.0
          (map (fn [inst]
                 (double (or (:t1-cumulative inst) 0.0)))
               (:institution-states pop))))

(defn- inst-t1-cumulative
  [pop]
  (into {}
        (map (fn [inst]
               [(inst-key inst)
                (double (or (:t1-cumulative inst) 0.0))]))
        (:institution-states pop)))

(defn evaluator-state
  "Return the persisted evaluator state for a population, seeding sensible
   defaults if the simulation has not recorded one yet."
  [pop]
  (or (:evaluator-state pop)
      {:last-band-actions (baseline-band-actions)
       :last-evaluation-tick nil
       :last-trigger :initial
       :last-total-t1 (total-t1 pop)
       :last-inst-t1-cumulative (inst-t1-cumulative pop)}))

(defn population-throughput-delta
  "Observed network-wide throughput delta since the last tick snapshot."
  [pop]
  (let [prior-total (:last-total-t1 (evaluator-state pop))]
    (- (total-t1 pop)
       (double (or prior-total 0.0)))))

(defn max-institution-throughput-delta
  "Largest observed per-institution throughput delta since the last tick
   snapshot."
  [pop]
  (let [prior (or (:last-inst-t1-cumulative (evaluator-state pop)) {})]
    (reduce max
            0.0
            (for [inst (:institution-states pop)]
              (- (double (or (:t1-cumulative inst) 0.0))
                 (double (get prior (inst-key inst) 0.0)))))))

(defn max-belief-variance
  "Maximum live belief variance across all institutions."
  [pop]
  (reduce max
          0.0
          (mapcat (fn [inst]
                    (let [mu (:mu inst)]
                      [(double (or (:var-D mu) 0.0))
                       (double (or (:var-A mu) 0.0))]))
                  (:institution-states pop))))

(defn evaluation-decision
  "Return cadence decision metadata for this tick.

   Tick 0 always evaluates so the system has a real first action portfolio to
   persist; subsequent ticks depend on :eval-cadence."
  [pop ext-state]
  (let [tick (:tick pop)
        cadence (or (:eval-cadence ext-state) DEFAULT-EVAL-CADENCE)]
    (cond
      (zero? tick)
      {:due? true
       :cadence cadence
       :trigger :initial}

      (= cadence :per-quarter)
      {:due? true
       :cadence cadence
       :trigger :per-quarter}

      (= cadence :per-course)
      (let [delta (population-throughput-delta pop)
            threshold (double (or (:per-course-throughput-threshold ext-state)
                                  DEFAULT-PER-COURSE-THROUGHPUT-THRESHOLD))]
        {:due? (>= delta threshold)
         :cadence cadence
         :trigger :per-course-throughput
         :population-throughput-delta delta
         :threshold threshold})

      (= cadence :per-trainee)
      (let [delta (max-institution-throughput-delta pop)]
        {:due? (>= delta 1.0)
         :cadence cadence
         :trigger :per-trainee-throughput
         :max-institution-throughput-delta delta
         :threshold 1.0})

      (= cadence :aperiodic)
      (let [variance (max-belief-variance pop)
            threshold (double (or (:aperiodic-variance-threshold ext-state)
                                  DEFAULT-APERIODIC-VARIANCE-THRESHOLD))]
        {:due? (>= variance threshold)
         :cadence cadence
         :trigger :aperiodic-uncertainty
         :max-belief-variance variance
         :threshold threshold})

      :else
      (throw (ex-info "Unknown evaluation cadence"
                      {:eval-cadence cadence
                       :tick tick})))))

(defn evaluation-due?
  [pop ext-state]
  (:due? (evaluation-decision pop ext-state)))

(defn eval-locuses
  "Normalise the locus config to a vector of locus keywords."
  [ext-state]
  (let [locus (or (:eval-locus ext-state) DEFAULT-EVAL-LOCUS)]
    (cond
      (keyword? locus) [locus]
      (vector? locus) locus
      :else
      (throw (ex-info "Invalid eval locus config"
                      {:eval-locus locus})))))

(defn- singleton-observation
  [inst]
  {:band-institutions [inst]
   :entity-key (inst-key inst)})

(defn- central-evaluator
  [pop band]
  {:id :ukrn-s-central
   :locus :ukrn-s-central
   :observation-filter (fn [_ _ _ _]
                         {:band-institutions (dyn/institutions-in-band pop band)})
   :scoring-fn (fn [candidate pop' ext-state opts observation]
                 (efe/score-candidate-central-contribution
                  candidate
                  pop'
                  ext-state
                  (assoc opts
                         :band-institutions (:band-institutions observation)
                         :evaluator-id :ukrn-s-central
                         :eval-locus :ukrn-s-central)))})

(defn- local-evaluator
  [locus inst scoring-overrides]
  {:id [locus (inst-key inst)]
   :locus locus
   :observation-filter (fn [_ _ _ _]
                         (singleton-observation inst))
   :scoring-fn (fn [candidate pop ext-state opts observation]
                 (efe/score-candidate-central-contribution
                  candidate
                  pop
                  ext-state
                  (merge opts
                         scoring-overrides
                         {:band-institutions (:band-institutions observation)
                          :evaluator-id [locus (inst-key inst)]
                          :eval-locus locus})))})

(defn- trainee-noop-evaluator
  []
  {:id :trainee-no-op
   :locus :trainee
   :observation-filter (fn [_ _ _ _]
                         {:recipient-level-data? false})
   :scoring-fn (fn [candidate _pop _ext-state opts observation]
                 (assoc (efe/zero-score-breakdown candidate)
                        :evaluator-id :trainee-no-op
                        :eval-locus :trainee
                        :observation observation
                        :no-op? true
                        :reason :no-recipient-level-data
                        :eval-locus-composite-rule (or (:eval-locus-composite-rule opts)
                                                       DEFAULT-EVAL-LOCUS-COMPOSITE-RULE)))})

(defn evaluators-for-band
  "Built-in evaluator definitions for one band under the configured locus/loci.

   - :ukrn-s-central => one central evaluator over the full band
   - :institutional  => one local evaluator per institution in the band,
                        omitting the sector-level pattern-EFE term
   - :trainer        => one evaluator per trainer/profile proxy in the band
   - :trainee        => explicit no-op until recipient-level data exists"
  [pop band ext-state]
  (let [band-insts (dyn/institutions-in-band pop band)]
    (vec
     (mapcat
      (fn [locus]
        (case locus
          :ukrn-s-central
          [(central-evaluator pop band)]

          :institutional
          (map (fn [inst]
                 (local-evaluator :institutional inst {:pattern-efe-weight 0.0}))
               band-insts)

          :trainer
          (map (fn [inst]
                 (local-evaluator :trainer inst {}))
               band-insts)

          :trainee
          [(trainee-noop-evaluator)]

          (throw (ex-info "Unknown evaluation locus"
                          {:eval-locus locus
                           :band band}))))
      (eval-locuses ext-state)))))

(defn resolve-evaluation-step
  "Resolve band actions for the current tick under the configured cadence.

   When evaluation is due, runs the scorer and conflict resolution normally.
   Otherwise reuses the last resolved band actions from evaluator state."
  [pop ext-state rng thresholds scorer-opts]
  (let [decision (evaluation-decision pop ext-state)
        band-selections (if (:due? decision)
                          (into {}
                                (for [band [:high :middle :thin]]
                                  [band (efe/v3-select-band-action
                                         pop
                                         band
                                         ext-state
                                         rng
                                         (assoc scorer-opts
                                                :evaluators (evaluators-for-band pop band ext-state)
                                                :eval-locus-composite-rule
                                                DEFAULT-EVAL-LOCUS-COMPOSITE-RULE))]))
                          (:last-band-actions (evaluator-state pop)))
        resolution (kernel/resolve-band-conflicts pop band-selections thresholds)
        step-trace (assoc (trace/build-step-trace (:tick pop) band-selections resolution)
                          :evaluation-fired? (:due? decision)
                          :evaluation-cadence (:cadence decision)
                          :evaluation-trigger (:trigger decision)
                          :evaluation-locus (eval-locuses ext-state))]
    {:decision decision
     :band-selections band-selections
     :resolution resolution
     :resolved-band-actions (:resolved-band-actions resolution)
     :step-trace step-trace}))

(defn record-evaluator-state
  "Persist evaluator state after a step so the next tick can reason about
   cadence-triggering observations."
  [pre-pop post-pop {:keys [decision resolved-band-actions]}]
  (let [prior (evaluator-state pre-pop)]
    (assoc post-pop
           :evaluator-state
           {:last-band-actions resolved-band-actions
            :last-evaluation-tick (if (:due? decision)
                                    (:tick pre-pop)
                                    (:last-evaluation-tick prior))
            :last-trigger (:trigger decision)
            :last-total-t1 (total-t1 post-pop)
            :last-inst-t1-cumulative (inst-t1-cumulative post-pop)})))
