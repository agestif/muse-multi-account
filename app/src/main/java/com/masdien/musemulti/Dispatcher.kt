package com.masdien.musemulti

import android.content.Context

/**
 * Dispatcher — fasad tipis ke DaemonDispatcher (Langkah 4).
 *
 * DULU (Fase 3-5): Dispatcher mengantre pesan room lalu membangunkan
 * sesi WebView agent lewat Intent (MuseActivity.EXTRA_DISPATCH_ID),
 * dan MuseActivity mengirim lewat JS ke kolom ketik muse.ai. Jalur
 * itu GAGAL 5 Des 16:37-16:38 (balasan tidak pernah sampai, dispatch
 * stuck tanpa pesan sistem) dan DIMATIKAN di Langkah 4.
 *
 * SEKARANG: semua fungsi di sini diteruskan 1:1 ke DaemonDispatcher,
 * yang mengirim lewat WebSocket daemon roomd (RoomdClient). API
 * publik dipertahankan PERSIS (nama fungsi, parameter, konstanta,
 * nilai kind "single"/"task", timeout 2 menit) supaya
 * LoopCoordinator, Router, dan RoomStore TIDAK BERUBAH: loop
 * Bangun -> Reviewer -> approval gas tetap jalan tanpa satu baris
 * pun diubah di file-file itu.
 *
 * Satu-satunya perubahan perilaku yang disengaja:
 * - formatForAgent() kini memakai batas daemon (total maks 3900
 *   karakter, konteks 4 pesan x 150 karakter) karena daemon menolak
 *   teks >4000 (roomd.py MAX_TEXT=4000). Batas lama 12000 PASTI
 *   ditolak daemon.
 * - deliverNext() TIDAK LAGI mengecek login WebView
 *   (DashboardStore.loggedIn) atau bisu: login yang dipakai adalah
 *   session daemon, bukan sesi WebView. Cek itu pindah ke
 *   DaemonDispatcher (token ada? session ada? daemon terhubung?).
 */
object Dispatcher {

    /** Dispatch SENT yang tidak dibalas selama ini dianggap timeout. */
    const val DISPATCH_TIMEOUT_MS = DaemonDispatcher.DISPATCH_TIMEOUT_MS

    /** Jumlah pesan room terakhir yang dijadikan konteks untuk agent. */
    const val CONTEXT_MESSAGES = DaemonDispatcher.CONTEXT_MESSAGES

    /** Potongan tiap pesan konteks (karakter). */
    const val CONTEXT_CHARS = DaemonDispatcher.CONTEXT_CHARS

    /** Jenis dispatch: sekali kirim ke satu agent, tanpa loop. */
    const val KIND_SINGLE = DaemonDispatcher.KIND_SINGLE

    /** Jenis dispatch: bagian dari satu task (loop Builder -> Reviewer). */
    const val KIND_TASK = DaemonDispatcher.KIND_TASK

    /**
     * Antrekan satu pesan untuk satu agent, lalu coba kirimkan kalau
     * agent sedang bebas. @return record dispatch, atau null kalau
     * slot tidak ada / teks kosong.
     */
    fun enqueue(
        context: Context,
        slotId: String,
        text: String,
        kind: String,
        taskId: String?,
    ): RoomStore.RoomDispatch? =
        DaemonDispatcher.enqueue(context, slotId, text, kind, taskId)

    /**
     * Coba kirim dispatch antrean terdepan untuk satu slot (kalau
     * slot sedang bebas). Kalau daemon belum siap, dispatch dibiarkan
     * QUEUED dan dikirim saat koneksi pulih (onHello).
     */
    fun deliverNext(context: Context, slotId: String) =
        DaemonDispatcher.deliverNext(context, slotId)

    /**
     * Format pesan untuk agent: goal room + konteks room +
     * instruksi. BATAS DAEMON: total maks 3900 karakter (lihat
     * DaemonDispatcher.formatForAgent).
     */
    fun formatForAgent(
        context: Context,
        slotId: String,
        userText: String,
        instruction: String? = null,
    ): String = DaemonDispatcher.formatForAgent(context, slotId, userText, instruction)

    /**
     * Dipanggil saat RoomActivity dibuka kembali: kirim antrean yang
     * tertunda (mis. proses mati di tengah jalan) + proses timeout.
     */
    fun resume(context: Context) = DaemonDispatcher.resume(context)

    /**
     * Dispatch SENT/CLAIMED yang sudah terlalu lama dianggap timeout:
     * tandai, beri pesan sistem, siarkan event (LoopCoordinator
     * menindaklanjuti sebagai putaran gagal). Idempotent: yang sudah
     * terminal tidak disentuh lagi.
     */
    fun timeoutCheck(context: Context) = DaemonDispatcher.timeoutCheck(context)

    /** Tandai satu dispatch gagal + pesan sistem + siaran event. */
    fun failDispatch(
        context: Context,
        dispatch: RoomStore.RoomDispatch,
        reason: String,
        systemText: String? = null,
    ) = DaemonDispatcher.failDispatch(context, dispatch, reason, systemText)
}
