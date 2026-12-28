package com.ahmedsoliman.asmusic.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Every streaming/download server the app uses, in one list the user can see and edit
 * (Settings → Servers): live status (works / dead, how fast), a "test all" button,
 * remove a dead one, add your own URL.
 *
 * The list = built-in converters + bundled & remote Piped / Invidious / cobalt
 * mirrors + `extractServers` from the remote registry + servers the user added,
 * minus the ones the user removed. Removals and additions are saved, so a removed
 * server stays gone even when the remote registry lists it again.
 *
 * [Resolver] asks this object which servers to race, and reports every race result
 * back, so the status is also kept fresh by normal listening.
 */
object Servers {

    enum class Kind(val label: String, val needsUrl: Boolean) {
        DEVICE(StreamPick.DEVICE, false),
        CNVCX("cnv.cx", false),
        YTTOWAV(Converters.YTTOWAV, false),
        YTNEWW(Converters.YTNEWW, false),
        APICLOUD(Converters.APICLOUD, false),
        COBALT("Cobalt", true),
        PIPED("Piped", true),
        INVIDIOUS("Invidious", true),
        EXTRACT("Server (/extract)", true)
    }

    data class Server(val kind: Kind, val url: String, val builtin: Boolean) {
        val id: String get() = "${kind.name}|$url"
        val name: String get() = if (kind.needsUrl) "${kind.label} ${host(url)}" else kind.label
    }

    data class Status(val ok: Boolean, val ms: Long, val at: Long, val note: String = "", val fails: Int = 0) {
        /** Failed too often lately; not asked again for a few days (see [ServerRest]). */
        val resting: Boolean get() = ServerRest.resting(fails, at, System.currentTimeMillis())
    }

    private const val PREFS = "asmusic_servers"
    private var prefs: android.content.SharedPreferences? = null

    private val removed = java.util.Collections.synchronizedSet(HashSet<String>())
    private val added = java.util.Collections.synchronizedList(ArrayList<Server>())

    private val _status = MutableStateFlow<Map<String, Status>>(emptyMap())
    val status: StateFlow<Map<String, Status>> = _status

    /** Bumped on every add/remove so the settings page redraws its list. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    private val _testing = MutableStateFlow(false)
    val testing: StateFlow<Boolean> = _testing

    /** A video every server should be able to play (stable, worldwide, never removed). */
    private const val TEST_VID = "dQw4w9WgXcQ"

