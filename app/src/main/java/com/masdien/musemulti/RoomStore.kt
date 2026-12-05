package com.masdien.musemulti

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Penyimpanan roomchat (Fase 2-5 Ruang Muse).
 *
 * Satu room saja di v0.1 (nama bawaan "Ruang Muse"). Pesan disimpan
 * lokal di HP sebagai satu JSONArray di SharedPreferences — pola yang
 * sama seperti AccountStore, TANPA database baru (database Room baru
 * di v0.2 kalau memang perlu, lihat IMPLEMENTATION_SPEC.md 3.2).
 *
 * Fase 3-5 menambah tiga hal di file yang SAMA: task (model kerja
 * §3.7), antrean dispatch (§3.5 — JEMBATAN antar proses: Dispatcher
 * di proses utama menulis, MuseActivity di proses :acc_* membaca;
 * SharedPreferences bisa dibaca semua proses, jadi ini satu-satunya
 * cara aman bertukar data tanpa IPC), dan handoff hasil antar agent.
 * SharedPreferences dibaca ulang tiap akses (tidak di-cache) supaya
 * proses lain selalu melihat nilai terbaru.
 *
 * Roster TIDAK disimpan terpisah: diturunkan dari AccountStore +
 * AgentRole (slot 1 Riset, 2 Bangun, 3 Review). Jadi ganti nama akun
 * atau ganti role langsung tercermin di roster tanpa migrasi.
 *
 * Pengirim pesan disimpan sebagai: "user" | "system" | slotId agent
 * (mis. "acc_dhy"). Nama + role + warna agent dihitung ulang saat
 * pesan ditampilkan, jadi riwayat lama tetap tampil dengan nama/role
 * terbaru.
 *
 * Batas: maksimal 200 pesan (yang paling lama dibuang) dan 4000
 * karakter per pesan, supaya SharedPreferences tidak membengkak.
 * Tulis-baca disinkronkan (@Synchronized) karena Fase 3 nanti
 * menulis dari thread background (dispatcher).
 */
object RoomStore {

    private const val PREFS = "muse_room"
    private const val KEY_ROOM_NAME = "room_name"
    private const val KEY_MESSAGES_JSON = "room_messages_json"
    private const val KEY_GOAL = "room_goal"
    private const val KEY_TASKS_JSON = "room_tasks_json"
    private const val KEY_DISPATCHES_JSON = "room_dispatches_json"
    private const val KEY_HANDOFFS_JSON = "room_handoffs_json"
    private const val KEY_FAILED_SLOTS = "room_failed_slots"

    const val DEFAULT_ROOM_NAME = "Ruang Muse"
    const val MAX_MESSAGES = 200
    const val MAX_MESSAGE_CHARS = 4000
    const val MAX_TASK_HISTORY = 20
    const val MAX_DISPATCH_RECORDS = 20
    const val MAX_HANDOFF_CHARS = 12_000

    const val SENDER_USER = "user"
    const val SENDER_SYSTEM = "system"

    // Status task (§3.7).
    const val TASK_BARU = "BARU"
    const val TASK_JALAN = "JALAN"
    const val TASK_REVIEW = "REVIEW"
    const val TASK_SELESAI = "SELESAI"
    const val TASK_GAGAL = "GAGAL"

    // Rantai task (§3.7): "" = satu agent, "all" = Riset -> Bangun -> Review.
    const val CHAIN_NONE = ""
    const val CHAIN_ALL = "all"

    // Langkah rantai (hanya bermakna untuk chain "all").
    const val CHAIN_STEP_RISET = 0
    const val CHAIN_STEP_BANGUN = 1
    const val CHAIN_STEP_REVIEW = 2
    const val CHAIN_STEP_DONE = 3

    // Status dispatch (§3.5).
    const val DISPATCH_QUEUED = "QUEUED"
    const val DISPATCH_CLAIMED = "CLAIMED"
    const val DISPATCH_SENT = "SENT"
    const val DISPATCH_REPLIED = "REPLIED"
    const val DISPATCH_FAILED = "FAILED"
    const val DISPATCH_TIMEOUT = "TIMEOUT"

