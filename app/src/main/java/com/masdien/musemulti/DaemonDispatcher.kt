package com.masdien.musemulti

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.ConcurrentHashMap

/**
 * DaemonDispatcher — pengirim pesan room ke agent LEWAT daemon roomd
 * (Langkah 4). Pengganti jalur DOM (Dispatcher lama -> Intent
 * EXTRA_DISPATCH_ID -> MuseActivity -> JS ke WebView), yang GAGAL
 * 5 Des 16:37-16:38: balasan tidak pernah sampai, dispatch stuck
 * tanpa pesan sistem, dan antrean macet sampai timeout 2 menit yang
 * hanya jalan saat room di-resume.
 *
 * SEMANTIK SAMA seperti Dispatcher lama, supaya LoopCoordinator,
 * Router, dan RoomStore TIDAK BERUBAH:
 * - Satu dispatch jalan dalam satu waktu PER SLOT; sisanya antre
 *   FIFO di RoomStore (enqueueDispatch / peekQueuedDispatch).
 * - enqueue(context, slotId, text, kind, taskId) dengan kind
 *   "single" / "task" yang sama; record dispatch RoomStore yang
 *   sama (QUEUED -> SENT -> REPLIED / FAILED / TIMEOUT).
 * - Balasan masuk (message_done) -> tandai dispatch REPLIED + isi
 *   replyText + RoomBus.postReply (LoopCoordinator memajukan loop).
 * - Delta -> agent ditandai mengetik (RoomBus.postTyping).
 * - Error / timeout -> failDispatch yang sama (pesan sistem +
 *   RoomBus.postDispatchFailed; LoopCoordinator menjeda task).
 * - Timeout 2 menit dicek di resume/timeoutCheck (bukan Handler).
 *
 * PERBEDAAN dari Dispatcher lama:
 * - TIDAK ADA cek login WebView (DashboardStore.loggedIn) dan TIDAK
 *   ADA cek bisu: login yang dipakai adalah session daemon, bukan
 *   sesi WebView. WebView tinggal untuk login awal di HP.
 * - TIDAK ADA Intent ke MuseActivity. Kirim = RoomdClient.send()
 *   lewat WebSocket daemon.
 * - Teks kirim dibatasi 3900 karakter (daemon menolak >4000 —
 *   roomd.py MAX_TEXT=4000). Dispatcher lama memotong di 12000,
 *   yang PASTI ditolak daemon. formatForAgent di sini memakai
 *   konteks lebih kecil (4 pesan x 150 karakter) + user text
 *   maks 3000 karakter.
 * - RolePrompt dikirim lewat daemon juga (sendRolePromptIfNeeded),
 *   sekali per slot, SEBELUM dispatch pertama slot itu. Balasan
 *   rolePrompt TIDAK masuk room (sama seperti jalur DOM dulu).
 * - Session per agent: mapping slot -> session_id disimpan di
 *   RoomdSettings. Slot default (pemegang role Riset = akun utama
 *   Marlowe) memakai hello.thread dari daemon. Slot lain memakai op
 *   "session_start" / "session_resolve" daemon v0.3.0 (lihat
 *   RoomdClient.ensureSession): resolve dulu berdasarkan judul role
 *   supaya tidak dibuat sesi ganda, baru start kalau belum ada.
 *
 * ATURAN RETRY (keras, dari roomd v0.3.0):
 * - request_id TIDAK PERNAH dipakai ulang. Tiap upaya kirim (termasuk
 *   kirim ulang via "lanjut" / resume) memakai request_id BARU dan
 *   record dispatch BARU (LoopCoordinator.resumePausedTask sudah
 *   enqueue ulang dengan teks yang sama — itu record baru). Daemon
 *   mengingat request_id 5 menit (dedup) dan menolak retry <60 detik
 *   selagi upaya pertama masih pending; karena klien tidak pernah
 *   memakai ulang request_id, aturan 60 detik itu terpenuhi dengan
 *   sendirinya.
 * - Kalau daemon menjawab "status unknown", artinya kiriman pertama
 *   MUNGKIN sudah mendarat: JANGAN kirim ulang otomatis, JANGAN
 *   retry <60 detik. Tampilkan ke Adna sebagai "tidak jelas
 *   terkirim atau tidak — cek riwayat sebelum kirim ulang".
 *
 * Semua callback RoomdClient jalan di main thread, jadi semua akses
 * RoomStore di sini aman dari main thread (RoomActivity /
 * LoopCoordinator juga jalan di main thread).
 */