    fun init(ctx: Context) {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        runCatching { removed.addAll(p.getStringSet("removed", emptySet()) ?: emptySet()) }
        runCatching {
            val a = JSONArray(p.getString("added", "[]") ?: "[]")
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val k = runCatching { Kind.valueOf(o.optString("kind")) }.getOrNull() ?: continue
                val u = clean(o.optString("url"))
                if (u.isNotBlank()) added.add(Server(k, u, builtin = false))
            }
        }
        runCatching {
            val j = JSONObject(p.getString("status", "{}") ?: "{}")
            val m = HashMap<String, Status>()
            j.keys().forEach { k ->
                val o = j.optJSONObject(k) ?: return@forEach
                m[k] = Status(o.optBoolean("ok"), o.optLong("ms"), o.optLong("at"), o.optString("note", ""), o.optInt("fails"))
            }
            _status.value = m
        }
    }

    // ------------------------------------------------------------------ the list

    fun all(): List<Server> {
        val out = LinkedHashMap<String, Server>()
        fun put(s: Server) { if (s.id !in removed && s.id !in out) out[s.id] = s }
        put(Server(Kind.DEVICE, "device", true))
        put(Server(Kind.CNVCX, "https://cnv.cx", true))
        put(Server(Kind.YTTOWAV, "https://yttowav.net", true))
        put(Server(Kind.YTNEWW, "https://ytdl-neww.vercel.app", true))
        put(Server(Kind.APICLOUD, "https://api-cloud.my.id", true))
        Registry.cobalt().forEach { put(Server(Kind.COBALT, it, true)) }
        Registry.extractServers().forEach { put(Server(Kind.EXTRACT, it, true)) }
        Registry.piped().forEach { put(Server(Kind.PIPED, it, true)) }
        Registry.invidious().forEach { put(Server(Kind.INVIDIOUS, it, true)) }
        synchronized(added) { added.toList() }.forEach { put(it) }
        return out.values.toList()
    }

    fun find(kind: Kind, rawUrl: String): Server? = clean(rawUrl).let { u -> all().firstOrNull { it.kind == kind && it.url == u } }

    fun isOn(kind: Kind): Boolean = all().any { it.kind == kind }

    /**
     * Mirrors of one kind, best first: the ones that worked most recently and fastest,
     * then never-tested, then the ones that failed last time. Servers that keep failing
     * are left out for a few days.
     */
    fun ranked(kind: Kind): List<String> {
        val st = _status.value
        return all().filter { it.kind == kind && st[it.id]?.resting != true }.sortedWith(
            compareBy<Server> { s ->
                when (st[s.id]?.ok) { true -> 0; null -> 1; false -> 2 }
            }.thenBy { s -> st[s.id]?.takeIf { it.ok }?.ms ?: Long.MAX_VALUE }
        ).map { it.url }
    }

    fun remove(s: Server) {
        synchronized(added) { added.removeAll { it.id == s.id } }
        if (s.builtin) removed.add(s.id)
        _status.value = _status.value - s.id
        save()
    }

    /** Returns an error message, or null when added. */
    fun add(kind: Kind, rawUrl: String): String? {
        val u = clean(rawUrl)
        if (!u.startsWith("https://") && !u.startsWith("http://")) return "The address must start with https://"
        if (runCatching { java.net.URL(u).host }.getOrNull().isNullOrBlank()) return "That does not look like a web address"
        val s = Server(kind, u, builtin = false)
        val wasRemoved = removed.remove(s.id)
        if (all().any { it.id == s.id }) { save(); return if (wasRemoved) null else "Already in the list" }
        added.add(s)
        save()
        return null
    }

    /** Bring back every built-in server you removed (your own additions stay). */
    fun restoreDefaults() {
        removed.clear()
        save()
    }

    fun removedCount(): Int = removed.size

    /** Forget every server marked dead by the last test. */
    fun removeDead(): Int {
        val st = _status.value
        val dead = all().filter { it.kind != Kind.DEVICE && st[it.id]?.ok == false }
        dead.forEach { remove(it) }
        return dead.size
    }

    // ------------------------------------------------------------------ status

    @Synchronized
    fun record(id: String, ok: Boolean, ms: Long, note: String = "", othersWorked: Boolean = false) {
        val fails = ServerRest.next(_status.value[id]?.fails ?: 0, ok, othersWorked)
        _status.value = _status.value + (id to Status(ok, ms, System.currentTimeMillis(), note, fails))
        saveStatusSoon()
    }

    private val testPool = Executors.newFixedThreadPool(8) { r ->
        Thread(r, "server-test").apply { isDaemon = true }
    }

    /** Test one server for real: get a link for a test song and check it is audio. */
    fun test(s: Server) {
        val t0 = System.currentTimeMillis()
        val r = runCatching { Resolver.probeServer(s, TEST_VID) }.getOrNull()
        val ms = System.currentTimeMillis() - t0
        record(s.id, r != null, ms, if (r == null) "no audio" else "")
    }

    /** Test every server at once (8 at a time). Call from a background thread. */
    fun testAll(onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }) {
        if (_testing.value) return
        _testing.value = true
        try {
            val list = all()
            var done = 0
            val futures = list.map { s -> testPool.submit { test(s) } }
            futures.forEach { f ->
                runCatching { f.get(60, TimeUnit.SECONDS) }
                done++
                onProgress(done, list.size)
            }
        } finally {
            _testing.value = false
            saveStatusNow()
        }
    }

    // ------------------------------------------------------------------ storage

    private fun save() {
        _version.value = _version.value + 1
        val p = prefs ?: return
        val a = JSONArray()
        synchronized(added) { added.toList() }.forEach {
            a.put(JSONObject().put("kind", it.kind.name).put("url", it.url))
        }
        p.edit()
            .putStringSet("removed", HashSet(removed))
            .putString("added", a.toString())
            .apply()
        saveStatusNow()
    }

    @Volatile private var statusDirty = false

    private fun saveStatusSoon() {
        if (statusDirty) return
        statusDirty = true
        Thread {
            runCatching { Thread.sleep(3000) }
            saveStatusNow()
        }.apply { isDaemon = true }.start()
    }

    private fun saveStatusNow() {
        statusDirty = false
        val p = prefs ?: return
        val j = JSONObject()
        _status.value.forEach { (k, v) ->
            j.put(k, JSONObject().put("ok", v.ok).put("ms", v.ms).put("at", v.at).put("note", v.note).put("fails", v.fails))
        }
        p.edit().putString("status", j.toString()).apply()
    }

    private fun clean(u: String) = u.trim().trimEnd('/')

    fun host(url: String): String = runCatching { java.net.URL(url).host }.getOrNull()?.ifBlank { null } ?: url
}