    /** Satu pesan room. */
    data class RoomMessage(
        val id: String,
        val sender: String,
        val text: String,
        val timeMs: Long,
    )

    /** Status agent di roster (dihitung dari sesi + flag Fase 1 + dispatch). */
    enum class RoomAgentStatus {
        ONLINE,
        PERLU_LOGIN,
        BUTUH_CEK_MANUAL,
        BELUM_ADA_AKUN,
        MENGETIK,
        MENUNGGU,
    }

    /** Satu agent di roster: slot + role + nama akun + status. */
    data class RoomAgent(
        val slotId: String,
        val role: AgentRole,
        val accountName: String?,
        val status: RoomAgentStatus,
    ) {
        val hasAccount: Boolean get() = accountName != null
    }

    /** Satu task room (§3.7). */
    data class RoomTask(
        val id: String,
        val title: String,
        val status: String,
        val assigneeSlotId: String,
        val round: Int,
        val chain: String,
        val chainStep: Int,
        val awaitingApproval: Boolean,
        val pausedReason: String?,
        val createdMs: Long,
        val updatedMs: Long,
        val history: List<String>,
    ) {
        /** Masih berjalan (BARU / JALAN / REVIEW). */
        fun isActive(): Boolean =
            status == TASK_BARU || status == TASK_JALAN || status == TASK_REVIEW
    }

    /** Satu pengiriman pesan room ke agent (§3.5). */
    data class RoomDispatch(
        val id: String,
        val slotId: String,
        val text: String,
        val kind: String,
        val taskId: String?,
        val state: String,
        val createdMs: Long,
        val sentAtMs: Long,
        val typing: Boolean,
        val loopAdvanced: Boolean,
        val replyText: String?,
        val failReason: String?,
    )

