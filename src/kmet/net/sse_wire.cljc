(ns kmet.net.sse-wire
  "Transport-independent SSE field parsing."
  (:require [clojure.string :as str]))

(defn- field-value [v]
  (if (str/starts-with? v " ") (subs v 1) v))

(defn parse-sse-line
  "Returns [event-name data], with at most one space stripped after a colon."
  [line]
  (cond
    (str/starts-with? line "event:") [(field-value (subs line 6)) nil]
    (str/starts-with? line "data:") [nil (field-value (subs line 5))]
    :else [nil nil]))

(defn append-data
  "Append a data field with a newline between fields."
  [buf data]
  (if (empty? buf) (or data "") (str buf "\n" data)))