object DaemonDispatcher : RoomdClient.Listener {

    /** Dispatch SENT yang tidak dibalas selama ini dianggap timeout. */
    const val DISPATCH_TIMEOUT_MS = 120_000L

    /** Batas teks kirim ke daemon (daemon MAX_TEXT=4000, sisakan margin). */
    const val MAX_TEXT = 3900

    /** Jumlah pesan room terakhir yang dijadikan konteks untuk agent. */
    const val CONTEXT_MESSAGES = 4

    /** Potongan tiap pesan konteks (karakter). */
    const val CONTEXT_CHARS = 150

    /** Batas user text di dalam format (supaya total tetap < MAX_TEXT). */
    const val MAX_USER_TEXT = 3000

    /** Tunggu balasan rolePrompt selama ini, lalu lanjut tanpa rolePrompt.
     * 90 detik = sama dengan watchdog daemon (timeout daemon): kalau
     * Marlowe lebih lambat dari itu, daemon sendiri sudah menganggap
     * kiriman itu timeout. Batas lebih pendek (mis. 60 detik) berisiko
     * balasan rolePrompt yang telat malah dikira balasan dispatch. */
    const val ROLE_PROMPT_TIMEOUT_MS = 90_000L

    /** Jenis dispatch: sekali kirim ke satu agent, tanpa loop. */
    const val KIND_SINGLE = "single"

    /** Jenis dispatch: bagian dari satu task (loop Builder -> Reviewer). */
    const val KIND_TASK = "task"

    private val mainHandler = Handler(Looper.getMainLooper())

    private var appContext: Context? = null
    private var listenerRegistered = false

    /** Alasan terakhir koneksi tidak siap (ditampilkan di RoomActivity). */
    @Volatile
    var lastError: String? = null
        private set

    /** True kalau daemon SIAP dipakai kirim (auth lolos + hello diterima). */
    val isReady: Boolean get() = RoomdClient.isReady

    /** request_id -> dispatchId untuk kiriman yang menunggu ack/balasan. */
    private val pendingSent = ConcurrentHashMap<String, String>()

    /** dispatchId -> akumulasi delta (dipakai kalau message_done kosong). */
    private val deltaAccum = ConcurrentHashMap<String, StringBuilder>()

    /** sessionId -> daftar penunggu balasan rolePrompt. */
    private val rolePromptWaits = ConcurrentHashMap<String, MutableList<RolePromptWait>>()

    private data class RolePromptWait(
        val slotId: String,
        val requestId: String,
        val onDone: (Boolean) -> Unit,
    )

    /**
     * Siapkan dispatcher (sekali): simpan applicationContext, daftar
     * sebagai listener RoomdClient, lalu coba hubungkan ke daemon
     * kalau token + URL sudah ada.
     */
    fun init(context: Context) {
        appContext = context.applicationContext
        if (!listenerRegistered) {
            RoomdClient.addListener(this)
            listenerRegistered = true
        }
        ensureConnected(context)
    }

    /**
     * Pastikan koneksi daemon berjalan. @return true kalau SIAP kirim
     * saat ini juga; false kalau belum (lastError menjelaskan kenapa
     * — token/URL belum ada, URL tidak valid, atau sedang
     * menghubungkan; koneksi jalan di background dan onHello akan
     * memicu pengiriman antrean).
     */
    fun ensureConnected(context: Context): Boolean {
        if (RoomdClient.isReady) {
            lastError = null
            return true
        }
        val token = RoomdSettings.getToken(context)
        if (token.isNullOrBlank()) {
            lastError = "belum ada token daemon, tempel di Pengaturan Room"
            return false
        }
        val wsUrl = RoomdSettings.getWsUrl(context)
        if (!RoomdSettings.isValidWsUrl(wsUrl)) {
            lastError = "URL daemon tidak valid, cek di Pengaturan Room"
            return false
        }
        if (RoomdClient.isConnecting) {
            lastError = "menghubungkan ke daemon…"
            return false
        }
        if (RoomdClient.isAuthFailed && !RoomdClient.canRetryAuth(token)) {
            // Token ini SUDAH ditolak daemon — retry percuma. Tapi
            // kalau token sudah diganti (canRetryAuth true), JANGAN
            // blokir: lanjut ke connect() di bawah supaya token baru
            // langsung dicoba tanpa restart aplikasi.
            lastError = "token ditolak daemon, cek token di Pengaturan Room"
            return false
        }
        lastError = "menghubungkan ke daemon…"
        RoomdClient.connect(wsUrl, token)
        return false
    }

