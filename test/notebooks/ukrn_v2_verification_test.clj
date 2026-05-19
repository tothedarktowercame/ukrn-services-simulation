(ns notebooks.ukrn-v2-verification-test
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check :as tc]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [malli.core :as m]
            [notebooks.ukrn-v2-contracts :as contracts]
            [notebooks.ukrn-v2-dynamics :as dyn]
            [notebooks.ukrn-v2-engagement :as eng]
            [notebooks.ukrn-v2-runner :as run]
            [notebooks.ukrn-v2-substrate :as sub]
            [notebooks.ukrn-v3-evaluator :as evaluator]
            [notebooks.ukrn-v3-efe :as efe]
            [notebooks.ukrn-v3-kernel :as kernel]
            [notebooks.ukrn-v3-trace :as trace]
            [scripts.ingest-orp-survey-2025 :as ingest]
            [scripts.run-v11-panels :as panels]))

(def ^:private finite-double-gen
  (gen/double* {:infinite? false
                :NaN? false
                :min 0.0
                :max 10000.0}))

(def ^:private unit-double-gen
  (gen/double* {:infinite? false
                :NaN? false
                :min 0.05
                :max 0.95}))

(def ^:private positive-scale-gen
  (gen/double* {:infinite? false
                :NaN? false
                :min 1.0e-6
                :max 1000.0}))

(defn- approx=
  ([x y] (approx= x y 1.0e-9))
  ([x y epsilon]
   (<= (Math/abs (- (double x) (double y))) epsilon)))

(defn- finite-number?
  [x]
  (let [d (double x)]
    (and (not (Double/isNaN d))
         (not (Double/isInfinite d)))))

(defn- complete-npt
  [value]
  (zipmap sub/NPT-FACTOR-KEYS (repeat value)))

