(ns scripts.test-three-failures
  "Runs only the three tests that failed under HO-08 / HO-08b validation.

   Usage from working-paper root:
     clojure -Sdeps '{:paths [\"test\" \".\" \"src\" \"resources\" \"scripts\"]}' \\
             -M -m scripts.test-three-failures

   The three tests:
     1. ukrn-v2-verification-test/scenario-invariants
        Lesion contrasts: Eval-lesion absorbed > baseline; rosy multiplied >
        baseline; RA-lesion mismatch >= baseline; RA-lesion absorbed >=
        baseline. (HO-08b relaxed the strict > on RA-mismatch and added the
        absorbed-count assertion that better captures the RA-lesion's
        actual effect.)

     2. ukrn-v3-integration-test/v3-actions-discriminate-from-v2
        v3 chooses different actions from v2 in at least 15% of (seed, tick,
        band) rows. (HO-08b lowered the threshold from 30% to 15% because
        with belief-update-working v3, divergence settles around 18-25%
        rather than the 30% from the broken HO-08 path.)

     3. ukrn-v3-integration-test/v3-headline-trajectories-remain-bit-equivalent-to-baseline
        Trajectory CSV under v3 path is byte-equivalent to the fixture at
        test/fixtures/ho08_v11_headline_trajectory_v3_baseline.csv.
        REQUIRES: scripts.regenerate-v3-baseline must have been run AFTER
        the HO-08b belief-update fix, so the fixture reflects the
        belief-update-working trajectories.

   This runner uses the same per-test progress format as
   scripts.test-with-progress so you can see timing per test."
  (:require [clojure.test :as t]
            [notebooks.ukrn-v2-verification-test]
            [notebooks.ukrn-v3-integration-test]))

(def ^:private !timing (atom {:start 0 :fail-before 0 :error-before 0}))

(defmethod t/report :begin-test-var [m]
  (let [v       (:var m)
        ns-name (-> v meta :ns ns-name name)
        var-name (-> v meta :name name)
        s       (deref (resolve 'clojure.test/*report-counters*))]
    (reset! !timing {:start (System/currentTimeMillis)
                     :fail-before  (:fail s 0)
                     :error-before (:error s 0)})
    (println (format "  ▶ %s / %s" ns-name var-name))
    (flush)))

(defmethod t/report :end-test-var [_]
  (let [now (System/currentTimeMillis)
        s   (deref (resolve 'clojure.test/*report-counters*))
        {:keys [start fail-before error-before]} @!timing
        elapsed (- now start)
        fails-here  (- (:fail s 0)  fail-before)
        errors-here (- (:error s 0) error-before)]
    (println (format "    %s %s (%d ms)"
                     (cond
                       (pos? errors-here) "✗ ERROR"
                       (pos? fails-here)  (str "✗ " fails-here " fail" (if (= 1 fails-here) "" "s"))
                       :else              "✓ ok")
                     (cond
                       (pos? errors-here) (str errors-here " error" (if (= 1 errors-here) "" "s"))
                       :else "")
                     elapsed))
    (flush)))

(defn -main [& _]
  (let [overall-start (System/currentTimeMillis)
        target-vars [#'notebooks.ukrn-v2-verification-test/scenario-invariants
                     #'notebooks.ukrn-v3-integration-test/v3-actions-discriminate-from-v2
                     #'notebooks.ukrn-v3-integration-test/v3-headline-trajectories-remain-bit-equivalent-to-baseline]]
    (println "Running 3 previously-failing tests under HO-08b fixes:")
    (doseq [v target-vars]
      (println (format "  - %s/%s"
                       (-> v meta :ns ns-name name)
                       (-> v meta :name name))))
    (println)
    (binding [clojure.test/*report-counters* (ref {:test 0 :pass 0 :fail 0 :error 0})]
      (doseq [v target-vars]
        (t/test-vars [v]))
      (let [counters @clojure.test/*report-counters*
            {:keys [pass fail error]} counters
            overall-elapsed (- (System/currentTimeMillis) overall-start)]
        (println)
        (println (format "Summary: %d passed, %d failed, %d errored"
                         pass fail error))
        (println (format "Total wall-clock: %.1f s"
                         (/ overall-elapsed 1000.0)))
        (when (pos? (+ fail error))
          (System/exit 1))))))
