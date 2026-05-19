(ns notebooks.ukrn-v2-runner
  "v2 simulation runner — multi-seed orchestration and per-seed CSV export.

   Closes Sorry 5 (single-seed treated as evidence) by making multi-seed the
   default mode of operation. All reportable findings produced by this runner
   carry cross-seed mean and CI per the system-coherence/single-seed-results-need-multi-seed-validation
   pattern (W9 in argument_v9.sexp).

   Two modes of operation:
   - run-config         — full per-tick trajectory recording for one config
   - run-config-finals  — per-seed final-state only (cheaper; for sweep harnesses)

   Configuration map shape:
     {:config-id    \"name\"
      :thresholds   eng/DEFAULT-THRESHOLDS    ; or override
      :ext-state    {}                          ; external conditions + evaluator cadence knobs
      :horizon      sub/HORIZON-TICKS           ; default 20
      :seeds        (range 0 50)                ; default 50 seeds
      :population-fn (fn [] (sub/make-population))   ; can vary populations per seed}

   Companion modules:
     ukrn_v2_substrate.clj   — data structures
     ukrn_v2_dynamics.clj    — capability transitions + AIF agent
     ukrn_v2_engagement.clj  — path-integral willingness-to-pay
     ukrn_v2_analysis.clj    — cross-seed aggregation + reporting"
  (:require [clojure.string :as str]
            [clojure.java.io :as io]
            [notebooks.ukrn-v2-substrate :as sub]
            [notebooks.ukrn-v2-engagement :as eng]
            [notebooks.ukrn-v3-trace :as trace]))

;; ============================================================
;; Default configurations (W9 / D-A4 thresholds)
;; ============================================================

(def DEFAULT-HEADLINE-SEEDS
  "50 seeds for headline findings, per D-A4."
  (vec (range 0 50)))

(def DEFAULT-SENSITIVITY-SEEDS
  "20 seeds for sensitivity sweeps, per D-A4."
  (vec (range 0 20)))

(def DEFAULT-CONFIG
  "Sensible defaults for a one-config run. v11 default population is the
   empirical-prior builder (10 T3 profiles + 6 bootstrap-sampled extensions)
   with a fixed bootstrap seed so the population is stable across simulation
   seeds. The legacy band-derived population is still callable via
   sub/make-population for sensitivity sweeps."
  {:config-id "baseline"
   :thresholds eng/DEFAULT-THRESHOLDS
   :ext-state {}
   :horizon sub/HORIZON-TICKS
   :seeds DEFAULT-HEADLINE-SEEDS
   :population-fn (fn [_seed] (sub/make-population-empirical {:seed 0}))})

;; ============================================================
;; Per-seed run
;; ============================================================

(defn run-one-seed
  "Run one configuration with one seed. Returns a vector of per-tick population
   snapshots (length horizon+1, including initial). Cadence-controlled
   evaluation state is carried inside each population snapshot."
  [{:keys [thresholds ext-state horizon population-fn]} seed]
  (let [pop0 (population-fn seed)
        snapshots (loop [pop pop0
                         t 0
                         acc [pop0]]
                    (if (>= t horizon)
                      acc
                      (let [pop' (eng/engagement-step pop ext-state seed thresholds)]
                        (recur pop' (inc t) (conj acc pop')))))]
    snapshots))

(defn run-one-seed-final
  "Run one configuration with one seed. Returns only the final population state.
   Cheaper than recording the full trajectory; useful for sweep harnesses."
  [{:keys [thresholds ext-state horizon population-fn]} seed]
  (let [pop0 (population-fn seed)]
    (loop [pop pop0 t 0]
      (if (>= t horizon)
        pop
        (recur (eng/engagement-step pop ext-state seed thresholds) (inc t))))))

;; ============================================================
;; Multi-seed runs
;; ============================================================

