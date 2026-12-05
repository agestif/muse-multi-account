package com.masdien.musemulti

import android.content.Context
import android.content.Intent

/**
 * Dispatcher — pengirim pesan room ke sesi WebView agent (Fase 3,
 * IMPLEMENTATION_SPEC.md 3.5). Bagian tersulit, jadi aturannya
 * eksplisit:
 *
 * - Satu dispatch jalan dalam satu waktu PER AGENT; kalau ada dua
 *   pemicu, antre FIFO (RoomStore). Jangan kirim dua pesan ke satu
 *   agent bersamaan — composer WebView akan tertimpa.
 * - Dispatcher (proses utama) HANYA mengantre + membangunkan sesi
 *   agent lewat Intent. Pengiriman beneran ke kotak input terjadi
 *   di proses agent itu sendiri (MuseActivity.sendDispatch), karena
 *   evaluateJavascript tidak bisa lintas proses.
 * - Format pesan untuk agent (§3.5): goal room + N pesan terakhir
 *   room (konteks) + instruksi singkat. Teks konteks dipotong supaya
 *   pesan yang disuntikkan tetap ringkas.
 * - Gagal kirim JANGAN diam-diam: agent ditandai butuh cek manual,
 *   pesan sistem masuk room, event DISPATCH_FAILED disiarkan.
 * - Timeout 2 menit: dispatch SENT yang tidak kunjung dibalas
 *   dianggap gagal (dicek di resume, bukan Handler — proses bisa
 *   mati kapan saja, jadi penanda waktu tersimpan di RoomStore).
 *
 * Semua fungsi di sini dipanggil dari RoomActivity (atau dari
 * LoopCoordinator yang dipanggil RoomActivity) — context yang
 * diberikan adalah Activity, jadi startActivity tanpa
 * FLAG_ACTIVITY_NEW_TASK aman.
 */
object Dispatcher {

    /** Dispatch SENT yang tidak dibalas selama ini dianggap timeout. */
    const val DISPATCH_TIMEOUT_MS = 120_000L

    /** Jumlah pesan room terakhir yang dijadikan konteks untuk agent. */
    const val CONTEXT_MESSAGES = 8

    /** Potongan tiap pesan konteks (karakter). */
    const val CONTEXT_CHARS = 300

    /** Jenis dispatch: sekali kirim ke satu agent, tanpa loop. */
    const val KIND_SINGLE = "single"

    /** Jenis dispatch: bagian dari satu task (loop Builder -> Reviewer). */
    const val KIND_TASK = "task"

    /**
     * Antrekan satu pesan untuk satu agent, lalu coba kirimkan kalau
     * agent sedang bebas. @return record dispatch, atau null kalau
     * slot tidak ada.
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
     * slot sedang bebas — tidak ada dispatch CLAIMED/SENT). Kalau
     * agent belum login / dibisukan, dispatch langsung gagal dengan
     * pesan sistem yang jelas (jangan membangunkan sesi yang tidak
     * bisa membalas).
     */
    fun deliverNext(context: Context, slotId: String) {
        if (RoomStore.getActiveDispatch(context, slotId) != null) return
        val next = RoomStore.peekQueuedDispatch(context, slotId) ?: return
        val slot = AccountRegistry.slotById(slotId)
        if (slot == null) {
            failDispatch(context, next, "slot tidak ada")
            return
        }
        val stats = DashboardStore.getStats(context, slotId)
        if (!stats.loggedIn) {
            RoomStore.setDispatchFailedSlot(context, slotId)
            failDispatch(
                context, next, "belum login",
                "Agent ${roleName(context, slotId)} belum login — buka " +
                    "sesinya dari roster dan login dulu, lalu kirim ulang.",
            )
            return
        }
        if (stats.muted) {
            failDispatch(
                context, next, "dibisukan",
                "Agent ${roleName(context, slotId)} sedang dibisukan — " +
                    "nyalakan lagi dari dashboard kalau mau dia membalas.",
            )
            return
        }
        val intent = Intent(context, slot.activity).apply {
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            putExtra(MuseActivity.EXTRA_DISPATCH_ID, next.id)
        }
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            failDispatch(context, next, "tidak bisa membuka sesi")
        }
    }

    /**
     * Format pesan untuk agent (§3.5): goal room + konteks room +
     * instruksi. Teks user SELALU disertakan utuh (dipotong di batas
     * wajar); konteks hanya ringkasan supaya agent paham percakapan.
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
        sb.append("[Ruang Muse — $goal]\n")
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
        sb.append(userText.trim())
        val hint = instruction ?: "Jawab langsung dengan hasilnya " +
            "saja, dalam Bahasa Indonesia."
        sb.append("\n$hint")
        return sb.toString().take(12_000)
    }

    /**
     * Dipanggil saat RoomActivity dibuka kembali: kirim antrean yang
     * tertunda (mis. proses mati di tengah jalan) + proses timeout.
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
                RoomStore.markDispatchTimeout(context, dispatch.id)
                RoomStore.addSystemMessage(
                    context,
                    "Agent ${roleName(context, dispatch.slotId)} belum " +
                        "membalas setelah 2 menit — dispatch dianggap timeout.",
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

    private fun roleName(context: Context, slotId: String): String =
        AccountStore.getRole(context, slotId)?.displayName ?: "Agent"
}
