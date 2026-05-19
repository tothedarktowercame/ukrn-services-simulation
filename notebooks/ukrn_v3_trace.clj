(ns notebooks.ukrn-v3-trace
  "Trace emission helpers for the v3 runner.

   HO-09 is additive: the live runner's state evolution is unchanged. This
   namespace extracts per-band decision traces already produced by the v3
   selector / conflict-resolution layer and renders them as CSV rows."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]))

(def TRACE-TOP-K
  "Total number of rows emitted per (seed, tick, band): the chosen candidate
   plus the best-ranked non-chosen alternatives."
  3)

(def TRACE-CSV-HEADER
  ["config_id" "seed" "tick" "band"
   "candidate_rank" "chosen?" "abstained?"
   "promote" "emphasize"
   "G" "risk" "ambiguity" "pattern_efe" "budget_feasibility_penalty" "priority_alignment"
   "raw_risk" "raw_ambiguity" "raw_pattern_efe" "raw_priority_alignment"
   "budget_at_risk_count"
   "pattern_efe_variant"
   "applied?" "charged_setup_cost" "remaining_setup_budget" "drop_reason"
   "r_a_activation_reasons" "r_a_activation_institutions" "r_a_activation_multiplier"])

(defn- candidate
  [action]
  (or (:candidate action) action))

(defn candidate-key
  [action]
  (let [{:keys [promote emphasize]} (candidate action)]
    [promote emphasize]))

(defn build-step-trace
  "Builds the per-tick trace payload attached by engagement-step.

   `band-selections` are the selector outputs before conflict resolution.
   `resolution` is the map returned by resolve-band-conflicts."
  [decision-tick band-selections resolution]
  {:decision-tick decision-tick
   :bands (into {}
                (for [band [:high :middle :thin]
                      :let [selected (get band-selections band)
                            resolution-row (first (filter #(= band (:band %))
                                                          (:resolution-trace resolution)))
                            pattern-variant (or (:pattern-efe-variant selected) :r1)]]
                  [band {:selected selected
                         :resolution resolution-row
                         :pattern-efe-variant pattern-variant}]))})

(defn- format-bool
  [x]
  (if (nil? x) "" (str (boolean x))))

(defn- format-double
  [x]
  (if (number? x)
    (format "%.6f" (double x))
    ""))

(defn- format-keywordish
  [x]
  (cond
    (keyword? x) (name x)
    (string? x) x
    (nil? x) ""
    :else (str x)))

(defn- format-emphasize
  [emphasize]
  (if (and (vector? emphasize) (= 2 (count emphasize)))
    (str (name (first emphasize)) "|" (name (second emphasize)))
    ""))

(defn- format-r-a-reasons
  [activations]
  (if (seq activations)
    (str/join "|" (map (comp name :reason) activations))
    ""))

(defn- format-r-a-institutions
  [activations]
  (if (seq activations)
    (str/join "|" (distinct (mapcat :institutions activations)))
    ""))

(defn- format-r-a-multiplier
  [activations]
  (if (seq activations)
    (format-double (:multiplier (first activations)))
    ""))

(defn- chosen-and-alternatives
  [selected]
  (let [chosen-key (candidate-key selected)
        ranked (vec (sort-by :G (:scored-candidates selected)))
        alternatives (->> ranked
                          (remove #(= chosen-key (candidate-key %)))
                          (take (dec TRACE-TOP-K))
                          vec)]
    (into [selected] alternatives)))

(defn band-trace-rows
  "Pure extraction of CSV rows for one (seed, tick, band) trace."
  [config-id seed step-trace band]
  (let [{:keys [decision-tick bands]} step-trace
        {:keys [selected resolution pattern-efe-variant]} (get bands band)
        abstained? (true? (:abstained? selected))
        rows (chosen-and-alternatives selected)]
    (map-indexed
     (fn [idx scored]
       (let [{:keys [promote emphasize]} (candidate scored)
             chosen? (= idx 0)
             resolution-fields (when chosen? resolution)
             activations (when chosen? (:r-a-attention-activations scored))]
         [config-id seed decision-tick (name band)
          idx
          (format-bool chosen?)
          (format-bool abstained?)
          (format-keywordish promote)
          (format-emphasize emphasize)
          (format-double (:G scored))
          (format-double (:risk scored))
          (format-double (:ambiguity scored))
          (format-double (:pattern-efe scored))
          (format-double (:budget-feasibility-penalty scored))
          (format-double (:priority-alignment scored))
          (format-double (:raw-risk scored))
          (format-double (:raw-ambiguity scored))
          (format-double (:raw-pattern-efe scored))
          (format-double (:raw-priority-alignment scored))
          (or (:budget-at-risk-count scored) "")
          (format-keywordish pattern-efe-variant)
          (format-bool (:applied? resolution-fields))
          (format-double (:charged-setup-cost resolution-fields))
          (format-double (:remaining-setup-budget resolution-fields))
          (format-keywordish (:drop-reason resolution-fields))
          (format-r-a-reasons activations)
          (format-r-a-institutions activations)
          (format-r-a-multiplier activations)]))
     rows)))

(defn trajectory-trace-rows
  "Pure extraction of all trace rows for one seed trajectory."
  [config-id seed trajectory]
  (mapcat (fn [pop]
            (when-let [step-trace (::step-trace pop)]
              (mapcat #(band-trace-rows config-id seed step-trace %)
                      [:high :middle :thin])))
          trajectory))

(defn run-result-trace-rows
  "Pure extraction of all trace rows for a run-config result."
  [{:keys [config-id seeds-run trajectories]}]
  (mapcat (fn [[seed trajectory]]
            (trajectory-trace-rows config-id seed trajectory))
          (map vector seeds-run trajectories)))

(defn write-v3-trace-csv!
  "Write HO-09 trace rows for a run-config result."
  [run-result out-path]
  (with-open [w (io/writer out-path)]
    (.write w (str (str/join "," TRACE-CSV-HEADER) "\n"))
    (doseq [row (run-result-trace-rows run-result)]
      (.write w (str (str/join "," row) "\n")))))
