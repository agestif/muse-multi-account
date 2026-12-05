package com.masdien.musemulti

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Penyimpanan roomchat (Fase 2 Ruang Muse).
 *
 * Satu room saja di v0.1 (nama bawaan "Ruang Muse"). Pesan disimpan
 * lokal di HP sebagai satu JSONArray di SharedPreferences — pola yang
 * sama seperti AccountStore, TANPA database baru (database Room baru
 * di v0.2 kalau memang perlu, lihat IMPLEMENTATION_SPEC.md 3.2).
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
    private const val KEY_DISPATCH_NOTE_SHOWN = "dispatch_note_shown"

    const val DEFAULT_ROOM_NAME = "Ruang Muse"
    const val MAX_MESSAGES = 200
    const val MAX_MESSAGE_CHARS = 4000

    const val SENDER_USER = "user"
    const val SENDER_SYSTEM = "system"

    /** Satu pesan room. */
    data class RoomMessage(
        val id: String,
        val sender: String,
        val text: String,
        val timeMs: Long,
    )

    /** Status agent di roster (dihitung dari sesi + flag Fase 1). */
    enum class RoomAgentStatus {
        ONLINE,
        PERLU_LOGIN,
        BUTUH_CEK_MANUAL,
        BELUM_ADA_AKUN,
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

    /** Catatan "dispatch belum aktif" sudah pernah ditampilkan atau belum. */
    fun isDispatchNoteShown(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_DISPATCH_NOTE_SHOWN, false)

    fun markDispatchNoteShown(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_DISPATCH_NOTE_SHOWN, true).apply()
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
            val status = when {
                name == null -> RoomAgentStatus.BELUM_ADA_AKUN
                AccountStore.isRolePromptFailed(context, slot.id) ->
                    RoomAgentStatus.BUTUH_CEK_MANUAL
                DashboardStore.getStats(context, slot.id).loggedIn ->
                    RoomAgentStatus.ONLINE
                else -> RoomAgentStatus.PERLU_LOGIN
            }
            RoomAgent(slot.id, role, name, status)
        }
    }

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
