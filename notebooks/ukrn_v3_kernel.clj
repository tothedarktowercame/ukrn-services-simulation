(ns notebooks.ukrn-v3-kernel
  "Shared pure step kernel for the v3 runner.

   This namespace owns the deterministic live-step core that both the runtime
   engagement wrapper and the HO-04 predictive forward model should call into.
   The live wrapper provides default thresholds and no explicit band-action
   override; predictive callers may supply explicit band actions."
  (:require [notebooks.ukrn-v2-substrate :as sub]
            [notebooks.ukrn-v2-dynamics :as dyn]
            [notebooks.ukrn-v3-belief :as belief]))

(defn- action-candidate
  [action]
  (or (:candidate action) action))

(defn- baseline-action-like
  [action]
  (let [baseline-candidate {:promote nil
                            :emphasize (first (keys (sub/empty-facet-vector)))}]
    (if (contains? action :candidate)
      (assoc action :candidate baseline-candidate)
      {:candidate baseline-candidate})))

(defn- setup-cost
  [cap-id]
  (if cap-id
    (double (get-in (sub/capability-by-id cap-id) [:cost :setup] 0.0))
    0.0))

(defn resolve-band-conflicts
  "Three-level conflict resolution for per-tick band promotions.

   Bands are processed in high -> middle -> thin order. Setup cost is debited
   only once per newly promoted capability; duplicate promotions of the same
   capability within a tick are free because apply-band-actions unions them.

   Returns:
   {:resolved-band-actions {band action}
    :resolution-trace [{:band :proposed :resolved :applied? :drop-reason
                        :charged-setup-cost :remaining-setup-budget}]}"
  [pop band-selections opts]
  (let [setup-budget (double (:setup-budget-per-tick opts))
        band-order [:high :middle :thin]]
    (loop [[band & more] band-order
           remaining setup-budget
           selected-promotions #{}
           resolved {}
           trace []]
      (if-not band
        {:resolved-band-actions resolved
         :resolution-trace trace}
        (let [action (get band-selections band (baseline-action-like {}))
              candidate (action-candidate action)
              promote (:promote candidate)
              already-online? (and promote (pos? (get-in pop [:ukrns-capabilities promote] 0)))
              duplicate-promotion? (contains? selected-promotions promote)
              chargeable? (and promote (not already-online?) (not duplicate-promotion?))
              proposed-cost (if chargeable? (setup-cost promote) 0.0)
              fits? (<= proposed-cost remaining)
              applied-action (if fits?
                               (if (contains? action :candidate) action {:candidate candidate})
                               (baseline-action-like action))
              charged-cost (if fits? proposed-cost 0.0)
              remaining' (- remaining charged-cost)
              selected-promotions' (if (and fits? promote)
                                     (conj selected-promotions promote)
                                     selected-promotions)
              trace-entry {:band band
                           :proposed candidate
                           :resolved (action-candidate applied-action)
                           :applied? fits?
                           :drop-reason (when-not fits? :setup-budget-exceeded)
                           :charged-setup-cost charged-cost
                           :remaining-setup-budget remaining'}]
          (recur more
                 remaining'
                 selected-promotions'
                 (assoc resolved band applied-action)
                 (conj trace trace-entry)))))))

(defn priority-alignment-for-institution
  "Compute per-institution priority alignment given current online UKRN-S
   capabilities. Differs from dyn's score-for-action: this evaluates current
   offer alignment rather than candidate-action alignment.

   Score combines, per priority: (UKRN-S capability depth-weighted contribution)
   × (institution's weight on that priority). Normalised."
  [inst-state ukrns-cap-state]
  (let [active-caps (filter (fn [[_ d]] (pos? d)) ukrns-cap-state)
        priorities (:priorities inst-state)
        score (reduce
               +
               0.0
               (for [[cap-id depth] active-caps
                     :let [profile (:priority-profile (sub/capability-by-id cap-id))]
                     [priority pro-weight] profile
                     :let [inst-weight (get priorities priority 0)
                           inst-num (if (number? inst-weight) inst-weight 0)]]
                 (* (/ depth 5.0) pro-weight inst-num)))]
    (max 0.0 (min 1.0 (/ score 5.0)))))

(defn competitor-gap-for-institution
  "Compute per-institution competitor gap: average gap (1 - max competitor
   coverage) across the institution's priorities, weighted by how much the
   institution cares about each."
  [inst-state ukrns-cap-state _tick]
  (let [priorities (:priorities inst-state)
        weighted-gap (reduce
                      +
                      0.0
                      (for [[priority weight] priorities
                            :when (and (number? weight) (pos? weight))]
                        (let [comp-cov (sub/competitor-coverage-for priority)
                              gap (max 0.0 (- 1.0 comp-cov))]
                          (* weight gap))))
        total-weight (reduce + 0.0 (filter number? (vals priorities)))]
    (if (pos? total-weight)
      (/ weighted-gap total-weight)
      0.0)))

(defn budget-ok?
  [inst-state thresholds]
  (>= (:budget inst-state) (:min-budget thresholds)))

(defn determine-engagement
  "Returns [status cause] for an institution.
   Status: :active / :paused / :truncated.
   Cause: nil for :active; :priority-drift for :paused;
          :competitor-close or :budget-exhaust for :truncated.
   Sticky semantics: once :truncated, always :truncated."
  [inst-state ukrns-cap-state tick thresholds]
  (cond
    (= :truncated (:engagement-status inst-state))
    [:truncated (:truncation-cause inst-state)]

    (not (budget-ok? inst-state thresholds))
    [:truncated :budget-exhaust]

    :else
    (let [pa (priority-alignment-for-institution inst-state ukrns-cap-state)
          cg (competitor-gap-for-institution inst-state ukrns-cap-state tick)]
      (cond
        (< cg (:min-competitor-gap thresholds))
        [:truncated :competitor-close]

        (< pa (:pause-priority-alignment thresholds))
        [:paused :priority-drift]

        (>= pa (:min-priority-alignment thresholds))
        [:active nil]

        :else
        [:active nil]))))

(defn- replenish-budgets
  "Apply periodic replenishment to all (non-truncated) institution budgets."
  [pop thresholds]
  (let [tick (:tick pop)]
    (if (and (pos? tick) (zero? (mod tick (:replenish-cycle thresholds))))
      (update pop :institution-states
              (fn [states]
                (mapv (fn [s]
                        (if (= :truncated (:engagement-status s))
                          s
                          (update s :budget + (:replenish-amount thresholds))))
                      states)))
      pop)))

(defn- belief-opts
  [thresholds]
  {:learning-rate (:learning-rate thresholds)
   :precision-D (:precision-D thresholds)
   :precision-A (:precision-A thresholds)
   :sensor-variance (:sensor-variance thresholds)})

(defn- pre-step-snapshots
  [pop thresholds]
  (mapv (fn [inst]
          (let [[status cause] (determine-engagement inst (:ukrns-capabilities pop) (:tick pop) thresholds)]
            (-> inst
                (assoc :engagement-status status)
                (cond-> (and (= :truncated status)
                             (nil? (:truncation-tick inst)))
                  (-> (assoc :truncation-tick (:tick pop))
                      (assoc :truncation-cause cause))))))
        (:institution-states pop)))

(defn- postprocess-institution
  [pre post thresholds]
  (let [belief-opts' (belief-opts thresholds)
        ;; Observations are taken from post-step (D, A). HO-08b clarifies that
        ;; belief updates apply to :active AND :paused institutions: the agent
        ;; still observes a paused institution's (D, A) each tick even though
        ;; UKRN-S is not engaging that tick. Only :truncated institutions
        ;; freeze beliefs, because at truncation the agent's relationship
        ;; with the institution has ended and no further observations are
        ;; meaningful for the simulation's purpose.
        observed-D (or (:current-D post) (:starting-D post))
        observed-A (or (:current-A post) (:starting-A post))]
    (case (:engagement-status pre)
      :active
      (let [active-post (-> post
                            (update :budget - (:engagement-cost-per-tick thresholds))
                            (update :integrated-value (fnil inc 0)))]
        (assoc active-post
               :mu (belief/update-mu (:mu pre) observed-D observed-A belief-opts')))

      :paused
      (assoc
       (merge post (select-keys pre dyn/NPT-KEYS)
              {:facets (:facets pre)
               :engagement-status :paused})
       :mu (belief/update-mu (:mu pre) observed-D observed-A belief-opts'))

      :truncated
      (assoc
       (merge post (select-keys pre dyn/NPT-KEYS)
              {:facets (:facets pre)
               :engagement-status :truncated
               :truncation-tick (:truncation-tick pre)
               :truncation-cause (:truncation-cause pre)})
       :mu (:mu pre)))))

(defn- append-mode-history
  [pop]
  (update pop :institution-states
          (fn [states]
            (mapv (fn [s]
                    (let [d (or (:current-D s) (:starting-D s))
                          a (or (:current-A s) (:starting-A s))
                          m (sub/mode-of d a)]
                      (update s :mode-history (fnil conj []) m)))
                  states))))

(defn step-kernel
  "Shared deterministic step core for the v3 runner.

   Four-arity:
     [pop ext-state seed opts]
   uses the live AIF agent to choose band actions.

   Five-arity:
     [pop ext-state seed opts band-actions]
   reuses the exact same post-processing path but skips live action selection
   in favour of the supplied band-actions map. HO-04 should call this arity.

   The kernel owns:
   - pre-step engagement status determination
   - dynamics stepping via dyn/step-with-band-actions
   - rollback for non-active institutions
   - budget debit / replenishment
   - belief update
   - mode-history append

   The engagement wrapper owns only default-option threading and public API."
  ([pop ext-state seed opts]
   (step-kernel pop ext-state seed opts nil))
  ([pop ext-state seed opts band-actions]
   (let [pre-snapshots (pre-step-snapshots pop opts)
         pop-with-status (assoc pop :institution-states pre-snapshots)
         pop-stepped (dyn/step-with-band-actions pop-with-status ext-state seed band-actions)
         post-states (mapv (fn [pre post]
                             (postprocess-institution pre post opts))
                           pre-snapshots
                           (:institution-states pop-stepped))
         pop-replenished (-> pop-stepped
                             (assoc :institution-states post-states)
                             (replenish-budgets opts))]
     (append-mode-history pop-replenished))))