    /** Teks status daemon untuk bar status RoomActivity (tanpa token). */
    fun connectionStatusText(context: Context): String {
        if (RoomdSettings.getToken(context).isNullOrBlank()) {
            return "Daemon belum disiapkan, tempel token di Pengaturan Room"
        }
        val wsUrl = RoomdSettings.getWsUrl(context)
        if (!RoomdSettings.isValidWsUrl(wsUrl)) {
            return "URL daemon tidak valid, cek di Pengaturan Room"
        }
        if (RoomdClient.isAuthFailed) {
            return "Token ditolak daemon, cek token di Pengaturan Room"
        }
        if (RoomdClient.isReady) {
            val account = RoomdClient.helloAccount
            val source = RoomdSettings.getWsUrlSource(context)
            return if (account.isNullOrEmpty()) {
                "Daemon terhubung (URL: $source)"
            } else {
                "Daemon terhubung, akun $account (URL: $source)"
            }
        }
        if (RoomdClient.isConnecting) return "Menghubungkan ke daemon…"
        return lastError ?: "Daemon tidak terhubung, cek token/URL di Pengaturan"
    }

    // ---- Antrean (semantik sama seperti Dispatcher lama) ----

    /**
     * Antrekan satu pesan untuk satu agent, lalu coba kirimkan kalau
     * agent sedang bebas. @return record dispatch, atau null kalau
     * teks kosong.
     */
    fun enqueue(
        context: Context,
        slotId: String,
        text: String,
        kind: String,
        taskId: String?,
    ): RoomStore.RoomDispatch? {
        val dispatch = RoomStore.enqueueDispatch(context, slotId, text, kind, taskId)
            ?: return null
        deliverNext(context, slotId)
        return dispatch
    }

    /**
     * Coba kirim dispatch antrean terdepan untuk satu slot (kalau
     * slot sedang bebas — tidak ada dispatch QUEUED/CLAIMED/SENT
     * yang aktif). Kalau daemon belum siap, dispatch DIBIARKAN
     * QUEUED dan dikirim saat onHello (bukan gagal diam-diam).
     * Kalau token belum ada atau slot belum punya session, dispatch
     * langsung gagal dengan pesan sistem yang jelas.
     */
    fun deliverNext(context: Context, slotId: String) {
        if (RoomStore.getActiveDispatch(context, slotId) != null) return
        val next = RoomStore.peekQueuedDispatch(context, slotId) ?: return
        if (AccountRegistry.slotById(slotId) == null) {
            failDispatch(context, next, "slot tidak ada")
            return
        }
        if (RoomdSettings.getToken(context).isNullOrBlank()) {
            failDispatch(
                context, next, "belum ada token",
                "Daemon belum disiapkan: token daemon belum ditempel. " +
                    "Buka Pengaturan Room, tempel token, lalu kirim ulang.",
            )
            return
        }
        if (!RoomdClient.isReady) {
            // Belum terhubung: biarkan QUEUED. ensureConnected memulai
            // koneksi; onHello memanggil deliverNext untuk semua slot.
            ensureConnected(context)
            return
        }
        ensureSession(context, slotId) { sessionId, error ->
            val current = RoomStore.getDispatch(context, next.id)
            if (current?.state != RoomStore.DISPATCH_QUEUED) return@ensureSession
            if (sessionId == null) {
                failDispatch(
                    context, next, error ?: "tidak ada session",
                    "Tidak ada session daemon untuk " +
                        "${roleName(context, slotId)} ($error). " +
                        "Cek Pengaturan Room, lalu kirim ulang.",
                )
                return@ensureSession
            }
            sendRolePromptIfNeeded(context, slotId, sessionId) {
                sendNow(context, next, sessionId)
            }
        }
    }

    /**
     * Dipanggil saat RoomActivity dibuka kembali: kirim antrean yang
     * tertunda + proses timeout. (Dipanggil lewat Dispatcher facade
     * oleh LoopCoordinator.resume — RoomActivity tidak memanggil
     * langsung.)
     */
    fun resume(context: Context) {
        timeoutCheck(context)
        RoomStore.getAgents(context).forEach { agent ->
            deliverNext(context, agent.slotId)
        }
    }

