(ns scripts.regenerate-v3-baseline
  "Regenerates test/fixtures/ho08_v11_headline_trajectory_v3_baseline.csv
   under the current v3 live path. The previous baseline was captured by
   codex's HO-08 work *before* HO-08b's belief-update fix; running the
   regression test against it produces a spurious failure even though
   the live path is operating correctly.

   Usage from working-paper root:
     clojure -Sdeps '{:paths [\"test\" \".\" \"src\" \"resources\" \"scripts\"]}' \\
             -M -m scripts.regenerate-v3-baseline

   Side effects: overwrites test/fixtures/ho08_v11_headline_trajectory_v3_baseline.csv.

   Validation: prints the row count and the first / last lines so a
   reviewer can sanity-check the new baseline against expectations
   (e.g. tick-0 institution starting positions; tick-20 final positions
   showing belief evolution)."
  (:require [notebooks.ukrn-v2-runner :as run]
            [scripts.run-v11-panels :as panels]))

(def ^:private baseline-path
  "test/fixtures/ho08_v11_headline_trajectory_v3_baseline.csv")

(defn- baseline-headline-config []
  (let [cfg (some #(when (= "baseline" (:config-id %)) %) (panels/panel-configs))]
    (assoc cfg :seeds (:traj-seeds cfg))))

(defn -main [& _]
  (println "Regenerating v3 baseline at" baseline-path)
  (println "Running v3 path against baseline headline config ...")
  (let [t0 (System/currentTimeMillis)
        result (run/run-config (baseline-headline-config))
        run-elapsed (- (System/currentTimeMillis) t0)]
    (println (format "  run-config elapsed: %.1f s" (/ run-elapsed 1000.0)))
    (println "Writing trajectory CSV ...")
    (run/write-trajectories-csv! result baseline-path)
    (let [lines (clojure.string/split-lines (slurp baseline-path))]
      (println (format "  wrote %d lines (header + %d data rows)"
                       (count lines)
                       (dec (count lines))))
      (println "  first data row:" (nth lines 1))
      (println "  last data row:" (last lines)))
    (println "Done.")))
