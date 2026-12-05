package com.masdien.musemulti

import android.content.Context

/**
 * LoopCoordinator — mesin loop kerja Builder -> Reviewer -> Adna
 * (Fase 4, IMPLEMENTATION_SPEC.md 3.7) + approval gate (§3.8).
 *
 * Alur satu task:
 * 1. Pesan Adna ke Bangun (atau "Tanya semua") -> task JALAN,
 *    penanggung jawab Bangun. Dispatcher mengirim ke Bangun.
 * 2. Bangun membalas -> hasil diteruskan OTOMATIS ke Reviewer
 *    ("Cek hasil ini, kasih vonis LULUS atau GAGAL + catatan").
 * 3. Reviewer membalas -> vonis dibaca dari teks balasan:
 *    - LULUS -> task menunggu persetujuan Adna (status REVIEW +
 *      awaitingApproval). Adna ketik "gas" -> SELESAI.
 *    - GAGAL -> hasil + catatan balik ke Bangun (maks 2 putaran;
 *      putaran ke-3 lempar ke Adna dengan ringkasan).
 *    - Tanpa vonis jelas -> task menunggu Adna dengan isi review
 *      ditampilkan (JANGAN asal tebak vonisnya).
 * 4. Adna jawab "gas" -> task selesai. "revisi: ..." -> kembali ke
 *    Bangun dengan catatan Adna. "gajadi" -> task dibatalkan.
 *
 * "Tanya semua" = rantai penuh: Riset -> Bangun -> Reviewer ->
 * approval (chain "all" di Task).
 *
 * Semua status tersimpan di RoomStore, jadi loop bisa dilanjutkan
 * sesudah proses mati / room ditutup: resume() mengejar dispatch
 * REPLIED/FAILED/TIMEOUT yang belum diproses. Setiap langkah
 * idempotent (flag loopAdvanced di record dispatch) supaya event
 * ganda (broadcast + resume) tidak menjalankan langkah dua kali.
 *
 * Approval gate (§3.8): v0.1 TIDAK PUNYA aksi keluar (belanja /
 * kirim ke orang luar / publish / hapus data) — tidak ada yang
 * bisa lolos tanpa Adna. Satu-satunya "persetujuan" di sini adalah
 * "gas" Adna sebelum task ditandai selesai.
 */
object LoopCoordinator {

    /** Maksimal putaran Builder -> Reviewer sebelum lempar ke Adna. */
    const val MAX_ROUNDS = 2

    /** Kata Adna untuk melanjutkan task yang dijeda karena gagal kirim. */
    const val RESUME_WORD = "lanjut"

    enum class Verdict { LULUS, GAGAL, AMBIGU }

    /**
     * Tangani pesan Adna yang merupakan aksi loop/approval.
     * @return true kalau pesan ditelan (gas / revisi / gajadi /
     * lanjut) dan TIDAK perlu di-routing biasa.
     */
    fun handleUserMessage(context: Context, text: String): Boolean {
        val task = RoomStore.getCurrentTask(context) ?: return false
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        val first = trimmed.lowercase()
            .split(" ", "\n", "\t").firstOrNull()
            ?.trim(',', '.', '!', '?') ?: ""
        when {
            first == "gas" && task.awaitingApproval -> {
                approveTask(context, task)
                return true
            }
            first == "gajadi" && task.isActive() -> {
                cancelTask(context, task)
                return true
            }
            first == "revisi" && task.awaitingApproval -> {
                val idx = trimmed.lowercase().indexOf("revisi")
                val notes = trimmed.substring(idx + "revisi".length)
                    .trim().removePrefix(":").trim()
                reviseTask(context, task, notes)
                return true
            }
            first == RESUME_WORD && task.pausedReason != null -> {
                resumePausedTask(context, task)
                return true
            }
            else -> return false
        }
    }

