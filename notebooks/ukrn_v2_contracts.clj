(ns notebooks.ukrn-v2-contracts
  "Machine-checkable contracts for the v11 simulation's public API."
  (:require [malli.core :as m]
            [notebooks.ukrn-v2-substrate :as sub]))

(def Band
  [:enum :high :middle :thin])

(def ModeCell
  (into [:enum] sub/MODE-CELLS))

(def Numeric
  [:and number? [:fn {:error/message "finite numeric value required"}
                 (fn [x]
                   (let [d (double x)]
                     (and (not (Double/isNaN d))
                          (not (Double/isInfinite d)))))]])

(def OptionalNumeric
  [:maybe Numeric])

(def BeliefState
  "v3 AIF belief state for one institution over the observed (D, A) coordinates.
   Added in Phase 1 of tech_note_v12_v3_runner_aif_completion.md."
  [:map
   [:mean-D Numeric]
   [:mean-A Numeric]
   [:var-D Numeric]
   [:var-A Numeric]])

(def NptFactorMap
  [:map
   [:differentiation Numeric]
   [:communal-spec Numeric]
   [:individual-spec Numeric]
   [:internalisation Numeric]
   [:initiation Numeric]
   [:enrolment Numeric]
   [:legitimation Numeric]
   [:activation Numeric]
   [:interactional-work Numeric]
   [:relational-integ Numeric]
   [:skill-set-work Numeric]
   [:contextual-integ Numeric]
   [:systematisation Numeric]
   [:communal-appraisal Numeric]
   [:individual-appraisal Numeric]
   [:reconfiguration Numeric]])

(def FacetState
  [:map
   [:reach Numeric]
   [:uptake Numeric]])

(def IlSignalToTm
  [:map
   [:local-capacity Numeric]
   [:attendance-signal Numeric]
   [:delivery-readiness Numeric]
   [:engagement-status [:enum :active :paused :truncated]]])

(def IlSignalToEvaluator
  [:map
   [:local-evidence-readiness Numeric]
   [:practice-observability Numeric]
   [:evaluation-loop-depth Numeric]])

(def IlSignalToConvener
  [:map
   [:ref-posture Numeric]
   [:rdm-ref-context Numeric]
   [:sector-alignment Numeric]
   [:ukri-ref-docs-available? boolean?]
   [:indicators-substrate-mature? boolean?]])

(def IlSignal
  [:map
   [:to-tm IlSignalToTm]
   [:to-evaluator IlSignalToEvaluator]
   [:to-convener IlSignalToConvener]])

(def IlSignalEngagementDistribution
  [:map
   [:active Numeric]
   [:paused Numeric]
   [:truncated Numeric]])

(def IlSignalTmBundle
  [:map
   [:local-capacity Numeric]
   [:attendance-signal Numeric]
   [:delivery-readiness Numeric]
   [:engagement-status IlSignalEngagementDistribution]])

(def IlSignalEvaluatorBundle
  [:map
   [:local-evidence-readiness Numeric]
   [:practice-observability Numeric]
   [:evaluation-loop-depth Numeric]])

(def IlSignalConvenerBundle
  [:map
   [:ref-posture Numeric]
   [:rdm-ref-context Numeric]
   [:sector-alignment Numeric]
   [:ukri-ref-docs-available? Numeric]
   [:indicators-substrate-mature? Numeric]])

(def IlSignalBundle
  [:map
   [:tm-bundle IlSignalTmBundle]
   [:evaluator-bundle IlSignalEvaluatorBundle]
   [:convener-bundle IlSignalConvenerBundle]])

(def EvalCadence
  [:enum :per-quarter :per-course :per-trainee :aperiodic])

(def EvalLocusKeyword
  [:enum :ukrn-s-central :institutional :trainer :trainee])

(def EvalLocus
  [:or EvalLocusKeyword [:vector EvalLocusKeyword]])

(def EvaluationCadenceConfig
  "Schema for the cadence/locus evaluator knobs.
   This intentionally covers only the explicit evaluation-control keys, not
   the entire open-ended ext-state map used elsewhere in the simulation."
  [:map
   [:eval-cadence {:optional true} EvalCadence]
   [:eval-locus {:optional true} EvalLocus]
   [:per-course-throughput-threshold {:optional true} Numeric]
   [:aperiodic-variance-threshold {:optional true} Numeric]])

