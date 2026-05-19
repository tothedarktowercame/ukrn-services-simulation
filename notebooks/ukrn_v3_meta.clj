(ns notebooks.ukrn-v3-meta
  "Passive live meta-monitor over the v3 step-trace stream.

   This namespace observes the already-emitted per-tick decision trace and the
   live belief state, but does not feed back into action selection yet. That
   keeps the monitor additive: it records R/A attention events without changing
   the model's behaviour.

   Calibration caveat from Handoff 2.1:
   - The historical figure-3 institutional/composite configurations separate
     cleanly from baseline on the calibrated variance and free-energy defaults.
   - The historical aperiodic configuration does not separate cleanly on the
     currently emitted surfaces, so its triggers should be treated as weaker
     evidence until richer trace instrumentation exists."
  (:require [notebooks.ukrn-v3-belief :as belief]
            [scripts.calibrate-meta-thresholds :as calib]))

(def DEFAULT-ABSTAIN-WINDOW
  "Rolling-window length used by the calibration pass."
  5)

(defn default-monitor-config
  []
  {:abstain-window DEFAULT-ABSTAIN-WINDOW
   :abstain-rate-threshold calib/DEFAULT-ABSTAIN-RATE-THRESHOLD
   :abstain-min-streak calib/DEFAULT-ABSTAIN-MIN-STREAK
   :belief-variance-threshold calib/DEFAULT-BELIEF-VARIANCE-THRESHOLD
   :belief-variance-min-streak calib/DEFAULT-BELIEF-VARIANCE-MIN-STREAK
   :free-energy-threshold calib/DEFAULT-FREE-ENERGY-THRESHOLD
   :free-energy-min-streak calib/DEFAULT-FREE-ENERGY-MIN-STREAK})

(defn- monitor-config
  [ext-state]
  (merge (default-monitor-config)
         (select-keys ext-state
                      [:abstain-window
                       :abstain-rate-threshold
                       :abstain-min-streak
                       :belief-variance-threshold
                       :belief-variance-min-streak
                       :free-energy-threshold
                       :free-energy-min-streak])))

(defn- institution-key
  [inst]
  (or (:institution-name inst)
      (:tag inst)
      (str "inst-" (hash inst))))

(defn- mean
  [xs]
  (if (seq xs)
    (/ (reduce + 0.0 xs) (double (count xs)))
    0.0))

(defn- take-last-vec
  [n xs]
  (->> xs
       (take-last n)
       vec))

(defn- step-tick
  [step-trace]
  (int (or (:decision-tick step-trace) 0)))

(defn- abstain-value
  [selected]
  (if (true? (:abstained? selected)) 1.0 0.0))

(defn current-abstain-rate
  [step-trace]
  (let [selected-actions (->> (:bands step-trace)
                              vals
                              (map :selected)
                              (remove nil?))]
    (mean (map abstain-value selected-actions))))

(defn annotate-step-trace
  "Add the live monitor observation surface onto a step trace.

   The trace already carries the chosen action per band. We enrich it with:
   - tick-level abstain rate across the three chosen band actions
   - per-institution belief variance
   - per-institution free-energy proxy using the pre-step posterior belief
     against the current post-step observation"
  [pre-pop post-pop step-trace thresholds]
  (let [pre-by-inst (into {}
                          (map (fn [inst] [(institution-key inst) inst]))
                          (:institution-states pre-pop))
        institutions
        (mapv (fn [inst]
                (let [inst-name (institution-key inst)
                      pre-inst (get pre-by-inst inst-name inst)
                      observed-D (double (or (:current-D inst) (:starting-D inst)))
                      observed-A (double (or (:current-A inst) (:starting-A inst)))
                      mu (:mu inst)
                      pre-mu (:mu pre-inst)]
                  {:institution inst-name
                   :band (:band inst)
                   :engagement-status (:engagement-status inst)
                   :var-D (double (or (:var-D mu) 0.0))
                   :var-A (double (or (:var-A mu) 0.0))
                   :f (belief/free-energy pre-mu observed-D observed-A thresholds)}))
              (:institution-states post-pop))]
    (assoc step-trace
           :r-a-observation
           {:abstain-rate (current-abstain-rate step-trace)
            :institutions institutions})))

