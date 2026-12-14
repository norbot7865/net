(ns kmet.net.json-contract
  "kmet.net.json contract shared by Babashka/JVM (clojure.data.json behind the
   seam) and jank (native codec). Cases cover key conversion, numbers,
   Unicode, null and malformed input. Only behaviour both hosts agree on is
   asserted: that is the contract the rest of kmet may rely on."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [kmet.net.json :as json]))

(defn- thrown
  [f]
  (try
    (f)
    nil
    (catch #?(:jank cpp/jank.runtime.object_ref :default Throwable) t t)))

(defn- thrown-message
  [f]
  (some-> (thrown f) ex-message))

(defn- json-error?
  [f]
  (let [m (thrown-message f)]
    (and (string? m) (str/starts-with? m "JSON error"))))

(defn- fails?
  "True when F throws anything: data.json answers some malformed input with
   an internal error instead of a JSON error."
  [f]
  (some? (thrown f)))

(def ^:private big "12345678901234567890")

;; ---------------------------------------------------------------- parsing

(deftest parse-scalars
  (is (= 1 (json/parse-string "1")))
  (is (= -12 (json/parse-string "-12")))
  (is (= 0 (json/parse-string "-0")))
  (is (= 2.5 (json/parse-string "2.5")))
  (is (= 150.0 (json/parse-string "1.5E+2")))
  (is (= 0.001 (json/parse-string "1e-3")))
  (is (= "x" (json/parse-string "\"x\"")))
  (is (true? (json/parse-string "true")))
  (is (false? (json/parse-string "false")))
  (is (nil? (json/parse-string "null"))))

(deftest parse-number-types
  (testing "integers are integers, fractions and exponents are doubles"
    (is (integer? (json/parse-string "7")))
    (is (not (float? (json/parse-string "7"))))
    (is (float? (json/parse-string "7.0")))
    (is (float? (json/parse-string "7e0"))))
  (testing "integers beyond int64 stay exact"
    (let [x (json/parse-string big)]
      (is (integer? x))
      (is (= (bigint big) x))
      (is (= (bigint (str "-" big)) (json/parse-string (str "-" big)))))
    (is (= (bigint "9223372036854775808") (json/parse-string "9223372036854775808")))
    (is (= 9223372036854775807 (json/parse-string "9223372036854775807")))
    (is (= -9223372036854775808 (json/parse-string "-9223372036854775808"))))
  (testing "a number ends at whitespace, comma or a closer"
    (is (= [1 2] (vec (json/parse-string "[1 ,2\n]"))))
    (is (= {"a" 1} (json/parse-string "{\"a\":1}")))))

(deftest parse-containers
  (is (= [] (vec (json/parse-string "[]"))))
  (is (= {} (json/parse-string "{}")))
  (is (= [1 [2 [3]] {"a" nil}]
         (mapv #(if (sequential? %) (vec %) %) (json/parse-string "[1,[2,[3]],{\"a\":null}]"))))
  (is (= {"a" {"b" [true false nil]}}
         (update-in (json/parse-string "{\"a\":{\"b\":[true,false,null]}}") ["a" "b"] vec)))
  (testing "whitespace between tokens"
    (is (= {"a" 1 "b" 2} (json/parse-string " \t\r\n{ \"a\" : 1 ,\n \"b\":2 } ")))))

(deftest parse-key-conversion
  (testing "1-arity keeps string keys"
    (is (= {"a" 1 "b/c" 2} (json/parse-string "{\"a\":1,\"b/c\":2}"))))
  (testing "keywords? true converts every object key, at any depth"
    (is (= {:a 1 :b {:c 2}} (json/parse-string "{\"a\":1,\"b\":{\"c\":2}}" true)))
    (is (= {:a/b 1} (json/parse-string "{\"a/b\":1}" true)))
    (is (= [{:x 1}] (vec (json/parse-string "[{\"x\":1}]" true)))))
  (testing "keywords? false or nil keeps strings"
    (is (= {"a" 1} (json/parse-string "{\"a\":1}" false)))
    (is (= {"a" 1} (json/parse-string "{\"a\":1}" nil))))
  (testing "a duplicate key keeps the last value"
    (is (= {"a" 2} (json/parse-string "{\"a\":1,\"a\":2}")))))

(deftest parse-unicode
  (is (= "héllo" (json/parse-string "\"h\\u00e9llo\"")))
  (is (= "héllo" (json/parse-string "\"héllo\"")))
  (testing "a surrogate pair escape is one astral character"
    (is (= "👍" (json/parse-string "\"\\ud83d\\udc4d\"")))
    (is (= "a👍b" (json/parse-string "\"a\\uD83D\\uDC4Db\""))))
  (testing "raw astral characters pass through"
    (is (= "👍" (json/parse-string "\"👍\""))))
  (testing "simple escapes"
    (is (= "\" \\ / \b \f \n \r \t"
           (json/parse-string "\"\\\" \\\\ \\/ \\b \\f \\n \\r \\t\""))))
  (testing "escaped keys"
    (is (= {"é" 1} (json/parse-string "{\"\\u00e9\":1}"))))
  (testing "a string may hold a raw newline (data.json is lenient)"
    (is (= "a\nb" (json/parse-string "\"a\nb\"")))))

(deftest parse-ignores-text-after-the-first-value
  (is (= 1 (json/parse-string "1 2")))
  (is (= [1] (vec (json/parse-string "[1] x")))))

(deftest parse-malformed-input-throws
  (testing "a JSON error on both hosts"
    (doseq [s ["" "  " "[1,,2]" "[1" "[,]" "{\"a\"" "{\"a\":" "{\"a\" 1}" "{,}"
               "{\"a\":1 \"b\":2}" "01" "-" "1." "1x" "nul" "tru" "fals" "\"abc"
               "\"\\u00\"" "@" "'a'"]]
      (is (json-error? #(json/parse-string s)) (pr-str s))))
  (testing "thrown, whatever the message"
    (doseq [s ["1e" "1e+" ".5" "+1" "\"\\x\"" "\"\\u00g0\"" "{\"a\":}"]]
      (is (fails? #(json/parse-string s)) (pr-str s)))))

;; ------------------------------------------------------------- generating

(deftest generate-scalars
  (is (= "null" (json/generate-string nil)))
  (is (= "true" (json/generate-string true)))
  (is (= "false" (json/generate-string false)))
  (is (= "42" (json/generate-string 42)))
  (is (= "-7" (json/generate-string -7)))
  (is (= "\"s\"" (json/generate-string "s")))
  (is (= "9223372036854775807" (json/generate-string 9223372036854775807)))
  (is (= big (json/generate-string (bigint big))))
  (is (= "\"y\"" (json/generate-string :x/y)) "a keyword value writes its name")
  (is (= "\"b\"" (json/generate-string 'a/b)) "a symbol value writes its name"))

(deftest generate-doubles
  (testing "Java-style text on every host"
    (is (= "1.0" (json/generate-string 1.0)))
    (is (= "0.1" (json/generate-string 0.1)))
    (is (= "-1234.5" (json/generate-string -1234.5)))
    (is (= "0.30000000000000004" (json/generate-string 0.30000000000000004)))
    (is (= "0.001" (json/generate-string 0.001)))
    (is (= "9999999.0" (json/generate-string 9999999.0)))
    (is (= "1.0E7" (json/generate-string 1e7)))
    (is (= "1.23456789E7" (json/generate-string 12345678.9)))
    (is (= "1.0E-4" (json/generate-string 1e-4)))
    (is (= "1.0E21" (json/generate-string 1e21)))
    (is (= "1.7976931348623157E308" (json/generate-string 1.7976931348623157E308)))
    (is (= "4.9E-324" (json/generate-string 4.9E-324)))
    (is (= "-0.0" (json/generate-string -0.0))))
  (testing "non-finite numbers cannot be written"
    (is (json-error? #(json/generate-string ##NaN)))
    (is (json-error? #(json/generate-string ##Inf)))
    (is (json-error? #(json/generate-string ##-Inf)))
    (is (json-error? #(json/generate-string [1 ##NaN])))))

(deftest generate-doubles-round-trip
  (doseq [d [0.1 1.5 123456.789 1e-10 1e100 -2.5e-5 3.141592653589793 2.2250738585072014E-308]]
    (is (= d (json/parse-string (json/generate-string d))) (str d))))

(deftest generate-key-conversion
  (testing "keywords"
    (is (= "{\"a\":1}" (json/generate-string {:a 1})))
    (is (= "{\"a/b\":1}" (json/generate-string {:a/b 1})) "namespace preserved as ns/name"))
  (testing "strings, symbols and other keys"
    (is (= "{\"a\":1}" (json/generate-string {"a" 1})))
    (is (= "{\"s\":1}" (json/generate-string {'s 1})))
    (is (= "{\"3\":4}" (json/generate-string {3 4})))
    (is (= "{\"true\":1}" (json/generate-string {true 1}))))
  (testing "nested maps convert at every depth"
    (is (= "{\"a/b\":{\"c/d\":[{\"e/f\":1}]}}"
           (json/generate-string {:a/b {:c/d [{:e/f 1}]}}))))
  (testing "a nil key is an error"
    (is (fails? #(json/generate-string {nil 1})))))

(deftest generate-containers
  (is (= "[]" (json/generate-string [])))
  (is (= "{}" (json/generate-string {})))
  (is (= "[1,2,3]" (json/generate-string [1 2 3])))
  (is (= "[1,2,3]" (json/generate-string '(1 2 3))))
  (is (= "[1,2,3]" (json/generate-string (map inc [0 1 2]))))
  (is (= #{1 2} (set (json/parse-string (json/generate-string #{1 2})))) "sets write as arrays")
  (is (= "{\"a\":[1,{\"b\":null}],\"c\":{}}"
         (json/generate-string (array-map :a [1 {:b nil}] :c {})))))

(deftest generate-null
  (is (= "{\"a\":null}" (json/generate-string {:a nil})))
  (is (= "[null,null]" (json/generate-string [nil nil])))
  (is (nil? (json/parse-string (json/generate-string nil)))))

(deftest generate-unicode
  (testing "raw UTF-8 by default"
    (is (= "\"héllo\"" (json/generate-string "héllo")))
    (is (= "\"👍\"" (json/generate-string "👍")))
    (is (= "{\"é\":\"ü\"}" (json/generate-string {"é" "ü"}))))
  (testing ":escape-unicode writes \\uXXXX, astral characters as a surrogate pair"
    (is (= "\"h\\u00e9llo\"" (json/generate-string "héllo" {:escape-unicode true})))
    (is (= "\"\\ud83d\\udc4d\"" (json/generate-string "👍" {:escape-unicode true})))
    (is (= "{\"a\":\"h\\u00e9llo\"}" (json/generate-string {:a "héllo"} {:escape-unicode true})))
    (is (= "\"x\"" (json/generate-string "x" {:escape-unicode true}))))
  (testing "U+2028 and U+2029 are always escaped (they break JavaScript)"
    (is (= "\"a\\u2028b\\u2029\"" (json/generate-string "a\u2028b\u2029")))))

(deftest generate-string-escapes
  (is (= "\"\\\" \\\\ \\b \\f \\n \\r \\t\""
         (json/generate-string "\" \\ \b \f \n \r \t")))
  (is (= "\"\\u0000\\u001f\"" (json/generate-string "\u0000\u001f")))
  (is (= "\"\u007f\"" (json/generate-string "\u007f")) "DEL is not a control escape")
  (testing "a slash is raw by default, escaped on request"
    (is (= "\"a/b\"" (json/generate-string "a/b")))
    (is (= "\"a\\/b\"" (json/generate-string "a/b" {:escape-slash true}))))
  (testing "options do not leak into the next call"
    (is (= "\"a/b\"" (json/generate-string "a/b")))))

(deftest generate-options
  (testing "an empty or nil options map is the default"
    (is (= "{\"a\":1}" (json/generate-string {:a 1} {})))
    (is (= "{\"a\":1}" (json/generate-string {:a 1} nil))))
  (testing ":indent pretty prints with two spaces"
    (is (= "{\n  \"a\": [\n    1,\n    {\n      \"b\": []\n    }\n  ],\n  \"c\": {}\n}"
           (json/generate-string (array-map :a [1 {:b []}] :c {}) {:indent true})))
    (is (= "[]" (json/generate-string [] {:indent true})))
    (is (= "1" (json/generate-string 1 {:indent true}))))
  (testing ":key-fn rewrites keys"
    (is (= "{\"A\":1}" (json/generate-string {:a 1} {:key-fn (comp str/upper-case name)}))))
  (testing ":value-fn rewrites values"
    (let [vf (fn [_ v] (if (= v 1) 10 v))]
      (is (= "{\"a\":10}" (json/generate-string {:a 1} {:value-fn vf}))))))

(deftest generate-unwritable-values-throw
  (is (fails? #(json/generate-string (atom 1)))))

;; --------------------------------------------------------------- round trip

(deftest round-trip
  (let [data {"name" "Zoë 👍" "n" 12 "x" 1.5 "big" (bigint big) "ok" true "none" nil
              "list" [1 "two" [3.5]] "nested" {"k" {"deep" [nil]}}}
        back (json/parse-string (json/generate-string data))]
    (letfn [(norm [v] (cond (map? v) (into {} (map (fn [[k x]] [k (norm x)])) v)
                            (sequential? v) (mapv norm v)
                            :else v))]
      (is (= data (norm back)))))
  (testing "keyword keys round-trip through keywordizing"
    (is (= {:a {:b [1 2]}}
           (update-in (json/parse-string (json/generate-string {:a {:b [1 2]}}) true) [:a :b] vec)))))
