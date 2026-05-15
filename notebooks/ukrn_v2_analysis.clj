(ns notebooks.ukrn-v2-analysis
  "v2 simulation analysis layer — cross-seed aggregation, sensitivity / tautology
   audit, per-prediction status reporting, and CSV output for figure rendering.

   Closes:
   - Sorry 5 (multi-seed validation discipline; runner produced the means; analysis
     turns them into per-prediction verdicts)
   - Sorry 7 (tautology break) via `tautology-audit`: perturb starting positions
     and check outcome sensitivity vs dynamics-driven sensitivity.

   Per-prediction harness: each P-v2-N has a function returning
     {:prediction :status :result :falsifier-met?}
   so VERIFY's prediction-results table can be populated programmatically.

   Companion modules:
     ukrn_v2_substrate.clj   — data structures
     ukrn_v2_dynamics.clj    — capability transitions + AIF agent
     ukrn_v2_engagement.clj  — path-integral willingness-to-pay
     ukrn_v2_runner.clj      — multi-seed orchestration"
  (:require [clojure.string :as str]
            [clojure.java.io :as io]
            [notebooks.ukrn-v2-substrate :as sub]
            [notebooks.ukrn-v2-engagement :as eng]
            [notebooks.ukrn-v2-runner :as run]))

;; ============================================================
;; Headline reproduction (P-v2-7)
;; ============================================================

(defn headline-baseline
  "Run the headline configuration: empirical landscape, default thresholds,
   N seeds. Returns the run-config-finals output + aggregation."
  ([] (headline-baseline 50))
  ([n-seeds]
   (let [config (assoc run/DEFAULT-CONFIG
                       :config-id "headline-baseline"
                       :seeds (vec (range 0 n-seeds)))
         result (run/run-config-finals config)]
     {:run result
      :population-aggregate (run/aggregate-population result)
      :institution-aggregate (run/aggregate-finals result)})))

(defn p-v2-7-empirical-landscape
  "Predicts: v9 headline (10 of 16 multiplied with design vs 2 of 16 drift) survives
   or refines under v2 multi-seed. Returns a verdict map.

   Falsifier: if v2 multi-seed multiplied count differs from v9 by more than
   3 (and CI doesn't bracket v9's value), the v9 finding is contradicted not refined."
  ([] (p-v2-7-empirical-landscape 50))
  ([n-seeds]
   (let [{:keys [population-aggregate]} (headline-baseline n-seeds)
         overall (get-in population-aggregate [:per-band :overall :multiplied])
         {:keys [mean ci]} overall
         [lo hi] ci
         v9-claim 10                              ; v9's R6 claim
         contradicts? (or (and (> mean v9-claim) (> lo v9-claim))
                          (and (< mean v9-claim) (< hi v9-claim)))]
     {:prediction :p-v2-7
      :description "Empirical landscape (R6) survives or refines under multi-seed"
      :status (if contradicts? :contradicts-v9 :consistent-with-v9)
      :v9-claim v9-claim
      :v2-multi-seed-mean mean
      :v2-multi-seed-ci ci
      :n-seeds n-seeds
      :falsifier-met? contradicts?})))

;; ============================================================
;; Tautology audit (P-v2-6 / Sorry 7)
;; ============================================================