    /** Buat task baru (status JALAN). Judul dipotong 120 karakter. */
    fun startTask(
        context: Context,
        title: String,
        assigneeSlotId: String,
        chain: String,
    ): RoomStore.RoomTask {
        val task = RoomStore.createTask(
            context, title.trim().take(120), assigneeSlotId, chain,
        )
        RoomBus.postTask(context, task.id)
        return task
    }

    /** Rantai "Tanya semua": Riset -> Bangun -> Reviewer -> approval. */
    fun startChainAll(context: Context, userText: String): RoomStore.RoomTask? {
        val risetSlot = Router.roleToSlot(context, AgentRole.RISET)
            ?: return null
        val task = startTask(context, userText, risetSlot, RoomStore.CHAIN_ALL)
        val text = Dispatcher.formatForAgent(
            context, risetSlot, userText,
            "Cari dan verifikasi informasi yang diminta, lalu laporkan " +
                "fakta beserta risikonya.",
        )
        Dispatcher.enqueue(context, risetSlot, text, Dispatcher.KIND_TASK, task.id)
        RoomStore.addSystemMessage(
            context,
            "Rantai dimulai: Riset -> Bangun -> Reviewer. " +
                "Tunggu tiap agent membalas secara berurutan.",
        )
        return task
    }

    /**
     * Satu agent selesai membalas (dipicu RoomBus EVENT_REPLY atau
     * resume-scan). Memajukan loop SATU langkah sesuai siapa yang
     * membalas dan task apa yang sedang jalan.
     */
    fun onAgentReplied(context: Context, slotId: String, dispatchId: String) {
        val dispatch = RoomStore.getDispatch(context, dispatchId) ?: return
        if (dispatch.loopAdvanced) return
        RoomStore.markDispatchLoopAdvanced(context, dispatchId)
        if (dispatch.kind != Dispatcher.KIND_TASK || dispatch.taskId == null) {
            return // Dispatch sekali kirim, bukan bagian task.
        }
        val task = RoomStore.getTask(context, dispatch.taskId) ?: return
        if (!task.isActive()) return
        if (slotId != task.assigneeSlotId) return // Balasan basi, bukan gilirannya.
        val replyText = dispatch.replyText ?: ""
        val role = AccountStore.getRole(context, slotId) ?: return
        when (role) {
            AgentRole.RISET -> onRisetReplied(context, task, replyText)
            AgentRole.BANGUN -> onBangunReplied(context, task, replyText)
            AgentRole.REVIEW -> onReviewReplied(context, task, replyText)
        }
    }

    /** Dispatch gagal / timeout (dipicu event atau resume-scan). */
    fun onDispatchFailed(
        context: Context,
        slotId: String,
        dispatchId: String,
        reason: String,
    ) {
        val dispatch = RoomStore.getDispatch(context, dispatchId) ?: return
        if (dispatch.loopAdvanced) return
        RoomStore.markDispatchLoopAdvanced(context, dispatchId)
        if (dispatch.kind != Dispatcher.KIND_TASK || dispatch.taskId == null) {
            return
        }
        val task = RoomStore.getTask(context, dispatch.taskId) ?: return
        if (!task.isActive() || task.awaitingApproval) return
        val paused = task.copy(
            pausedReason = reason,
            updatedMs = System.currentTimeMillis(),
        )
        RoomStore.updateTask(context, paused)
        RoomStore.addTaskHistory(context, task.id, "jeda: $reason")
        RoomStore.addSystemMessage(
            context,
            "Task dijeda: pengiriman ke " +
                "${AccountStore.getRole(context, slotId)?.displayName ?: "Agent"} " +
                "gagal ($reason). Buka sesinya dari roster, pastikan " +
                "login, lalu ketik 'lanjut' untuk mencoba lagi.",
        )
        RoomBus.postTask(context, task.id)
    }

