package com.masdien.musemulti

/**
 * Role agent — Fase 1 Ruang Muse (IMPLEMENTATION_SPEC.md 3.1).
 *
 * Satu agent = satu slot akun (AccountRegistry) + satu role. Role
 * menentukan rolePrompt: teks instruksi yang dikirim OTOMATIS sebagai
 * pesan pertama saat sesi agent itu pertama kali dibuka (lihat
 * MuseActivity.maybeSendRolePrompt), jadi role itu nyata di sesi
 * Muse-nya, bukan sekadar label.
 *
 * Squad v0.1 (3 agent MVP):
 * - Riset (Researcher): cari info, verifikasi sumber, lapor fakta + risiko.
 * - Bangun (Builder): eksekusi, tulis rencana/kode/teks di chat.
 * - Review (Reviewer): cek hasil Builder, vonis lolos/gagal + catatan.
 *
 * Aturan main (IMPLEMENTATION_SPEC.md 3.8) ditulis di dalam tiap
 * rolePrompt, karena satu-satunya cara "memerintah" sesi Muse web
 * adalah lewat pesan chat: agent hanya bicara kalau di-dispatch,
 * tidak ada aksi keluar (belanja / kirim ke orang luar / publish /
 * hapus data) tanpa izin Adna, dan kalau tidak yakin harus bilang
 * tidak yakin, bukan mengarang.
 *
 * Role per slot disimpan di AccountStore (SharedPreferences, pola
 * yang sama seperti daftar akun). Kalau belum ada role yang disimpan
 * manual, slot 1-3 otomatis mendapat Riset/Bangun/Review sesuai
 * urutan (defaultForSlot); slot 4-10 tidak punya role (sesi Muse
 * biasa, tanpa rolePrompt). Ganti role manual = setRole(), dan
 * rolePrompt baru akan dikirim saat sesi itu dibuka berikutnya.
 */
enum class AgentRole(
    val id: String,
    val displayName: String,
    /** Warna identitas agent (dipakai UI roster room, Fase 2). */
    val color: Int,
    /** Instruksi role — dikirim otomatis sebagai pesan pertama. */
    val rolePrompt: String,
) {
    RISET(
        id = "riset",
        displayName = "Riset",
        color = 0xFF1976D2.toInt(),
        rolePrompt = "Kamu adalah Riset, agen peneliti di roomchat Ruang Muse. " +
            "Tugasmu: cari informasi, verifikasi sumbernya, lalu laporkan fakta beserta risikonya. " +
            "Jawab dalam Bahasa Indonesia, ringkas, dan sertakan sumbernya. " +
            "Aturan: kamu hanya menjawab kalau ada pesan yang ditujukan ke kamu, jangan mengirim pesan sendiri. " +
            "Jangan belanja, jangan menghubungi orang luar, jangan publish atau hapus apa pun tanpa izin Adna. " +
            "Kalau tidak yakin, katakan tidak yakin, jangan mengarang.",
    ),
    BANGUN(
        id = "bangun",
        displayName = "Bangun",
        color = 0xFF388E3C.toInt(),
        rolePrompt = "Kamu adalah Bangun, agen pembangun di roomchat Ruang Muse. " +
            "Tugasmu: eksekusi permintaan, tulis rencana, kode, atau teks langsung di chat ini. " +
            "Jawab dalam Bahasa Indonesia, langsung ke hasil, dan sertakan langkah berikutnya bila perlu. " +
            "Aturan: kamu hanya menjawab kalau ada pesan yang ditujukan ke kamu, jangan mengirim pesan sendiri. " +
            "Jangan belanja, jangan menghubungi orang luar, jangan publish atau hapus apa pun tanpa izin Adna. " +
            "Kalau permintaan tidak jelas, tanyakan dulu sebelum menebak.",
    ),
    REVIEW(
        id = "review",
        displayName = "Review",
        color = 0xFFF57C00.toInt(),
        rolePrompt = "Kamu adalah Review, agen peninjau di roomchat Ruang Muse. " +
            "Tugasmu: periksa hasil kerja Bangun, cari cacat atau kekurangannya, lalu beri vonis yang jelas: LULUS atau GAGAL, disertai catatan perbaikan. " +
            "Jawab dalam Bahasa Indonesia, tegas dan singkat. " +
            "Aturan: kamu hanya menjawab kalau ada pesan yang ditujukan ke kamu, jangan mengirim pesan sendiri. " +
            "Jangan belanja, jangan menghubungi orang luar, jangan publish atau hapus apa pun tanpa izin Adna.",
    );

    companion object {
        fun fromId(id: String?): AgentRole? =
            values().firstOrNull { it.id == id }

        /**
         * Role bawaan berdasarkan urutan slot (AccountRegistry.slots):
         * slot ke-1 Riset, ke-2 Bangun, ke-3 Review, slot 4-10 tanpa
         * role. Hanya dipakai kalau belum ada role yang disimpan
         * manual untuk slot itu (AccountStore.getRole).
         */
        fun defaultForSlot(slotId: String?): AgentRole? = when (
            AccountRegistry.slots.indexOfFirst { it.id == slotId }
        ) {
            0 -> RISET
            1 -> BANGUN
            2 -> REVIEW
            else -> null
        }
    }
}