(def MetaMonitorConfig
  [:map
   [:enable-meta-monitor? {:optional true} boolean?]
   [:abstain-window {:optional true} pos-int?]
   [:abstain-rate-threshold {:optional true} Numeric]
   [:abstain-min-streak {:optional true} pos-int?]
   [:belief-variance-threshold {:optional true} Numeric]
   [:belief-variance-min-streak {:optional true} pos-int?]
   [:free-energy-threshold {:optional true} Numeric]
   [:free-energy-min-streak {:optional true} pos-int?]
   [:r-a-attention-damping-relief {:optional true} Numeric]])

(def EvaluatorState
  "Persisted evaluator memory used to carry last resolved actions and the
   last observed throughput snapshot between ticks."
  [:map
   [:last-band-actions [:map-of Band map?]]
   [:last-evaluation-tick [:maybe int?]]
   [:last-trigger keyword?]
   [:last-total-t1 Numeric]
   [:last-inst-t1-cumulative [:map-of [:or string? keyword?] Numeric]]])

(def RATriggerReason
  [:enum :abstain-rate-high :variance-rising :f-above-ceiling])

(def RATrigger
  [:map
   [:reason RATriggerReason]
   [:tick int?]
   [:streak pos-int?]
   [:rate {:optional true} Numeric]
   [:var-D {:optional true} Numeric]
   [:var-A {:optional true} Numeric]
   [:institution {:optional true} string?]
   [:f {:optional true} Numeric]
   [:details map?]])

(def RAAttention
  [:vector RATrigger])

(def RAAbstainMonitorState
  [:map
   [:recent-rates [:vector Numeric]]
   [:rolling-rate Numeric]
   [:streak int?]])

(def RAVarianceInstitutionState
  [:map
   [:streak int?]
   [:last-var-D Numeric]
   [:last-var-A Numeric]
   [:last-status keyword?]])

(def RAFreeEnergyInstitutionState
  [:map
   [:streak int?]
   [:last-f Numeric]
   [:last-status keyword?]
   [:last-band Band]])

(def RAMonitorState
  [:map
   [:abstain-rate RAAbstainMonitorState]
   [:belief-variance
    [:map
     [:by-institution [:map-of string? RAVarianceInstitutionState]]]]
   [:free-energy-floor
    [:map
     [:by-institution [:map-of string? RAFreeEnergyInstitutionState]]]]])

(def SurveyPriorScalar
  [:or Numeric [:= :synthetic] [:= :per-institution]])

(def SurveyPracticeWeights
  [:map-of keyword? Numeric])

(def SurveySectorAggregates
  [:map
   [:use-aggregate Numeric]
   [:awareness-aggregate Numeric]
   [:practice-observability Numeric]
   [:gap Numeric]])

(def SurveySignalPriorsToTm
  [:map
   [:local-capacity SurveyPriorScalar]
   [:delivery-readiness SurveyPriorScalar]
   [:attendance-signal SurveyPriorScalar]])

(def SurveySignalPriorsToEvaluator
  [:map
   [:local-evidence-readiness SurveyPriorScalar]
   [:practice-observability SurveyPriorScalar]
   [:evaluation-loop-depth SurveyPriorScalar]])

(def SurveySignalPriors
  [:map
   [:to-tm SurveySignalPriorsToTm]
   [:to-evaluator SurveySignalPriorsToEvaluator]
   [:to-convener [:= :synthetic]]])

(def SurveyInstitutionIlSignalOverrides
  [:map
   [:to-evaluator {:optional true}
    [:map
     [:evaluation-loop-depth Numeric]]]])

(def SurveyInstitutionEntry
  [:map
   [:n int?]
   [:n-surveyed [:maybe int?]]
   [:n-staff [:maybe int?]]
   [:n-pgr [:maybe int?]]
   [:response-rate OptionalNumeric]
   [:observation-precision Numeric]
   [:overrides [:map-of keyword? any?]]
   [:il-signal-overrides SurveyInstitutionIlSignalOverrides]])

