package com.masdien.musemulti

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * RoomdSettings — token + URL daemon roomd (Langkah 4).
 *
 * Token ditempel Adna SEKALI di Pengaturan Room, disimpan di
 * SharedPreferences privat aplikasi ("muse_roomd", MODE_PRIVATE —
 * pola yang sama seperti RoomStore / AccountStore). Token TIDAK
 * PERNAH masuk repo, APK, log, atau laporan: fungsi di sini tidak
 * pernah mencatat nilainya, dan UI hanya menampilkan "tersimpan"
 * atau "belum ada", bukan nilainya.
 *
 * URL daemon TIDAK di-hardcode sebagai satu-satunya sumber:
 * 1. Override manual di Pengaturan Room (menang atas semuanya).
 * 2. Cache dari roomd-endpoint.json di fork publik, diambil lewat
 *    api.github.com Contents API tanpa auth (pola yang sama seperti
 *    UpdateChecker.kt: HttpURLConnection + org.json, thread
 *    background, gagal diam-diam dan pakai cache).
 * 3. Fallback bawaan = URL tunnel yang aktif saat file ini ditulis
 *    (lihat roomd-endpoint.json). Quick tunnel berubah tiap restart
 *    cloudflared, jadi fallback ini HANYA penolong darurat saat
 *    belum ada cache dan fetch gagal — UI menampilkan sumber URL
 *    yang sedang dipakai supaya Adna tahu kalau URL-nya basi.
 *
 * Validasi URL: wss:// + host *.trycloudflare.com (atau ws:// loopback
 * untuk tes lokal), https:// + host *.trycloudflare.com (atau http://
 * loopback). http:// polos ke host publik DITOLAK — token tidak boleh
 * jalan tanpa TLS.
 */
object RoomdSettings {

    private const val PREFS = "muse_roomd"
    private const val KEY_TOKEN = "roomd_token"
    private const val KEY_MANUAL_WS_URL = "manual_ws_url"
    private const val KEY_MANUAL_HTTP_URL = "manual_http_url"
    private const val KEY_CACHED_WS_URL = "cached_ws_url"
    private const val KEY_CACHED_HTTP_URL = "cached_http_url"
    private const val KEY_ENDPOINT_FETCHED_MS = "endpoint_fetched_ms"
    private const val KEY_SESSIONS = "slot_sessions"
    private const val KEY_DEFAULT_THREAD = "default_thread"

    private const val ENDPOINT_API_URL =
        "https://api.github.com/repos/agestif/muse-multi-account/contents/roomd-endpoint.json"
    private const val CONNECT_TIMEOUT_MS = 8000
    private const val READ_TIMEOUT_MS = 8000

    /** Fallback darurat saja (lihat KDoc di atas). BUKAN sumber utama. */
    const val FALLBACK_WS_URL = "wss://consultation-myers-jill-bags.trycloudflare.com"
    const val FALLBACK_HTTP_URL = "https://warrior-stamps-coal-march.trycloudflare.com"

    private val mainHandler = Handler(Looper.getMainLooper())

    sealed interface FetchResult {
        data class Ok(val wsUrl: String, val httpUrl: String) : FetchResult
        data class Failed(val reason: String) : FetchResult
    }

    data class HealthInfo(
        val status: String,
        val version: String,
        val account: String,
        val gateway: String,
        val send: String,
        val subscribe: String,
        val uptimeSeconds: Long,
        val clients: Int,
    )

    sealed interface HealthResult {
        data class Ok(val info: HealthInfo) : HealthResult
        data class Failed(val reason: String) : HealthResult
    }

    // ---- Token ----

    /** Token daemon, atau null kalau belum ditempel. */
    fun getToken(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TOKEN, null)?.trim()?.takeIf { it.isNotEmpty() }

    fun hasToken(context: Context): Boolean = getToken(context) != null

    /** Simpan token. Token kosong menghapus token yang tersimpan. */
    fun setToken(context: Context, token: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val clean = token.trim()
        if (clean.isEmpty()) {
            prefs.edit().remove(KEY_TOKEN).apply()
        } else {
            prefs.edit().putString(KEY_TOKEN, clean).apply()
        }
    }

    // ---- URL daemon (manual > cache > fallback) ----

    fun getManualWsUrl(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MANUAL_WS_URL, null)?.trim()?.takeIf { it.isNotEmpty() }

    fun getManualHttpUrl(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MANUAL_HTTP_URL, null)?.trim()?.takeIf { it.isNotEmpty() }

    fun getCachedWsUrl(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CACHED_WS_URL, null)?.trim()?.takeIf { it.isNotEmpty() }

    fun getCachedHttpUrl(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CACHED_HTTP_URL, null)?.trim()?.takeIf { it.isNotEmpty() }