    /**
     * Kejar ketertinggalan (dipanggil RoomActivity.onResume):
     * timeout dulu, lalu proses balasan/kegagalan yang masuk saat
     * room tidak dibuka, lalu kirim antrean yang tertunda.
     */
    fun resume(context: Context) {
        Dispatcher.timeoutCheck(context)
        RoomStore.getUnprocessedDispatches(context).forEach { dispatch ->
            when (dispatch.state) {
                RoomStore.DISPATCH_REPLIED ->
                    onAgentReplied(context, dispatch.slotId, dispatch.id)
                RoomStore.DISPATCH_FAILED, RoomStore.DISPATCH_TIMEOUT ->
                    onDispatchFailed(
                        context, dispatch.slotId, dispatch.id,
                        dispatch.failReason ?: "gagal",
                    )
                else -> Unit
            }
        }
        Dispatcher.resume(context)
    }

    /** Baca vonis dari teks balasan Reviewer. GAGAL menang kalau dua-duanya muncul (lebih aman). */
    fun parseVerdict(text: String): Verdict {
        val upper = text.uppercase()
        val hasLulus = "LULUS" in upper
        val hasGagal = "GAGAL" in upper
        return when {
            hasGagal -> Verdict.GAGAL
            hasLulus -> Verdict.LULUS
            else -> Verdict.AMBIGU
        }
    }

    // ---- Langkah loop ----

    /** Riset selesai (rantai "Tanya semua") -> teruskan ke Bangun. */
    private fun onRisetReplied(
        context: Context,
        task: RoomStore.RoomTask,
        replyText: String,
    ) {
        if (task.chain != RoomStore.CHAIN_ALL ||
            task.chainStep != RoomStore.CHAIN_STEP_RISET
        ) return
        val bangunSlot = Router.roleToSlot(context, AgentRole.BANGUN) ?: return
        val updated = task.copy(
            chainStep = RoomStore.CHAIN_STEP_BANGUN,
            assigneeSlotId = bangunSlot,
            updatedMs = System.currentTimeMillis(),
        )
        RoomStore.updateTask(context, updated)
        RoomStore.addTaskHistory(context, task.id, "Riset selesai -> Bangun")
        val text = Dispatcher.formatForAgent(
            context, bangunSlot,
            "Temuan Riset:\n${replyText.take(6000)}\n\nTugas awal: ${task.title}",
            "Buat hasilnya (rencana / draf / kode) berdasarkan temuan " +
                "di atas. Jawab langsung dengan hasilnya saja.",
        )
        Dispatcher.enqueue(context, bangunSlot, text, Dispatcher.KIND_TASK, task.id)
        RoomBus.postTask(context, task.id)
    }

    /** Bangun selesai -> teruskan hasil ke Reviewer dengan vonis. */
    private fun onBangunReplied(
        context: Context,
        task: RoomStore.RoomTask,
        replyText: String,
    ) {
        val reviewSlot = Router.roleToSlot(context, AgentRole.REVIEW) ?: return
        val updated = task.copy(
            status = RoomStore.TASK_REVIEW,
            assigneeSlotId = reviewSlot,
            chainStep = RoomStore.CHAIN_STEP_REVIEW,
            updatedMs = System.currentTimeMillis(),
        )
        RoomStore.updateTask(context, updated)
        RoomStore.addTaskHistory(context, task.id, "Bangun selesai -> Review")
        val text = Dispatcher.formatForAgent(
            context, reviewSlot,
            "Cek hasil ini, kasih vonis LULUS atau GAGAL + catatan " +
                "perbaikan.\n\nHasil Bangun:\n${replyText.take(6000)}",
            "Jawab dengan vonis LULUS atau GAGAL di awal, lalu catatan " +
                "perbaikannya.",
        )
        Dispatcher.enqueue(context, reviewSlot, text, Dispatcher.KIND_TASK, task.id)
        RoomStore.addSystemMessage(
            context,
            "Hasil Bangun diteruskan ke Reviewer.",
        )
        RoomBus.postTask(context, task.id)
    }

