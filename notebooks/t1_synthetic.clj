(ns notebooks.t1-synthetic
  "T1 NPT synthetic-data generator and (D, A_T3) vs (D, A_T1) projection script.

   Purpose. The MRA-23/24-42968 wave is the trainee-side NPT counterpart to
   the 10-trainer T3 focus-group data already loaded in assumptions-v3.edn.
   The wave is ethics-approved and planned (and is now an inherited deliverable
   from ORP rather than something UKRN-S commissions). This script:

   1. Generates synthetic T1 NPT scores for the 10 T3-anchored institutions
      across five annual waves (Y1 end → Y5 end), using a mode-conditioned
      synthesis that mimics what would plausibly land if the wave actually
      ran each year. Synthesis spec is documented under :t1-synthesis-spec
      in the output EDN.
   2. Writes the synthetic data to assumptions-v3a.edn alongside the
      existing v3 priors.
   3. Computes A from the trainee-side NPT vector at each wave (using the
      same min(SM, CP, VI) pattern-strength formula the v3 substrate uses
      for A_T3), with NPT factors not measured by the T1 instrument
      defaulted to 0.4 (the existing nil-fallback convention).
   4. Writes a comparison CSV (notebooks/t1_projection_compare.csv) showing,
      per institution per wave: D (unchanged from T1 throughput), A_T3
      (from trainer-side NPT), A_T1 (from trainee-side NPT, synthetic),
      A_gap (A_T3 - A_T1), and the four-tier classification.

   The T1 instrument (~/npt/t1_interview_instrument(2).docx) covers
   10 of 16 NPT factors. Q1 → 1.1, 1.2; Q2 → 2.3, 2.4; Q3 → 2.1, 2.2;
   Q4 → 3.3, 3.4; Q5 → 4.1, 4.2; Q6 (optional) → 4.4. Factors NOT covered
   by T1: 1.3 individual-spec, 1.4 internalisation, 3.1 interactional-work,
   3.2 relational-integ, 4.3 individual-appraisal. These remain T3-only
   and default to 0.4 in any T1-derived projection.

   This script does not modify the existing simulation; it is additive."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.pprint :as pp]))

;; ============================================================
;; Load v3 priors
;; ============================================================

(def v3-path "assumptions-v3.edn")
(def v3a-path "assumptions-v3a.edn")
(def out-csv "notebooks/t1_projection_compare.csv")

(def v3 (edn/read-string (slurp v3-path)))

(def t3-institutions
  "10 T3-anchored institutions with their full 16-factor NPT vector
   and observed-mode tag."
  (:institutions v3))

;; ============================================================
;; T1 instrument coverage
;; ============================================================

(def t1-measured-factors
  "Subset of the 16 NPT factors that the T1 interview instrument actually
   scores. Drawn from the question→factor mapping in t1_interview_instrument(2).docx.
   Q6 (optional) covers :reconfiguration."
  #{:differentiation :communal-spec
    :legitimation :activation
    :initiation :enrolment
    :skill-set-work :contextual-integ
    :systematisation :communal-appraisal
    :reconfiguration})

(def t1-unmeasured-factors
  "Factors the T1 instrument does NOT cover. In any T1-derived projection
   these default to 0.4 (existing nil-fallback convention)."
  #{:individual-spec :internalisation
    :interactional-work :relational-integ
    :individual-appraisal})

;; ============================================================
;; Synthesis spec
;; ============================================================

