;; v11 panel runner — produces fresh CSVs for the baseline / lesion / rosy
;; panels and the v3 evaluation-configuration panels under the four-cell
;; partition (R4 resolution + interactional-work shared fix).
;;
;; Outputs to notebooks/ (overwriting the v10a-era CSVs) so figure-generation
;; and the v11 prose can read consistent data.

(ns scripts.run-v11-panels
  (:require [clojure.string :as str]
            [notebooks.ukrn-v2-substrate :as sub]
            [notebooks.ukrn-v2-engagement :as eng]
            [notebooks.ukrn-v2-runner :as run]))

;; ============================================================
;; Configuration helpers
;; ============================================================

(def NOTEBOOKS-DIR "notebooks")

(defn out [name] (str NOTEBOOKS-DIR "/" name))

(def SEEDS-FINALS  (vec (range 0 50)))
(def SEEDS-TRAJ    (vec (range 0 10)))   ; trajectory CSVs are heavier; 10 seeds is enough for figure rendering

;; ----- lesion ext-states -----

(def EVAL-DISABLED
  #{:cross-institutional-analysis
    :in-flight-eval-loops-ukrns
    :indicators-track-operationalisation})

(def RA-DISABLED
  #{:pattern-induction
    :verification-harness
    :topic-faceted-specialism})

;; ----- gaussian-tails (cash-strapped) population fn -----
;;
;; Per v10a §4.5: per-institution budgets follow a Gaussian centred on the
;; middle of the reach distribution. Peak ~100 at middle band; tails taper to
;; ~10 at high-band (institutions that prefer in-house) and at thin-band
;; (institutions that lack discretionary resource). Heterogeneity is the
;; point: this is a realistic willingness-to-pay landscape, not a uniform
;; budget.

(defn gaussian-budget
  "Compute a Gaussian-decay budget for institution at rank-from-top (1..16),
   centred at rank-centre with given sigma. Output peak is `peak`."
  [rank rank-centre sigma peak]
  (let [z (/ (- rank rank-centre) sigma)]
    (* peak (Math/exp (- (* z z))))))

(defn cash-strapped-population-fn
  "Build a population where each institution's budget is drawn from a Gaussian
   centred on the middle-D rank. Composes on top of the empirical-prior
   population (v11 default). Other state is unchanged from baseline."
  [_seed]
  (let [pop (sub/make-population-empirical {:seed 0})
        n (count (:institution-states pop))
        ;; Sort by descending starting-D so rank 1 = highest D, rank n = lowest.
        rank-centre (/ (+ 1.0 n) 2.0)   ; midpoint of the rank range
        sigma 4.0
        peak 100.0]
    (update pop :institution-states
            (fn [states]
              (mapv (fn [idx inst]
                      (let [rank (inc idx)   ; 1-indexed rank from highest-D
                            b (gaussian-budget rank rank-centre sigma peak)]
                        (assoc inst :budget b)))
                    (range)
                    states)))))

;; ----- rosy population fn -----
;;
;; Per v10a §4.5: foundational capabilities have matured to depth 3 instead of
;; depth 1. We pre-set all UKRN-S capability depths to 3. External conditions
;; (UKRI/REF docs available; indicators-substrate-mature) are passed via
;; ext-state, gating capabilities that depend on them.

(defn rosy-population-fn
  "Build a rosy population: foundational UKRN-S capabilities pre-matured to
   depth 3 at tick 0 (training-delivery, cross-institutional-analysis,
   sector-translation — UKRN-S launches with seasoned delivery, Evaluator,
   and Convener already in place). Other capabilities are NOT pre-set;
   they promote via AIF over the simulation, accelerated by the favourable
   external conditions in ROSY-EXT-STATE (UKRI/REF docs available;
   indicators-substrate-mature). The rosy panel's capability-promotion-dot
   timeline therefore shows three filled dots at tick 0 plus several more
   filled dots over later ticks — a realistic onboarding trajectory rather
   than 'all 10 at tick 0'."
  [_seed]
  (let [pop (sub/make-population-empirical {:seed 0})
        rosy-caps (-> (:ukrns-capabilities pop)
                      (assoc :training-delivery 3
                             :cross-institutional-analysis 3
                             :sector-translation 3))]
    (-> pop
        (assoc :ukrns-capabilities rosy-caps)
        (assoc :ukrns-capability-onboarding-history
               [[0 :training-delivery]
                [0 :cross-institutional-analysis]
                [0 :sector-translation]]))))

(def ROSY-EXT-STATE
  {:ukri-ref-docs-available true
   :indicators-substrate-mature true})

;; ============================================================
;; Panel configurations
;; ============================================================

(def BASELINE-PANEL
  {:config-id "baseline"
   :thresholds eng/DEFAULT-THRESHOLDS
   :ext-state {}
   :horizon sub/HORIZON-TICKS
   :seeds SEEDS-FINALS
   :population-fn (fn [_seed] (sub/make-population-empirical {:seed 0}))
   :finals-csv (out "v2_headline_finals.csv")
   :traj-csv   (out "v2_headline_trajectories.csv")
   :traj-seeds SEEDS-TRAJ})

