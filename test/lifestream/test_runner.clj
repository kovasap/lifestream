(ns lifestream.test-runner
  (:require [clojure.test :as t]
            [lifestream.dates-test]
            [lifestream.model-test]
            [lifestream.actions-test]
            [lifestream.ui-test]))

(defn -main [& _]
  (let [{:keys [fail error]}
        (t/run-tests 'lifestream.dates-test
                     'lifestream.model-test
                     'lifestream.actions-test
                     'lifestream.ui-test)]
    (System/exit (if (zero? (+ fail error)) 0 1))))