    /** Reviewer selesai -> baca vonis, tentukan langkah berikut. */
    private fun onReviewReplied(
        context: Context,
        task: RoomStore.RoomTask,
        replyText: String,
    ) {
        when (parseVerdict(replyText)) {
            Verdict.LULUS -> {
                val updated = task.copy(
                    awaitingApproval = true,
                    chainStep = RoomStore.CHAIN_STEP_DONE,
                    updatedMs = System.currentTimeMillis(),
                )
                RoomStore.updateTask(context, updated)
                RoomStore.addTaskHistory(context, task.id, "Reviewer: LULUS")
                RoomStore.addSystemMessage(
                    context,
                    "Reviewer: LULUS — ${replyText.take(500)}",
                )
                RoomStore.addSystemMessage(
                    context,
                    "Task menunggu persetujuan Adna — ketik gas untuk " +
                        "menyelesaikan, atau revisi: <catatan>.",
                )
                RoomBus.postTask(context, task.id)
            }
            Verdict.GAGAL -> {
                if (task.round >= MAX_ROUNDS) {
                    val updated = task.copy(
                        awaitingApproval = true,
                        chainStep = RoomStore.CHAIN_STEP_DONE,
                        updatedMs = System.currentTimeMillis(),
                    )
                    RoomStore.updateTask(context, updated)
                    RoomStore.addTaskHistory(
                        context, task.id, "Reviewer: GAGAL (putaran $MAX_ROUNDS)",
                    )
                    RoomStore.addSystemMessage(
                        context,
                        "Sudah $MAX_ROUNDS putaran, hasil masih GAGAL. " +
                            "Ringkasan review terakhir: ${replyText.take(500)}",
                    )
                    RoomStore.addSystemMessage(
                        context,
                        "Keputusan di tangan Adna — ketik gas untuk " +
                            "terima apa adanya, atau revisi: <catatan>.",
                    )
                    RoomBus.postTask(context, task.id)
                } else {
                    val bangunSlot = Router.roleToSlot(context, AgentRole.BANGUN)
                        ?: return
                    val updated = task.copy(
                        status = RoomStore.TASK_JALAN,
                        round = task.round + 1,
                        assigneeSlotId = bangunSlot,
                        chainStep = RoomStore.CHAIN_STEP_BANGUN,
                        updatedMs = System.currentTimeMillis(),
                    )
                    RoomStore.updateTask(context, updated)
                    RoomStore.addTaskHistory(
                        context, task.id,
                        "Reviewer: GAGAL (putaran ${task.round}/$MAX_ROUNDS)",
                    )
                    RoomStore.addSystemMessage(
                        context,
                        "Reviewer: GAGAL (putaran ${task.round}/$MAX_ROUNDS) — " +
                            "dikembalikan ke Bangun dengan catatan.",
                    )
                    val text = Dispatcher.formatForAgent(
                        context, bangunSlot,
                        "Reviewer menolak hasil ini (GAGAL). Catatan Reviewer:\n" +
                            "${replyText.take(6000)}\n\nTugas awal: ${task.title}",
                        "Perbaiki sesuai catatan di atas, lalu kirim hasil baru.",
                    )
                    Dispatcher.enqueue(
                        context, bangunSlot, text, Dispatcher.KIND_TASK, task.id,
                    )
                    RoomBus.postTask(context, task.id)
                }
            }
            Verdict.AMBIGU -> {
                val updated = task.copy(
                    awaitingApproval = true,
                    chainStep = RoomStore.CHAIN_STEP_DONE,
                    updatedMs = System.currentTimeMillis(),
                )
                RoomStore.updateTask(context, updated)
                RoomStore.addTaskHistory(context, task.id, "Reviewer: tanpa vonis")
                RoomStore.addSystemMessage(
                    context,
                    "Reviewer belum memberi vonis LULUS/GAGAL. Isi review: " +
                        replyText.take(500),
                )
                RoomStore.addSystemMessage(
                    context,
                    "Ketik gas untuk terima, atau revisi: <catatan>.",
                )
                RoomBus.postTask(context, task.id)
            }
        }
    }

