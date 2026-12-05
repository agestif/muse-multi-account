package com.masdien.musemulti

import android.content.Context

/**
 * Daftar akun yang aktif, disimpan di SharedPreferences.
 * Format: "slotId:nama;slotId:nama" — nama dibersihkan dari
 * pemisah supaya parsing tidak rusak.
 *
 * v0.9: TIDAK ADA lagi akun bawaan — install baru mulai dari menu
 * utama yang benar-benar kosong; semua akun ditambah manual dari
 * tombol "Tambah akun". Slot kosong pertama dipakai akun baru.
 */
object AccountStore {

    private const val PREFS = "muse_accounts"
    private const val KEY_LIST = "account_list"
    /** Ditulis sekali saat migrasi v0.9 jalan — supaya tidak jalan dua kali. */
    private const val KEY_SEED_CLEARED = "seed_cleared_v09"
    /** Role agent per slot — Fase 1 Ruang Muse. Format: "slotId:roleId;..." (mirip KEY_LIST). */
    private const val KEY_ROLES = "account_roles"
    /** Slot yang rolePrompt-nya sudah terkirim (sekali, saat pertama dibuka). Format: "slotId;...". */
    private const val KEY_ROLE_PROMPT_SENT = "role_prompt_sent"
    /** Slot yang pengiriman rolePrompt-nya gagal (selector DOM tidak ketemu) — agent
     * berstatus "butuh cek manual" (IMPLEMENTATION_SPEC.md 3.8) sampai berhasil dikirim. */
    private const val KEY_ROLE_PROMPT_FAILED = "role_prompt_failed"

    /** Seed bawaan lama (v0.1–v0.8): 3 akun Dhy/Elio/Myon. */
    private val PRISTINE_SEED = setOf(
        "acc_dhy" to "Dhy",
        "acc_elio" to "Elio",
        "acc_myon" to "Myon",
    )