(defn rolling-abstain-rate
  [monitor-state step-trace ext-state]
  (let [{:keys [abstain-window abstain-rate-threshold abstain-min-streak]}
        (monitor-config ext-state)
        tick (step-tick step-trace)
        current-rate (double (get-in step-trace [:r-a-observation :abstain-rate] 0.0))
        recent-rates (->> (conj (vec (:recent-rates monitor-state [])) current-rate)
                          (take-last-vec abstain-window))
        rolling-rate (mean recent-rates)
        streak (if (>= rolling-rate abstain-rate-threshold)
                 (inc (int (:streak monitor-state 0)))
                 0)
        trigger (when (>= streak abstain-min-streak)
                  {:reason :abstain-rate-high
                   :tick tick
                   :rate rolling-rate
                   :streak streak
                   :details {:threshold abstain-rate-threshold
                             :min-streak abstain-min-streak
                             :window abstain-window
                             :recent-rates recent-rates}})]
    {:state {:recent-rates recent-rates
             :rolling-rate rolling-rate
             :streak streak}
     :triggers (cond-> []
                 trigger (conj trigger))}))

(defn belief-variance-trajectory-monitor
  [monitor-state step-trace ext-state]
  (let [{:keys [belief-variance-threshold belief-variance-min-streak]}
        (monitor-config ext-state)
        tick (step-tick step-trace)
        prior-by-inst (:by-institution monitor-state {})]
    (reduce
     (fn [{:keys [state triggers]} {:keys [institution var-D var-A engagement-status]}]
       (let [prior (get prior-by-inst institution {:streak 0})
             breached? (or (>= (double var-D) belief-variance-threshold)
                           (>= (double var-A) belief-variance-threshold))
             streak (if breached?
                      (inc (int (:streak prior 0)))
                      0)
             entry {:streak streak
                    :last-var-D (double var-D)
                    :last-var-A (double var-A)
                    :last-status engagement-status}
             trigger (when (>= streak belief-variance-min-streak)
                       {:reason :variance-rising
                        :tick tick
                        :var-D (double var-D)
                        :var-A (double var-A)
                        :institution institution
                        :streak streak
                        :details {:threshold belief-variance-threshold
                                  :min-streak belief-variance-min-streak
                                  :engagement-status engagement-status}})]
         {:state (assoc-in state [:by-institution institution] entry)
          :triggers (cond-> triggers
                      trigger (conj trigger))}))
     {:state {:by-institution {}}
      :triggers []}
     (get-in step-trace [:r-a-observation :institutions] []))))

(defn free-energy-floor-watch
  [monitor-state step-trace ext-state]
  (let [{:keys [free-energy-threshold free-energy-min-streak]}
        (monitor-config ext-state)
        tick (step-tick step-trace)
        prior-by-inst (:by-institution monitor-state {})]
    (reduce
     (fn [{:keys [state triggers]} {:keys [institution f engagement-status band]}]
       (let [prior (get prior-by-inst institution {:streak 0})
             breached? (>= (double f) free-energy-threshold)
             streak (if breached?
                      (inc (int (:streak prior 0)))
                      0)
             entry {:streak streak
                    :last-f (double f)
                    :last-status engagement-status
                    :last-band band}
             trigger (when (>= streak free-energy-min-streak)
                       {:reason :f-above-ceiling
                        :tick tick
                        :f (double f)
                        :streak streak
                        :details {:threshold free-energy-threshold
                                  :min-streak free-energy-min-streak
                                  :institution institution
                                  :band band
                                  :engagement-status engagement-status}})]
         {:state (assoc-in state [:by-institution institution] entry)
          :triggers (cond-> triggers
                      trigger (conj trigger))}))
     {:state {:by-institution {}}
      :triggers []}
     (get-in step-trace [:r-a-observation :institutions] []))))

(defn apply-meta-monitor
  "Advance the passive meta-monitor one live tick.

   Returns an additive payload for the returned population:
   {:step-trace <possibly enriched trace>
    :r-a-attention <accumulated trigger vector>
    :r-a-monitor-state <monitor memory>}"
  [pre-pop post-pop ext-state thresholds step-trace]
  (if-not (:enable-meta-monitor? ext-state)
    {:step-trace step-trace}
    (let [annotated-step-trace (annotate-step-trace pre-pop post-pop step-trace thresholds)
          prior-state (:r-a-monitor-state pre-pop {})
          abstain-result (rolling-abstain-rate (:abstain-rate prior-state) annotated-step-trace ext-state)
          variance-result (belief-variance-trajectory-monitor (:belief-variance prior-state)
                                                              annotated-step-trace
                                                              ext-state)
          free-energy-result (free-energy-floor-watch (:free-energy-floor prior-state)
                                                      annotated-step-trace
                                                      ext-state)
          triggers (vec (concat (:triggers abstain-result)
                                (:triggers variance-result)
                                (:triggers free-energy-result)))
          attention (into (vec (:r-a-attention pre-pop [])) triggers)]
      {:step-trace (assoc annotated-step-trace :r-a-triggers triggers)
       :r-a-attention attention
       :r-a-monitor-state {:abstain-rate (:state abstain-result)
                           :belief-variance (:state variance-result)
                           :free-energy-floor (:state free-energy-result)}})))