(defn run-config
  "Run one configuration across all its seeds. Returns:
   {:config-id ... :seeds-run [...] :trajectories [<vec-of-snapshots>...]}"
  [{:keys [config-id seeds] :as config}]
  (let [trajectories (mapv #(run-one-seed config %) seeds)]
    {:config-id config-id
     :config config
     :seeds-run seeds
     :trajectories trajectories}))

(defn run-config-finals
  "Run one configuration across all its seeds. Returns:
   {:config-id ... :seeds-run [...] :final-pops [<final-pop>...]}"
  [{:keys [config-id seeds] :as config}]
  (let [final-pops (mapv #(run-one-seed-final config %) seeds)]
    {:config-id config-id
     :config config
     :seeds-run seeds
     :final-pops final-pops}))

;; ============================================================
;; Per-seed CSV export
;; ============================================================
;;
;; Long format: one row per (config × seed × tick × institution).
;; Channels disclosed per W9 / aif/term-to-channel-traceability:
;;   config_id, seed, tick, institution, band, D, A, status,
;;   integrated_value, truncation_tick, truncation_cause,
;;   mu_mean_D, mu_mean_A, mu_var_D, mu_var_A

(defn- inst-row
  "Build one CSV row from an institution snapshot at a tick."
  [config-id seed tick inst]
  (let [d (or (:current-D inst) (:starting-D inst))
        a (or (:current-A inst) (:starting-A inst))
        mu (:mu inst)
        mode (sub/mode-of d a)]
    [config-id seed tick (:tag inst) (name (:band inst))
     (format "%.4f" d) (format "%.4f" a)
     (name mode)
     (name (:engagement-status inst))
     (:integrated-value inst 0)
     (or (:truncation-tick inst) "")
     (if-let [c (:truncation-cause inst)] (name c) "")
     (format "%.4f" (:mean-D mu))
     (format "%.4f" (:mean-A mu))
     (format "%.4f" (:var-D mu))
     (format "%.4f" (:var-A mu))]))

(def TRAJECTORY-CSV-HEADER
  ["config_id" "seed" "tick" "institution" "band" "D" "A" "mode"
   "status" "integrated_value" "truncation_tick" "truncation_cause"
   "mu_mean_D" "mu_mean_A" "mu_var_D" "mu_var_A"])

(defn write-trajectories-csv!
  "Write per-tick trajectories from a run-config result to a CSV file.
   Includes all institutions × all seeds × all ticks."
  [{:keys [config-id seeds-run trajectories]} out-path]
  (with-open [w (io/writer out-path)]
    (.write w (str (str/join "," TRAJECTORY-CSV-HEADER) "\n"))
    (doseq [[seed traj] (map vector seeds-run trajectories)
            pop traj
            inst (:institution-states pop)]
      (.write w (str (str/join "," (inst-row config-id seed (:tick pop) inst)) "\n")))))

(defn write-v3-trace-csv!
  "Write HO-09's per-band per-tick v3 decision trace CSV for a run-config
   result. Trajectory CSV behaviour is unchanged; this is an additive output."
  [run-result out-path]
  (trace/write-v3-trace-csv! run-result out-path))

(def CAPABILITIES-CSV-HEADER
  ["config_id" "seed" "tick" "capability_id"
   "pop_centroid_D" "pop_centroid_A"])

(defn- pop-centroid [pop]
  (let [insts (:institution-states pop)
        n (count insts)]
    (if (zero? n)
      [0.0 0.0]
      [(/ (reduce + 0.0 (map #(or (:current-D %) (:starting-D %) 0.0) insts)) n)
       (/ (reduce + 0.0 (map #(or (:current-A %) (:starting-A %) 0.0) insts)) n)])))

(defn write-capabilities-csv!
  "Write UKRN-S capability onboarding events from a run-config result.
   One row per (seed, tick, capability_id) promotion event, with the
   population centroid (D, A) at that tick captured for figure plotting.
   Centroid means: 'where in (D, A) space were institutions on average
   when this UKRN-S capability came online'."
  [{:keys [config-id seeds-run trajectories]} out-path]
  (with-open [w (io/writer out-path)]
    (.write w (str (str/join "," CAPABILITIES-CSV-HEADER) "\n"))
    (doseq [[seed traj] (map vector seeds-run trajectories)
            :let [;; Build a tick → centroid lookup once per seed.
                  tick->centroid (into {}
                                       (for [pop traj]
                                         [(:tick pop) (pop-centroid pop)]))
                  ;; Take the final population's onboarding history (it's the
                  ;; cumulative record across all ticks).
                  history (:ukrns-capability-onboarding-history (last traj))]
            [tick cap-id] history
            :let [[cd ca] (get tick->centroid tick [0.0 0.0])]]
      (.write w (str (str/join ","
                                [config-id seed tick (name cap-id)
                                 (format "%.4f" cd) (format "%.4f" ca)])
                     "\n")))))

(def ECONOMICS-CSV-HEADER
  ["config_id" "seed" "institution" "institution_name"
   "t1_at_start" "t1_at_end" "t1_delta_over_horizon"
   "gross_revenue_gbp" "gross_cost_gbp" "gross_margin_gbp"])

;; Unit economics — back-of-envelope. Per-T1 numbers below are
;; placeholder estimates; tune via :ukrns-unit-economics in run config.
(def DEFAULT-PRICE-PER-T1 150.0)   ; GBP per trainee, institutional CPD pricing
(def DEFAULT-COST-PER-T1 50.0)     ; GBP per trainee, delivery cost amortised

(defn write-economics-csv!
  "Per-(seed, institution) cumulative T1 throughput over the simulation
   horizon plus revenue / cost / margin estimates at the configured
   per-T1 price and per-T1 cost. Path-integral interpretation: T1-delta
   is ∫₀^T ΔT1(t) dt for that institution under that scenario."
  [{:keys [config-id seeds-run final-pops]} out-path
   & [{:keys [price-per-t1 cost-per-t1]
       :or {price-per-t1 DEFAULT-PRICE-PER-T1
            cost-per-t1 DEFAULT-COST-PER-T1}}]]
  (with-open [w (io/writer out-path)]
    (.write w (str (str/join "," ECONOMICS-CSV-HEADER) "\n"))
    (doseq [[seed pop] (map vector seeds-run final-pops)
            inst (:institution-states pop)]
      (let [t1-start (or (:t1-cumulative-at-tick0 inst) 0.0)
            t1-end   (or (:t1-cumulative inst) t1-start)
            delta    (- t1-end t1-start)
            revenue  (* delta price-per-t1)
            cost     (* delta cost-per-t1)
            margin   (- revenue cost)
            inst-name (or (:institution-name inst) "")]
        (.write w (str (str/join ","
                                  [config-id seed (:tag inst)
                                   (str "\"" inst-name "\"")
                                   (format "%.2f" t1-start)
                                   (format "%.2f" t1-end)
                                   (format "%.2f" delta)
                                   (format "%.2f" revenue)
                                   (format "%.2f" cost)
                                   (format "%.2f" margin)])
                       "\n"))))))

(def FINALS-CSV-HEADER
  ["config_id" "seed" "institution" "band"
   "start_D" "start_A" "final_D" "final_A"
   "starting_mode" "final_mode" "multiplied"
   "status" "integrated_value" "truncation_tick" "truncation_cause"])

(defn write-finals-csv!
  "Write per-seed final states to a CSV file. Lighter than trajectories."
  [{:keys [config-id seeds-run final-pops]} out-path]
  (with-open [w (io/writer out-path)]
    (.write w (str (str/join "," FINALS-CSV-HEADER) "\n"))
    (doseq [[seed pop] (map vector seeds-run final-pops)
            inst (:institution-states pop)]
      (let [d-start (:starting-D inst)
            a-start (:starting-A inst)
            d-final (or (:current-D inst) d-start)
            a-final (or (:current-A inst) a-start)
            start-mode (sub/mode-of d-start a-start)
            final-mode (sub/mode-of d-final a-final)
            mult (= :multiplied final-mode)]
        (.write w (str (str/join ","
                                  [config-id seed (:tag inst) (name (:band inst))
                                   (format "%.4f" d-start)
                                   (format "%.4f" a-start)
                                   (format "%.4f" d-final)
                                   (format "%.4f" a-final)
                                   (name start-mode)
                                   (name final-mode)
                                   (boolean mult)
                                   (name (:engagement-status inst))
                                   (:integrated-value inst 0)
                                   (or (:truncation-tick inst) "")
                                   (if-let [c (:truncation-cause inst)] (name c) "")])
                       "\n"))))))

;; ============================================================
;; Cross-seed aggregation (basic; analysis module will extend)
;; ============================================================

(defn- mean ^double [xs]
  (if (empty? xs) 0.0 (/ (reduce + 0.0 xs) (count xs))))

(defn- ci95 [xs]
  ;; Quantile-based 95% CI (approximate; quantile = 2.5%, 97.5%).
  ;; Returns [lo hi] of the empirical distribution.
  (let [sorted (vec (sort xs))
        n (count sorted)]
    (if (< n 2)
      [(or (first sorted) 0.0) (or (first sorted) 0.0)]
      (let [lo-i (max 0 (int (* 0.025 n)))
            hi-i (min (dec n) (int (* 0.975 n)))]
        [(nth sorted lo-i) (nth sorted hi-i)]))))

(defn aggregate-finals
  "Cross-seed aggregation of run-config-finals output. Returns per-institution
   summaries with mean, CI on D, A, integrated-value, the four-cell
   mode-fraction map, and modal truncation cause."
  [{:keys [config-id final-pops]}]
  (let [insts-per-pop (mapv :institution-states final-pops)
        n-seeds (count final-pops)
        n-insts (count (first insts-per-pop))]
    (vec
     (for [i (range n-insts)
           :let [insts-this (mapv #(nth % i) insts-per-pop)
                 tag (:tag (first insts-this))
                 band (:band (first insts-this))
                 ds (mapv (fn [s] (or (:current-D s) (:starting-D s))) insts-this)
                 as (mapv (fn [s] (or (:current-A s) (:starting-A s))) insts-this)
                 ivs (mapv (fn [s] (:integrated-value s 0)) insts-this)
                 modes (mapv sub/mode-of ds as)
                 mode-counts (frequencies modes)
                 mode-fracs (into {}
                                  (for [m sub/MODE-CELLS]
                                    [m (/ (get mode-counts m 0) n-seeds 1.0)]))
                 trunc-causes (->> insts-this
                                   (keep :truncation-cause)
                                   (map name)
                                   frequencies)]]
       {:config-id config-id
        :institution tag
        :band band
        :mean-D (mean ds)
        :ci-D (ci95 ds)
        :mean-A (mean as)
        :ci-A (ci95 as)
        :multiplied-fraction (get mode-fracs :multiplied 0.0)
        :mode-fractions mode-fracs
        :mean-integrated-value (mean ivs)
        :ci-integrated-value (ci95 ivs)
        :truncation-causes trunc-causes
        :n-seeds n-seeds}))))

(defn aggregate-population
  "Population-level aggregation: per-band and overall four-cell counts;
   total integrated value; truncation cause distribution. Per-seed-then-mean
   approach so that CIs reflect cross-seed variability rather than a single
   pooled estimate."
  [{:keys [config-id final-pops]}]
  (let [n-seeds (count final-pops)
        cells sub/MODE-CELLS
        bands [:high :middle :thin :overall]
        ;; For each seed, compute per-band per-cell counts (and total IV).
        per-seed-totals
        (mapv (fn [pop]
                (let [insts (:institution-states pop)
                      counts-by-band-cell
                      (reduce (fn [acc inst]
                                (let [d (or (:current-D inst) (:starting-D inst))
                                      a (or (:current-A inst) (:starting-A inst))
                                      mode (sub/mode-of d a)
                                      band (:band inst)]
                                  (-> acc
                                      (update-in [band mode] (fnil inc 0))
                                      (update-in [:overall mode] (fnil inc 0)))))
                              (into {} (for [b bands] [b (zipmap cells (repeat 0))]))
                              insts)
                      total-iv (reduce + 0 (map #(:integrated-value % 0) insts))]
                  (assoc counts-by-band-cell :total-integrated-value total-iv)))
              final-pops)]
    {:config-id config-id
     :n-seeds n-seeds
     :cells cells
     :per-band (into {}
                     (for [b bands]
                       [b (into {}
                                (for [c cells]
                                  [c {:mean (mean (mapv #(get-in % [b c] 0) per-seed-totals))
                                      :ci   (ci95 (mapv #(get-in % [b c] 0) per-seed-totals))}]))]))
     :total-integrated-value
     {:mean (mean (mapv :total-integrated-value per-seed-totals))
      :ci   (ci95 (mapv :total-integrated-value per-seed-totals))}}))

;; ============================================================
;; Smoke test
;; ============================================================

(defn -main [& _]
  (println "v2 runner loaded.")
  (println "Smoke test: 5 seeds × default config × 20-tick horizon...")
  (let [config (assoc DEFAULT-CONFIG
                      :config-id "smoke-test"
                      :seeds (vec (range 0 5)))
        result (run-config-finals config)
        agg (aggregate-population result)]
    (println)
    (println "Per-band four-cell counts (mean across" (:n-seeds agg) "seeds):")
    (println (format "  %-8s %-14s %-14s %-14s %-14s"
                     "band" "multiplied" "absorbed" "latent" "mismatch"))
    (doseq [b [:high :middle :thin :overall]
            :let [bd (get (:per-band agg) b)]]
      (println (format "  %-8s %-14s %-14s %-14s %-14s"
                       (name b)
                       (format "%.2f[%.1f-%.1f]"
                               (double (:mean (:multiplied bd)))
                               (double (first (:ci (:multiplied bd))))
                               (double (second (:ci (:multiplied bd)))))
                       (format "%.2f[%.1f-%.1f]"
                               (double (:mean (:absorbed bd)))
                               (double (first (:ci (:absorbed bd))))
                               (double (second (:ci (:absorbed bd)))))
                       (format "%.2f[%.1f-%.1f]"
                               (double (:mean (:latent bd)))
                               (double (first (:ci (:latent bd))))
                               (double (second (:ci (:latent bd)))))
                       (format "%.2f[%.1f-%.1f]"
                               (double (:mean (:mismatch bd)))
                               (double (first (:ci (:mismatch bd))))
                               (double (second (:ci (:mismatch bd))))))))
    (println)
    (println "Total integrated value across population:")
    (println (format "  mean=%.1f  CI=[%.1f, %.1f]"
                     (double (:mean (:total-integrated-value agg)))
                     (double (first (:ci (:total-integrated-value agg))))
                     (double (second (:ci (:total-integrated-value agg))))))
    (println)
    (println "Per-institution aggregation (first 8 institutions):")
    (let [agg-inst (aggregate-finals result)]
      (println (format "%-5s %-7s %-12s %-12s %-7s %-7s"
                       "tag" "band" "mean-D[CI]" "mean-A[CI]" "mult%" "ivalue"))
      (doseq [r (take 8 agg-inst)]
        (println (format "%-5s %-7s %.3f[%.2f-%.2f] %.3f[%.2f-%.2f] %3.0f%%   %4.1f"
                         (:institution r) (name (:band r))
                         (double (:mean-D r)) (double (first (:ci-D r))) (double (second (:ci-D r)))
                         (double (:mean-A r)) (double (first (:ci-A r))) (double (second (:ci-A r)))
                         (* 100.0 (:multiplied-fraction r))
                         (double (:mean-integrated-value r))))))
    (println)
    (println "Writing CSVs to /tmp/...")
    (let [traj-result (run-config (assoc config :seeds (vec (range 0 3))))]
      (write-trajectories-csv! traj-result "/tmp/v2_runner_smoke_trajectories.csv"))
    (write-finals-csv! result "/tmp/v2_runner_smoke_finals.csv")
    (println "  /tmp/v2_runner_smoke_trajectories.csv (3 seeds × full trajectories)")
    (println "  /tmp/v2_runner_smoke_finals.csv (5 seeds × finals)")))
