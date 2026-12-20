(ns lifestream.storage
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [goog.object :as gobj]
            [lifestream.model :as model]))

(def ^:private client-id-key "lifestream.googleClientId")
(def ^:private prefs-key "lifestream.prefs")
(def ^:private demo-entries-key "lifestream.demoEntries")
(def ^:private demo-ideas-key "lifestream.demoIdeas")
(def ^:private demo-habits-key "lifestream.demoHabits")
(def ^:private session-key "lifestream.session")
(def ^:private tag-mru-key "lifestream.tagMru")
(def ^:private tag-colors-key "lifestream.tagColors")

(defn- ls-get [k]
  (try
    (.getItem js/window.localStorage k)
    (catch :default _ nil)))

(defn- ls-set! [k v]
  (try
    (.setItem js/window.localStorage k v)
    (catch :default _ nil)))

(defn- ls-remove! [k]
  (try
    (.removeItem js/window.localStorage k)
    (catch :default _ nil)))

(def ^:private default-google-client-id
  "478242383605-q5afpv46gntu230jlme2r1mbh12uq5tc.apps.googleusercontent.com")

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
      :else default-google-client-id)))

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

(defn load-tag-mru []
  (if-let [raw (ls-get tag-mru-key)]
    (try
      (let [parsed (edn/read-string raw)]
        (if (map? parsed) parsed {}))
      (catch :default _ {}))
    {}))

(defn save-tag-mru! [mru]
  (ls-set! tag-mru-key (pr-str (or mru {}))))

(defn load-tag-colors []
  (if-let [raw (ls-get tag-colors-key)]
    (try
      (let [parsed (edn/read-string raw)]
        (if (map? parsed) parsed {}))
      (catch :default _ {}))
    {}))

(defn save-tag-colors! [colors]
  (ls-set! tag-colors-key (pr-str (or colors {}))))

(defn load-session []
  (when-let [raw (ls-get session-key)]
    (try
      (let [parsed (edn/read-string raw)]
        (when (map? parsed)
          (let [now (.now js/Date)
                exp (:expires-at parsed)
                token (:access-token parsed)
                token-valid? (and (string? token)
                                  (not (str/blank? token))
                                  (number? exp)
                                  (> (- exp now) 60000))
                entries (when (sequential? (:cached-entries parsed))
                          (mapv model/make-entry (:cached-entries parsed)))
                synced-entries (when (sequential? (:synced-entries parsed))
                                 (mapv model/make-entry (:synced-entries parsed)))
                ideas (when (sequential? (:cached-ideas parsed))
                        (mapv model/make-idea (:cached-ideas parsed)))
                synced-ideas (when (sequential? (:synced-ideas parsed))
                               (mapv model/make-idea (:synced-ideas parsed)))
                habits (when (sequential? (:cached-habits parsed))
                         (mapv model/make-habit (:cached-habits parsed)))
                synced-habits (when (sequential? (:synced-habits parsed))
                                (mapv model/make-habit (:synced-habits parsed)))]
            (assoc parsed
                   :token-valid? token-valid?
                   :cached-entries entries
                   :synced-entries (or synced-entries entries)
                   :cached-ideas ideas
                   :synced-ideas (or synced-ideas ideas)
                   :cached-habits habits
                   :synced-habits (or synced-habits habits)))))
      (catch :default _ nil))))

(defn save-session! [session-update]
  (let [existing (or (load-session) {})
        merged (merge (dissoc existing :token-valid?) session-update)]
    (ls-set! session-key (pr-str merged))))

(defn clear-session! []
  (ls-remove! session-key))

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

(defn load-demo-ideas []
  (if-let [raw (ls-get demo-ideas-key)]
    (try
      (let [parsed (edn/read-string raw)]
        (if (sequential? parsed)
          (mapv model/make-idea parsed)
          (model/sample-demo-ideas)))
      (catch :default _
        (model/sample-demo-ideas)))
    (let [samples (model/sample-demo-ideas)]
      (ls-set! demo-ideas-key (pr-str samples))
      samples)))

(defn save-demo-ideas! [ideas]
  (ls-set! demo-ideas-key (pr-str (vec ideas))))

(defn load-demo-habits []
  (if-let [raw (ls-get demo-habits-key)]
    (try
      (let [parsed (edn/read-string raw)]
        (if (sequential? parsed)
          (mapv model/make-habit parsed)
          (model/sample-demo-habits)))
      (catch :default _
        (model/sample-demo-habits)))
    (let [samples (model/sample-demo-habits)]
      (ls-set! demo-habits-key (pr-str samples))
      samples)))

(defn save-demo-habits! [habits]
  (ls-set! demo-habits-key (pr-str (vec habits))))
