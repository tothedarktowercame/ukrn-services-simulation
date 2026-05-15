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
            [notebooks.ukrn-v3-efe :as efe]
            [notebooks.ukrn-v3-kernel :as kernel]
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

(defn engagement-step
  "Thin live wrapper around notebooks.ukrn-v3-kernel/step-kernel.
   Owns default threshold threading; the shared kernel owns the deterministic
   step logic used by both the live runner and the future predictive model."
  ([pop ext-state seed]
   (engagement-step pop ext-state seed DEFAULT-THRESHOLDS))
  ([pop ext-state seed thresholds]
   (let [rng (dyn/make-rng (+ seed (:tick pop)))
         band-selections (into {}
                               (for [band [:high :middle :thin]]
                                 [band (efe/v3-select-band-action pop band ext-state rng thresholds)]))
         resolution (kernel/resolve-band-conflicts pop band-selections thresholds)
         step-trace (trace/build-step-trace (:tick pop) band-selections resolution)]
     (assoc (kernel/step-kernel pop ext-state seed thresholds (:resolved-band-actions resolution))
            ::trace/step-trace
            step-trace))))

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
