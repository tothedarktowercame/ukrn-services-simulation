(ns scripts.bit-equiv-runner
  "One-test runner: just v3-headline-trajectories-remain-bit-equivalent-to-baseline."
  (:require [clojure.test :as t]
            [clojure.string :as str]
            [clojure.java.io :as io]
            [notebooks.ukrn-v3-integration-test]))

(def ^:private last-fail-snapshot (atom nil))

(defmethod t/report :fail [m]
  (reset! last-fail-snapshot
          {:expected (let [e (pr-str (:expected m))] (subs e 0 (min 800 (count e))))
           :actual   (let [a (pr-str (:actual m))]   (subs a 0 (min 800 (count a))))
           :message  (:message m)}))

(defn -main [& _]
  (let [counters (ref {:test 0 :pass 0 :fail 0 :error 0})]
    (binding [clojure.test/*report-counters* counters]
      (t/test-vars [#'notebooks.ukrn-v3-integration-test/v3-headline-trajectories-remain-bit-equivalent-to-baseline]))
    (let [c @counters]
      (println "RESULT" (pr-str {:test (:test c) :pass (:pass c) :fail (:fail c) :error (:error c)}))
      (when @last-fail-snapshot
        (println "---FAIL SNAPSHOT---")
        (println (pr-str @last-fail-snapshot))))))
