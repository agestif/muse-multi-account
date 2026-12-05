package com.masdien.musemulti

import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * RoomdClient — klien WebSocket ke daemon roomd (Langkah 4).
 *
 * Protokol persis roomd v0.3.0 (lihat langkah4/daemon/roomd.py):
 * connect -> server kirim {"type":"auth_required","version":"0.3.0"}
 * -> klien kirim {"type":"auth","token":"..."} -> server balas
 * {"type":"auth_ok"} lalu {"type":"hello","account","accounts",
 * "thread","gateway","version"}. Kirim: {"type":"send","account":...,
 * "session_id":"...","text":"...","request_id":"<unik>"} (account
 * boleh kosong: daemon memakai akun utama) -> server balas
 * {"type":"sent","request_id","stream","seq_baseline",
 * "session_id","account","duplicate":false} atau {"type":"error",...}.
 * Session: klien kirim {"type":"session_resolve","account","title"}
 * -> server balas {"type":"session_resolved","account","title",
 * "found","session_id"?}; kalau found=false, klien kirim
 * {"type":"session_start","account","title"} -> server balas
 * {"type":"session_started","account","session_id","title"} (dibuat
 * via Gateway session.start + session.rename; rename gagal TIDAK
 * menyembunyikan session_id). Daemon menunggu sub-conn sesi itu
 * connect maks 8 detik SEBELUM membalas session_started, jadi
 * kirim pertama klien tidak berpacu dengan sub yang belum hidup —
 * klien TIDAK perlu menunggu sendiri. Sesi yang dibuat daemon
 * dicatat di registry (akun, judul) -> session_id, jadi resolve
 * dulu mencegah sesi ganda untuk judul yang sama.
 * Event masuk: {"type":"delta","message_seq","text"},
 * {"type":"message_done","message_seq","text"} (CATATAN: message_done
 * jalur delta TIDAK membawa field "source" — hanya jalur
 * history_fallback daemon yang membawa "source":
 * "history_fallback"; jangan mengandalkannya),
 * {"type":"message_start",...}, {"type":"message_user","text"},
 * {"type":"agent_status","activity",...}, {"type":"sessions_updated",...},
 * {"type":"event","event":"task.status",...}, {"type":"timeout",...}.
 *
 * Aturan keras yang dipegang klien ini:
 * - Token TIDAK PERNAH ditulis ke log (bahkan sebagian). Yang dicatat
 *   hanya "auth dikirim (token disensor)" tanpa nilai apa pun.
 * - Ping WS tiap 20 detik memakai ping frame protokol (OkHttp
 *   pingInterval), BUKAN pesan JSON — Cloudflare menutup WS idle.
 * - request_id selalu unik per upaya kirim (UUID). Klien TIDAK PERNAH
 *   memakai ulang request_id yang sama untuk retry cepat: daemon
 *   menolak retry <60 detik dengan "status unknown" (itu perilaku
 *   BENAR, bukan bug — lihat DaemonDispatcher).
 * - Auth gagal ("unauthorized") TIDAK di-retry otomatis: token salah
 *   tidak akan benar sendiri; user harus perbaiki di Pengaturan Room.
 * - Semua callback Listener dipanggil di main thread, jadi pemanggil
 *   boleh menyentuh RoomStore / UI langsung.
 *
 * Satu-satunya dependensi baru: OkHttp 4.12.0 (lihat app/build.gradle).
 * Parsing memakai org.json (bawaan Android).
 */
object RoomdClient {

    /** Semua callback jalan di main thread. Method boleh dibiarkan kosong. */
    interface Listener {
        /** Auth lolos + hello diterima: koneksi SIAP dipakai kirim. */
        fun onHello(account: String, thread: String, gateway: String, version: String) {}
        /** Token ditolak daemon ("unauthorized") — jangan retry otomatis. */
        fun onAuthFailed(reason: String) {}
        /** Socket putus / gagal. willRetry=true kalau reconnect dijadwalkan. */
        fun onDisconnected(reason: String, willRetry: Boolean) {}
        /** Daemon menerima kiriman (duplicate=true: request_id sama sudah
         * pernah sukses dalam 5 menit terakhir — JANGAN kirim ulang). */
        fun onSent(requestId: String, stream: Int, seqBaseline: Long, duplicate: Boolean) {}
        /** Potongan balasan (delta.text_append dari gateway). */
        fun onDelta(sessionId: String, messageSeq: Long, text: String) {}
        /** Agent mulai menjawab satu pesan. */
        fun onMessageStart(sessionId: String, messageId: String) {}
        /** Balasan lengkap. text kosong berarti pakai akumulasi delta. */
        fun onMessageDone(sessionId: String, messageSeq: Long, text: String) {}
        /** Gema pesan user yang dikirim (info saja, bukan balasan). */
        fun onMessageUser(sessionId: String, text: String) {}
        /** Status agent: activity "working" / "responding" / "online". */
        fun onAgentStatus(sessionId: String, activity: String) {}
        /** Error daemon. requestId null kalau error tidak terikat kiriman. */
        fun onError(requestId: String?, error: String) {}
        /** Watchdog daemon: 90 detik tanpa message_done. */
        fun onTimeout(sessionId: String, note: String) {}
        /** Daftar session berubah (info saja). */
        fun onSessionsUpdated(sessionId: String) {}
    }