    /**
     * Dispatch SENT/CLAIMED yang sudah terlalu lama dianggap timeout:
     * tandai, beri pesan sistem, siarkan event (LoopCoordinator
     * menindaklanjuti sebagai putaran gagal). Idempotent: yang sudah
     * terminal tidak disentuh lagi.
     */
    fun timeoutCheck(context: Context) {
        val now = System.currentTimeMillis()
        RoomStore.getStaleDispatches(context, now, DISPATCH_TIMEOUT_MS)
            .forEach { dispatch ->
                dropPendingForDispatch(dispatch.id)
                RoomStore.markDispatchTimeout(context, dispatch.id)
                RoomStore.addSystemMessage(
                    context,
                    "Agent ${roleName(context, dispatch.slotId)} belum " +
                        "membalas setelah 2 menit, dispatch dianggap timeout.",
                )
                RoomBus.postDispatchFailed(
                    context, dispatch.slotId, dispatch.id, "timeout",
                )
            }
    }

    /** Tandai satu dispatch gagal + pesan sistem + siaran event. */
    fun failDispatch(
        context: Context,
        dispatch: RoomStore.RoomDispatch,
        reason: String,
        systemText: String? = null,
    ) {
        dropPendingForDispatch(dispatch.id)
        RoomStore.markDispatchFailed(context, dispatch.id, reason)
        RoomStore.addSystemMessage(
            context,
            systemText ?: "Pengiriman ke " +
                "agent ${roleName(context, dispatch.slotId)} gagal " +
                "($reason).",
        )
        RoomBus.postDispatchFailed(
            context, dispatch.slotId, dispatch.id, reason,
        )
    }

    // ---- Format pesan (aman untuk daemon: total <= 3900 karakter) ----

    /**
     * Format pesan untuk agent: goal room + konteks room +
     * instruksi. Teks user SELALU disertakan (dipotong ke 3000
     * karakter kalau terlalu panjang — daemon menolak teks >4000
     * secara keseluruhan). Total hasil TIDAK PERNAH melebihi
     * MAX_TEXT (3900).
     */
    fun formatForAgent(
        context: Context,
        slotId: String,
        userText: String,
        instruction: String? = null,
    ): String {
        val role = AccountStore.getRole(context, slotId)
        val goal = RoomStore.getGoal(context)
        val recent = RoomStore.loadMessages(context)
            .takeLast(CONTEXT_MESSAGES)
        val sb = StringBuilder()
        sb.append("[Ruang Muse - $goal]\n")
        if (recent.isNotEmpty()) {
            sb.append("Konteks room (terbaru):\n")
            recent.forEach { msg ->
                val who = when (msg.sender) {
                    RoomStore.SENDER_USER -> "Adna"
                    RoomStore.SENDER_SYSTEM -> "Sistem"
                    else -> AccountStore.getRole(context, msg.sender)
                        ?.displayName ?: "Agent"
                }
                val snippet = msg.text.replace("\n", " ")
                    .take(CONTEXT_CHARS)
                sb.append("- $who: $snippet\n")
            }
        }
        if (role != null) sb.append("Tugas untuk ${role.displayName}:\n")
        val user = userText.trim()
        if (user.length > MAX_USER_TEXT) {
            sb.append(user.take(MAX_USER_TEXT))
            sb.append("\n...(dipotong: teks terlalu panjang untuk daemon)")
        } else {
            sb.append(user)
        }
        val hint = instruction ?: "Jawab langsung dengan hasilnya " +
            "saja, dalam Bahasa Indonesia."
        sb.append("\n$hint")
        return sb.toString().take(MAX_TEXT)
    }

    // ---- Session + rolePrompt ----

    /**
     * Session daemon untuk satu slot. Urutan: mapping tersimpan ->
     * hello.thread untuk slot default (pemegang role Riset = akun
     * utama Marlowe) -> resolve/start daemon v0.3.0 berdasarkan
     * judul role (lihat RoomdClient.ensureSession). Judul = nama
     * role ("Riset", "Bangun", "Review"); slot tanpa role memakai
     * slotId sebagai judul.
     */
    private fun ensureSession(
        context: Context,
        slotId: String,
        callback: (String?, String?) -> Unit,
    ) {
        RoomdSettings.getSessionId(context, slotId)?.let { saved ->
            callback(saved, null)
            return
        }
        val defaultSlot = defaultSlotId(context)
        val thread = RoomdClient.helloThread
            ?: RoomdSettings.getDefaultThread(context)
        if (slotId == defaultSlot && !thread.isNullOrBlank()) {
            RoomdSettings.setSessionId(context, slotId, thread)
            callback(thread, null)
            return
        }
        val role = AccountStore.getRole(context, slotId)
        val title = role?.displayName ?: slotId
        val account = RoomdClient.helloAccount ?: "marlowe"
        RoomdClient.ensureSession(account, title) { sessionId, error ->
            if (sessionId != null) {
                RoomdSettings.setSessionId(context, slotId, sessionId)
            }
            callback(sessionId, error)
        }
    }

