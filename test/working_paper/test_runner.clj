(ns working-paper.test-runner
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

(defn -main [& _]
  (let [{:keys [fail error]} (t/run-tests 'notebooks.ukrn-v2-verification-test
                                          'notebooks.ukrn-v3-belief-state-test
                                          'notebooks.ukrn-v3-belief-update-test
                                          'notebooks.ukrn-v3-kernel-test
                                          'notebooks.ukrn-v3-forward-test
                                          'notebooks.ukrn-v3-efe-test
                                          'notebooks.ukrn-v3-pattern-efe-test
                                          'notebooks.ukrn-v3-conflict-resolution-test
                                          'notebooks.ukrn-v3-trace-test
                                          'notebooks.ukrn-v3-integration-test)]
    (when (pos? (+ fail error))
      (System/exit 1))))