    fun hasCachedEndpoint(context: Context): Boolean =
        getCachedWsUrl(context) != null && getCachedHttpUrl(context) != null

    fun getEndpointFetchedAtMs(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(KEY_ENDPOINT_FETCHED_MS, 0L)

    /** URL WS efektif: manual, lalu cache, lalu fallback. */
    fun getWsUrl(context: Context): String =
        getManualWsUrl(context) ?: getCachedWsUrl(context) ?: FALLBACK_WS_URL

    /** URL HTTP efektif: manual, lalu cache, lalu fallback. */
    fun getHttpUrl(context: Context): String =
        getManualHttpUrl(context) ?: getCachedHttpUrl(context) ?: FALLBACK_HTTP_URL

    /** Dari mana URL efektif berasal (ditampilkan di UI, tanpa nilai token). */
    fun getWsUrlSource(context: Context): String = when {
        getManualWsUrl(context) != null -> "manual"
        getCachedWsUrl(context) != null -> "GitHub (cache)"
        else -> "fallback (bisa basi)"
    }

    /** Simpan override manual (keduanya; kosong = hapus override). */
    fun setManualUrls(context: Context, wsUrl: String, httpUrl: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        val ws = wsUrl.trim()
        val http = httpUrl.trim()
        if (ws.isEmpty()) editor.remove(KEY_MANUAL_WS_URL)
        else editor.putString(KEY_MANUAL_WS_URL, ws)
        if (http.isEmpty()) editor.remove(KEY_MANUAL_HTTP_URL)
        else editor.putString(KEY_MANUAL_HTTP_URL, http)
        editor.apply()
    }

    fun clearManualUrls(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_MANUAL_WS_URL).remove(KEY_MANUAL_HTTP_URL).apply()
    }

    // ---- Validasi URL ----

    /** wss:// + *.trycloudflare.com, atau ws:// loopback (tes lokal). */
    fun isValidWsUrl(url: String): Boolean {
        val clean = url.trim()
        return try {
            val parsed = URL(clean)
            val host = parsed.host?.lowercase() ?: return false
            when (parsed.protocol.lowercase()) {
                "wss" -> host.endsWith(".trycloudflare.com")
                "ws" -> host == "127.0.0.1" || host == "localhost"
                else -> false
            }
        } catch (_: Exception) {
            false
        }
    }

    /** https:// + *.trycloudflare.com, atau http:// loopback (tes lokal). */
    fun isValidHttpUrl(url: String): Boolean {
        val clean = url.trim()
        return try {
            val parsed = URL(clean)
            val host = parsed.host?.lowercase() ?: return false
            when (parsed.protocol.lowercase()) {
                "https" -> host.endsWith(".trycloudflare.com")
                "http" -> host == "127.0.0.1" || host == "localhost"
                else -> false
            }
        } catch (_: Exception) {
            false
        }
    }

    /** @return pesan error, atau null kalau kedua URL valid. */
    fun validateEndpoint(wsUrl: String, httpUrl: String): String? = when {
        wsUrl.isBlank() || httpUrl.isBlank() -> "isi kedua URL (WS dan HTTP)"
        !isValidWsUrl(wsUrl) ->
            "URL WS tidak valid: harus wss:// + host *.trycloudflare.com"
        !isValidHttpUrl(httpUrl) ->
            "URL HTTP tidak valid: harus https:// + host *.trycloudflare.com"
        else -> null
    }

    // ---- Fetch roomd-endpoint.json dari GitHub (tanpa auth) ----