(def t1-synthesis-spec
  "How synthetic T1 scores relate to the trainer-side T3 scores. The intuition
   the spec encodes:

   - Multiplied institutions: T1 ≈ T3 from the first wave; gap stays small and
     narrows further over waves. The trainee experience mirrors the trainer
     view because the practice has propagated.
   - Absorbed institutions: T1 substantially below T3 across all waves; gap
     does not close. The trainer's view of the institutional structure
     is not reflected in trainee experience — practice does not propagate
     beyond the delivering team.
   - Latent institutions: T1 starts low (delivery not yet activated for
     trainees), then climbs toward T3 over waves as trained cohorts mature.
   - Mismatch institutions: T1 stays low across all waves; little for it
     to converge to.

   Wave index: 1..5 corresponding to year-end ticks 4, 8, 12, 16, 20.
   T1_score[f, w] = T3_score[f] * mode-scale(mode, w) + perturbation
   Perturbation is deterministic: hash-derived in [-0.04, +0.04] per
   (institution, wave, factor). Clipped to [0.05, 0.95]."
  {:waves [{:wave 1 :tick 4  :label "Y1 end (2027-Q3)"}
           {:wave 2 :tick 8  :label "Y2 end (2028-Q3)"}
           {:wave 3 :tick 12 :label "Y3 end (2029-Q3)"}
           {:wave 4 :tick 16 :label "Y4 end (2030-Q3)"}
           {:wave 5 :tick 20 :label "Y5 end (2031-Q3)"}]
   :mode-scale-by-wave
   {:multiplied [0.85 0.88 0.91 0.94 0.97]
    :absorbed   [0.45 0.47 0.49 0.51 0.53]
    :latent     [0.30 0.42 0.54 0.66 0.78]
    :mismatch   [0.30 0.31 0.32 0.33 0.34]}
   :perturbation-amplitude 0.04
   :perturbation-rule
   "perturbation(inst-id, wave, factor) = ((hash([inst-id wave factor]) mod 9 - 4) / 100.0)"
   :clip [0.05 0.95]
   :n-respondents-per-wave 8
   :note "Synthesis is deterministic and reproducible. The intent is to show
          the *shape* T1 data would have under different mode trajectories,
          not to predict actual scores. Any real T1 wave would produce its
          own factor-by-factor pattern, and that pattern would update the
          model rather than be fitted to this synthesis."})

;; ============================================================
;; Synthetic score generation
;; ============================================================

(defn deterministic-perturbation
  "Deterministic ±0.04 perturbation derived from (inst-id, wave, factor)
   so the synthesis is reproducible without an RNG."
  [inst-id wave factor]
  (let [h (hash [inst-id wave factor])
        bucket (mod (Math/abs h) 9)        ; 0..8
        offset (- bucket 4)]                ; -4..+4
    (* offset 0.01)))

(defn clip [x [lo hi]] (max lo (min hi x)))

(defn t1-score-for
  "Generate one synthetic T1 score for (institution, wave, factor)."
  [inst wave factor]
  (let [t3-score (get-in inst [:npt factor] 0.4)
        mode (:observed-mode inst)
        scale (nth (get-in t1-synthesis-spec [:mode-scale-by-wave mode]) (dec wave))
        perturbation (deterministic-perturbation (:id inst) wave factor)
        clip-range (:clip t1-synthesis-spec)]
    (clip (+ (* t3-score scale) perturbation) clip-range)))

(defn t1-vector-for
  "Generate one full T1 NPT vector for institution at wave."
  [inst wave]
  (into {} (for [f t1-measured-factors] [f (t1-score-for inst wave f)])))

(defn t1-data-for-institution
  "Generate T1 NPT data for one institution across all 5 waves."
  [inst]
  {:id (:id inst)
   :label (:label inst)
   :observed-mode (:observed-mode inst)
   :t1-waves
   (mapv (fn [w]
           {:wave (:wave w)
            :tick (:tick w)
            :label (:label w)
            :n-respondents (:n-respondents-per-wave t1-synthesis-spec)
            :npt-t1 (t1-vector-for inst (:wave w))})
         (:waves t1-synthesis-spec))})

;; ============================================================
;; A-projection on T3 NPT (trainer-side institutional structure;
;; replicates substrate's realised-a-from-npt verbatim).
;; ============================================================

(def a-side-patterns
  (->> (get-in v3 [:pattern-model :patterns])
       (filter #(#{:shared-maintenance :contribution-pathways :visible-impact} (:id %)))
       (mapv (fn [p] (select-keys p [:id :gate :support])))))

(defn a-pattern-strength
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

(defn realised-a-from-npt
  "Substrate's A-projection: min over (SM, CP, VI) pattern strengths.
   Applied to the T3 NPT vector — the trainer-side view of institutional
   structure. This is upstream and should not be re-computed from T1 data;
   doing so was a category error (the pattern formulas were designed for
   trainer-side institutional embedding, not for trainee-side practice
   change)."
  [npt]
  (let [strengths (mapv #(a-pattern-strength npt %) a-side-patterns)]
    (apply min strengths)))

;; ============================================================
;; P-projection on T1 NPT (trainee-side practice change; independent
;; of the trainer-side pattern formulas — uses a different aggregation
;; specifically targeting practice-change signals).
;; ============================================================

(def p-relevant-factors
  "Subset of T1-measured NPT factors that directly signal practice change.
   - 2.4 activation: 'has anything changed in how you do your research?'
   - 3.3 skill-set-work: 'was it the right level / could you use it?'
   - 3.4 contextual-integ: 'did it fit your work context?'
   - 4.4 reconfiguration (optional q6): 'have you passed anything on?'

   The other T1-measured factors (1.1, 1.2, 2.1, 2.2, 2.3, 4.1, 4.2) are
   primarily about coherence/perception/appraisal — they belong in a
   different aggregation if we want to read them, but they should not be
   collapsed into the practice axis. Keeping P focused on practice-action
   keeps the three axes (D, A, P) measurably independent."
  [:activation :skill-set-work :contextual-integ :reconfiguration])

(defn p-from-t1-npt
  "Practice signal P ∈ [0, 1] from a T1 NPT vector. Mean of the
   practice-relevant factors; missing factors default to 0.4 (existing
   substrate convention)."
  [t1-npt]
  (let [vals (mapv #(get t1-npt % 0.4) p-relevant-factors)]
    (/ (reduce + 0.0 vals) (count vals))))

(defn delta-p
  "Wave-over-wave change in P. ΔP_w = P_w - P_{w-1}. Undefined at w=1."
  [p-now p-prev]
  (when (some? p-prev)
    (- p-now p-prev)))

;; ============================================================
;; 2D and 3D cell classifiers
;; ============================================================

(defn mode-2d
  "Original (D, A) cell classifier — preserved for backward comparison."
  [d a]
  (let [theta 0.5]
    (cond
      (and (>= d theta) (>= a theta)) :multiplied
      (and (>= d theta) (<  a theta)) :absorbed
      (and (<  d theta) (>= a theta)) :latent
      :else                            :mismatch)))

(defn mode-3d
  "(D, A, P) cell classifier. Eight nominal cells, but only four are the
   substantive operational outcomes — the other four are diagnostic
   refinements of the four-mode partition.

   Naming follows the operational reading:
   - :multiplied        — high D, high A, high P (full mirror)
   - :absorbed          — high D, high A, low P  (delivery + structure but practice not propagating; the clean reading)
   - :delivery-without-structure — high D, low A, high P (rare; practice changing despite structural gap)
   - :delivery-stalled  — high D, low A, low P  (training delivered, no support, no practice)
   - :latent-active     — low D, high A, high P (very rare; structure activates practice ahead of delivery scale)
   - :latent            — low D, high A, low P  (structure present but practice not yet)
   - :heroic-individual — low D, low A, high P  (practice change despite zero institutional support; lone practitioner)
   - :mismatch          — low D, low A, low P   (nothing moving)"
  [d a p]
  (let [theta 0.5
        hi-d (>= d theta) hi-a (>= a theta) hi-p (>= p theta)]
    (cond
      (and hi-d hi-a hi-p)                          :multiplied
      (and hi-d hi-a (not hi-p))                    :absorbed
      (and hi-d (not hi-a) hi-p)                    :delivery-without-structure
      (and hi-d (not hi-a) (not hi-p))              :delivery-stalled
      (and (not hi-d) hi-a hi-p)                    :latent-active
      (and (not hi-d) hi-a (not hi-p))              :latent
      (and (not hi-d) (not hi-a) hi-p)              :heroic-individual
      :else                                          :mismatch)))

(defn d-for [inst]
  ;; Hyperbolic: D = T1 / (T1 + 100)
  (let [t1 (:t1-cumulative inst)]
    (/ t1 (+ t1 100.0))))

;; ============================================================
;; Build comparison rows
;; ============================================================

(defn compare-rows
  "For each institution × wave, produce a row with D, A (from T3), P (from
   T1), ΔP (from prior wave), the 2D (D, A) classification (existing), and
   the 3D (D, A, P) classification (new)."
  []
  (let [by-inst (group-by :id t3-institutions)]
    (vec
     (for [inst t3-institutions
           [idx w] (map vector (range) (:waves t1-synthesis-spec))]
       (let [d (d-for inst)
             a (realised-a-from-npt (:npt inst))
             t1-vec (t1-vector-for inst (:wave w))
             p (p-from-t1-npt t1-vec)
             prev-p (when (pos? idx)
                      (let [prev-w (nth (:waves t1-synthesis-spec) (dec idx))]
                        (p-from-t1-npt (t1-vector-for inst (:wave prev-w)))))
             dp (delta-p p prev-p)]
         {:institution (:label inst)
          :observed-mode (:observed-mode inst)
          :wave (:wave w)
          :tick (:tick w)
          :wave-label (:label w)
          :D (Math/round (* 1000.0 d))
          :A (Math/round (* 1000.0 a))
          :P (Math/round (* 1000.0 p))
          :delta-P (when dp (Math/round (* 1000.0 dp)))
          :mode-2d (mode-2d d a)
          :mode-3d (mode-3d d a p)})))))

;; ============================================================
;; Main: write v3a.edn and comparison CSV
;; ============================================================

(defn write-v3a! []
  (let [doc {:title "UKRN-S learning system: v3a synthetic T1 NPT scores"
             :version "v3a"
             :extends "assumptions-v3.edn"
             :description (str "Synthetic trainee-side (T1) NPT scores for the "
                               "10 T3-anchored institutions in v3, across 5 "
                               "annual waves (Y1 end → Y5 end). Generated by "
                               "notebooks/t1_synthetic.clj. See "
                               ":t1-synthesis-spec for the synthesis rules. "
                               "These are *not* real T1 wave data. The actual "
                               "MRA-23/24-42968 wave is planned, ethics-approved, "
                               "and inherited from ORP — when it runs, real "
                               "scores replace the synthetic ones at the wave "
                               "1 slot.")
             :t1-instrument-coverage
             {:measured-factors t1-measured-factors
              :unmeasured-factors t1-unmeasured-factors
              :coverage-fraction (str (count t1-measured-factors) "/16")
              :note "T1 instrument q1-q5 + optional q6 covers 10–11 of the 16 NPT
                     factors. The 5 unmeasured factors (1.3 individual-spec,
                     1.4 internalisation, 3.1 interactional-work, 3.2 relational-integ,
                     4.3 individual-appraisal) remain T3-only; default to 0.4 in
                     any T1-derived projection per the existing substrate convention."}
             :t1-synthesis-spec t1-synthesis-spec
             :t1-synthetic-data
             (mapv t1-data-for-institution t3-institutions)}]
    (with-open [w (io/writer v3a-path)]
      (binding [*out* w
                pp/*print-right-margin* 100]
        (pp/pprint doc)))
    (println (format "Wrote %s (%d institutions × %d waves)."
                     v3a-path
                     (count t3-institutions)
                     (count (:waves t1-synthesis-spec))))))

(defn write-csv! []
  (let [rows (compare-rows)
        header ["institution" "observed_mode" "wave" "tick" "wave_label"
                "D" "A" "P" "delta_P" "mode_2d" "mode_3d"]
        format-cell (fn [v] (if (keyword? v) (name v) (str v)))]
    (with-open [w (io/writer out-csv)]
      (binding [*out* w]
        (println (str/join "," header))
        (doseq [r rows]
          (println
           (str/join ","
                     [(format-cell (:institution r))
                      (format-cell (:observed-mode r))
                      (:wave r)
                      (:tick r)
                      (str "\"" (:wave-label r) "\"")
                      (:D r) (:A r) (:P r)
                      (or (:delta-P r) "")
                      (format-cell (:mode-2d r))
                      (format-cell (:mode-3d r))])))))
    (println (format "Wrote %s (%d rows)." out-csv (count rows)))))

(defn -main [& _]
  (write-v3a!)
  (write-csv!)
  (let [rows (compare-rows)]
    (println)
    (println "=== Y5 end (wave 5) — (D, A, P) projection ===")
    (println (format "%-10s %-12s %-6s %-6s %-6s %-7s %-14s %-22s"
                     "INST" "OBSERVED" "D/k" "A/k" "P/k" "ΔP/k"
                     "MODE_2D(D,A)" "MODE_3D(D,A,P)"))
    (doseq [r (filter #(= 5 (:wave %)) rows)]
      (println (format "%-10s %-12s %-6d %-6d %-6d %-7s %-14s %-22s"
                       (:institution r)
                       (name (:observed-mode r))
                       (:D r) (:A r) (:P r)
                       (str (or (:delta-P r) "-"))
                       (name (:mode-2d r))
                       (name (:mode-3d r)))))
    (println)
    (println "=== ΔP trajectory (wave 2 .. wave 5) by observed mode ===")
    (doseq [inst-id [:fg1-p1 :fg1-p2 :fg2b-p2 :fg3-a :fg3-c]]
      (let [inst-rows (filter #(= inst-id (keyword (str/lower-case (:institution %))))
                              rows)
            label (or (some-> (first inst-rows) :institution) (name inst-id))
            obs (or (some-> (first inst-rows) :observed-mode name) "-")
            dps (mapv #(or (:delta-P %) 0) (rest inst-rows))]
        (println (format "  %-10s (%-10s)  ΔP: %s"
                         label obs
                         (str/join " → " (map str dps))))))))