    /** Slot pemegang role Riset (akun utama daemon); fallback slot agent pertama. */
    private fun defaultSlotId(context: Context): String? {
        val agents = RoomStore.getAgents(context)
        return agents.firstOrNull { it.role == AgentRole.RISET }?.slotId
            ?: agents.firstOrNull()?.slotId
    }

    /**
     * Kirim rolePrompt lewat daemon sekali per slot, sebelum dispatch
     * pertama slot itu. Balasan rolePrompt TIDAK masuk room.
     * Kalau rolePrompt gagal / timeout, onDone(false) dipanggil dan
     * dispatch tetap dikirim (perilaku sama seperti jalur DOM dulu:
     * rolePrompt gagal tidak memblokir pesan user).
     */
    private fun sendRolePromptIfNeeded(
        context: Context,
        slotId: String,
        sessionId: String,
        onDone: (Boolean) -> Unit,
    ) {
        if (AccountStore.isRolePromptSent(context, slotId)) {
            onDone(true)
            return
        }
        val role = AccountStore.getRole(context, slotId)
        if (role == null) {
            onDone(true)
            return
        }
        val existing = rolePromptWaits[sessionId]
        if (existing != null) {
            existing.add(RolePromptWait(slotId, "", onDone))
            return
        }
        val requestId = RoomdClient.newRequestId()
        val waits = mutableListOf(RolePromptWait(slotId, requestId, onDone))
        rolePromptWaits[sessionId] = waits
        mainHandler.postDelayed({
            val timedOut = rolePromptWaits.remove(sessionId)
            if (timedOut != null) {
                AccountStore.markRolePromptFailed(context, slotId)
                timedOut.forEach { it.onDone(false) }
            }
        }, ROLE_PROMPT_TIMEOUT_MS)
        val sent = RoomdClient.send(
            sessionId, role.rolePrompt, requestId, RoomdClient.helloAccount,
        )
        if (!sent) {
            rolePromptWaits.remove(sessionId)
            AccountStore.markRolePromptFailed(context, slotId)
            onDone(false)
        }
    }

    /** Selesaikan penunggu rolePrompt satu session (berhasil/gagal). */
    private fun finishRolePrompt(
        context: Context,
        sessionId: String,
        success: Boolean,
    ) {
        val waits = rolePromptWaits.remove(sessionId) ?: return
        val slotId = waits.firstOrNull()?.slotId ?: return
        if (success) {
            AccountStore.markRolePromptSent(context, slotId)
            AccountStore.clearRolePromptFailed(context, slotId)
            RoomStore.addSystemMessage(
                context,
                "Role ${roleName(context, slotId)} aktif (lewat daemon).",
            )
        } else {
            AccountStore.markRolePromptFailed(context, slotId)
        }
        waits.forEach { it.onDone(success) }
        RoomBus.postMessage(context)
    }

    /** Kirim dispatch yang sudah antre (state masih QUEUED) lewat daemon. */
    private fun sendNow(
        context: Context,
        dispatch: RoomStore.RoomDispatch,
        sessionId: String,
    ) {
        val current = RoomStore.getDispatch(context, dispatch.id) ?: return
        if (current.state != RoomStore.DISPATCH_QUEUED) return
        // Sabuk pengaman: teks apa pun yang masuk antrean tidak boleh
        // melebihi batas daemon (formatForAgent sudah memotong, tapi
        // jangan percaya buta).
        val wireText = dispatch.text.take(MAX_TEXT)
        val requestId = RoomdClient.newRequestId()
        pendingSent[requestId] = dispatch.id
        val sent = RoomdClient.send(
            sessionId, wireText, requestId, RoomdClient.helloAccount,
        )
        if (!sent) {
            // Socket mati di antara cek dan kirim: biarkan QUEUED,
            // antrean jalan lagi saat koneksi pulih (onHello).
            pendingSent.remove(requestId)
            ensureConnected(context)
        }
    }