(defn- a-patterns
  []
  (->> (get-in sub/assumptions-v3 [:pattern-model :patterns])
       (filter #(#{:shared-maintenance :contribution-pathways :visible-impact} (:id %)))
       (map #(select-keys % [:id :gate :support]))))

(defn- pattern-strength
  [npt {:keys [gate support]}]
  (let [gate-vals (mapv #(get npt % 0.4) gate)
        support-vals (mapv #(get npt % 0.4) support)
        gate-score (if (empty? gate-vals)
                     0.5
                     (Math/pow (reduce * 1.0 gate-vals) (/ 1.0 (count gate-vals))))
        support-score (if (empty? support-vals)
                        0.0
                        (/ (reduce + 0.0 support-vals) (count support-vals)))]
    (-> (+ gate-score (* (- 1.0 gate-score) 0.3 support-score))
        (max 0.0)
        (min 1.0))))

(defn- a-strengths
  [npt]
  (mapv #(pattern-strength npt %) (a-patterns)))

(defn- small-config
  []
  (assoc run/DEFAULT-CONFIG
         :config-id "test-smoke"
         :horizon 3
         :seeds [0 1 2]))

(defn- read-simple-csv
  [path]
  (let [lines (str/split-lines (slurp path))
        header (str/split (first lines) #"," -1)
        rows (mapv #(str/split % #"," -1) (rest lines))
        idx (zipmap header (range))]
    {:header header
     :rows rows
     :idx idx}))

(defn- sample-il-state
  [institution-name]
  (let [profile (first sub/empirical-profiles-v3)]
    (sub/institution-state-from-npt
     {:tag "SURVEY-TEST"
      :band :middle
      :reach 0.03
      :observed-mode (:observed-mode profile)
      :description (:description profile)
      :institution-name institution-name
      :t1-cumulative 90.0
      :t1-quarterly-baseline 15.0}
     (:npt profile))))

(defn- custom-survey-priors
  [institution-name observation-precision evaluation-loop-depth]
  {:metadata {:source-files []
              :script-version 1
              :scope :reduced-public-data
              :kappa 100.0
              :curiosity-floor 0.2
              :generated-at "2026-05-19T00:00:00Z"}
   :sector {:practice-weights {:use {} :awareness {}}
            :aggregates {:use-aggregate 0.0
                         :awareness-aggregate 0.0
                         :practice-observability 0.0
                         :gap 0.0}
            :il-signal-priors {:to-tm {:local-capacity 0.9
                                       :delivery-readiness 0.8
                                       :attendance-signal :synthetic}
                               :to-evaluator {:local-evidence-readiness 0.7
                                              :practice-observability 0.6
                                              :evaluation-loop-depth :per-institution}
                               :to-convener :synthetic}}
   :per-institution {institution-name {:n 100
                                       :n-surveyed 200
                                       :n-staff 100
                                       :n-pgr 100
                                       :response-rate evaluation-loop-depth
                                       :observation-precision observation-precision
                                       :overrides {}
                                       :il-signal-overrides {:to-evaluator {:evaluation-loop-depth evaluation-loop-depth}}}}
   :name-mapping {}
   :unmatched-survey-institutions []
   :unmatched-simulation-institutions []})

(defn- scenario-config
  [config-id]
  (let [cfg (some #(when (= config-id (:config-id %)) %) (panels/panel-configs))]
    (assoc cfg :seeds (vec (range 0 50)))))

(defn- panel-config
  [config-id seed]
  (let [cfg (some #(when (= config-id (:config-id %)) %) (panels/panel-configs))]
    (assoc cfg :seeds [seed])))

(defn- noop-band-actions
  []
  (zipmap [:high :middle :thin]
          (repeat {:candidate {:promote nil
                               :emphasize [:preregistration :stem]}
                   :G 0.0})))

(defn- with-full-ukrns-stack
  [population]
  (assoc population
         :ukrns-capabilities
         (zipmap (map :id sub/ukrns-capabilities) (repeat 5))))

(defn- inst-eval-loops-adoption-overrides
  [population n]
  (into {}
        (map (fn [inst] [(:institution-name inst) 1]))
        (take n (:institution-states population))))

(defn- mean-npt
  [population k]
  (/ (reduce + 0.0 (map #(double (get % k 0.0)) (:institution-states population)))
     (double (count (:institution-states population)))))

(defn- with-evaluator-state
  [population overrides]
  (assoc population
         :evaluator-state
         (merge (evaluator/evaluator-state population) overrides)))

(defn- strip-meta-monitor-artifacts
  [population]
  (-> population
      (dissoc :r-a-attention :r-a-monitor-state)
      (update ::trace/step-trace
              (fn [step-trace]
                (when step-trace
                  (dissoc step-trace :r-a-observation :r-a-triggers))))))

(defn- normalize-trajectories-for-meta-monitor-equivalence
  [trajectories]
  (mapv (fn [trajectory]
          (mapv strip-meta-monitor-artifacts trajectory))
        trajectories))

(defn- scale-baselines
  [population factor]
  (update population :institution-states
          (fn [states]
            (mapv (fn [inst]
                    (update inst :t1-quarterly-baseline * factor))
                  states))))

(defn- overall-cell-mean
  [result cell]
  (get-in (run/aggregate-population result) [:per-band :overall cell :mean]))

(defn- recovery-summary
  []
  (let [profiles (take 10 sub/empirical-profiles-v3)
        results (mapv (fn [{:keys [observed-mode npt t1-cumulative]}]
                        {:observed observed-mode
                         :computed (sub/mode-of (sub/t1-to-d (or t1-cumulative 0.0))
                                                (sub/realised-a-from-npt npt))})
                      profiles)
        matches (count (filter #(= (:observed %) (:computed %)) results))]
    {:matches matches
     :results results}))

(defn- mode-threshold-cases
  []
  (let [theta sub/MODE-THRESHOLD
        eps 1.0e-6]
    [[(+ theta eps) (+ theta eps) :multiplied]
     [(+ theta eps) (- theta eps) :absorbed]
     [(- theta eps) (+ theta eps) :latent]
     [(- theta eps) (- theta eps) :mismatch]
     [theta theta :multiplied]
     [theta (- theta eps) :absorbed]
     [(- theta eps) theta :latent]]))

(deftest t1-to-d-properties
  (is (:pass?
       (tc/quick-check
        100
        (prop/for-all [scale positive-scale-gen
                       t1s (gen/vector finite-double-gen 2 12)]
          (let [sorted-t1s (sort t1s)
                ds (map #(sub/t1-to-d % scale) sorted-t1s)]
            (and (every? #(<= 0.0 % 1.0) ds)
                 (apply <= ds)
                 (approx= 0.0 (sub/t1-to-d 0.0 scale))
                 (approx= 0.5 (sub/t1-to-d scale scale) 1.0e-12)
                 (> (sub/t1-to-d 1.0e9 scale) 0.999999))))))))

(deftest realised-a-from-npt-properties
  (is (:pass?
       (tc/quick-check
        100
        (prop/for-all [vals (gen/vector unit-double-gen (count sub/NPT-FACTOR-KEYS))]
          (let [npt (zipmap sub/NPT-FACTOR-KEYS vals)
                strengths (a-strengths npt)
                mean-a (sub/realised-a-from-npt npt :mean)
                min-a (sub/realised-a-from-npt npt :min)]
            (and (<= 0.0 mean-a 1.0)
                 (<= 0.0 min-a 1.0)
                 (<= min-a mean-a)
                 (approx= min-a (apply min strengths) 1.0e-9)
                 (approx= mean-a (/ (reduce + 0.0 strengths) (count strengths)) 1.0e-9))))))))

(deftest mode-of-agrees-with-threshold-quadrants
  (is (:pass?
       (tc/quick-check
        100
        (prop/for-all [delta unit-double-gen]
          (let [theta sub/MODE-THRESHOLD
                lo (max 0.0 (- theta delta))
                hi (min 1.0 (+ theta delta))]
            (and (= :multiplied (sub/mode-of hi hi theta))
                 (= :absorbed (sub/mode-of hi lo theta))
                 (= :latent (sub/mode-of lo hi theta))
                 (= :mismatch (sub/mode-of lo lo theta))
                 (= (sub/mode-of hi lo theta) (sub/t1-mode-of hi lo theta))
                 (= (sub/mode-of lo hi theta) (sub/t1-mode-of lo hi theta)))))))))

(deftest mode-of-boundary-cases
  (doseq [[d a expected] (mode-threshold-cases)]
    (is (= expected (sub/mode-of d a))
        (str "Expected " expected " for D=" d " A=" a))))

(deftest design-multiplier-and-delivery-multiplier-bounds
  (testing "design multiplier is zero for an empty stack and saturates at one"
    (is (approx=
         0.0
         (dyn/design-multiplier
          (zipmap (map :id sub/ukrns-capabilities) (repeat 0)))))
    (is (approx=
         1.0
         (dyn/design-multiplier
          (zipmap (map :id sub/ukrns-capabilities) (repeat 5))))))
  (testing "delivery multiplier stays finite and bounded on substrate extremes"
    (is (<= 0.0 (sub/delivery-rate-multiplier (complete-npt 0.0)) 1.3))
    (is (<= 0.0 (sub/delivery-rate-multiplier (complete-npt 1.0)) 1.3))))

(deftest public-api-contracts
  (let [population (sub/make-population-empirical {:seed 0})
        run-result (run/run-config (small-config))
        finals-result (run/run-config-finals (small-config))
        aggregate (run/aggregate-population finals-result)]
    (is (m/validate contracts/PopulationState population))
    (is (m/validate contracts/RunConfigResult run-result))
    (is (m/validate contracts/RunConfigFinalsResult finals-result))
    (is (m/validate contracts/AggregatePopulationResult aggregate))
    (is (= sub/MODE-CELLS (:cells aggregate)))))

(deftest cadence-config-and-evaluator-state-contracts
  (let [population (sub/make-population-empirical {:seed 0})
        stepped (eng/engagement-step population {:eval-cadence :per-course} 7 eng/DEFAULT-THRESHOLDS)]
    (testing "cadence config schema accepts the new evaluator knobs"
      (is (m/validate contracts/EvaluationCadenceConfig {}))
      (is (m/validate contracts/EvaluationCadenceConfig
                      {:eval-cadence :per-quarter
                       :eval-locus :ukrn-s-central}))
      (is (m/validate contracts/EvaluationCadenceConfig
                      {:eval-cadence :aperiodic
                       :eval-locus [:ukrn-s-central :institutional]
                       :aperiodic-variance-threshold 0.05
                       :per-course-throughput-threshold 10.0}))
      (is (not (m/validate contracts/EvaluationCadenceConfig
                           {:eval-cadence :monthly})))
      (is (not (m/validate contracts/EvaluationCadenceConfig
                           {:eval-locus :planetary}))))
    (testing "stepped populations carry evaluator state matching the contract"
      (is (contains? stepped :evaluator-state))
      (is (m/validate contracts/EvaluatorState (:evaluator-state stepped)))
      (is (m/validate contracts/PopulationState stepped)))))

(deftest institution-states-carry-il-signal
  (let [population (sub/make-population-empirical {:seed 0})
        inst0 (first (:institution-states population))
        profile (first sub/empirical-profiles-v3)
        cap-state (zipmap (map :id sub/ukrns-capabilities) (repeat 5))
        stepped (dyn/step-institution
                 (sub/institution-state-from-npt
                  {:tag "IL-SIGNAL"
                   :band :middle
                   :reach 0.03
                   :observed-mode (:observed-mode profile)
                   :description (:description profile)
                   :institution-name (:institution-name profile)
                   :t1-cumulative 75.0
                   :t1-quarterly-baseline 20.0}
                  (:npt profile))
                 cap-state
                 [:preregistration :stem]
                 0
                 (dyn/make-rng 7)
                 {:ukri-ref-docs-available true
                  :indicators-substrate-mature true}
                 0)]
    (testing "tick-0 state carries the IL signal"
      (is (contains? inst0 :il-signal))
      (is (m/validate contracts/IlSignal (:il-signal inst0))))
    (testing "stepped state carries the IL signal with all three channels"
      (is (contains? stepped :il-signal))
      (is (m/validate contracts/IlSignal (:il-signal stepped)))
      (is (= #{:to-tm :to-evaluator :to-convener}
             (set (keys (:il-signal stepped)))))
      (is (= :active (get-in stepped [:il-signal :to-tm :engagement-status])))
      (is (true? (get-in stepped [:il-signal :to-convener :ukri-ref-docs-available?])))
      (is (true? (get-in stepped [:il-signal :to-convener :indicators-substrate-mature?]))))))

(deftest institution-eval-loops-write-paths-update-capability-state
  (let [profile (first sub/empirical-profiles-v3)
        base-inst (sub/institution-state-from-npt
                   {:tag "INST-EVAL-LOOPS"
                    :band :middle
                    :reach 0.03
                    :observed-mode (:observed-mode profile)
                    :description (:description profile)
                    :institution-name (:institution-name profile)
                    :t1-cumulative 75.0
                    :t1-quarterly-baseline 20.0}
                   (:npt profile))
        ext-driven (dyn/step-institution
                    base-inst
                    (sub/empty-ukrns-capability-state)
                    [:preregistration :stem]
                    0
                    (dyn/make-rng 7)
                    {:inst-eval-loops-inst-adoption-overrides
                     {(:institution-name base-inst) 1}}
                    0)
        auto-driven (dyn/step-institution
                     base-inst
                     (assoc (sub/empty-ukrns-capability-state)
                            :in-flight-eval-loops-ukrns 3)
                     [:preregistration :stem]
                     3
                     (dyn/make-rng 7)
                     {:enable-inst-eval-loops-inst-adoption? true}
                     0)]
    (testing "direct ext-state override sets the local eval-loop capability"
      (is (= 1 (get-in ext-driven [:inst-capabilities :in-flight-eval-loops-inst])))
      (is (approx= 1.0
                   (get-in ext-driven [:il-signal :to-evaluator :evaluation-loop-depth]))))
    (testing "opt-in capability-driven adoption also lifts the capability to depth 1"
      (is (= 1 (get-in auto-driven [:inst-capabilities :in-flight-eval-loops-inst])))
      (is (approx= 1.0
                   (get-in auto-driven [:il-signal :to-evaluator :evaluation-loop-depth]))))))

(deftest evaluator-cadence-decision-semantics
  (let [population (sub/make-population-empirical {:seed 0})
        inst0 (first (:institution-states population))
        inst-key (:tag inst0)
        base-total (reduce + 0.0 (map :t1-cumulative (:institution-states population)))
        per-course-pop (-> population
                           (assoc :tick 1)
                           (with-evaluator-state {:last-total-t1 (- base-total 12.0)}))
        low-throughput-pop (-> population
                               (assoc :tick 1)
                               (with-evaluator-state {:last-total-t1 (- base-total 4.0)}))
        per-trainee-pop (-> population
                            (assoc :tick 1)
                            (with-evaluator-state
                             {:last-inst-t1-cumulative
                              (assoc (into {}
                                           (map (fn [inst] [(:tag inst) (:t1-cumulative inst)]))
                                           (:institution-states population))
                                     inst-key
                                     (- (:t1-cumulative inst0) 1.25))}))
        low-trainee-pop (-> population
                            (assoc :tick 1)
                            (with-evaluator-state
                             {:last-inst-t1-cumulative
                              (into {}
                                    (map (fn [inst]
                                           [(:tag inst)
                                            (- (:t1-cumulative inst) 0.25)]))
                                    (:institution-states population))}))
        high-variance-pop (assoc-in population
                                    [:institution-states 0 :mu]
                                    {:mean-D (get-in population [:institution-states 0 :starting-D])
                                     :mean-A (get-in population [:institution-states 0 :starting-A])
                                     :var-D 0.07
                                     :var-A 0.04})
        quarter-decision (evaluator/evaluation-decision (assoc population :tick 3)
                                                        {:eval-cadence :per-quarter})
        course-decision (evaluator/evaluation-decision per-course-pop
                                                       {:eval-cadence :per-course
                                                        :per-course-throughput-threshold 10.0})
        course-suppressed (evaluator/evaluation-decision low-throughput-pop
                                                         {:eval-cadence :per-course
                                                          :per-course-throughput-threshold 10.0})
        trainee-decision (evaluator/evaluation-decision per-trainee-pop
                                                        {:eval-cadence :per-trainee})
        trainee-suppressed (evaluator/evaluation-decision low-trainee-pop
                                                          {:eval-cadence :per-trainee})
        aperiodic-decision (evaluator/evaluation-decision (assoc high-variance-pop :tick 2)
                                                          {:eval-cadence :aperiodic
                                                           :aperiodic-variance-threshold 0.05})
        aperiodic-suppressed (evaluator/evaluation-decision (assoc high-variance-pop :tick 2)
                                                            {:eval-cadence :aperiodic
                                                             :aperiodic-variance-threshold 0.08})]
    (testing "tick zero always evaluates to seed an initial action portfolio"
      (is (true? (evaluator/evaluation-due? population {:eval-cadence :aperiodic}))))
    (testing "per-quarter fires every tick"
      (is (true? (:due? quarter-decision)))
      (is (= :per-quarter (:trigger quarter-decision))))
    (testing "per-course fires only when the last network-wide throughput delta clears the threshold"
      (is (true? (:due? course-decision)))
      (is (false? (:due? course-suppressed))))
    (testing "per-trainee fires only when at least one institution gained one trainee-equivalent"
      (is (true? (:due? trainee-decision)))
      (is (false? (:due? trainee-suppressed))))
    (testing "aperiodic fires only when live belief variance exceeds the configured threshold"
      (is (true? (:due? aperiodic-decision)))
      (is (false? (:due? aperiodic-suppressed))))))

(deftest engagement-step-routes-il-bundle-only-when-flagged
  (let [population (sub/make-population-empirical {:seed 0})
        candidate {:promote nil
                   :emphasize (first (keys (sub/empty-facet-vector)))}
        scored {:candidate candidate
                :G 0.0}
        captured (atom [])]
    (with-redefs [efe/v3-select-band-action
                  (fn [_pop band _ext-state _rng opts]
                    (swap! captured conj [band opts])
                    scored)
                  kernel/resolve-band-conflicts
                  (fn [_pop selections _thresholds]
                    {:resolved-band-actions selections})
                  kernel/step-kernel
                  (fn [pop _ext-state _seed _thresholds _actions]
                    pop)
                  trace/build-step-trace
                  (fn [_tick _band-selections _resolution]
                    {:routed true})]
      (eng/engagement-step population {} 42 eng/DEFAULT-THRESHOLDS)
      (let [unrouted @captured]
        (is (= 3 (count unrouted)))
        (is (every? (fn [[_ opts]] (not (contains? opts :il-bundle))) unrouted)))
      (reset! captured [])
      (eng/engagement-step population {:route-il-signals? true} 42 eng/DEFAULT-THRESHOLDS)
      (let [routed @captured
            bundle (get-in (second (first routed)) [:il-bundle])]
        (is (= 3 (count routed)))
        (is (every? (fn [[_ opts]] (contains? opts :il-bundle)) routed))
        (is (m/validate contracts/IlSignalBundle bundle))
        (is (= bundle (eng/aggregate-il-signal-bundle population)))))))

(deftest meta-monitor-contracts-and-disabled-path-noop
  (let [population (sub/make-population-empirical {:seed 0})
        stepped-default (eng/engagement-step population {} 42 eng/DEFAULT-THRESHOLDS)
        stepped-disabled (eng/engagement-step population {:enable-meta-monitor? false} 42 eng/DEFAULT-THRESHOLDS)
        stepped-enabled (eng/engagement-step population {:enable-meta-monitor? true} 42 eng/DEFAULT-THRESHOLDS)]
    (testing "meta-monitor config schema accepts the live knobs"
      (is (m/validate contracts/MetaMonitorConfig {}))
      (is (m/validate contracts/MetaMonitorConfig
                      {:enable-meta-monitor? true
                       :abstain-window 5
                       :abstain-rate-threshold 1.0
                       :abstain-min-streak 9
                       :belief-variance-threshold 0.0506
                       :belief-variance-min-streak 5
                       :free-energy-threshold 0.0004
                       :free-energy-min-streak 5
                       :r-a-attention-damping-relief 0.3})))
    (testing "flag absent and explicit false are bit-equivalent"
      (is (= stepped-default stepped-disabled)))
    (testing "enabling the monitor records additive state but does not change the step outcome"
      (is (= (strip-meta-monitor-artifacts stepped-default)
             (strip-meta-monitor-artifacts stepped-enabled)))
      (is (m/validate contracts/PopulationState stepped-enabled))
      (is (contains? stepped-enabled :r-a-attention))
      (is (contains? stepped-enabled :r-a-monitor-state))
      (is (m/validate contracts/RAMonitorState (:r-a-monitor-state stepped-enabled)))
      (is (contains? (::trace/step-trace stepped-enabled) :r-a-observation)))))

(deftest meta-monitor-explicit-false-is-run-level-noop
  (let [cfg (assoc (small-config) :seeds [0])
        default-run (run/run-config cfg)
        explicit-false-run (run/run-config (assoc cfg :ext-state {:enable-meta-monitor? false}))]
    (is (= (:trajectories default-run)
           (:trajectories explicit-false-run)))))

(deftest meta-monitor-institutional-panel-emits-attention
  (let [cfg (update (panel-config "figure-3-institutional" 0)
                    :ext-state
                    assoc
                    :enable-meta-monitor? true)
        result (run/run-config-finals cfg)
        final-pop (first (:final-pops result))
        attention (:r-a-attention final-pop)]
    (is (seq attention))
    (is (every? #(m/validate contracts/RATrigger %) attention))
    (is (m/validate contracts/PopulationState final-pop))
    (is (seq (get-in final-pop [::trace/step-trace :r-a-triggers])))))

(deftest meta-monitor-baseline-panel-stays-quiet-on-seed-zero
  (let [cfg (update (panel-config "figure-3-baseline" 0)
                    :ext-state
                    assoc
                    :enable-meta-monitor? true)
        result (run/run-config-finals cfg)
        final-pop (first (:final-pops result))]
    (is (empty? (:r-a-attention final-pop)))
    (is (m/validate contracts/PopulationState final-pop))
    (is (= [] (get-in final-pop [::trace/step-trace :r-a-triggers])))))

(deftest r-a-attention-capability-is-declared-and-binary
  (let [spec (sub/capability-by-id :r-a-attention)]
    (is (= :r-a-attention (:id spec)))
    (is (= :binary (:depth-gradient spec)))
    (is (= :meta-monitor (:activation-mode spec)))))

(deftest meta-monitor-baseline-panel-remains-bit-equivalent-when-enabled
  (let [off-cfg (panel-config "figure-3-baseline" 0)
        on-cfg (update (panel-config "figure-3-baseline" 0)
                       :ext-state
                       assoc
                       :enable-meta-monitor? true)
        off-run (run/run-config off-cfg)
        on-run (run/run-config on-cfg)]
    (is (= (normalize-trajectories-for-meta-monitor-equivalence (:trajectories off-run))
           (normalize-trajectories-for-meta-monitor-equivalence (:trajectories on-run))))))

(deftest r-a-attention-changes-institutional-run-when-enabled
  (let [off-cfg (panel-config "figure-3-institutional" 0)
        on-cfg (update (panel-config "figure-3-institutional" 0)
                       :ext-state
                       assoc
                       :enable-meta-monitor? true)
        off-run (run/run-config off-cfg)
        on-run (run/run-config on-cfg)]
    (is (not= (:trajectories off-run)
              (:trajectories on-run)))))

(deftest r-a-attention-trace-log-is-auditable
  (let [cfg (update (panel-config "figure-3-institutional" 0)
                    :ext-state
                    assoc
                    :enable-meta-monitor? true)
        result (run/run-config cfg)
        temp-dir (.toFile (java.nio.file.Files/createTempDirectory
                           "ukrn-v3-meta-trace"
                           (make-array java.nio.file.attribute.FileAttribute 0)))
        trace-path (.getAbsolutePath (io/file temp-dir "trace.csv"))
        _ (run/write-v3-trace-csv! result trace-path)
        {:keys [header rows idx]} (read-simple-csv trace-path)
        chosen-rows (filter #(= "true" (nth % (idx "chosen?"))) rows)
        activated-rows (filter #(not= "" (nth % (idx "r_a_activation_reasons"))) chosen-rows)]
    (is (= trace/TRACE-CSV-HEADER header))
    (is (seq activated-rows))
    (is (every? #(not= "" (nth % (idx "r_a_activation_institutions"))) activated-rows))
    (is (every? #(= "0.700000" (nth % (idx "r_a_activation_multiplier"))) activated-rows))))

(deftest survey-ingest-is-deterministic-and-valid
  (let [tmpdir (.toFile (java.nio.file.Files/createTempDirectory
                         "orp-survey-ingest"
                         (make-array java.nio.file.attribute.FileAttribute 0)))
        out-a (.getAbsolutePath (io/file tmpdir "assumptions-a.edn"))
        out-b (.getAbsolutePath (io/file tmpdir "assumptions-b.edn"))
        render-current (ingest/render-assumptions-v4-survey
                        (ingest/build-assumptions-v4-survey {}))]
    (ingest/write-assumptions-v4-survey! {:output-path out-a})
    (ingest/write-assumptions-v4-survey! {:output-path out-b})
    (let [data (edn/read-string (slurp out-a))]
      (is (= (slurp out-a) (slurp out-b)))
      (is (m/validate contracts/SurveyAssumptionsV4 data))
      (is (= render-current
             (slurp (io/file "/home/joe/code/ukrn-services-simulation/assumptions-v4-survey.edn")))))))

(deftest survey-name-matching-audit
  (let [data (ingest/build-assumptions-v4-survey {})]
    (is (= {"Cardiff University" "Cardiff University"
            "King's College London" "King's College London"
            "Newcastle University" "Newcastle University"
            "Oxford Brookes University" "Oxford Brookes University"
            "Royal Veterinary College" "Royal Veterinary College"
            "University of Bristol" "University of Bristol"
            "University of East Anglia" "University of East Anglia"
            "University of Glasgow" "University of Glasgow"
            "University of Liverpool" "University of Liverpool"
            "University of Reading" "University of Reading"
            "University of Sheffield" "University of Sheffield"
            "University of Surrey" "University of Surrey"
            "University of Wolverhampton" "University of Wolverhampton"}
           (:name-mapping data)))
    (is (= ["Keele University"
            "University College London (UCL)"
            "University of Edinburgh"
            "University of Leeds"
            "University of Oxford"
            "University of Southampton"
            "University of Sussex"]
           (:unmatched-survey-institutions data)))
    (is (= ["University of Aberdeen"
            "University of Manchester"
            "University of Northumbria"]
           (:unmatched-simulation-institutions data)))))

(deftest survey-prior-blending-boundary-cases
  (let [inst-name "King's College London"
        inst-state (sample-il-state inst-name)
        synthetic (sub/il-signal-from-state inst-state {})
        fully-surveyed (sub/il-signal-from-state
                        inst-state
                        {:use-survey-priors? true
                         :survey-priors (custom-survey-priors inst-name 1.0 0.25)})
        fully-synthetic (sub/il-signal-from-state
                         inst-state
                         {:use-survey-priors? true
                          :survey-priors (custom-survey-priors inst-name 0.0 0.25)})
        interpolated (sub/il-signal-from-state
                      inst-state
                      {:use-survey-priors? true
                       :survey-priors (custom-survey-priors inst-name 0.25 0.25)})]
    (testing "flag-off path is unchanged"
      (is (= synthetic
             (sub/il-signal-from-state
              inst-state
              {:use-survey-priors? false
               :survey-priors (custom-survey-priors inst-name 1.0 0.25)}))))
    (testing "gamma = 1 takes the survey value for in-scope channels"
      (is (approx= 0.9 (get-in fully-surveyed [:to-tm :local-capacity])))
      (is (approx= 0.8 (get-in fully-surveyed [:to-tm :delivery-readiness])))
      (is (approx= 0.7 (get-in fully-surveyed [:to-evaluator :local-evidence-readiness])))
      (is (approx= 0.6 (get-in fully-surveyed [:to-evaluator :practice-observability])))
      (is (approx= 0.25 (get-in fully-surveyed [:to-evaluator :evaluation-loop-depth])))
      (is (= (get-in synthetic [:to-tm :attendance-signal])
             (get-in fully-surveyed [:to-tm :attendance-signal])))
      (is (= (:to-convener synthetic) (:to-convener fully-surveyed))))
    (testing "gamma = 0 returns the synthetic projection"
      (is (= synthetic fully-synthetic)))
    (testing "intermediate gamma interpolates linearly"
      (is (approx= (+ (* 0.25 0.9)
                      (* 0.75 (get-in synthetic [:to-tm :local-capacity])))
                   (get-in interpolated [:to-tm :local-capacity])))
      (is (approx= (+ (* 0.25 0.25)
                      (* 0.75 (get-in synthetic [:to-evaluator :evaluation-loop-depth])))
                   (get-in interpolated [:to-evaluator :evaluation-loop-depth]))))))

(deftest unsurveyed-institutions-stay-synthetic-under-survey-flag
  (let [inst-state (sample-il-state "University of Aberdeen")
        synthetic (sub/il-signal-from-state inst-state {})
        survey-data (ingest/build-assumptions-v4-survey {})
        blended (sub/il-signal-from-state
                 inst-state
                 {:use-survey-priors? true
                  :survey-priors survey-data})]
    (is (= 0.0 (get-in survey-data [:per-institution "University of Aberdeen" :observation-precision])))
    (is (= synthetic blended))))

(deftest deterministic-seeds-and-smoke-results
  (let [cfg (small-config)
        run-a (run/run-config cfg)
        run-b (run/run-config cfg)
        finals-a (run/run-config-finals cfg)
        finals-b (run/run-config-finals cfg)]
    (is (= run-a run-b))
    (is (= finals-a finals-b))
    (doseq [pop (:final-pops finals-a)
            inst (:institution-states pop)
            value [(:starting-D inst)
                   (:starting-A inst)
                   (:current-D inst)
                   (:current-A inst)
                   (:t1-cumulative inst)
                   (:t1-quarterly-baseline inst)]]
      (is (finite-number? value)))))

(deftest non-quarterly-cadences-diverge-from-per-quarter
  (let [population-fn (fn [_seed]
                        (-> (sub/make-population-empirical {:seed 0})
                            (with-full-ukrns-stack)
                            (scale-baselines 0.02)))
        base-config {:config-id "cadence-test"
                     :thresholds eng/DEFAULT-THRESHOLDS
                     :horizon 4
                     :population-fn population-fn}
        per-quarter (run/run-config (assoc base-config
                                           :ext-state {}
                                           :seeds [7]))
        explicit-per-quarter (run/run-config (assoc base-config
                                                    :ext-state {:eval-cadence :per-quarter}
                                                    :seeds [7]))
        per-course (run/run-config (assoc base-config
                                          :ext-state {:eval-cadence :per-course
                                                      :per-course-throughput-threshold 10.0}
                                          :seeds [7]))
        per-trainee (run/run-config (assoc base-config
                                           :ext-state {:eval-cadence :per-trainee}
                                           :seeds [7]))
        aperiodic (run/run-config (assoc base-config
                                         :ext-state {:eval-cadence :aperiodic
                                                     :aperiodic-variance-threshold 1.0}
                                         :seeds [7]))]
    (is (= (:trajectories per-quarter) (:trajectories explicit-per-quarter)))
    (is (not= (:trajectories per-quarter) (:trajectories per-course)))
    (is (not= (:trajectories per-quarter) (:trajectories per-trainee)))
    (is (not= (:trajectories per-quarter) (:trajectories aperiodic)))))

(deftest locus-composition-sums-contributions-and-trainee-noops
  (let [population (-> (sub/make-population-empirical {:seed 0})
                       (with-full-ukrns-stack))
        candidate (or (second (dyn/generate-candidates population :high {}))
                      (first (dyn/generate-candidates population :high {})))
        central-evaluators (evaluator/evaluators-for-band population :high {:eval-locus :ukrn-s-central})
        institutional-evaluators (evaluator/evaluators-for-band population :high {:eval-locus :institutional})
        composite-evaluators (evaluator/evaluators-for-band population :high {:eval-locus [:ukrn-s-central :institutional]})
        trainee-evaluators (evaluator/evaluators-for-band population :high {:eval-locus :trainee})
        central-score (efe/score-candidate-belief-aware candidate population {} {:band :high
                                                                                 :seed 42
                                                                                 :evaluators central-evaluators
                                                                                 :eval-locus-composite-rule :sum})
        institutional-score (efe/score-candidate-belief-aware candidate population {} {:band :high
                                                                                       :seed 42
                                                                                       :evaluators institutional-evaluators
                                                                                       :eval-locus-composite-rule :sum})
        composite-score (efe/score-candidate-belief-aware candidate population {} {:band :high
                                                                                   :seed 42
                                                                                   :evaluators composite-evaluators
                                                                                   :eval-locus-composite-rule :sum})
        trainee-score (efe/score-candidate-belief-aware candidate population {} {:band :high
                                                                                 :seed 42
                                                                                 :evaluators trainee-evaluators
                                                                                 :eval-locus-composite-rule :sum})]
    (testing "composite locus uses additive composition"
      (is (= :sum (:eval-locus-composite-rule composite-score)))
      (is (approx= (+ (:G central-score) (:G institutional-score))
                   (:G composite-score)))
      (is (approx= (+ (:priority-alignment central-score)
                      (:priority-alignment institutional-score))
                   (:priority-alignment composite-score))))
    (testing "trainee locus is an explicit no-op until recipient-level data exists"
      (is (= 0.0 (:G trainee-score)))
      (is (every? :no-op? (:evaluator-contributions trainee-score)))
      (is (= :trainee (:eval-locus (first (:evaluator-contributions trainee-score))))))))

(deftest non-central-loci-diverge-from-central-and-cadence-remains-orthogonal
  (let [population-fn (fn [_seed]
                        (-> (sub/make-population-empirical {:seed 0})
                            (with-full-ukrns-stack)
                            (scale-baselines 0.02)))
        base-config {:config-id "locus-test"
                     :thresholds eng/DEFAULT-THRESHOLDS
                     :horizon 4
                     :population-fn population-fn
                     :seeds [7]}
        default-central (run/run-config (assoc base-config :ext-state {}))
        explicit-central (run/run-config (assoc base-config
                                               :ext-state {:eval-locus :ukrn-s-central}))
        institutional (run/run-config (assoc base-config
                                             :ext-state {:eval-locus :institutional}))
        composite (run/run-config (assoc base-config
                                         :ext-state {:eval-locus [:ukrn-s-central :institutional]}))
        institutional-per-course (run/run-config (assoc base-config
                                                        :ext-state {:eval-locus :institutional
                                                                    :eval-cadence :per-course
                                                                    :per-course-throughput-threshold 10.0}))]
    (testing "default locus matches explicit central locus"
      (is (= (:trajectories default-central) (:trajectories explicit-central))))
    (testing "institutional locus changes the trajectory relative to central"
      (is (not= (:trajectories default-central) (:trajectories institutional))))
    (testing "composite central+institutional differs from either component alone"
      (is (not= (:trajectories composite) (:trajectories default-central)))
      (is (not= (:trajectories composite) (:trajectories institutional))))
    (testing "cadence and locus can vary independently on the same run surface"
      (is (not= (:trajectories institutional) (:trajectories institutional-per-course))))))

(deftest inst-eval-loops-network-effect-is-thresholded-and-configurable
  (let [base-pop (with-full-ukrns-stack (sub/make-population-empirical {:seed 0}))
        band-actions (noop-band-actions)
        under-threshold 4
        at-threshold dyn/DEFAULT-INST-EVAL-LOOPS-NETWORK-THRESHOLD
        low-result (dyn/step-with-band-actions
                    base-pop
                    {:inst-eval-loops-inst-adoption-overrides
                     (inst-eval-loops-adoption-overrides base-pop under-threshold)
                     :inst-eval-loops-network-threshold 5}
                    11
                    band-actions)
        high-result (dyn/step-with-band-actions
                     base-pop
                     {:inst-eval-loops-inst-adoption-overrides
                      (inst-eval-loops-adoption-overrides base-pop at-threshold)
                      :inst-eval-loops-network-threshold 5}
                     11
                     band-actions)
        raised-threshold-result (dyn/step-with-band-actions
                                 base-pop
                                 {:inst-eval-loops-inst-adoption-overrides
                                  (inst-eval-loops-adoption-overrides base-pop at-threshold)
                                  :inst-eval-loops-network-threshold 6}
                                 11
                                 band-actions)
        low-systematisation (mean-npt low-result :systematisation)
        high-systematisation (mean-npt high-result :systematisation)
        raised-threshold-systematisation (mean-npt raised-threshold-result :systematisation)]
    (testing "crossing the default threshold raises the A-side effect"
      (is (> (dyn/a-side-lever-effectiveness {:inst-eval-loops-network-threshold 5}
                                             at-threshold)
             (dyn/a-side-lever-effectiveness {:inst-eval-loops-network-threshold 5}
                                             under-threshold)))
      (is (> high-systematisation low-systematisation)))
    (testing "changing the threshold suppresses the effect for the same adopter count"
      (is (> (dyn/a-side-lever-effectiveness {:inst-eval-loops-network-threshold 5}
                                             at-threshold)
             (dyn/a-side-lever-effectiveness {:inst-eval-loops-network-threshold 6}
                                             at-threshold)))
      (is (> high-systematisation raised-threshold-systematisation)))))

(deftest runner-csv-smoke-test
  (let [cfg (small-config)
        run-result (run/run-config cfg)
        finals-result (run/run-config-finals cfg)
        temp-dir (.toFile (java.nio.file.Files/createTempDirectory "ukrn-v2-test"
                                                                   (make-array java.nio.file.attribute.FileAttribute 0)))
        traj-path (.getAbsolutePath (io/file temp-dir "trajectories.csv"))
        finals-path (.getAbsolutePath (io/file temp-dir "finals.csv"))]
    (run/write-trajectories-csv! run-result traj-path)
    (run/write-finals-csv! finals-result finals-path)
    (let [traj-lines (str/split-lines (slurp traj-path))
          finals-lines (str/split-lines (slurp finals-path))
          traj-header (str/split (first traj-lines) #"," -1)
          finals-header (str/split (first finals-lines) #"," -1)
          traj-numeric-idx [5 6 9]
          finals-numeric-idx [4 5 6 7 12]]
      (is (= run/TRAJECTORY-CSV-HEADER traj-header))
      (is (= run/FINALS-CSV-HEADER finals-header))
      (doseq [line (rest traj-lines)
              :let [row (str/split line #"," -1)]]
        (doseq [idx traj-numeric-idx]
          (is (finite-number? (Double/parseDouble (nth row idx)))))
        (when-let [tick (not-empty (nth row 10))]
          (is (integer? (Integer/parseInt tick)))))
      (doseq [line (rest finals-lines)
              :let [row (str/split line #"," -1)]]
        (doseq [idx finals-numeric-idx]
          (is (finite-number? (Double/parseDouble (nth row idx)))))
        (when-let [tick (not-empty (nth row 13))]
          (is (integer? (Integer/parseInt tick))))))))

(deftest empirical-recovery-invariant
  (let [{:keys [matches results]} (recovery-summary)]
    (is (>= matches 9))
    (is (= 10 (count results)))))

(deftest scenario-invariants
  (let [baseline (run/run-config-finals (scenario-config "baseline"))
        eval-lesion (run/run-config-finals (scenario-config "eval-lesion"))
        ra-lesion (run/run-config-finals (scenario-config "ra-lesion"))
        rosy (run/run-config-finals (scenario-config "rosy"))
        baseline-absorbed (overall-cell-mean baseline :absorbed)
        eval-absorbed (overall-cell-mean eval-lesion :absorbed)
        baseline-multiplied (overall-cell-mean baseline :multiplied)
        rosy-multiplied (overall-cell-mean rosy :multiplied)
        baseline-mismatch (overall-cell-mean baseline :mismatch)
        ra-mismatch (overall-cell-mean ra-lesion :mismatch)
        ;; Under v3 (HO-08b post-fix), RA-lesion's effect surfaces primarily
        ;; in Multiplied → Absorbed (boundary institutions drop out of
        ;; Multiplied; substrate-floor institutions stay in Mismatch
        ;; regardless of lesion). Adding the Absorbed-count assertion
        ;; below makes that contrast load-bearing rather than the
        ;; substrate-floor-only Mismatch count, which is structurally
        ;; insensitive to RA-lesion. The Mismatch >= assertion is kept as
        ;; a non-regression guard.
        baseline-absorbed' baseline-absorbed
        ra-absorbed (overall-cell-mean ra-lesion :absorbed)]
    (is (> eval-absorbed baseline-absorbed))
    (is (> rosy-multiplied baseline-multiplied))
    (is (>= ra-mismatch baseline-mismatch))
    (is (>= ra-absorbed baseline-absorbed'))))

(deftest higher-starting-t1-yields-higher-final-d-under-fixed-stack
  (let [profile (first sub/empirical-profiles-v3)
        cap-state (zipmap (map :id sub/ukrns-capabilities) (repeat 5))
        base-ident {:tag "LOW"
                    :band :middle
                    :reach 0.03
                    :observed-mode (:observed-mode profile)
                    :description (:description profile)
                    :institution-name (:institution-name profile)
                    :t1-quarterly-baseline 20.0}
        low-inst (sub/institution-state-from-npt
                  (assoc base-ident :t1-cumulative 50.0)
                  (:npt profile))
        high-inst (sub/institution-state-from-npt
                   (assoc base-ident :tag "HIGH" :t1-cumulative 100.0)
                   (:npt profile))
        low-step (dyn/step-institution low-inst cap-state
                                       [:preregistration :stem]
                                       0
                                       (dyn/make-rng 7)
                                       {}
                                       0)
        high-step (dyn/step-institution high-inst cap-state
                                        [:preregistration :stem]
                                        0
                                        (dyn/make-rng 7)
                                        {}
                                        0)]
    (is (> (:current-D high-step) (:current-D low-step)))))

(deftest final-d-tracks-t1
  (let [result (run/run-config-finals (scenario-config "baseline"))]
    (doseq [pop (:final-pops result)
            inst (:institution-states pop)
            :let [start-d (:starting-D inst)
                  final-d (:current-D inst)
                  t1-start (:t1-cumulative-at-tick0 inst)
                  t1-end (:t1-cumulative inst)]]
      (is (>= final-d start-d))
      (when (> final-d start-d)
        (is (> t1-end t1-start))))))