(def LESION-AND-ROSY-PANELS
  [BASELINE-PANEL

   {:config-id "eval-lesion"
    :thresholds eng/DEFAULT-THRESHOLDS
    :ext-state {:disabled-capabilities EVAL-DISABLED}
    :horizon sub/HORIZON-TICKS
    :seeds SEEDS-FINALS
    :population-fn (fn [_seed] (sub/make-population-empirical {:seed 0}))
    :finals-csv (out "v2_lesion_evaluator_finals.csv")
    :traj-csv   (out "v2_lesion_evaluator_trajectories.csv")
    :traj-seeds SEEDS-TRAJ}

   {:config-id "ra-lesion"
    :thresholds eng/DEFAULT-THRESHOLDS
    :ext-state {:disabled-capabilities RA-DISABLED}
    :horizon sub/HORIZON-TICKS
    :seeds SEEDS-FINALS
    :population-fn (fn [_seed] (sub/make-population-empirical {:seed 0}))
    :finals-csv (out "v2_lesion_researcher_advisor_finals.csv")
    :traj-csv   (out "v2_lesion_researcher_advisor_trajectories.csv")
    :traj-seeds SEEDS-TRAJ}

   {:config-id "gaussian-tails"
    :thresholds eng/DEFAULT-THRESHOLDS
    :ext-state {}
    :horizon sub/HORIZON-TICKS
    :seeds SEEDS-FINALS
    :population-fn cash-strapped-population-fn
    :finals-csv (out "v2_lesion_cash_strapped_finals.csv")
    :traj-csv   (out "v2_lesion_cash_strapped_trajectories.csv")
    :traj-seeds SEEDS-TRAJ}

   {:config-id "rosy"
    :thresholds eng/DEFAULT-THRESHOLDS
    :ext-state ROSY-EXT-STATE
    :horizon sub/HORIZON-TICKS
    :seeds SEEDS-FINALS
    :population-fn rosy-population-fn
    :finals-csv (out "v2_rosy_finals.csv")
    :traj-csv   (out "v2_rosy_trajectories.csv")
    :traj-seeds SEEDS-TRAJ}])

(def EVALUATION-PANELS
  [{:config-id "figure-3-baseline"
    :thresholds eng/DEFAULT-THRESHOLDS
    :ext-state {:eval-cadence :per-quarter
                :eval-locus :ukrn-s-central
                :use-survey-priors? false}
    :horizon sub/HORIZON-TICKS
    :seeds SEEDS-FINALS
    :population-fn (fn [_seed] (sub/make-population-empirical {:seed 0}))
    :finals-csv (out "v3_fig3_baseline_finals.csv")
    :traj-csv   (out "v3_fig3_baseline_trajectories.csv")
    :traj-seeds SEEDS-TRAJ}

   {:config-id "figure-3-survey-priors"
    :thresholds eng/DEFAULT-THRESHOLDS
    :ext-state {:eval-cadence :per-quarter
                :eval-locus :ukrn-s-central
                :use-survey-priors? true}
    :horizon sub/HORIZON-TICKS
    :seeds SEEDS-FINALS
    :population-fn (fn [_seed] (sub/make-population-empirical {:seed 0}))
    :finals-csv (out "v3_fig3_survey_priors_finals.csv")
    :traj-csv   (out "v3_fig3_survey_priors_trajectories.csv")
    :traj-seeds SEEDS-TRAJ}

   {:config-id "figure-3-per-course"
    :thresholds eng/DEFAULT-THRESHOLDS
    :ext-state {:eval-cadence :per-course
                :eval-locus :ukrn-s-central
                :use-survey-priors? false}
    :horizon sub/HORIZON-TICKS
    :seeds SEEDS-FINALS
    :population-fn (fn [_seed] (sub/make-population-empirical {:seed 0}))
    :finals-csv (out "v3_fig3_per_course_finals.csv")
    :traj-csv   (out "v3_fig3_per_course_trajectories.csv")
    :traj-seeds SEEDS-TRAJ}

   {:config-id "figure-3-institutional"
    :thresholds eng/DEFAULT-THRESHOLDS
    :ext-state {:eval-cadence :per-quarter
                :eval-locus :institutional
                :use-survey-priors? false}
    :horizon sub/HORIZON-TICKS
    :seeds SEEDS-FINALS
    :population-fn (fn [_seed] (sub/make-population-empirical {:seed 0}))
    :finals-csv (out "v3_fig3_institutional_finals.csv")
    :traj-csv   (out "v3_fig3_institutional_trajectories.csv")
    :traj-seeds SEEDS-TRAJ}

   {:config-id "figure-3-composite"
    :thresholds eng/DEFAULT-THRESHOLDS
    :ext-state {:eval-cadence :per-quarter
                :eval-locus [:ukrn-s-central :institutional]
                :use-survey-priors? false}
    :horizon sub/HORIZON-TICKS
    :seeds SEEDS-FINALS
    :population-fn (fn [_seed] (sub/make-population-empirical {:seed 0}))
    :finals-csv (out "v3_fig3_composite_finals.csv")
    :traj-csv   (out "v3_fig3_composite_trajectories.csv")
    :traj-seeds SEEDS-TRAJ}

   {:config-id "figure-3-aperiodic"
    :thresholds eng/DEFAULT-THRESHOLDS
    :ext-state {:eval-cadence :aperiodic
                :eval-locus :ukrn-s-central
                :use-survey-priors? false}
    :horizon sub/HORIZON-TICKS
    :seeds SEEDS-FINALS
    :population-fn (fn [_seed] (sub/make-population-empirical {:seed 0}))
    :finals-csv (out "v3_fig3_aperiodic_finals.csv")
    :traj-csv   (out "v3_fig3_aperiodic_trajectories.csv")
    :traj-seeds SEEDS-TRAJ}])