    /** Daftar (slotId, nama tampilan), sesuai urutan penambahan. */
    fun load(context: Context): List<Pair<String, String>> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // v0.9: tidak ada lagi akun bawaan — install baru mulai dari
        // menu utama yang benar-benar kosong.
        if (!prefs.contains(KEY_LIST)) return emptyList()
        val raw = prefs.getString(KEY_LIST, "") ?: ""
        if (raw.isBlank()) return emptyList()
        val list = raw.split(";").mapNotNull { part ->
            val i = part.indexOf(":")
            if (i <= 0) null else part.substring(0, i) to part.substring(i + 1)
        }.filter { (id, _) -> AccountRegistry.slotById(id) != null }
        // Migrasi satu kali (v0.9): kalau daftar yang tersimpan masih
        // persis seed bawaan yang belum pernah diubah, hapus semuanya
        // (daftar + sesi loginnya) supaya menu utama benar-benar kosong.
        // Akun yang sempat di-rename atau ditambah manual tidak kena.
        if (!prefs.getBoolean(KEY_SEED_CLEARED, false) &&
            list.toSet() == PRISTINE_SEED
        ) {
            prefs.edit().putBoolean(KEY_SEED_CLEARED, true).apply()
            save(context, emptyList())
            list.forEach { (slotId, _) ->
                deleteAccountData(context, slotId)
                clearRolePromptSent(context, slotId)
                clearRolePromptFailed(context, slotId)
            }
            val roles = loadRoles(context).toMutableMap()
            list.forEach { (slotId, _) -> roles.remove(slotId) }
            saveRoles(context, roles)
            return emptyList()
        }
        return list
    }

    fun save(context: Context, accounts: List<Pair<String, String>>) {
        val raw = accounts.joinToString(";") { (id, name) -> "$id:${sanitize(name)}" }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_LIST, raw).apply()
    }

    /**
     * Hapus data WebView satu akun (cookie, cache, localStorage) supaya
     * sesinya benar-benar logout. Best effort: kalau proses akun masih
     * hidup, sisa file ikut bersih saat prosesnya mati — dan activity
     * akun itu menutup sendiri lewat guard di MuseActivity.onResume.
     */
    fun deleteAccountData(context: Context, slotId: String) {
        try {
            val dir = java.io.File(context.applicationContext.dataDir, "app_webview_$slotId")
            if (dir.exists()) dir.deleteRecursively()
        } catch (_: Exception) {
            // Abaikan — daftar akun sudah terhapus, sesi ikut bersih
            // paling lambat saat proses akun dimatikan Android.
        }
    }

    /**
     * Ubah nama tampilan akun (rename manual via long-press kartu akun
     * di menu utama). Nama kosong ditolak — nama lama dipertahankan.
     * Nama ini murni label pilihan pengguna; aplikasi tidak menebak
     * nama dari sesi Muse.
     */
    fun renameAccount(context: Context, slotId: String, newName: String) {
        val clean = sanitize(newName)
        val current = load(context).map { (id, name) ->
            if (id == slotId) id to clean.ifBlank { name } else id to name
        }
        save(context, current)
    }

    /**
     * Hapus akun dari daftar. Slot-nya jadi kosong dan bisa dipakai
     * akun baru lagi.
     */
    fun removeAccount(context: Context, slotId: String) {
        val current = load(context).filter { it.first != slotId }
        save(context, current)
        // Fase 1 Ruang Muse: role + status rolePrompt slot ini ikut dibersihkan.
        val roles = loadRoles(context).toMutableMap()
        if (roles.remove(slotId) != null) saveRoles(context, roles)
        clearRolePromptSent(context, slotId)
        clearRolePromptFailed(context, slotId)
    }

    /**
     * Tambah akun baru di slot kosong pertama.
     * @return slotId yang dipakai, atau null kalau semua slot penuh.
     */
    fun addAccount(context: Context, name: String): String? {
        val current = load(context).toMutableList()
        val used = current.map { it.first }.toSet()
        val free = AccountRegistry.slots.firstOrNull { it.id !in used } ?: return null
        val displayName = sanitize(name).ifBlank { free.defaultName }
        current.add(free.id to displayName)
        save(context, current)
        return free.id
    }

    // ---- Role agent (Fase 1 Ruang Muse) ----

    /**
     * Role agent untuk satu slot: role yang disimpan manual, atau
     * role bawaan dari urutan slot (slot 1 Riset, 2 Bangun, 3 Review;
     * slot 4-10 tanpa role — lihat AgentRole.defaultForSlot).
     */
    fun getRole(context: Context, slotId: String): AgentRole? {
        val stored = loadRoles(context)[slotId]
        if (stored != null) return AgentRole.fromId(stored)
        return AgentRole.defaultForSlot(slotId)
    }

    /**
     * Simpan role manual untuk satu slot (role = null menghapus
     * override manual, kembali ke role bawaan urutan slot). Ganti
     * role otomatis menghapus tanda "rolePrompt sudah terkirim"
     * supaya rolePrompt yang baru dikirim saat sesi itu dibuka
     * berikutnya; tanda gagal ikut dibersihkan.
     */
    fun setRole(context: Context, slotId: String, role: AgentRole?) {
        val roles = loadRoles(context).toMutableMap()
        if (role == null) roles.remove(slotId) else roles[slotId] = role.id
        saveRoles(context, roles)
        clearRolePromptSent(context, slotId)
        clearRolePromptFailed(context, slotId)
    }

    /** True kalau rolePrompt slot ini sudah pernah terkirim ke sesi Muse-nya. */
    fun isRolePromptSent(context: Context, slotId: String): Boolean =
        loadSlotSet(context, KEY_ROLE_PROMPT_SENT).contains(slotId)

    /** Tandai rolePrompt sudah terkirim — pengiriman hanya sekali (Fase 1). */
    fun markRolePromptSent(context: Context, slotId: String) {
        val set = loadSlotSet(context, KEY_ROLE_PROMPT_SENT).toMutableSet()
        set.add(slotId)
        saveSlotSet(context, KEY_ROLE_PROMPT_SENT, set)
    }

    /** Hapus tanda terkirim (mis. role diganti — lihat setRole). */
    fun clearRolePromptSent(context: Context, slotId: String) {
        val set = loadSlotSet(context, KEY_ROLE_PROMPT_SENT).toMutableSet()
        if (set.remove(slotId)) saveSlotSet(context, KEY_ROLE_PROMPT_SENT, set)
    }

    /** True kalau pengiriman rolePrompt terakhir gagal — agent "butuh cek manual". */
    fun isRolePromptFailed(context: Context, slotId: String): Boolean =
        loadSlotSet(context, KEY_ROLE_PROMPT_FAILED).contains(slotId)

    /** Tandai pengiriman rolePrompt gagal (selector DOM tidak ketemu). */
    fun markRolePromptFailed(context: Context, slotId: String) {
        val set = loadSlotSet(context, KEY_ROLE_PROMPT_FAILED).toMutableSet()
        set.add(slotId)
        saveSlotSet(context, KEY_ROLE_PROMPT_FAILED, set)
    }

    /** Bersihkan tanda gagal (berhasil terkirim / role diganti). */
    fun clearRolePromptFailed(context: Context, slotId: String) {
        val set = loadSlotSet(context, KEY_ROLE_PROMPT_FAILED).toMutableSet()
        if (set.remove(slotId)) saveSlotSet(context, KEY_ROLE_PROMPT_FAILED, set)
    }

    private fun loadRoles(context: Context): Map<String, String> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ROLES, "") ?: ""
        if (raw.isBlank()) return emptyMap()
        return raw.split(";").mapNotNull { part ->
            val i = part.indexOf(":")
            if (i <= 0) null else part.substring(0, i) to part.substring(i + 1)
        }.toMap()
    }

    private fun saveRoles(context: Context, roles: Map<String, String>) {
        val raw = roles.entries.joinToString(";") { (id, role) -> "$id:${sanitize(role)}" }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_ROLES, raw).apply()
    }

    private fun loadSlotSet(context: Context, key: String): Set<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(key, "") ?: ""
        if (raw.isBlank()) return emptySet()
        return raw.split(";").filter { it.isNotBlank() }.toSet()
    }

    private fun saveSlotSet(context: Context, key: String, set: Set<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(key, set.joinToString(";")).apply()
    }

    private fun sanitize(name: String): String =
        name.trim().replace(";", "").replace(":", "").replace("\n", " ").take(30)
}