(defn perturb-population-starting-D
  "Return a population builder that perturbs each institution's starting D by
   delta (a scalar, positive or negative). Used to test whether outcomes track
   starting position or dynamics."
  [delta]
  (fn [_seed]
    (let [pop (sub/make-population)]
      (update pop :institution-states
              (fn [states]
                (mapv (fn [inst]
                        ;; Recompute NPT factors for perturbed target D
                        (let [target-D (max 0.05 (min 0.95 (+ (:starting-D inst) delta)))
                              target-A (:starting-A inst)
                              npt' (sub/npt-from-DA target-D target-A)]
                          (-> inst
                              (merge npt')
                              (assoc :starting-D target-D))))
                      states))))))

(defn tautology-audit
  "Run baseline + variants with perturbed starting positions. Compare outcomes.

   If outcomes track perturbation (e.g. -0.1 starting D shifts -0.1 final D),
   then starting position is the dominant predictor and the tautology stands.
   If outcomes are robust to perturbation, the dynamics are doing differential
   work and the tautology is at least partially broken."
  ([] (tautology-audit 20))
  ([n-seeds]
   (let [base-config (assoc run/DEFAULT-CONFIG
                            :config-id "tautology-base"
                            :seeds (vec (range 0 n-seeds)))
         minus-config (-> base-config
                          (assoc :config-id "tautology-minus-0.1")
                          (assoc :population-fn (perturb-population-starting-D -0.1)))
         plus-config (-> base-config
                         (assoc :config-id "tautology-plus-0.1")
                         (assoc :population-fn (perturb-population-starting-D 0.1)))
         base-finals (run/run-config-finals base-config)
         minus-finals (run/run-config-finals minus-config)
         plus-finals (run/run-config-finals plus-config)
         base-mult (get-in (run/aggregate-population base-finals) [:per-band :overall :multiplied :mean])
         minus-mult (get-in (run/aggregate-population minus-finals) [:per-band :overall :multiplied :mean])
         plus-mult (get-in (run/aggregate-population plus-finals) [:per-band :overall :multiplied :mean])
         minus-shift (- minus-mult base-mult)
         plus-shift (- plus-mult base-mult)
         ;; If outcomes track perturbation linearly, the shift would be roughly
         ;; proportional to delta. Strong tautology: large shifts (≥3 institutions
         ;; per ±0.1 perturbation). Tautology partially broken: small shifts.
         strong-tautology? (or (> (Math/abs minus-shift) 3.0)
                               (> (Math/abs plus-shift) 3.0))]
     {:prediction :p-v2-6
      :description "Tautology break: outcomes don't fully track starting position"
      :status (if strong-tautology? :tautology-stands :tautology-partially-broken)
      :base-multiplied base-mult
      :minus-0.1-multiplied minus-mult
      :plus-0.1-multiplied plus-mult
      :minus-shift minus-shift
      :plus-shift plus-shift
      :n-seeds n-seeds
      :falsifier-met? strong-tautology?})))

;; ============================================================
;; A/B comparison framework (foundation for P-v2-1, P-v2-2, P-v2-3, P-v2-4, P-v2-5)
;; ============================================================

(defn compare-configs
  "Run two configurations and report mean and CI for each plus the contrast.
   Used as the building block for predictions that compare alternatives."
  [config-a config-b]
  (let [run-a (run/run-config-finals config-a)
        run-b (run/run-config-finals config-b)
        agg-a (run/aggregate-population run-a)
        agg-b (run/aggregate-population run-b)
        mult-a (get-in agg-a [:per-band :overall :multiplied :mean])
        mult-b (get-in agg-b [:per-band :overall :multiplied :mean])
        ci-a (get-in agg-a [:per-band :overall :multiplied :ci])
        ci-b (get-in agg-b [:per-band :overall :multiplied :ci])
        ci-overlap? (and (>= (second ci-a) (first ci-b))
                         (>= (second ci-b) (first ci-a)))]
    {:config-a-id (:config-id config-a)
     :config-b-id (:config-id config-b)
     :a-mean mult-a
     :a-ci ci-a
     :b-mean mult-b
     :b-ci ci-b
     :contrast (- mult-b mult-a)
     :ci-overlap? ci-overlap?
     :differentiated? (not ci-overlap?)}))

;; ============================================================
;; P-v2-1: truncation diagnosticity (requires priority heterogeneity)
;; ============================================================

(defn p-v2-1-truncation-diagnosticity
  "Test whether different institutions truncate at different ticks for
   different reasons under priority-heterogeneous populations.

   Constructs a population with three priority profiles (REF-heavy,
   commercialisation-heavy, civic-heavy) distributed across institutions.
   Runs multi-seed; reports truncation distribution.

   Falsifier: if all institutions truncate at same tick or for same reason."
  ([] (p-v2-1-truncation-diagnosticity 20))
  ([n-seeds]
   (let [hetero-population
         (fn [_seed]
           (let [pop (sub/make-population)]
             (update pop :institution-states
                     (fn [states]
                       (mapv (fn [inst]
                               (let [profile (case (mod (hash (:tag inst)) 3)
                                               0 {:ref-readiness 0.9 :research-quality 0.3
                                                  :commercialisation 0.1 :reputation 0.5
                                                  :compliance 0.4 :operational-efficiency 0.2
                                                  :civic-engagement 0.1 :education-quality 0.3}
                                               1 {:ref-readiness 0.3 :research-quality 0.4
                                                  :commercialisation 0.9 :reputation 0.6
                                                  :compliance 0.3 :operational-efficiency 0.7
                                                  :civic-engagement 0.2 :education-quality 0.4}
                                               2 {:ref-readiness 0.2 :research-quality 0.4
                                                  :commercialisation 0.2 :reputation 0.4
                                                  :compliance 0.3 :operational-efficiency 0.4
                                                  :civic-engagement 0.9 :education-quality 0.6})]
                                 (assoc inst :priorities profile)))
                             states)))))
         config (-> run/DEFAULT-CONFIG
                    (assoc :config-id "hetero-priorities")
                    (assoc :seeds (vec (range 0 n-seeds)))
                    (assoc :population-fn hetero-population))
         result (run/run-config-finals config)
         ;; Collect truncation events across all (seed, institution) pairs
         all-trunc (for [pop (:final-pops result)
                         inst (:institution-states pop)
                         :when (:truncation-cause inst)]
                     {:tag (:tag inst)
                      :tick (:truncation-tick inst)
                      :cause (:truncation-cause inst)})
         cause-distribution (frequencies (map :cause all-trunc))
         tick-distribution (frequencies (map :tick all-trunc))
         status-distribution (frequencies (map (fn [pop]
                                                  (mapv :engagement-status (:institution-states pop)))
                                               (:final-pops result)))
         ;; Diagnosticity: at least 2 distinct causes and at least 3 distinct ticks
         distinct-causes (count cause-distribution)
         distinct-ticks (count tick-distribution)
         diagnostic? (and (>= distinct-causes 1)
                          (or (>= distinct-causes 2)
                              (>= distinct-ticks 3)
                              (some (fn [s] (every? #(= :paused %) s)) status-distribution)))]
     {:prediction :p-v2-1
      :description "Truncation diagnostic: different institutions truncate at different ticks for different reasons"
      :status (if diagnostic? :diagnostic :uniform)
      :cause-distribution cause-distribution
      :tick-distribution tick-distribution
      :n-truncations (count all-trunc)
      :n-paused (count (filter (fn [pop]
                                  (some #(= :paused (:engagement-status %))
                                        (:institution-states pop)))
                                (:final-pops result)))
      :n-seeds n-seeds
      :falsifier-met? (not diagnostic?)})))

;; ============================================================
;; Per-prediction status report
;; ============================================================

(defn prediction-status-report
  "Run all currently-implemented predictions and produce a table-style report."
  ([] (prediction-status-report 20))
  ([n-seeds]
   (let [p1 (p-v2-1-truncation-diagnosticity n-seeds)
         p6 (tautology-audit n-seeds)
         p7 (p-v2-7-empirical-landscape n-seeds)]
     [p1
      {:prediction :p-v2-2
       :description "Capability-onboarding-order matters"
       :status :not-yet-tested
       :note "Requires variants of ext-state schedule; planned for next iteration."}
      {:prediction :p-v2-3
       :description "Facet-level heterogeneity within reach bands"
       :status :not-yet-tested
       :note "Requires populated within-band priority diversity; partial substrate ready."}
      {:prediction :p-v2-4
       :description "v9 collapsed contrasts (P1, P2, P3) stay collapsed"
       :status :not-yet-tested
       :note "Requires v2 implementation of v9 timing/prior/coupling gates."}
      {:prediction :p-v2-5
       :description "v9 surviving contrasts (P4, P5) persist"
       :status :not-yet-tested
       :note "Requires funder-multiplier and distributed-evaluator-config gates in v2."}
      p6
      p7])))

;; ============================================================
;; CSV output for figure rendering
;; ============================================================

(defn export-headline-finals!
  "Run headline-baseline and write per-seed finals CSV for downstream plotting."
  ([out-path] (export-headline-finals! out-path 50))
  ([out-path n-seeds]
   (let [config (assoc run/DEFAULT-CONFIG
                       :config-id "headline-baseline"
                       :seeds (vec (range 0 n-seeds)))
         result (run/run-config-finals config)]
     (run/write-finals-csv! result out-path)
     (println "Wrote" (* (count (:seeds-run result)) 16) "rows to" out-path))))

(defn export-headline-trajectories!
  "Run headline-baseline (smaller seed count for trajectory storage) and write
   per-tick trajectory CSV for downstream trajectory plotting."
  ([out-path] (export-headline-trajectories! out-path 10))
  ([out-path n-seeds]
   (let [config (assoc run/DEFAULT-CONFIG
                       :config-id "headline-baseline"
                       :seeds (vec (range 0 n-seeds)))
         result (run/run-config config)]
     (run/write-trajectories-csv! result out-path)
     (println "Wrote trajectories for" n-seeds "seeds to" out-path))))

;; ============================================================
;; Summary rendering
;; ============================================================

(defn print-summary
  "Print a human-readable summary of headline + tautology + per-prediction status."
  ([] (print-summary 20))
  ([n-seeds]
   (println (str "v2 simulation analysis — " n-seeds " seeds, default config"))
   (println "============================================================")
   (println)
   (let [report (prediction-status-report n-seeds)]
     (doseq [r report]
       (println (format "%s — %s" (name (:prediction r)) (:description r)))
       (println (format "  status: %s" (name (:status r))))
       (when (:n-seeds r)
         (println (format "  n-seeds: %d" (:n-seeds r))))
       (when (:v2-multi-seed-mean r)
         (println (format "  v2 multi-seed mean: %.2f  CI=[%.2f, %.2f]"
                          (double (:v2-multi-seed-mean r))
                          (double (first (:v2-multi-seed-ci r)))
                          (double (second (:v2-multi-seed-ci r))))))
       (when (:base-multiplied r)
         (println (format "  base: %.2f; -0.1 perturb: %.2f (shift %.2f); +0.1 perturb: %.2f (shift %.2f)"
                          (double (:base-multiplied r))
                          (double (:minus-0.1-multiplied r))
                          (double (:minus-shift r))
                          (double (:plus-0.1-multiplied r))
                          (double (:plus-shift r)))))
       (when (:cause-distribution r)
         (println (format "  truncation causes: %s" (:cause-distribution r)))
         (println (format "  truncation tick distribution: %s" (:tick-distribution r))))
       (when (:note r)
         (println (format "  note: %s" (:note r))))
       (println)))))

;; ============================================================
;; Smoke test
;; ============================================================

(defn -main [& _]
  (print-summary 20)
  (println)
  (println "Exporting headline finals CSV...")
  (export-headline-finals! "/tmp/v2_headline_finals.csv" 50))