    /**
     * Ambil roomd-endpoint.json dari fork publik via Contents API
     * (pola UpdateChecker.kt). BLOCKING di jaringan — fungsi ini
     * menjalankan thread background sendiri dan memanggil callback
     * di main thread. Gagal (offline / API error / isi tidak valid)
     * = Failed, cache lama tetap dipakai.
     */
    fun fetchEndpoint(context: Context, callback: (FetchResult) -> Unit) {
        Thread {
            val result = try {
                fetchEndpointBlocking()
            } catch (e: Exception) {
                FetchResult.Failed(e.message ?: e.javaClass.simpleName)
            }
            if (result is FetchResult.Ok) {
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_CACHED_WS_URL, result.wsUrl)
                    .putString(KEY_CACHED_HTTP_URL, result.httpUrl)
                    .putLong(KEY_ENDPOINT_FETCHED_MS, System.currentTimeMillis())
                    .apply()
            }
            mainHandler.post { callback(result) }
        }.start()
    }

    /**
     * Fetch hanya kalau belum ada cache atau cache sudah lebih tua
     * dari maxAgeMs. Kalau cache masih segar, callback tidak
     * dipanggil (tidak ada kerja).
     */
    fun fetchEndpointIfNeeded(
        context: Context,
        maxAgeMs: Long = 60L * 60L * 1000L,
        callback: (FetchResult) -> Unit,
    ) {
        if (hasCachedEndpoint(context)) {
            val age = System.currentTimeMillis() - getEndpointFetchedAtMs(context)
            if (age < maxAgeMs) return
        }
        fetchEndpoint(context, callback)
    }

    /** GET Contents API -> base64 -> JSON {wsUrl, httpUrl}. Lempar Exception kalau gagal. */
    private fun fetchEndpointBlocking(): FetchResult {
        val conn = (URL(ENDPOINT_API_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "RuangMuse")
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
        }
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                return FetchResult.Failed("GitHub API HTTP ${conn.responseCode}")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val content = JSONObject(body).optString("content", "")
            if (content.isBlank()) return FetchResult.Failed("isi file kosong")
            val clean = content.replace("\\s".toRegex(), "")
            val decoded = try {
                String(Base64.decode(clean, Base64.DEFAULT), Charsets.UTF_8)
            } catch (_: Exception) {
                return FetchResult.Failed("isi file bukan base64")
            }
            val endpoint = try {
                JSONObject(decoded)
            } catch (_: Exception) {
                return FetchResult.Failed("isi file bukan JSON")
            }
            val wsUrl = endpoint.optString("wsUrl", "").trim()
            val httpUrl = endpoint.optString("httpUrl", "").trim()
            val error = validateEndpoint(wsUrl, httpUrl)
            if (error != null) return FetchResult.Failed(error)
            return FetchResult.Ok(wsUrl, httpUrl)
        } finally {
            conn.disconnect()
        }
    }

    // ---- Tes koneksi: GET /health (terbuka, tanpa token) ----

    /**
     * GET {httpUrl}/health. Thread background sendiri, callback di
     * main thread. /health SENGAJA terbuka di daemon (status ringkas
     * tanpa detail sensitif) — dipakai tombol "Tes koneksi".
     */
    fun checkHealth(context: Context, callback: (HealthResult) -> Unit) {
        val base = getHttpUrl(context).trimEnd('/')
        Thread {
            val result = try {
                checkHealthBlocking("$base/health")
            } catch (e: Exception) {
                HealthResult.Failed(e.message ?: e.javaClass.simpleName)
            }
            mainHandler.post { callback(result) }
        }.start()
    }

    private fun checkHealthBlocking(healthUrl: String): HealthResult {
        val conn = (URL(healthUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "RuangMuse")
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
        }
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                return HealthResult.Failed("HTTP ${conn.responseCode}")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            // Daemon v0.3.0 mengirim "uptime_s" (detik, desimal);
            // "uptime" lama tidak ada — baca uptime_s dulu.
            val uptimeSeconds = json.optLong("uptime_s", -1L)
                .takeIf { it >= 0 } ?: json.optLong("uptime", -1L)
            return HealthResult.Ok(
                HealthInfo(
                    status = json.optString("status", ""),
                    version = json.optString("version", ""),
                    account = json.optString("account", ""),
                    gateway = json.optString("gateway", ""),
                    send = json.optString("send", ""),
                    subscribe = json.optString("subscribe", ""),
                    uptimeSeconds = uptimeSeconds,
                    clients = json.optInt("clients", -1),
                ),
            )
        } finally {
            conn.disconnect()
        }
    }

    // ---- Mapping slot -> session_id daemon ----

    /** session_id daemon untuk satu slot, atau null kalau belum ada. */
    fun getSessionId(context: Context, slotId: String): String? =
        loadSessions(context)[slotId]

    fun setSessionId(context: Context, slotId: String, sessionId: String) {
        val map = loadSessions(context).toMutableMap()
        map[slotId] = sessionId.trim()
        saveSessions(context, map)
    }

    fun clearSessionId(context: Context, slotId: String) {
        val map = loadSessions(context).toMutableMap()
        if (map.remove(slotId) != null) saveSessions(context, map)
    }

    fun clearAllSessions(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_SESSIONS).apply()
    }

    private fun loadSessions(context: Context): Map<String, String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SESSIONS, "") ?: ""
        if (raw.isBlank()) return emptyMap()
        return raw.split(";").mapNotNull { part ->
            val i = part.indexOf(":")
            if (i <= 0) null else part.substring(0, i) to part.substring(i + 1)
        }.toMap()
    }

    private fun saveSessions(context: Context, sessions: Map<String, String>) {
        val raw = sessions.entries.joinToString(";") { (id, session) -> "$id:$session" }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SESSIONS, raw).apply()
    }

    // ---- Thread default (akun utama daemon, dari hello) ----

    /** Thread akun utama daemon (hello.thread), atau null. */
    fun getDefaultThread(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_DEFAULT_THREAD, null)?.takeIf { it.isNotEmpty() }

    fun setDefaultThread(context: Context, thread: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_DEFAULT_THREAD, thread.trim()).apply()
    }
}