    // ---- RoomdClient.Listener (semua jalan di main thread) ----

    override fun onHello(account: String, thread: String, gateway: String, version: String) {
        val context = appContext ?: return
        lastError = null
        if (thread.isNotEmpty()) {
            RoomdSettings.setDefaultThread(context, thread)
        }
        RoomStore.getAgents(context).forEach { agent ->
            deliverNext(context, agent.slotId)
        }
        RoomBus.postMessage(context)
    }

    override fun onAuthFailed(reason: String) {
        lastError = "token ditolak daemon, cek token di Pengaturan Room"
        // Dispatch QUEUED dibiarkan (tidak gagal): begitu token
        // diperbaiki, antrean jalan lagi. Dispatch SENT akan kena
        // timeoutCheck seperti biasa.
    }

    override fun onDisconnected(reason: String, willRetry: Boolean) {
        lastError = if (willRetry) {
            "Koneksi daemon putus, mencoba sambung lagi…"
        } else {
            "Koneksi daemon putus ($reason)"
        }
    }

    override fun onSent(requestId: String, stream: Int, seqBaseline: Long, duplicate: Boolean) {
        val context = appContext ?: return
        val dispatchId = pendingSent[requestId] ?: return
        val dispatch = RoomStore.getDispatch(context, dispatchId) ?: return
        if (dispatch.state != RoomStore.DISPATCH_QUEUED) return
        // duplicate=true: daemon bilang request_id ini sudah sukses
        // dalam 5 menit terakhir — tetap SENT, JANGAN kirim ulang.
        RoomStore.markDispatchSent(context, dispatchId)
        RoomStore.clearDispatchFailedSlot(context, dispatch.slotId)
        RoomBus.postMessage(context)
    }

    override fun onDelta(sessionId: String, messageSeq: Long, text: String) {
        val context = appContext ?: return
        val slotId = slotForSession(context, sessionId) ?: return
        val dispatch = activeSentDispatch(context, slotId) ?: return
        if (text.isNotEmpty()) {
            deltaAccum.getOrPut(dispatch.id) { StringBuilder() }.append(text)
        }
        RoomStore.setDispatchTyping(context, dispatch.id, true)
        RoomBus.postTyping(context, slotId, true)
    }

    override fun onMessageStart(sessionId: String, messageId: String) {
        val context = appContext ?: return
        val slotId = slotForSession(context, sessionId) ?: return
        val dispatch = activeSentDispatch(context, slotId) ?: return
        RoomStore.setDispatchTyping(context, dispatch.id, true)
        RoomBus.postTyping(context, slotId, true)
    }

    override fun onMessageDone(sessionId: String, messageSeq: Long, text: String) {
        val context = appContext ?: return
        // 1) Balasan rolePrompt: dikonsumsi diam-diam, tidak masuk room.
        if (rolePromptWaits.containsKey(sessionId)) {
            finishRolePrompt(context, sessionId, true)
            return
        }
        val slotId = slotForSession(context, sessionId) ?: return
        // 2) Balasan dispatch yang masih SENT: jalur normal.
        val dispatch = activeSentDispatch(context, slotId)
        if (dispatch != null) {
            val full = text.ifEmpty {
                deltaAccum.remove(dispatch.id)?.toString().orEmpty()
            }
            if (full.isBlank()) {
                failDispatch(context, dispatch, "balasan kosong")
                return
            }
            RoomStore.markDispatchReplied(context, dispatch.id, full)
            RoomStore.addMessage(context, slotId, full)
            if (dispatch.kind == KIND_TASK && dispatch.taskId != null) {
                RoomStore.saveHandoff(context, dispatch.taskId, full)
            }
            RoomStore.clearDispatchFailedSlot(context, slotId)
            RoomBus.postReply(context, slotId, dispatch.id)
            return
        }
        // 3) Balasan telat: dispatch sudah TIMEOUT/FAILED tapi balasan
        // tetap datang — tampilkan sebagai pesan agent supaya Adna
        // melihatnya, tapi JANGAN majukan loop (sudah terminal).
        val late = RoomStore.loadDispatches(context)
            .filter { it.slotId == slotId &&
                (it.state == RoomStore.DISPATCH_TIMEOUT ||
                    it.state == RoomStore.DISPATCH_FAILED) }
            .maxByOrNull { it.createdMs }
        if (late != null &&
            System.currentTimeMillis() - late.createdMs < 10L * 60L * 1000L &&
            text.isNotBlank()
        ) {
            RoomStore.addMessage(context, slotId, text)
            RoomBus.postMessage(context)
        }
    }

