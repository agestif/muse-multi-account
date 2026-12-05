package com.masdien.musemulti

import android.content.Context

/**
 * Router — aturan routing pesan room ke agent (Fase 4,
 * IMPLEMENTATION_SPEC.md 3.6). Aturan v0.1, eksplisit dulu — JANGAN
 * asal tebak:
 *
 * - Pesan berisi @NamaAgent -> ke agent itu.
 * - Pesan dikirim dengan chip agent dipilih -> ke agent itu.
 * - "Tanya semua" (tombol, bukan routing teks) -> berurutan ke
 *   Riset, Bangun, Review (ditangani LoopCoordinator, bukan di sini).
 * - Tanpa mention dan tanpa chip -> default ke Riset kalau bentuknya
 *   pertanyaan atau kata "cari/cek", ke Bangun kalau kata
 *   "buat/bikin/tulis". Kalau tidak cocok dua-duanya, tanya Adna
 *   dengan dua pilihan singkat (AskAdna) — JANGAN asal tebak.
 * - Auto-Planner (agent ke-4 yang memutuskan routing sendiri) itu
 *   v0.2, bukan v0.1.
 *
 * Router TIDAK mengirim apa pun — hanya memutuskan. Pengiriman
 * tetap lewat Dispatcher, loop lewat LoopCoordinator.
 */
object Router {

    /** Hasil routing satu pesan. */
    sealed class Route {
        /** Kirim ke satu agent (slotId). */
        data class ToAgent(val slotId: String) : Route()

        /** Tidak bisa diputuskan — tanya Adna (dua pilihan singkat). */
        data class AskAdna(val options: List<RouteOption>) : Route()
    }

    /** Satu pilihan di dialog "Kirim ke siapa?". */
    data class RouteOption(val label: String, val slotId: String)

    private val MENTION_REGEX = Regex("(?i)@(riset|bangun|review)\\b")

    private val QUESTION_WORDS = listOf(
        "?", "apa", "berapa", "kenapa", "bagaimana", "gimana",
        "cari", "cek", "apakah", "siapa", "kapan", "dimana", "di mana",
    )

    private val BUILD_WORDS = listOf(
        "buat", "bikin", "tulis", "buatin", "bikinin", "tuliskan",
        "draf", "draft", "rencana", "kode", "skrip", "script",
    )

    /**
     * Putuskan tujuan satu pesan. Urutan: @mention dulu, lalu chip
     * yang dipilih, lalu kata kunci (pertanyaan -> Riset,
     * buat/bikin/tulis -> Bangun), terakhir AskAdna.
     */
    fun route(context: Context, text: String, selectedRole: AgentRole?): Route {
        parseMention(text)?.let { role ->
            roleToSlot(context, role)?.let { return Route.ToAgent(it) }
        }
        selectedRole?.let { role ->
            roleToSlot(context, role)?.let { return Route.ToAgent(it) }
        }
        val lower = text.lowercase()
        val isQuestion = QUESTION_WORDS.any { lower.contains(it) }
        val isBuild = BUILD_WORDS.any { lower.contains(it) }
        return when {
            isQuestion -> roleToSlot(context, AgentRole.RISET)
                ?.let { Route.ToAgent(it) } ?: askOptions(context)
            isBuild -> roleToSlot(context, AgentRole.BANGUN)
                ?.let { Route.ToAgent(it) } ?: askOptions(context)
            else -> askOptions(context)
        }
    }

    /** @Riset / @Bangun / @Review di dalam teks (case-insensitive). */
    fun parseMention(text: String): AgentRole? {
        val match = MENTION_REGEX.find(text) ?: return null
        return AgentRole.fromId(match.groupValues[1].lowercase())
    }

    /** Apakah teks ini instruksi membangun (buat/bikin/tulis/draf/...). */
    fun isBuildText(text: String): Boolean {
        val lower = text.lowercase()
        return BUILD_WORDS.any { lower.contains(it) }
    }

    /** Slot yang sedang memegang satu role (roster Fase 2). */
    fun roleToSlot(context: Context, role: AgentRole): String? =
        RoomStore.getAgents(context)
            .firstOrNull { it.role == role }
            ?.slotId

    /** Dua pilihan singkat untuk Adna: Riset atau Bangun. */
    fun askOptions(context: Context): Route.AskAdna {
        val options = listOfNotNull(
            roleToSlot(context, AgentRole.RISET)
                ?.let { RouteOption("Riset (cari info)", it) },
            roleToSlot(context, AgentRole.BANGUN)
                ?.let { RouteOption("Bangun (eksekusi)", it) },
        )
        return Route.AskAdna(options)
    }
}