(defn panel-configs
  ([] (panel-configs :all))
  ([panel-group]
   (case panel-group
     :legacy LESION-AND-ROSY-PANELS
     :evaluation EVALUATION-PANELS
     :all (vec (concat LESION-AND-ROSY-PANELS EVALUATION-PANELS))
     (throw (ex-info "Unknown panel group"
                     {:panel-group panel-group
                      :valid-groups [:legacy :evaluation :all]})))))

;; ============================================================
;; Cell-count reporting
;; ============================================================

(defn print-cell-counts [config-id agg]
  (println)
  (println (format "=== %s (n-seeds=%d) ===" config-id (:n-seeds agg)))
  (println (format "  %-8s %-14s %-14s %-14s %-14s"
                   "band" "multiplied" "absorbed" "latent" "mismatch"))
  (doseq [b [:high :middle :thin :overall]
          :let [bd (get (:per-band agg) b)]]
    (println (format "  %-8s %.2f[%-3.1f-%-3.1f] %.2f[%-3.1f-%-3.1f] %.2f[%-3.1f-%-3.1f] %.2f[%-3.1f-%-3.1f]"
                     (name b)
                     (double (:mean (:multiplied bd)))
                     (double (first (:ci (:multiplied bd))))
                     (double (second (:ci (:multiplied bd))))
                     (double (:mean (:absorbed bd)))
                     (double (first (:ci (:absorbed bd))))
                     (double (second (:ci (:absorbed bd))))
                     (double (:mean (:latent bd)))
                     (double (first (:ci (:latent bd))))
                     (double (second (:ci (:latent bd))))
                     (double (:mean (:mismatch bd)))
                     (double (first (:ci (:mismatch bd))))
                     (double (second (:ci (:mismatch bd))))))))

;; ============================================================
;; Run all panels
;; ============================================================

(defn run-panel [{:keys [config-id finals-csv traj-csv traj-seeds] :as cfg}]
  (println (format "Running %s..." config-id))
  ;; Finals (50 seeds) + economics
  (let [result (run/run-config-finals cfg)
        agg    (run/aggregate-population result)
        econ-csv (str/replace finals-csv "_finals.csv" "_economics.csv")]
    (run/write-finals-csv! result finals-csv)
    (run/write-economics-csv! result econ-csv)
    (println (format "  finals → %s (%d rows)"
                     finals-csv
                     (* (count (:seeds-run result)) 16)))
    (println (format "  econ   → %s (per-institution T1 + £)" econ-csv))
    (print-cell-counts config-id agg))
  ;; Trajectories (10 seeds) + capability onboarding history
  (let [traj-cfg (assoc cfg :seeds traj-seeds)
        traj     (run/run-config traj-cfg)
        cap-csv  (str/replace traj-csv "_trajectories.csv" "_capabilities.csv")
        trace-csv (str/replace traj-csv "_trajectories.csv" "_v3_trace.csv")]
    (run/write-trajectories-csv! traj traj-csv)
    (run/write-v3-trace-csv! traj trace-csv)
    (run/write-capabilities-csv! traj cap-csv)
    (println (format "  traj   → %s (%d seeds × full trajectories)"
                     traj-csv (count traj-seeds)))
    (println (format "  trace  → %s (v3 per-band decision traces)"
                     trace-csv))
    (println (format "  caps   → %s (capability onboarding events)" cap-csv))))

(defn parse-panel-group [arg]
  (case arg
    nil :all
    "legacy" :legacy
    "evaluation" :evaluation
    "all" :all
    (throw (ex-info "Usage: clj -M -m scripts.run-v11-panels [legacy|evaluation|all]"
                    {:arg arg}))))

(defn -main [& [panel-group-arg]]
  (let [panel-group (parse-panel-group panel-group-arg)]
  (println "=== v11 panel runner ===")
  (println "Resolution: R4 four-cell partition; interactional-work shared.")
  (println "Panel group:" (name panel-group))
  (doseq [cfg (panel-configs panel-group)]
    (run-panel cfg))
  (println)
  (println "Done. CSVs in" NOTEBOOKS-DIR "/.")))