    override fun onMessageUser(sessionId: String, text: String) {
        // Gema kiriman sendiri — bukan balasan, diabaikan.
    }

    override fun onAgentStatus(sessionId: String, activity: String) {
        val context = appContext ?: return
        val slotId = slotForSession(context, sessionId) ?: return
        val dispatch = activeSentDispatch(context, slotId) ?: return
        when (activity.lowercase()) {
            "working", "responding" -> {
                RoomStore.setDispatchTyping(context, dispatch.id, true)
                RoomBus.postTyping(context, slotId, true)
            }
            "online" -> {
                RoomStore.setDispatchTyping(context, dispatch.id, false)
                RoomBus.postTyping(context, slotId, false)
            }
            else -> Unit
        }
    }

    override fun onError(requestId: String?, error: String) {
        val context = appContext ?: return
        if (requestId == null) {
            lastError = error.take(120)
            return
        }
        // Error kiriman rolePrompt: tandai gagal, lanjut tanpa rolePrompt.
        rolePromptWaits.entries.firstOrNull { (_, waits) ->
            waits.any { it.requestId == requestId }
        }?.let { (sessionId, _) ->
            finishRolePrompt(context, sessionId, false)
            return
        }
        val dispatchId = pendingSent.remove(requestId) ?: return
        val dispatch = RoomStore.getDispatch(context, dispatchId) ?: return
        if (dispatch.state != RoomStore.DISPATCH_QUEUED &&
            dispatch.state != RoomStore.DISPATCH_SENT
        ) return
        if (error.contains("status unknown", ignoreCase = true)) {
            // P2/P5: kiriman pertama MUNGKIN sudah mendarat. JANGAN
            // retry otomatis, JANGAN pakai ulang request_id ini.
            // Biarkan Adna yang memutuskan sesudah cek riwayat.
            failDispatch(
                context, dispatch, "status unknown",
                "Tidak jelas terkirim atau tidak ke " +
                    "${roleName(context, dispatch.slotId)} (daemon: " +
                    "status unknown), cek riwayat sebelum kirim ulang.",
            )
            return
        }
        failDispatch(context, dispatch, error.take(120))
    }

    override fun onTimeout(sessionId: String, note: String) {
        val context = appContext ?: return
        val slotId = slotForSession(context, sessionId) ?: return
        val dispatch = activeSentDispatch(context, slotId) ?: return
        failDispatch(
            context, dispatch, "timeout daemon",
            "Agent ${roleName(context, slotId)} belum membalas " +
                "(timeout daemon${if (note.isNotBlank()) ": $note" else ""}).",
        )
    }

    override fun onSessionsUpdated(sessionId: String) {
        // Daemon memakai event ini untuk fallback history-nya sendiri.
        // APK tidak butuh aksi.
    }

    // ---- Pembantu internal ----

    /** Dispatch SENT yang sedang menunggu balasan untuk satu slot. */
    private fun activeSentDispatch(
        context: Context,
        slotId: String,
    ): RoomStore.RoomDispatch? {
        val active = RoomStore.getActiveDispatch(context, slotId) ?: return null
        return if (active.state == RoomStore.DISPATCH_SENT) active else null
    }

    /** Slot pemilik satu session daemon (mapping tersimpan / thread default). */
    private fun slotForSession(context: Context, sessionId: String): String? {
        if (sessionId.isEmpty()) return null
        val agents = RoomStore.getAgents(context)
        agents.forEach { agent ->
            if (RoomdSettings.getSessionId(context, agent.slotId) == sessionId) {
                return agent.slotId
            }
        }
        val thread = RoomdClient.helloThread
            ?: RoomdSettings.getDefaultThread(context)
        if (sessionId == thread) return defaultSlotId(context)
        return null
    }

    private fun dropPendingForDispatch(dispatchId: String) {
        pendingSent.entries.removeIf { it.value == dispatchId }
        deltaAccum.remove(dispatchId)
    }

    private fun roleName(context: Context, slotId: String): String =
        AccountStore.getRole(context, slotId)?.displayName ?: "Agent"
}
