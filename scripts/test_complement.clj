(ns scripts.test-complement
  "Runs the full v3 test harness MINUS the three tests already confirmed to
   pass under HO-08b in scripts.test-three-failures. Saves the ~10:46 that
   scenario-invariants alone takes plus the two integration tests' time.

   Usage from working-paper root:
     clojure -Sdeps '{:paths [\"test\" \".\" \"src\" \"resources\" \"scripts\"]}' \\
             -M -m scripts.test-complement

   Excluded tests (already confirmed by scripts.test-three-failures):
     - notebooks.ukrn-v2-verification-test/scenario-invariants
     - notebooks.ukrn-v3-integration-test/v3-actions-discriminate-from-v2
     - notebooks.ukrn-v3-integration-test/v3-headline-trajectories-remain-bit-equivalent-to-baseline

   Per-test progress is printed in the same format as
   scripts.test-with-progress."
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

(def ^:private excluded
  "Set of test-var keywords (as 'ns/name' strings) to skip."
  #{"notebooks.ukrn-v2-verification-test/scenario-invariants"
    "notebooks.ukrn-v3-integration-test/v3-actions-discriminate-from-v2"
    "notebooks.ukrn-v3-integration-test/v3-headline-trajectories-remain-bit-equivalent-to-baseline"})

(defn- test-vars-in-ns
  "Return the seq of test vars (those tagged :test) in a namespace, sorted by name."
  [ns-sym]
  (->> (ns-publics ns-sym)
       (filter (fn [[_ v]] (-> v meta :test)))
       (sort-by key)
       (map second)))

(defn- var-fqn
  [v]
  (str (-> v meta :ns ns-name name) "/" (-> v meta :name name)))

(defn -main [& _]
  (let [overall-start (System/currentTimeMillis)
        all-ns ['notebooks.ukrn-v2-verification-test
                'notebooks.ukrn-v3-belief-state-test
                'notebooks.ukrn-v3-belief-update-test
                'notebooks.ukrn-v3-kernel-test
                'notebooks.ukrn-v3-forward-test
                'notebooks.ukrn-v3-efe-test
                'notebooks.ukrn-v3-pattern-efe-test
                'notebooks.ukrn-v3-conflict-resolution-test
                'notebooks.ukrn-v3-trace-test
                'notebooks.ukrn-v3-integration-test]
        candidate-vars (mapcat test-vars-in-ns all-ns)
        included-vars (vec (remove #(excluded (var-fqn %)) candidate-vars))
        excluded-vars (vec (filter #(excluded (var-fqn %)) candidate-vars))]
    (println (format "Running %d tests (skipping %d previously-confirmed):"
                     (count included-vars) (count excluded-vars)))
    (println "Excluded:")
    (doseq [v excluded-vars] (println "  -" (var-fqn v)))
    (println)
    (binding [clojure.test/*report-counters* (ref {:test 0 :pass 0 :fail 0 :error 0})]
      (doseq [v included-vars]
        (t/test-vars [v]))
      (let [counters @clojure.test/*report-counters*
            {:keys [test pass fail error]} counters
            overall-elapsed (- (System/currentTimeMillis) overall-start)]
        (println)
        (println (format "Summary: %d tests, %d passed, %d failed, %d errored"
                         test pass fail error))
        (println (format "Total wall-clock: %.1f s"
                         (/ overall-elapsed 1000.0)))
        (when (pos? (+ fail error))
          (System/exit 1))))))