(def SurveyAssumptionsV4
  [:map
   [:metadata
    [:map
     [:source-files [:vector string?]]
     [:script-version int?]
     [:scope [:= :reduced-public-data]]
     [:kappa Numeric]
     [:curiosity-floor Numeric]
     [:generated-at string?]]]
   [:sector
    [:map
     [:practice-weights
      [:map
       [:use SurveyPracticeWeights]
       [:awareness SurveyPracticeWeights]]]
     [:aggregates SurveySectorAggregates]
     [:il-signal-priors SurveySignalPriors]]]
   [:per-institution [:map-of string? SurveyInstitutionEntry]]
   [:name-mapping [:map-of string? string?]]
   [:unmatched-survey-institutions [:vector string?]]
   [:unmatched-simulation-institutions [:vector string?]]])

(def InstitutionState
  [:map
   [:differentiation Numeric]
   [:communal-spec Numeric]
   [:individual-spec Numeric]
   [:internalisation Numeric]
   [:initiation Numeric]
   [:enrolment Numeric]
   [:legitimation Numeric]
   [:activation Numeric]
   [:interactional-work Numeric]
   [:relational-integ Numeric]
   [:skill-set-work Numeric]
   [:contextual-integ Numeric]
   [:systematisation Numeric]
   [:communal-appraisal Numeric]
   [:individual-appraisal Numeric]
   [:reconfiguration Numeric]
   [:tag string?]
   [:band Band]
   [:reach Numeric]
   [:starting-D Numeric]
   [:starting-A Numeric]
   [:current-D Numeric]
   [:current-A Numeric]
   [:mu BeliefState]
   [:facets [:map-of [:tuple keyword? keyword?] FacetState]]
   [:priorities [:map-of keyword? any?]]
   [:inst-capabilities [:map-of keyword? int?]]
   [:il-signal IlSignal]
   [:budget Numeric]
   [:engagement-status [:enum :active :paused :truncated]]
   [:integrated-value Numeric]
   [:truncation-tick [:maybe int?]]
   [:truncation-cause [:maybe keyword?]]
   [:mode-history [:vector ModeCell]]
   [:t1-cumulative Numeric]
   [:t1-cumulative-at-tick0 Numeric]
   [:t1-quarterly-baseline Numeric]
   [:observed-mode [:maybe keyword?]]
   [:description [:maybe string?]]
   [:institution-name [:maybe string?]]
   [:target-D OptionalNumeric]
   [:target-A OptionalNumeric]])

(def PopulationState
  [:map
   [:tick int?]
   [:institution-states [:vector InstitutionState]]
   [:ukrns-capabilities [:map-of keyword? int?]]
   [:ukrns-capability-onboarding-history [:vector [:tuple int? keyword?]]]
   [:evaluator-state {:optional true} EvaluatorState]
   [:r-a-attention {:optional true} RAAttention]
   [:r-a-monitor-state {:optional true} RAMonitorState]
   [:competitor-table map?]])

(def RunConfigResult
  [:map
   [:config-id string?]
   [:config map?]
   [:seeds-run [:vector int?]]
   [:trajectories [:vector [:vector PopulationState]]]])

(def RunConfigFinalsResult
  [:map
   [:config-id string?]
   [:config map?]
   [:seeds-run [:vector int?]]
   [:final-pops [:vector PopulationState]]])

(def MeanAndCi
  [:map
   [:mean Numeric]
   [:ci [:tuple Numeric Numeric]]])

(def AggregatePopulationResult
  [:map
   [:config-id string?]
   [:n-seeds int?]
   [:cells [:vector ModeCell]]
   [:per-band [:map
               [:high [:map
                       [:multiplied MeanAndCi]
                       [:absorbed MeanAndCi]
                       [:latent MeanAndCi]
                       [:mismatch MeanAndCi]]]
               [:middle [:map
                         [:multiplied MeanAndCi]
                         [:absorbed MeanAndCi]
                         [:latent MeanAndCi]
                         [:mismatch MeanAndCi]]]
               [:thin [:map
                       [:multiplied MeanAndCi]
                       [:absorbed MeanAndCi]
                       [:latent MeanAndCi]
                       [:mismatch MeanAndCi]]]
               [:overall [:map
                          [:multiplied MeanAndCi]
                          [:absorbed MeanAndCi]
                          [:latent MeanAndCi]
                          [:mismatch MeanAndCi]]]]]
   [:total-integrated-value MeanAndCi]])

(defn validate!
  "Throw with explain data if a value violates the named schema."
  [schema-name schema value]
  (when-not (m/validate schema value)
    (throw (ex-info (str schema-name " contract failed")
                    {:schema schema-name
                     :explain (m/explain schema value)})))
  value)