    // ---- Aksi Adna ----

    private fun approveTask(context: Context, task: RoomStore.RoomTask) {
        val updated = task.copy(
            status = RoomStore.TASK_SELESAI,
            awaitingApproval = false,
            updatedMs = System.currentTimeMillis(),
        )
        RoomStore.updateTask(context, updated)
        RoomStore.addTaskHistory(context, task.id, "disetujui Adna (gas)")
        RoomStore.clearHandoff(context, task.id)
        RoomStore.addSystemMessage(
            context,
            "Task selesai: ${task.title} — disetujui Adna.",
        )
        RoomBus.postTask(context, task.id)
        RoomBus.postMessage(context)
    }

    private fun cancelTask(context: Context, task: RoomStore.RoomTask) {
        RoomStore.cancelDispatchesForTask(context, task.id)
        val updated = task.copy(
            status = RoomStore.TASK_GAGAL,
            awaitingApproval = false,
            updatedMs = System.currentTimeMillis(),
        )
        RoomStore.updateTask(context, updated)
        RoomStore.addTaskHistory(context, task.id, "dibatalkan Adna (gajadi)")
        RoomStore.clearHandoff(context, task.id)
        RoomStore.addSystemMessage(
            context,
            "Task dibatalkan: ${task.title}.",
        )
        RoomBus.postTask(context, task.id)
        RoomBus.postMessage(context)
    }

    private fun reviseTask(
        context: Context,
        task: RoomStore.RoomTask,
        notes: String,
    ) {
        val bangunSlot = Router.roleToSlot(context, AgentRole.BANGUN) ?: return
        val updated = task.copy(
            status = RoomStore.TASK_JALAN,
            round = 1,
            assigneeSlotId = bangunSlot,
            chainStep = RoomStore.CHAIN_STEP_BANGUN,
            awaitingApproval = false,
            updatedMs = System.currentTimeMillis(),
        )
        RoomStore.updateTask(context, updated)
        RoomStore.addTaskHistory(
            context, task.id, "revisi Adna: ${notes.take(200)}",
        )
        val hint = if (notes.isEmpty()) {
            "Adna minta revisi (tanpa catatan rinci)."
        } else {
            "Catatan revisi dari Adna: $notes"
        }
        val text = Dispatcher.formatForAgent(
            context, bangunSlot, hint,
            "Perbaiki hasil sebelumnya sesuai catatan di atas, lalu " +
                "kirim hasil baru.",
        )
        Dispatcher.enqueue(context, bangunSlot, text, Dispatcher.KIND_TASK, task.id)
        RoomStore.addSystemMessage(
            context,
            "Revisi Adna dikirim ke Bangun" +
                if (notes.isEmpty()) "." else ": $notes",
        )
        RoomBus.postTask(context, task.id)
    }

    private fun resumePausedTask(context: Context, task: RoomStore.RoomTask) {
        val failed = RoomStore.getLatestFailedDispatchForTask(context, task.id)
        if (failed == null) {
            val updated = task.copy(
                pausedReason = null,
                updatedMs = System.currentTimeMillis(),
            )
            RoomStore.updateTask(context, updated)
            RoomStore.addSystemMessage(
                context,
                "Tidak ada kiriman yang bisa dilanjutkan untuk task ini.",
            )
            RoomBus.postTask(context, task.id)
            return
        }
        val updated = task.copy(
            pausedReason = null,
            updatedMs = System.currentTimeMillis(),
        )
        RoomStore.updateTask(context, updated)
        RoomStore.addTaskHistory(context, task.id, "lanjut: kirim ulang")
        Dispatcher.enqueue(
            context, failed.slotId, failed.text,
            Dispatcher.KIND_TASK, task.id,
        )
        RoomStore.addSystemMessage(
            context,
            "Mencoba lagi mengirim ke " +
                "${AccountStore.getRole(context, failed.slotId)?.displayName ?: "Agent"}.",
        )
        RoomBus.postTask(context, task.id)
    }
}