    /** Nama room (bisa diubah nanti; bawaan "Ruang Muse"). */
    fun getRoomName(context: Context): String {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ROOM_NAME, null)
        return saved?.trim().takeUnless { it.isNullOrEmpty() } ?: DEFAULT_ROOM_NAME
    }

    fun setRoomName(context: Context, name: String) {
        val clean = name.trim().ifEmpty { DEFAULT_ROOM_NAME }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_ROOM_NAME, clean).apply()
    }

    /** Semua pesan room, urut dari yang paling lama. */
    @Synchronized
    fun loadMessages(context: Context): List<RoomMessage> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MESSAGES_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val text = obj.optString("text", "")
                if (text.isEmpty()) return@mapNotNull null
                RoomMessage(
                    id = obj.optString("id", "m${obj.optLong("time", 0L)}"),
                    sender = obj.optString("sender", SENDER_SYSTEM),
                    text = text,
                    timeMs = obj.optLong("time", 0L),
                )
            }.sortedBy { it.timeMs }
        } catch (_: Exception) {
            // JSON rusak (seharusnya tidak terjadi): mulai dari kosong,
            // jangan crash. Riwayat lama yang rusak tidak dipulihkan.
            emptyList()
        }
    }

    /**
     * Tambah pesan. @return pesan yang disimpan, atau null kalau teks
     * kosong (sesudah trim). Pesan paling lama dibuang kalau sudah
     * melewati MAX_MESSAGES.
     */
    @Synchronized
    fun addMessage(context: Context, sender: String, text: String): RoomMessage? {
        val clean = text.trim().take(MAX_MESSAGE_CHARS)
        if (clean.isEmpty()) return null
        val now = System.currentTimeMillis()
        val list = loadMessages(context).toMutableList()
        val msg = RoomMessage(
            id = "m${now}_${list.size}",
            sender = sender,
            text = clean,
            timeMs = now,
        )
        list.add(msg)
        while (list.size > MAX_MESSAGES) list.removeAt(0)
        saveMessages(context, list)
        return msg
    }

    /** Tambah pesan sistem (info room, bukan dari user/agent). */
    @Synchronized
    fun addSystemMessage(context: Context, text: String): RoomMessage? =
        addMessage(context, SENDER_SYSTEM, text)

    /** Hapus semua pesan room. Akun, role, dan nama room tidak berubah. */
    @Synchronized
    fun clearMessages(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_MESSAGES_JSON).apply()
    }

    /**
     * Roster 3 agent MVP: slot 1-3 (AccountRegistry.slots[0..2]) dengan
     * role bawaan Riset/Bangun/Review, atau role manual kalau Adna pernah
     * mengubahnya (AccountStore.getRole). Slot tanpa akun tetap tampil
     * dengan status BELUM_ADA_AKUN supaya Adna tahu slot mana yang kosong.
     */
    fun getAgents(context: Context): List<RoomAgent> {
        val accounts = AccountStore.load(context).toMap()
        return AccountRegistry.slots.take(3).mapNotNull { slot ->
            val role = AccountStore.getRole(context, slot.id)
                ?: return@mapNotNull null
            val name = accounts[slot.id]
            val active = getActiveDispatch(context, slot.id)
            val status = when {
                name == null -> RoomAgentStatus.BELUM_ADA_AKUN
                AccountStore.isRolePromptFailed(context, slot.id) ||
                    isDispatchFailedSlot(context, slot.id) ->
                    RoomAgentStatus.BUTUH_CEK_MANUAL
                !DashboardStore.getStats(context, slot.id).loggedIn ->
                    RoomAgentStatus.PERLU_LOGIN
                active != null && active.typing -> RoomAgentStatus.MENGETIK
                active != null -> RoomAgentStatus.MENUNGGU
                else -> RoomAgentStatus.ONLINE
            }
            RoomAgent(slot.id, role, name, status)
        }
    }


    // ---- Goal room (§3.2) ----

    /** Goal room: satu project yang dikerjakan room ini. */
    fun getGoal(context: Context): String {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_GOAL, null)
        return saved?.trim().takeUnless { it.isNullOrEmpty() } ?: getRoomName(context)
    }

    fun setGoal(context: Context, goal: String) {
        val clean = goal.trim().take(200).ifEmpty { getRoomName(context) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_GOAL, clean).apply()
    }

    // ---- Task (§3.7) ----

    /** Task aktif: yang statusnya BARU / JALAN / REVIEW. */
    fun getCurrentTask(context: Context): RoomTask? =
        loadTasks(context).firstOrNull { it.isActive() }

    fun getTask(context: Context, taskId: String): RoomTask? =
        loadTasks(context).firstOrNull { it.id == taskId }

    /** Buat task baru. Satu task aktif dalam satu waktu (v0.1). */
    @Synchronized
    fun createTask(
        context: Context,
        title: String,
        assigneeSlotId: String,
        chain: String,
    ): RoomTask {
        val now = System.currentTimeMillis()
        val list = loadTasks(context).toMutableList()
        val step = when (AccountStore.getRole(context, assigneeSlotId)) {
            AgentRole.RISET -> CHAIN_STEP_RISET
            AgentRole.BANGUN -> CHAIN_STEP_BANGUN
            AgentRole.REVIEW -> CHAIN_STEP_REVIEW
            null -> CHAIN_STEP_RISET
        }
        val task = RoomTask(
            id = "t${now}_${list.size}",
            title = title.trim().take(120),
            status = TASK_JALAN,
            assigneeSlotId = assigneeSlotId,
            round = 1,
            chain = chain,
            chainStep = step,
            awaitingApproval = false,
            pausedReason = null,
            createdMs = now,
            updatedMs = now,
            history = listOf("dibuat"),
        )
        list.add(0, task)
        while (list.size > MAX_TASK_HISTORY) list.removeAt(list.size - 1)
        saveTasks(context, list)
        return task
    }

    /** Simpan perubahan satu task (status/penanggung jawab/putaran). */
    @Synchronized
    fun updateTask(context: Context, task: RoomTask) {
        val list = loadTasks(context).toMutableList()
        val idx = list.indexOfFirst { it.id == task.id }
        if (idx < 0) return
        list[idx] = task
        saveTasks(context, list)
    }

    /** Tambah satu baris riwayat task (maks 20 baris, yang lama dibuang). */
    @Synchronized
    fun addTaskHistory(context: Context, taskId: String, line: String) {
        val task = getTask(context, taskId) ?: return
        val history = (listOf(line) + task.history).take(MAX_TASK_HISTORY)
        updateTask(context, task.copy(history = history))
    }

    @Synchronized
    fun loadTasks(context: Context): List<RoomTask> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TASKS_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = obj.optString("id", "")
                if (id.isEmpty()) return@mapNotNull null
                RoomTask(
                    id = id,
                    title = obj.optString("title", ""),
                    status = obj.optString("status", TASK_BARU),
                    assigneeSlotId = obj.optString("assignee", ""),
                    round = obj.optInt("round", 1).coerceAtLeast(1),
                    chain = obj.optString("chain", CHAIN_NONE),
                    chainStep = obj.optInt("step", CHAIN_STEP_RISET),
                    awaitingApproval = obj.optBoolean("approval", false),
                    pausedReason = obj.optString("paused", "")
                        .takeIf { it.isNotEmpty() },
                    createdMs = obj.optLong("created", 0L),
                    updatedMs = obj.optLong("updated", 0L),
                    history = obj.optJSONArray("history")?.let { hist ->
                        (0 until hist.length()).mapNotNull { j ->
                            hist.optString(j).takeIf { it.isNotEmpty() }
                        }
                    } ?: emptyList(),
                )
            }.sortedByDescending { it.createdMs }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveTasks(context: Context, list: List<RoomTask>) {
        val arr = JSONArray()
        list.forEach { t ->
            arr.put(
                JSONObject().apply {
                    put("id", t.id)
                    put("title", t.title)
                    put("status", t.status)
                    put("assignee", t.assigneeSlotId)
                    put("round", t.round)
                    put("chain", t.chain)
                    put("step", t.chainStep)
                    put("approval", t.awaitingApproval)
                    put("paused", t.pausedReason ?: "")
                    put("created", t.createdMs)
                    put("updated", t.updatedMs)
                    put("history", JSONArray(t.history))
                },
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_TASKS_JSON, arr.toString()).apply()
    }

    // ---- Antrean dispatch (§3.5) ----

    /** Dispatch yang masih berjalan untuk satu slot (QUEUED/CLAIMED/SENT). */
    @Synchronized
    fun getActiveDispatch(context: Context, slotId: String): RoomDispatch? =
        loadDispatches(context).firstOrNull {
            it.slotId == slotId &&
                (it.state == DISPATCH_QUEUED || it.state == DISPATCH_CLAIMED ||
                    it.state == DISPATCH_SENT)
        }

    /** Dispatch antrean terdepan (QUEUED) untuk satu slot. */
    @Synchronized
    fun peekQueuedDispatch(context: Context, slotId: String): RoomDispatch? =
        loadDispatches(context).filter {
            it.slotId == slotId && it.state == DISPATCH_QUEUED
        }.minByOrNull { it.createdMs }

    fun getDispatch(context: Context, dispatchId: String): RoomDispatch? =
        loadDispatches(context).firstOrNull { it.id == dispatchId }

    /** Antrekan dispatch baru (FIFO per slot). */
    @Synchronized
    fun enqueueDispatch(
        context: Context,
        slotId: String,
        text: String,
        kind: String,
        taskId: String?,
    ): RoomDispatch? {
        val clean = text.trim()
        if (clean.isEmpty()) return null
        val now = System.currentTimeMillis()
        val list = loadDispatches(context).toMutableList()
        val dispatch = RoomDispatch(
            id = "d${now}_${list.size}",
            slotId = slotId,
            text = clean,
            kind = kind,
            taskId = taskId,
            state = DISPATCH_QUEUED,
            createdMs = now,
            sentAtMs = 0L,
            typing = false,
            loopAdvanced = false,
            replyText = null,
            failReason = null,
        )
        list.add(dispatch)
        while (list.size > MAX_DISPATCH_RECORDS) {
            val oldest = list.filter {
                it.state == DISPATCH_REPLIED || it.state == DISPATCH_FAILED ||
                    it.state == DISPATCH_TIMEOUT
            }.minByOrNull { it.createdMs }
            if (oldest != null) list.remove(oldest) else break
        }
        saveDispatches(context, list)
        return dispatch
    }

    /**
     * Klaim dispatch antrean terdepan untuk satu slot (hanya proses
     * agent yang mengklaimnya). @return dispatch yang diklaim, atau
     * null kalau tidak ada antrean / sudah diklaim proses lain.
     */
    @Synchronized
    fun claimNextDispatch(context: Context, slotId: String): RoomDispatch? {
        val next = peekQueuedDispatch(context, slotId) ?: return null
        updateDispatch(context, next.id) { it.copy(state = DISPATCH_CLAIMED) }
        return next.copy(state = DISPATCH_CLAIMED)
    }

    @Synchronized
    fun markDispatchSent(context: Context, dispatchId: String) {
        updateDispatch(context, dispatchId) {
            it.copy(state = DISPATCH_SENT, sentAtMs = System.currentTimeMillis())
        }
    }

    @Synchronized
    fun setDispatchTyping(context: Context, dispatchId: String, typing: Boolean) {
        updateDispatch(context, dispatchId) { it.copy(typing = typing) }
    }

    @Synchronized
    fun markDispatchReplied(
        context: Context,
        dispatchId: String,
        replyText: String,
    ) {
        updateDispatch(context, dispatchId) {
            it.copy(
                state = DISPATCH_REPLIED,
                typing = false,
                replyText = replyText.take(8000),
            )
        }
    }

    @Synchronized
    fun markDispatchFailed(context: Context, dispatchId: String, reason: String) {
        updateDispatch(context, dispatchId) {
            it.copy(state = DISPATCH_FAILED, typing = false, failReason = reason)
        }
    }

    @Synchronized
    fun markDispatchTimeout(context: Context, dispatchId: String) {
        updateDispatch(context, dispatchId) {
            it.copy(state = DISPATCH_TIMEOUT, typing = false, failReason = "timeout")
        }
    }

    /** Tandai dispatch sudah diproses loop (idempotency, §3.7). */
    @Synchronized
    fun markDispatchLoopAdvanced(context: Context, dispatchId: String) {
        updateDispatch(context, dispatchId) { it.copy(loopAdvanced = true) }
    }

    /** Batalkan semua dispatch QUEUED untuk satu task (saat "gajadi"). */
    @Synchronized
    fun cancelDispatchesForTask(context: Context, taskId: String) {
        val list = loadDispatches(context)
        var changed = false
        val updated = list.map { d ->
            if (d.taskId == taskId && d.state == DISPATCH_QUEUED) {
                changed = true
                d.copy(state = DISPATCH_FAILED, failReason = "dibatalkan")
            } else d
        }
        if (changed) saveDispatches(context, updated)
    }

    /** Dispatch FAILED terakhir untuk satu task (dipakai "lanjut"). */
    @Synchronized
    fun getLatestFailedDispatchForTask(
        context: Context,
        taskId: String,
    ): RoomDispatch? =
        loadDispatches(context).filter {
            it.taskId == taskId &&
                (it.state == DISPATCH_FAILED || it.state == DISPATCH_TIMEOUT)
        }.maxByOrNull { it.createdMs }

    /** Dispatch SENT/CLAIMED yang sudah melewati batas timeout. */
    @Synchronized
    fun getStaleDispatches(
        context: Context,
        nowMs: Long,
        timeoutMs: Long,
    ): List<RoomDispatch> =
        loadDispatches(context).filter {
            (it.state == DISPATCH_SENT || it.state == DISPATCH_CLAIMED) &&
                it.sentAtMs > 0L && nowMs - it.sentAtMs > timeoutMs
        }

    /** Dispatch REPLIED/FAILED/TIMEOUT yang loop-nya belum diproses. */
    @Synchronized
    fun getUnprocessedDispatches(context: Context): List<RoomDispatch> =
        loadDispatches(context).filter {
            (it.state == DISPATCH_REPLIED || it.state == DISPATCH_FAILED ||
                it.state == DISPATCH_TIMEOUT) && !it.loopAdvanced
        }.sortedBy { it.createdMs }

    @Synchronized
    fun loadDispatches(context: Context): List<RoomDispatch> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_DISPATCHES_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = obj.optString("id", "")
                if (id.isEmpty()) return@mapNotNull null
                RoomDispatch(
                    id = id,
                    slotId = obj.optString("slot", ""),
                    text = obj.optString("text", ""),
                    kind = obj.optString("kind", ""),
                    taskId = obj.optString("task", "").takeIf { it.isNotEmpty() },
                    state = obj.optString("state", DISPATCH_QUEUED),
                    createdMs = obj.optLong("created", 0L),
                    sentAtMs = obj.optLong("sent", 0L),
                    typing = obj.optBoolean("typing", false),
                    loopAdvanced = obj.optBoolean("advanced", false),
                    replyText = obj.optString("reply", "")
                        .takeIf { it.isNotEmpty() },
                    failReason = obj.optString("fail", "")
                        .takeIf { it.isNotEmpty() },
                )
            }.sortedBy { it.createdMs }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun updateDispatch(
        context: Context,
        dispatchId: String,
        change: (RoomDispatch) -> RoomDispatch,
    ) {
        val list = loadDispatches(context).toMutableList()
        val idx = list.indexOfFirst { it.id == dispatchId }
        if (idx < 0) return
        list[idx] = change(list[idx])
        saveDispatches(context, list)
    }

    private fun saveDispatches(context: Context, list: List<RoomDispatch>) {
        val arr = JSONArray()
        list.forEach { d ->
            arr.put(
                JSONObject().apply {
                    put("id", d.id)
                    put("slot", d.slotId)
                    put("text", d.text)
                    put("kind", d.kind)
                    put("task", d.taskId ?: "")
                    put("state", d.state)
                    put("created", d.createdMs)
                    put("sent", d.sentAtMs)
                    put("typing", d.typing)
                    put("advanced", d.loopAdvanced)
                    put("reply", d.replyText ?: "")
                    put("fail", d.failReason ?: "")
                },
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_DISPATCHES_JSON, arr.toString()).apply()
    }

    // ---- Handoff hasil antar agent (§3.7) ----

    /** Simpan hasil penuh satu agent untuk diteruskan ke agent berikut. */
    @Synchronized
    fun saveHandoff(context: Context, taskId: String, text: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val map = try {
            JSONObject(prefs.getString(KEY_HANDOFFS_JSON, "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        map.put(taskId, text.take(MAX_HANDOFF_CHARS))
        prefs.edit().putString(KEY_HANDOFFS_JSON, map.toString()).apply()
    }

    fun getHandoff(context: Context, taskId: String): String? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return try {
            JSONObject(prefs.getString(KEY_HANDOFFS_JSON, "{}") ?: "{}")
                .optString(taskId, "").takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun clearHandoff(context: Context, taskId: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val map = try {
            JSONObject(prefs.getString(KEY_HANDOFFS_JSON, "{}") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        map.remove(taskId)
        prefs.edit().putString(KEY_HANDOFFS_JSON, map.toString()).apply()
    }

    // ---- Flag slot gagal kirim (roster BUTUH_CEK_MANUAL) ----

    /** Tandai satu slot pernah gagal kirim (sampai dispatch berikutnya berhasil). */
    @Synchronized
    fun setDispatchFailedSlot(context: Context, slotId: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val set = prefs.getStringSet(KEY_FAILED_SLOTS, emptySet())?.toMutableSet()
            ?: mutableSetOf()
        set.add(slotId)
        prefs.edit().putStringSet(KEY_FAILED_SLOTS, set).apply()
    }

    @Synchronized
    fun clearDispatchFailedSlot(context: Context, slotId: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val set = prefs.getStringSet(KEY_FAILED_SLOTS, emptySet())?.toMutableSet()
            ?: return
        if (set.remove(slotId)) {
            prefs.edit().putStringSet(KEY_FAILED_SLOTS, set).apply()
        }
    }

    fun isDispatchFailedSlot(context: Context, slotId: String): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_FAILED_SLOTS, emptySet())?.contains(slotId) == true

    private fun saveMessages(context: Context, list: List<RoomMessage>) {
        val arr = JSONArray()
        list.forEach { m ->
            arr.put(
                JSONObject().apply {
                    put("id", m.id)
                    put("sender", m.sender)
                    put("text", m.text)
                    put("time", m.timeMs)
                },
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_MESSAGES_JSON, arr.toString()).apply()
    }
}
