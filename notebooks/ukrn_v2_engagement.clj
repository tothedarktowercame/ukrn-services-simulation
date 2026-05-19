(ns notebooks.ukrn-v2-engagement
  "v2 simulation engagement layer — path-integral willingness-to-pay.

   Closes Sorry 7 (tautology break) and operationalises the cross-cutting
   willingness-to-pay concern from MAP. Composes around dynamics/step.

   Three conditions are evaluated per institution per tick:
   1. Priority alignment — UKRN-S' active capabilities serve the institution's
      strategic priorities.
   2. Competitor gap — UKRN-S has a distinguishable offer relative to research-
      development and consultancy competitor clusters.
   3. Budget availability — institution has resources for engagement this tick.

   States: :active (all three pass) / :paused (priority alignment dips) /
           :truncated (competitor gap closes or budget exhausts; sticky).

   Reportable per-institution outputs (added by this module):
   - :integrated-value — path-integral count of :active ticks
   - :truncation-tick — when engagement truncated (or nil if persisted)
   - :truncation-cause — :competitor-close / :budget-exhaust / nil

   Companion modules:
     ukrn_v2_substrate.clj   — data structures
     ukrn_v2_dynamics.clj    — capability transitions + AIF agent
     ukrn_v2_runner.clj      — multi-seed orchestration (calls engagement-step)
     ukrn_v2_analysis.clj    — cross-seed aggregation + reporting"
  (:require [notebooks.ukrn-v2-substrate :as sub]
            [notebooks.ukrn-v2-dynamics :as dyn]
            [notebooks.ukrn-v3-evaluator :as evaluator]
            [notebooks.ukrn-v3-kernel :as kernel]
            [notebooks.ukrn-v3-meta :as meta]
            [notebooks.ukrn-v3-trace :as trace]))

;; ============================================================
;; Default thresholds
;; ============================================================
;;
;; Conservative defaults; varied in sensitivity sweeps. The numerical
;; calibrations are first-cut; expect refinement during VERIFY runs.

(def DEFAULT-THRESHOLDS
  {:min-priority-alignment 0.04   ; below this AND above pause: still active
   :pause-priority-alignment 0.02 ; below this: pause (might recover)
   :min-competitor-gap     0.20   ; below this: truncate (competitor offer beats UKRN-S)
   :min-budget             8.0    ; below this: truncate (budget exhausted)
   :engagement-cost-per-tick 8.0
   :setup-budget-per-tick 30.0
   :sensor-variance sub/DEFAULT-SENSOR-VARIANCE
   :replenish-cycle 4
   :replenish-amount 30.0})

;; ============================================================
;; Engagement-aware step
;; ============================================================

(def IL-SIGNAL-BUNDLE-AGGREGATION-RULES
  "Reach-weighted routing rules for the per-tick Institutional Leads bundle.

   Numeric channels aggregate as weighted means over in-play institutions
   (default: :active and :paused). The categorical engagement-status signal
   becomes a reach-weighted distribution over the enum; boolean source fields
   become proportions in [0,1]."
  {:eligible-statuses #{:active :paused}
   :weight {:field :reach
            :fallback 1.0}
   :tm-bundle {:source-path [:il-signal :to-tm]
               :numeric-fields [:local-capacity
                                :attendance-signal
                                :delivery-readiness]
               :distribution-fields {:engagement-status [:active :paused :truncated]}}
   :evaluator-bundle {:source-path [:il-signal :to-evaluator]
                      :numeric-fields [:local-evidence-readiness
                                       :practice-observability
                                       :evaluation-loop-depth]}
   :convener-bundle {:source-path [:il-signal :to-convener]
                     :numeric-fields [:ref-posture
                                      :rdm-ref-context
                                      :sector-alignment]
                     :proportion-fields [:ukri-ref-docs-available?
                                         :indicators-substrate-mature?]}})

(def ^:private neutral-engagement-distribution
  {:active (/ 1.0 3.0)
   :paused (/ 1.0 3.0)
   :truncated (/ 1.0 3.0)})

(def neutral-il-signal-bundle
  {:tm-bundle {:local-capacity 0.5
               :attendance-signal 0.5
               :delivery-readiness 0.5
               :engagement-status neutral-engagement-distribution}
   :evaluator-bundle {:local-evidence-readiness 0.5
                      :practice-observability 0.5
                      :evaluation-loop-depth 0.5}
   :convener-bundle {:ref-posture 0.5
                     :rdm-ref-context 0.5
                     :sector-alignment 0.5
                     :ukri-ref-docs-available? 0.5
                     :indicators-substrate-mature? 0.5}})

(defn- clamp-unit
  [x]
  (-> (double (or x 0.0))
      (max 0.0)
      (min 1.0)))

