package com.masdien.musemulti

import android.content.Context
import android.content.Intent

/**
 * RoomBus — event bus roomchat (Fase 3, IMPLEMENTATION_SPEC.md 3.4).
 *
 * Semua komponen room berkomunikasi lewat event, TANPA polling:
 * pesan masuk, agent mulai mengetik, agent selesai menjawab, task
 * berubah status. Event dikirim sebagai broadcast eksplisit di
 * dalam aplikasi yang sama (setPackage), jadi sampai ke proses lain
 * juga — penting karena sesi agent (MuseActivity) jalan di proses
 * :acc_* yang berbeda dari RoomActivity (proses utama).
 *
 * RoomActivity mendaftarkan BroadcastReceiver dinamis di onResume
 * dan melepasnya di onPause. Pengirim TIDAK menunggu penerima:
 * kalau RoomActivity sedang tidak dibuka, event hilang di udara —
 * tetapi semua perubahan PENTING juga ditulis ke RoomStore, jadi
 * LoopCoordinator.resume() di onResume berikutnya mengejarnya
 * (scan dispatch REPLIED/FAILED/TIMEOUT yang belum diproses).
 * Karena itu tidak ada event yang hilang diam-diam: broadcast
 * untuk UI cepat, RoomStore untuk kebenaran.
 */
object RoomBus {

    const val ACTION = "com.masdien.musemulti.ROOM_BUS"

    const val EXTRA_EVENT = "event"
    const val EXTRA_SLOT = "slot"
    const val EXTRA_DISPATCH = "dispatch"
    const val EXTRA_TEXT = "text"
    const val EXTRA_TYPING = "typing"

    /** Agent mulai / selesai mengetik (EXTRA_SLOT + EXTRA_TYPING). */
    const val EVENT_TYPING = "typing"

    /** Agent selesai menjawab (EXTRA_SLOT + EXTRA_DISPATCH). */
    const val EVENT_REPLY = "reply"

    /** Pengiriman ke agent gagal / timeout (EXTRA_SLOT + EXTRA_DISPATCH + EXTRA_TEXT alasan). */
    const val EVENT_DISPATCH_FAILED = "dispatch_failed"

    /** Task berubah status (EXTRA_TEXT = id task). */
    const val EVENT_TASK = "task"

    /** Pesan room bertambah / berubah (refresh daftar). */
    const val EVENT_MESSAGE = "message"

    private fun send(context: Context, event: String, slotId: String? = null,
                     dispatchId: String? = null, text: String? = null,
                     typing: Boolean? = null) {
        val intent = Intent(ACTION).apply {
            setPackage(context.packageName)
            putExtra(EXTRA_EVENT, event)
            if (slotId != null) putExtra(EXTRA_SLOT, slotId)
            if (dispatchId != null) putExtra(EXTRA_DISPATCH, dispatchId)
            if (text != null) putExtra(EXTRA_TEXT, text)
            if (typing != null) putExtra(EXTRA_TYPING, typing)
        }
        context.sendBroadcast(intent)
    }

    fun postTyping(context: Context, slotId: String, typing: Boolean) =
        send(context, EVENT_TYPING, slotId = slotId, typing = typing)

    fun postReply(context: Context, slotId: String, dispatchId: String) =
        send(context, EVENT_REPLY, slotId = slotId, dispatchId = dispatchId)

    fun postDispatchFailed(context: Context, slotId: String, dispatchId: String,
                           reason: String) =
        send(context, EVENT_DISPATCH_FAILED, slotId = slotId,
            dispatchId = dispatchId, text = reason)

    fun postTask(context: Context, taskId: String) =
        send(context, EVENT_TASK, text = taskId)

    fun postMessage(context: Context) = send(context, EVENT_MESSAGE)
}