    /** Callback sekali jalan untuk ensureSession. */
    fun interface SessionCallback {
        /** sessionId terisi kalau berhasil; kalau gagal, error terisi. */
        fun onResult(sessionId: String?, error: String?)
    }

    private enum class State { IDLE, CONNECTING, AUTHENTICATING, READY, CLOSED }

    /** Jeda reconnect: 1s, 2s, 5s, 10s, lalu 30s terus. */
    private val BACKOFF_MS = longArrayOf(1_000L, 2_000L, 5_000L, 10_000L, 30_000L)
    private const val AUTH_TIMEOUT_MS = 10_000L
    /** Batas satu alur ensureSession (resolve + start): resolve
     * instan (registry), start bisa menunggu sub connect maks 8 detik
     * di sisi daemon + session.start gateway. */
    private const val SESSION_TIMEOUT_MS = 25_000L

    private val mainHandler = Handler(Looper.getMainLooper())

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            // Ping frame protokol tiap 20 detik (bukan pesan JSON):
            // Cloudflare menutup WS idle, dan OkHttp menutup socket
            // sendiri kalau pong tidak kembali.
            .pingInterval(20, TimeUnit.SECONDS)
            .connectTimeout(10, TimeUnit.SECONDS)
            // Socket WS hidup lama: tanpa read timeout.
            .readTimeout(0, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    private val listeners = mutableSetOf<Listener>()

    @Volatile
    private var state = State.IDLE

    @Volatile
    private var socket: WebSocket? = null

    @Volatile
    private var intentionalClose = false

    @Volatile
    private var authFailed = false

    /**
     * Token yang terakhir DITOLAK daemon ("unauthorized"). Disimpan
     * hanya di memori (tidak pernah di-log / ditulis ke disk), supaya
     * DaemonDispatcher tahu apakah token yang ditempel sekarang
     * berbeda dari yang gagal — kalau sama, retry percuma; kalau
     * beda, koneksi boleh dicoba lagi tanpa restart aplikasi.
     */
    @Volatile
    private var failedAuthToken: String? = null

    /** True kalau token ini boleh dicoba lagi (belum pernah ditolak, atau beda dari yang ditolak). */
    fun canRetryAuth(authToken: String): Boolean =
        failedAuthToken == null || failedAuthToken != authToken

    private var wsUrl: String? = null
    private var token: String? = null
    private var reconnectAttempt = 0

    /** Thread (session) akun utama dari pesan hello terakhir. */
    @Volatile
    var helloThread: String? = null
        private set

    /** Nama akun daemon dari pesan hello terakhir (mis. "marlowe"). */
    @Volatile
    var helloAccount: String? = null
        private set

    /** True kalau koneksi SIAP dipakai kirim (auth lolos + hello diterima). */
    val isReady: Boolean get() = state == State.READY

    /** True kalau sedang menghubungkan / menunggu auth. */
    val isConnecting: Boolean
        get() = state == State.CONNECTING || state == State.AUTHENTICATING

    /** True kalau auth terakhir ditolak ("unauthorized"). */
    val isAuthFailed: Boolean get() = authFailed

    fun addListener(listener: Listener) {
        synchronized(listeners) { listeners.add(listener) }
    }

    fun removeListener(listener: Listener) {
        synchronized(listeners) { listeners.remove(listener) }
    }

    /** request_id unik per upaya kirim. JANGAN dipakai ulang untuk retry. */
    fun newRequestId(): String =
        "a-" + UUID.randomUUID().toString().replace("-", "").take(12)

    /**
     * Buka koneksi ke daemon. Aman dipanggil berulang: kalau sudah
     * READY / CONNECTING dengan URL + token yang sama, tidak berbuat
     * apa-apa. Token hanya disimpan di memori selama koneksi hidup.
     * Kalau token BERUBAH (rotasi), koneksi lama diputus dan dibuka
     * ulang dengan token baru — supaya token baru langsung berlaku
     * tanpa menunggu koneksi putus sendiri.
     */
    fun connect(url: String, authToken: String) {
        if ((state == State.READY || state == State.CONNECTING ||
                state == State.AUTHENTICATING) && wsUrl == url &&
            token == authToken
        ) return
        disconnect()
        wsUrl = url
        token = authToken
        intentionalClose = false
        authFailed = false
        failedAuthToken = null
        reconnectAttempt = 0
        openSocket()
    }

    /** Tutup bersih: batalkan reconnect + timer auth, tutup socket. */
    fun disconnect() {
        intentionalClose = true
        mainHandler.removeCallbacks(reconnectRunnable)
        mainHandler.removeCallbacks(authTimeoutRunnable)
        // Permintaan session yang menunggu jawaban daemon sudah mati
        // bersama socket ini — gagalkan cepat supaya pemanggil bisa
        // mencoba lagi sesudah koneksi pulih (bukan menunggu timeout
        // 25 detik).
        failAllPendingSessions("koneksi putus")
        try {
            socket?.close(1000, "closed by app")
        } catch (_: Exception) {
            // Socket sudah mati — tidak apa-apa.
        }
        socket = null
        state = State.CLOSED
    }

    /**
     * Kirim satu pesan ke satu session daemon.
     * @param account akun pemilik session (mis. "marlowe"); null =
     *   biarkan daemon memakai akun utama. Diisi pemanggil dari
     *   helloAccount supaya kirim ke session akun lain tidak nyasar
     *   ke pool akun utama.
     * @return false kalau socket belum siap (pemanggil membiarkan
     * dispatch tetap QUEUED; pengiriman diulang saat onHello).
     */
    fun send(
        sessionId: String,
        text: String,
        requestId: String,
        account: String? = null,
    ): Boolean {
        val ws = socket ?: return false
        if (state != State.READY) return false
        val json = JSONObject().apply {
            put("type", "send")
            if (!account.isNullOrBlank()) put("account", account)
            put("session_id", sessionId)
            put("text", text)
            put("request_id", requestId)
        }
        return try {
            ws.send(json.toString())
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Minta session daemon untuk satu judul (role) di satu akun.
     *
     * Alur roomd v0.3.0 (resolve dulu, baru start):
     * 1. Kirim {"type":"session_resolve","account","title"}.
     * 2. Kalau daemon balas {"type":"session_resolved","found":true,
     *    "session_id"} -> pakai session itu (sesi yang sama dipakai
     *    ulang, tidak dibuat ganda).
     * 3. Kalau found=false -> kirim {"type":"session_start","account",
     *    "title"} -> daemon balas {"type":"session_started","account",
     *    "session_id","title"}.
     * Rename gagal di sisi daemon TIDAK menyembunyikan session_id
     * (id tetap dikembalikan), jadi klien tidak perlu perlakuan
     * khusus. Daemon juga menunggu sub-conn sesi baru connect maks
     * 8 detik sebelum membalas session_started, jadi kirim pertama
     * sesudah callback ini tidak berpacu dengan sub yang belum hidup.
     * Kalau alur ini timeout (25 detik), callback dipanggil dengan
     * error — pemanggil boleh mencoba lagi nanti; percobaan berikut
     * akan resolve dari registry daemon (sesi yang sempat dibuat
     * tetap ditemukan, bukan ganda).
     *
     * @param account id akun daemon (mis. "marlowe").
     * @param title judul session, biasanya nama role ("Riset",
     *   "Bangun", "Review"). Wajib tidak kosong (daemon menolak
     *   title kosong dengan error "bad title").
     */
    fun ensureSession(account: String, title: String, callback: SessionCallback) {
        if (state != State.READY) {
            mainHandler.post { callback.onResult(null, "belum terhubung") }
            return
        }
        val ws = socket
        if (ws == null) {
            mainHandler.post { callback.onResult(null, "belum terhubung") }
            return
        }
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) {
            mainHandler.post { callback.onResult(null, "judul session kosong") }
            return
        }
        val cleanAccount = account.trim().ifEmpty { "marlowe" }
        val key = sessionKey(cleanAccount, cleanTitle)
        val existing = pendingSessions[key]
        if (existing != null) {
            // Permintaan sama sudah jalan (mis. dua dispatch antre
            // berkejaran): gabung saja, jangan kirim resolve ganda.
            existing.callbacks.add(callback)
            return
        }
        val entry = PendingSession(cleanAccount, cleanTitle)
        entry.callbacks.add(callback)
        entry.timeoutRunnable = Runnable {
            finishSession(entry, null, "timeout (25 detik tanpa jawaban daemon)")
        }
        pendingSessions[key] = entry
        mainHandler.postDelayed(entry.timeoutRunnable, SESSION_TIMEOUT_MS)
        sendSessionResolve(ws, entry)
    }

    private fun sessionKey(account: String, title: String): String =
        "$account\n$title"

    /** Kirim session_resolve untuk satu entri penunggu. */
    private fun sendSessionResolve(ws: WebSocket, entry: PendingSession) {
        entry.stage = PendingSession.Stage.RESOLVE
        val json = JSONObject().apply {
            put("type", "session_resolve")
            put("account", entry.account)
            put("title", entry.title)
        }
        val sent = try {
            ws.send(json.toString())
        } catch (_: Exception) {
            false
        }
        if (!sent) {
            finishSession(entry, null, "gagal kirim")
        }
    }

    /** Kirim session_start untuk satu entri penunggu (sesudah resolve found=false). */
    private fun sendSessionStart(ws: WebSocket, entry: PendingSession) {
        entry.stage = PendingSession.Stage.START
        val json = JSONObject().apply {
            put("type", "session_start")
            put("account", entry.account)
            put("title", entry.title)
        }
        val sent = try {
            ws.send(json.toString())
        } catch (_: Exception) {
            false
        }
        if (!sent) {
            finishSession(entry, null, "gagal kirim")
        }
    }

    /**
     * Cari entri penunggu berdasarkan account+title; kalau title
     * kosong dan hanya ada satu penunggu, pakai itu (fallback untuk
     * balasan daemon yang tidak menggemakan title).
     */
    private fun findPendingSession(account: String, title: String): PendingSession? {
        if (title.isNotEmpty()) {
            pendingSessions[sessionKey(account, title)]?.let { return it }
        }
        if (pendingSessions.size == 1) {
            return pendingSessions.values.firstOrNull()
        }
        return null
    }

    /**
     * Gagalkan semua permintaan session yang menunggu (socket mati /
     * koneksi diputus). Dipanggil dari disconnect() dan dari
     * onClosed/onFailure — pemanggil mencoba lagi sesudah hello.
     */
    private fun failAllPendingSessions(error: String) {
        val waiting = pendingSessions.values.toList()
        waiting.forEach { finishSession(it, null, error) }
    }

    /**
     * Selesaikan satu permintaan session: hapus dari penunggu,
     * batalkan timer, panggil semua callback di main thread.
     */
    private fun finishSession(
        entry: PendingSession,
        sessionId: String?,
        error: String?,
    ) {
        pendingSessions.remove(sessionKey(entry.account, entry.title), entry)
        mainHandler.removeCallbacks(entry.timeoutRunnable)
        val waiting = entry.callbacks.toList()
        entry.callbacks.clear()
        waiting.forEach { cb ->
            mainHandler.post { cb.onResult(sessionId, error) }
        }
    }

    // ---- Internal ----

    /** Satu permintaan session yang sedang menunggu jawaban daemon. */
    private class PendingSession(val account: String, val title: String) {
        enum class Stage { RESOLVE, START }

        var stage: Stage = Stage.RESOLVE
        var timeoutRunnable: Runnable = Runnable {}
        val callbacks = mutableListOf<SessionCallback>()
    }

    private val pendingSessions = ConcurrentHashMap<String, PendingSession>()

    private val authTimeoutRunnable = Runnable {
        if (state == State.CONNECTING || state == State.AUTHENTICATING) {
            notifyAuthFailed("auth timeout (10 detik tanpa jawaban daemon)")
            disconnect()
        }
    }

    private val reconnectRunnable = Runnable { openSocket() }

    private fun openSocket() {
        val url = wsUrl ?: return
        val authToken = token ?: return
        intentionalClose = false
        state = State.CONNECTING
        mainHandler.removeCallbacks(authTimeoutRunnable)
        mainHandler.postDelayed(authTimeoutRunnable, AUTH_TIMEOUT_MS)
        val request = Request.Builder().url(url).build()
        socket = httpClient.newWebSocket(request, SocketListener(authToken))
    }

    private fun scheduleReconnect() {
        if (intentionalClose || authFailed) return
        val delay = BACKOFF_MS[reconnectAttempt.coerceAtMost(BACKOFF_MS.size - 1)]
        reconnectAttempt++
        mainHandler.removeCallbacks(reconnectRunnable)
        mainHandler.postDelayed(reconnectRunnable, delay)
    }

    private fun notifyListeners(action: (Listener) -> Unit) {
        val snapshot: List<Listener>
        synchronized(listeners) { snapshot = listeners.toList() }
        mainHandler.post { snapshot.forEach { action(it) } }
    }

    private fun notifyAuthFailed(reason: String) {
        authFailed = true
        notifyListeners { it.onAuthFailed(reason) }
    }

    private class SocketListener(private val authToken: String) : WebSocketListener() {

        override fun onOpen(webSocket: WebSocket, response: Response) {
            // Server menyapa dulu dengan auth_required; auth dikirim
            // saat pesan itu diterima (lihat onMessage). Kalau server
            // lama langsung kirim hello, onMessage menanganinya juga.
            RoomdClient.state = State.CONNECTING
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val json = try {
                JSONObject(text)
            } catch (_: Exception) {
                return
            }
            handleMessage(json)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (RoomdClient.intentionalClose) return
            if (RoomdClient.socket === webSocket) RoomdClient.socket = null
            RoomdClient.state = State.CLOSED
            RoomdClient.failAllPendingSessions("koneksi putus")
            RoomdClient.notifyListeners { it.onDisconnected("koneksi ditutup daemon", true) }
            RoomdClient.scheduleReconnect()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (RoomdClient.intentionalClose) return
            if (RoomdClient.socket === webSocket) RoomdClient.socket = null
            RoomdClient.state = State.CLOSED
            RoomdClient.failAllPendingSessions("koneksi putus")
            // Pesan error TIDAK PERNAH memuat token (token tidak ada
            // di URL maupun di objek error ini).
            val reason = "koneksi gagal (${t.message ?: t.javaClass.simpleName})"
            RoomdClient.notifyListeners { it.onDisconnected(reason, true) }
            RoomdClient.scheduleReconnect()
        }

        private fun handleMessage(json: JSONObject) {
            when (json.optString("type", "")) {
                "auth_required" -> {
                    if (RoomdClient.state != State.READY) {
                        RoomdClient.state = State.AUTHENTICATING
                        // Token dikirim HANYA di pesan auth ini, lewat
                        // wss (TLS). Nilai token TIDAK PERNAH di-log.
                        val auth = JSONObject().apply {
                            put("type", "auth")
                            put("token", authToken)
                        }
                        try {
                            RoomdClient.socket?.send(auth.toString())
                        } catch (_: Exception) {
                            // Gagal kirim auth: biarkan auth timeout
                            // yang menutup koneksi.
                        }
                    }
                }
                "auth_ok" -> {
                    RoomdClient.state = State.AUTHENTICATING
                }
                "hello" -> {
                    RoomdClient.mainHandler.removeCallbacks(RoomdClient.authTimeoutRunnable)
                    RoomdClient.state = State.READY
                    RoomdClient.reconnectAttempt = 0
                    RoomdClient.failedAuthToken = null
                    RoomdClient.helloThread = json.optString("thread", "").takeIf { it.isNotEmpty() }
                    RoomdClient.helloAccount = json.optString("account", "").takeIf { it.isNotEmpty() }
                    RoomdClient.notifyListeners {
                        it.onHello(
                            RoomdClient.helloAccount ?: "",
                            RoomdClient.helloThread ?: "",
                            json.optString("gateway", ""),
                            json.optString("version", ""),
                        )
                    }
                }
                "sent" -> {
                    RoomdClient.notifyListeners {
                        it.onSent(
                            json.optString("request_id", ""),
                            json.optInt("stream", -1),
                            json.optLong("seq_baseline", -1L),
                            json.optBoolean("duplicate", false),
                        )
                    }
                }
                "delta" -> {
                    RoomdClient.notifyListeners {
                        it.onDelta(
                            json.optString("session_id", ""),
                            json.optLong("message_seq", -1L),
                            json.optString("text", ""),
                        )
                    }
                }
                "message_start" -> {
                    RoomdClient.notifyListeners {
                        it.onMessageStart(
                            json.optString("session_id", ""),
                            json.optString("message_id", ""),
                        )
                    }
                }
                "message_done" -> {
                    // Daemon mengisi "text" dengan akumulasi delta
                    // (atau transcript gateway sebagai cadangan, sudah
                    // di sisi daemon). Field "source" TIDAK ADA di
                    // jalur delta v0.3.0 — jangan dibaca.
                    val text = json.optString("text", "")
                        .ifEmpty { json.optString("transcript", "") }
                    RoomdClient.notifyListeners {
                        it.onMessageDone(
                            json.optString("session_id", ""),
                            json.optLong("message_seq", -1L),
                            text,
                        )
                    }
                }
                "message_user" -> {
                    RoomdClient.notifyListeners {
                        it.onMessageUser(
                            json.optString("session_id", ""),
                            json.optString("text", ""),
                        )
                    }
                }
                "agent_status" -> {
                    RoomdClient.notifyListeners {
                        it.onAgentStatus(
                            json.optString("session_id", ""),
                            json.optString("activity", ""),
                        )
                    }
                }
                "timeout" -> {
                    RoomdClient.notifyListeners {
                        it.onTimeout(
                            json.optString("session_id", ""),
                            json.optString("note", ""),
                        )
                    }
                }
                "sessions_updated" -> {
                    RoomdClient.notifyListeners {
                        it.onSessionsUpdated(json.optString("session_id", ""))
                    }
                }
                "session_resolved" -> {
                    val account = json.optString("account", "").ifEmpty { "marlowe" }
                    val title = json.optString("title", "")
                    val entry = RoomdClient.findPendingSession(account, title) ?: return
                    if (entry.stage != PendingSession.Stage.RESOLVE) return
                    if (json.optBoolean("found", false)) {
                        val sessionId = json.optString("session_id", "")
                        if (sessionId.isNotEmpty()) {
                            RoomdClient.finishSession(entry, sessionId, null)
                        } else {
                            RoomdClient.finishSession(entry, null, "session_resolved tanpa session_id")
                        }
                    } else {
                        // Belum ada sesi untuk judul ini: buat baru.
                        val ws = RoomdClient.socket
                        if (ws == null || RoomdClient.state != State.READY) {
                            RoomdClient.finishSession(entry, null, "belum terhubung")
                        } else {
                            RoomdClient.sendSessionStart(ws, entry)
                        }
                    }
                }
                "session_started", "session_created", "session" -> {
                    val account = json.optString("account", "").ifEmpty { "marlowe" }
                    val title = json.optString("title", "")
                    val sessionId = json.optString("session_id", "")
                    if (sessionId.isEmpty()) return
                    val entry = RoomdClient.findPendingSession(account, title) ?: return
                    RoomdClient.finishSession(entry, sessionId, null)
                }
                "pong" -> {
                    // Balasan ping JSON daemon — tidak ada aksi.
                }
                "error" -> {
                    val error = json.optString("error", "error")
                    val requestId = json.optString("request_id", "")
                        .takeIf { it.isNotEmpty() }
                    if (error == "unauthorized" && RoomdClient.state != State.READY) {
                        RoomdClient.mainHandler.removeCallbacks(RoomdClient.authTimeoutRunnable)
                        RoomdClient.failedAuthToken = authToken
                        RoomdClient.notifyAuthFailed("token ditolak daemon (unauthorized)")
                        RoomdClient.disconnect()
                        return
                    }
                    if (requestId == null && RoomdClient.pendingSessions.isNotEmpty()) {
                        // Error session tanpa request_id (mis. "bad
                        // title", "unknown account: ...",
                        // "session_start failed: ..."): gagalkan semua
                        // permintaan session yang menunggu dengan teks
                        // asli daemon, jangan diam sampai timeout.
                        val waiting = RoomdClient.pendingSessions.values.toList()
                        waiting.forEach { RoomdClient.finishSession(it, null, error) }
                        return
                    }
                    RoomdClient.notifyListeners { it.onError(requestId, error) }
                }
                else -> {
                    // Tipe tak dikenal (mis. {"type":"event",...}):
                    // diabaikan diam-diam — bukan error.
                }
            }
        }
    }
}
