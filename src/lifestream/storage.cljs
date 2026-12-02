(ns lifestream.storage
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [goog.object :as gobj]
            [lifestream.model :as model]))

(def ^:private client-id-key "lifestream.googleClientId")
(def ^:private prefs-key "lifestream.prefs")
(def ^:private demo-entries-key "lifestream.demoEntries")

(defn- ls-get [k]
  (try
    (.getItem js/window.localStorage k)
    (catch :default _ nil)))

(defn- ls-set! [k v]
  (try
    (.setItem js/window.localStorage k v)
    (catch :default _ nil)))

(defn- config-client-id []
  (when-let [cfg (gobj/get js/window "LIFESTREAM_CONFIG")]
    (let [cid (gobj/get cfg "googleClientId")]
      (when (and (string? cid) (not (str/blank? cid)))
        (str/trim cid)))))

(defn load-client-id []
  (let [stored (ls-get client-id-key)]
    (cond
      (and (string? stored) (not (str/blank? stored))) (str/trim stored)
      (config-client-id) (config-client-id)
      :else "")))

(defn save-client-id! [client-id]
  (ls-set! client-id-key (or client-id "")))

(defn load-prefs []
  (if-let [raw (ls-get prefs-key)]
    (try
      (let [parsed (edn/read-string raw)]
        (if (map? parsed) parsed {}))
      (catch :default _ {}))
    {}))

(defn save-prefs! [prefs]
  (ls-set! prefs-key (pr-str prefs)))

(defn load-demo-entries [today]
  (if-let [raw (ls-get demo-entries-key)]
    (try
      (let [parsed (edn/read-string raw)]
        (if (sequential? parsed)
          (mapv model/make-entry parsed)
          (model/sample-demo-entries today)))
      (catch :default _
        (model/sample-demo-entries today)))
    (let [samples (model/sample-demo-entries today)]
      (ls-set! demo-entries-key (pr-str samples))
      samples)))

(defn save-demo-entries! [entries]
  (ls-set! demo-entries-key (pr-str (vec entries))))
