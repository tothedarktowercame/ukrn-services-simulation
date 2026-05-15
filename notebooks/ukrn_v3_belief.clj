(ns notebooks.ukrn-v3-belief
  "Predictive-coding belief update for the v3 runner."
  (:require [notebooks.ukrn-v2-substrate :as sub]))

(defn- belief-opts
  [opts]
  {:learning-rate (double (or (:learning-rate opts) sub/DEFAULT-LEARNING-RATE))
   :precision-D (double (or (:precision-D opts) sub/DEFAULT-OBS-PRECISION-D))
   :precision-A (double (or (:precision-A opts) sub/DEFAULT-OBS-PRECISION-A))
   :sensor-variance (double (or (:sensor-variance opts) sub/DEFAULT-SENSOR-VARIANCE))})

(defn update-mu
  "Predictive-coding belief update for one institution.
   Returns updated BeliefState. Pure function.

   observed-D, observed-A: realised (D, A) after the dynamics step
   opts: optional config; keys :learning-rate, :precision-D, :precision-A,
         :sensor-variance — defaults from substrate constants."
  ([mu observed-D observed-A]
   (update-mu mu observed-D observed-A {}))
  ([mu observed-D observed-A opts]
   (let [{:keys [learning-rate precision-D precision-A sensor-variance]} (belief-opts opts)
         mean-D (double (:mean-D mu))
         mean-A (double (:mean-A mu))
         var-D (double (:var-D mu))
         var-A (double (:var-A mu))
         epsilon-D (- (double observed-D) mean-D)
         epsilon-A (- (double observed-A) mean-A)
         new-mean-D (+ mean-D (* learning-rate precision-D epsilon-D))
         new-mean-A (+ mean-A (* learning-rate precision-A epsilon-A))
         residual-D (- (double observed-D) new-mean-D)
         residual-A (- (double observed-A) new-mean-A)]
     {:mean-D new-mean-D
      :mean-A new-mean-A
      :var-D (max 0.0 (+ (* (- 1.0 learning-rate) var-D)
                         (* learning-rate residual-D residual-D)
                         sensor-variance))
      :var-A (max 0.0 (+ (* (- 1.0 learning-rate) var-A)
                         (* learning-rate residual-A residual-A)
                         sensor-variance))})))

(defn free-energy
  "Variational free energy for one belief over (D, A) given observation.
   F = 0.5 × mean(Π · ε²), adapted from portfolio/perceive.clj."
  [mu observed-D observed-A opts]
  (let [{:keys [precision-D precision-A]} (belief-opts opts)
        epsilon-D (- (double observed-D) (double (:mean-D mu)))
        epsilon-A (- (double observed-A) (double (:mean-A mu)))
        terms [(double (* precision-D epsilon-D epsilon-D))
               (double (* precision-A epsilon-A epsilon-A))]]
    (* 0.5 (/ (reduce + 0.0 terms) (count terms)))))
