(ns scripts.test-with-progress
  "Runs the full test harness with per-test progress + timing printed live.

   Usage from working-paper root:
     clojure -M:test -m scripts.test-with-progress

   The default `working-paper.test-runner` only prints a final summary; this
   wrapper installs report-method overrides so each test's start/end and
   elapsed time are visible as it runs. Useful when one or more tests are
   slow and you want to see which.

   Output shape:
     ▶ <namespace>/<test-name>     (started)
       ✓ ok          (XXX ms)      (no failures)
       ✗ N fails     (XXX ms)      (with details printed by stock report methods)
   plus the stock final summary line at the end.

   The override is additive: stock report methods for :pass / :fail / :error /
   :summary / :begin-test-ns / :end-test-ns continue to fire as usual."
  (:require [clojure.test :as t]
            [notebooks.ukrn-v2-verification-test]
            [notebooks.ukrn-v3-belief-state-test]
            [notebooks.ukrn-v3-belief-update-test]
            [notebooks.ukrn-v3-kernel-test]
            [notebooks.ukrn-v3-forward-test]
            [notebooks.ukrn-v3-efe-test]
            [notebooks.ukrn-v3-pattern-efe-test]
            [notebooks.ukrn-v3-conflict-resolution-test]
            [notebooks.ukrn-v3-trace-test]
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
        {:keys [fail error]} (t/run-tests 'notebooks.ukrn-v2-verification-test
                                          'notebooks.ukrn-v3-belief-state-test
                                          'notebooks.ukrn-v3-belief-update-test
                                          'notebooks.ukrn-v3-kernel-test
                                          'notebooks.ukrn-v3-forward-test
                                          'notebooks.ukrn-v3-efe-test
                                          'notebooks.ukrn-v3-pattern-efe-test
                                          'notebooks.ukrn-v3-conflict-resolution-test
                                          'notebooks.ukrn-v3-trace-test
                                          'notebooks.ukrn-v3-integration-test)
        overall-elapsed (- (System/currentTimeMillis) overall-start)]
    (println (format "\nTotal wall-clock: %.1f s" (/ overall-elapsed 1000.0)))
    (when (pos? (+ fail error))
      (System/exit 1))))