(defn- reachable-weight
  [inst {:keys [field fallback]}]
  (let [value (get inst field fallback)]
    (if (and (number? value) (pos? (double value)))
      (double value)
      (double fallback))))

(defn- weighted-mean
  [weighted-values neutral]
  (let [total-weight (reduce + 0.0 (map first weighted-values))]
    (if (pos? total-weight)
      (/ (reduce + 0.0 (map (fn [[weight value]] (* weight value)) weighted-values))
         total-weight)
      neutral)))

(defn- weighted-distribution
  [weighted-values categories]
  (let [total-weight (reduce + 0.0 (map first weighted-values))]
    (if (pos? total-weight)
      (into {}
            (for [category categories]
              [category (/ (reduce + 0.0
                                   (for [[weight value] weighted-values
                                         :when (= value category)]
                                     weight))
                           total-weight)]))
      neutral-engagement-distribution)))

(defn- eligible-il-signal-institutions
  [pop]
  (let [{:keys [eligible-statuses]} IL-SIGNAL-BUNDLE-AGGREGATION-RULES]
    (->> (:institution-states pop)
         (filter :il-signal)
         (filter #(contains? eligible-statuses (:engagement-status %)))
         vec)))

(defn aggregate-il-signal-bundle
  "Aggregate per-institution IL signals into a routed bundle for the scorer.

   If no institutions are currently in play, returns a neutral bundle whose
   downstream modulation factors are exactly 1.0."
  [pop]
  (let [institutions (eligible-il-signal-institutions pop)
        {:keys [weight] :as rules} IL-SIGNAL-BUNDLE-AGGREGATION-RULES]
    (if (empty? institutions)
      neutral-il-signal-bundle
      (letfn [(bundle-source [inst source-path]
                (get-in inst source-path))
              (numeric-entry [bundle-key field neutral]
                (let [weighted-values
                      (map (fn [inst]
                             [(reachable-weight inst weight)
                              (clamp-unit (get (bundle-source inst (get-in rules [bundle-key :source-path]))
                                               field neutral))])
                           institutions)]
                  [field
                   (-> (weighted-mean weighted-values neutral)
                       clamp-unit)]))
              (distribution-entry [bundle-key field categories]
                (let [weighted-values
                      (map (fn [inst]
                             [(reachable-weight inst weight)
                              (get (bundle-source inst (get-in rules [bundle-key :source-path]))
                                   field :paused)])
                           institutions)]
                  [field
                   (weighted-distribution weighted-values categories)]))
              (boolean-entry [bundle-key field neutral]
                (let [weighted-values
                      (map (fn [inst]
                             [(reachable-weight inst weight)
                              (if (true? (get (bundle-source inst (get-in rules [bundle-key :source-path]))
                                              field))
                                1.0
                                0.0)])
                           institutions)]
                  [field
                   (-> (weighted-mean weighted-values neutral)
                       clamp-unit)]))]
        (let [bundle
              {:tm-bundle
               (into {}
                     (concat
                      (for [field (get-in rules [:tm-bundle :numeric-fields])]
                        (numeric-entry :tm-bundle field 0.5))
                      (for [[field categories] (get-in rules [:tm-bundle :distribution-fields])]
                        (distribution-entry :tm-bundle field categories))))
               :evaluator-bundle
               (into {}
                     (for [field (get-in rules [:evaluator-bundle :numeric-fields])]
                       (numeric-entry :evaluator-bundle field 0.5)))
               :convener-bundle
               (into {}
                     (concat
                      (for [field (get-in rules [:convener-bundle :numeric-fields])]
                        (numeric-entry :convener-bundle field 0.5))
                      (for [field (get-in rules [:convener-bundle :proportion-fields])]
                        (boolean-entry :convener-bundle field 0.5))))}]
          bundle)))))

(defn engagement-step
  "Thin live wrapper around notebooks.ukrn-v3-kernel/step-kernel.
   Owns default threshold threading; the shared kernel owns the deterministic
   step logic used by both the live runner and the future predictive model."
  ([pop ext-state seed]
   (engagement-step pop ext-state seed DEFAULT-THRESHOLDS))
  ([pop ext-state seed thresholds]
   (let [rng (dyn/make-rng (+ seed (:tick pop)))
         il-bundle (when (:route-il-signals? ext-state)
                     (aggregate-il-signal-bundle pop))
         scorer-opts (if il-bundle
                       (assoc thresholds :il-bundle il-bundle)
                       thresholds)
         evaluation-step (evaluator/resolve-evaluation-step pop ext-state rng thresholds scorer-opts)
         stepped-pop (kernel/step-kernel pop ext-state seed thresholds
                                         (:resolved-band-actions evaluation-step))
         stepped-with-evaluator-state (evaluator/record-evaluator-state pop
                                                                        stepped-pop
                                                                        evaluation-step)
         meta-result (meta/apply-meta-monitor pop
                                              stepped-with-evaluator-state
                                              ext-state
                                              thresholds
                                              (:step-trace evaluation-step))
         stepped-with-meta
         (cond-> (assoc stepped-with-evaluator-state
                        ::trace/step-trace
                        (:step-trace meta-result))
           (:enable-meta-monitor? ext-state)
           (assoc :r-a-attention (:r-a-attention meta-result)
                  :r-a-monitor-state (:r-a-monitor-state meta-result)))]
     (if (:enable-meta-monitor? ext-state)
       (dyn/sync-r-a-attention-capability stepped-with-meta ext-state)
       stepped-with-meta))))

;; ============================================================
;; Reporting helpers
;; ============================================================

(defn run-with-engagement
  "Run a full simulation with engagement gating from tick 0 to horizon.
   Returns the final population state."
  ([] (run-with-engagement {} 42))
  ([ext-state seed]
   (run-with-engagement ext-state seed sub/HORIZON-TICKS DEFAULT-THRESHOLDS))
  ([ext-state seed horizon thresholds]
   (loop [pop (sub/make-population)
          t 0]
     (if (>= t horizon)
       pop
       (recur (engagement-step pop ext-state seed thresholds) (inc t))))))

(defn institution-summary
  "Per-institution end-of-run summary."
  [inst-state]
  (let [d-now (or (:current-D inst-state) (:starting-D inst-state))
        a-now (or (:current-A inst-state) (:starting-A inst-state))
        starting-mode (sub/mode-of (:starting-D inst-state) (:starting-A inst-state))
        final-mode (sub/mode-of d-now a-now)
        history (vec (:mode-history inst-state))]
    {:tag (:tag inst-state)
     :band (:band inst-state)
     :start-D (:starting-D inst-state)
     :start-A (:starting-A inst-state)
     :final-D d-now
     :final-A a-now
     :starting-mode starting-mode
     :final-mode final-mode
     :multiplied? (= :multiplied final-mode)
     :mode-history history
     :ticks-in-multiplied (count (filter #{:multiplied} history))
     :ticks-in-absorbed   (count (filter #{:absorbed} history))
     :ticks-in-latent     (count (filter #{:latent} history))
     :ticks-in-mismatch   (count (filter #{:mismatch} history))
     :integrated-value (:integrated-value inst-state)
     :status (:engagement-status inst-state)
     :truncation-tick (:truncation-tick inst-state)
     :truncation-cause (:truncation-cause inst-state)
     :budget-remaining (:budget inst-state)}))

;; ============================================================
;; Smoke test
;; ============================================================

(defn -main [& _]
  (println "v2 engagement loaded.")
  (println "Running 20-tick simulation (5 years) with default thresholds...")
  (let [final (run-with-engagement)
        n-online (count (filter pos? (vals (:ukrns-capabilities final))))
        summaries (mapv institution-summary (:institution-states final))]
    (println (format "UKRN-S capabilities online at end: %d/10" n-online))
    (println)
    (println (format "%-5s %-7s %-8s %-8s %-8s %-11s %-11s %-12s %-12s %-7s"
                     "tag" "band" "start-D" "final-D" "final-A"
                     "start-mode" "final-mode" "status" "trunc-cause" "ivalue"))
    (doseq [s summaries]
      (println (format "%-5s %-7s %.3f    %.3f    %.3f    %-11s %-11s %-12s %-12s %d"
                       (:tag s) (name (:band s))
                       (:start-D s) (:final-D s) (:final-A s)
                       (name (:starting-mode s))
                       (name (:final-mode s))
                       (name (:status s))
                       (or (some-> (:truncation-cause s) name) "-")
                       (:integrated-value s))))
    (println)
    (let [final-modes (frequencies (map :final-mode summaries))
          starting-modes (frequencies (map :starting-mode summaries))
          status-counts (frequencies (map :status summaries))
          trunc-causes (frequencies (keep :truncation-cause summaries))
          n-tot (count summaries)]
      (println (format "Starting cells:  multiplied=%d  absorbed=%d  latent=%d  mismatch=%d  (n=%d)"
                       (get starting-modes :multiplied 0)
                       (get starting-modes :absorbed 0)
                       (get starting-modes :latent 0)
                       (get starting-modes :mismatch 0)
                       n-tot))
      (println (format "Final cells:     multiplied=%d  absorbed=%d  latent=%d  mismatch=%d  (n=%d)"
                       (get final-modes :multiplied 0)
                       (get final-modes :absorbed 0)
                       (get final-modes :latent 0)
                       (get final-modes :mismatch 0)
                       n-tot))
      (println "Status counts:" status-counts)
      (println "Truncation causes:" trunc-causes))))
