package com.masdien.musemulti

import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Menu utama: daftar akun (dinamis, dari AccountStore) + tombol
 * tambah akun. Jalan di proses utama — TIDAK membuat WebView.
 *
 * Switch akun = bawa Activity akun itu ke depan
 * (FLAG_ACTIVITY_REORDER_TO_FRONT) supaya prosesnya tetap hidup dan
 * session-nya kesimpen, tanpa login ulang.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var listLayout: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Izin notifikasi (Android 13+): tanpa ini, notif "Muse
        // selesai menjawab" tidak tampil. Diminta sekali di awal;
        // kalau ditolak, aplikasi tetap jalan normal, cuma tidak
        // ada notif. Izin bisa dihidupkan lagi dari Pengaturan HP.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_POST_NOTIFICATIONS,
            )
        }
        listLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(ContextCompat.getColor(context, R.color.app_background))
            addView(
                listLayout,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        setContentView(scroll)
        // Cek update otomatis (v0.21): maksimal 1x/hari, di thread
        // background, gagal diam-diam. Kalau ada update, banner
        // tampil lewat refresh() di onResume.
        Thread {
            val result = UpdateChecker.checkNow(this, force = false)
            if (result is UpdateChecker.CheckResult.UpdateAvailable) {
                runOnUiThread { refresh() }
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun refresh() {
        listLayout.removeAllViews()
        val pad = dp(24)
        listLayout.setPadding(pad, dp(48), pad, pad)

        // Header: logo "M" + judul
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val logo = TextView(this).apply {
            text = "M"
            textSize = 30f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = ContextCompat.getDrawable(context, R.drawable.bg_logo)
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(64))
        }
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, 0, 0)
        }
        val title = TextView(this).apply {
            text = "Muse"
            textSize = 26f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
        }
        val subtitle = TextView(this).apply {
            text = "Multi-Account"
            textSize = 15f
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
        }
        titles.addView(title)
        titles.addView(subtitle)
        header.addView(logo)
        header.addView(titles)
        listLayout.addView(header)

        // Deskripsi
        val desc = TextView(this).apply {
            text = "Satu aplikasi, banyak akun. Tiap akun login terpisah di prosesnya sendiri — cookie tidak saling timpa."
            textSize = 14f
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            setPadding(0, dp(20), 0, dp(24))
        }
        listLayout.addView(desc)

        val accounts = AccountStore.load(this)

        // Ringkasan dashboard (v0.20): total semua akun.
        val statsBySlot = accounts.associate { (slotId, _) ->
            slotId to DashboardStore.getStats(this, slotId)
        }
        val onlineCount = statsBySlot.values.count { it.loggedIn }
        val repliesTodayTotal = statsBySlot.values.sumOf { it.repliesToday }
        val unreadTotal = statsBySlot.values.sumOf { it.unread }
        val summary = TextView(this).apply {
            text = "${accounts.size} akun • $onlineCount online • $repliesTodayTotal balasan hari ini • $unreadTotal belum dibaca"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            background = ContextCompat.getDrawable(context, R.drawable.bg_account_card)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val summaryParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(20) }
        listLayout.addView(summary, summaryParams)

        // Banner "Update tersedia" (v0.21): dari cache cek terakhir.
        // Cuma tag versi + tombol Download. Download membuka URL APK
        // di browser (alir instalasi sistem, user yang mengonfirmasi).
        // TIDAK PERNAH download/instal diam-diam.
        val cachedUpdate = UpdateChecker.cachedUpdate(this)
        if (cachedUpdate != null &&
            UpdateChecker.isNewer(cachedUpdate.tag, BuildConfig.VERSION_NAME)
        ) {
            val banner = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = ContextCompat.getDrawable(context, R.drawable.bg_account_card)
                setPadding(dp(16), dp(12), dp(16), dp(12))
            }
            val bannerText = TextView(this).apply {
                text = "Update tersedia ${cachedUpdate.tag}"
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f,
                )
            }
            val downloadButton = Button(this).apply {
                text = "Download"
                isAllCaps = false
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = ContextCompat.getDrawable(context, R.drawable.bg_add_button)
                setPadding(dp(16), dp(8), dp(16), dp(8))
                setOnClickListener {
                    try {
                        startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(cachedUpdate.apkUrl)),
                        )
                    } catch (_: Exception) {
                        Toast.makeText(
                            this@MainActivity,
                            "Tidak bisa membuka link download",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
            banner.addView(bannerText)
            banner.addView(downloadButton)
            val bannerParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(20) }
            listLayout.addView(banner, bannerParams)
        }

        // Label section
        val section = TextView(this).apply {
            text = "AKUN SAYA"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            setPadding(0, 0, 0, dp(12))
        }
        listLayout.addView(section)

        // State kosong: belum ada akun sama sekali
        if (accounts.isEmpty()) {
            val empty = TextView(this).apply {
                text = "Belum ada akun. Tambah akun Muse dulu di bawah."
                textSize = 14f
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                setPadding(0, 0, 0, dp(12))
            }
            listLayout.addView(empty)
        }

        // Kartu akun (dashboard v0.20): warna + nama + badge status
        // + statistik + aksi cepat. TANPA cuplikan balasan terakhir
        // (dihapus atas permintaan user 2 Des 21:04).
        val avatarColors = listOf(
            R.color.avatar_1,
            R.color.avatar_2,
            R.color.avatar_3,
            R.color.avatar_4,
            R.color.avatar_5,
        )
        val rippleOut = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, rippleOut, true)
        // Urutan kartu: akun yang terakhir dibuka (AKTIF) dulu, lalu
        // yang ada belum dibaca (paling banyak dulu), lalu sisanya
        // berdasarkan terakhir dibuka.
        val activeSlotId = accounts
            .maxByOrNull { statsBySlot[it.first]?.lastOpenedAt ?: 0L }
            ?.first
            ?.takeIf { (statsBySlot[it]?.lastOpenedAt ?: 0L) > 0L }
        val sortedAccounts = accounts.sortedWith(
            compareByDescending<Pair<String, String>> { it.first == activeSlotId }
                .thenByDescending { (statsBySlot[it.first]?.unread ?: 0) > 0 }
                .thenByDescending { statsBySlot[it.first]?.unread ?: 0 }
                .thenByDescending { statsBySlot[it.first]?.lastOpenedAt ?: 0L },
        )
        sortedAccounts.forEach { (slotId, name) ->
            val slot = AccountRegistry.slotById(slotId) ?: return@forEach
            val stats = statsBySlot[slotId] ?: DashboardStore.Stats()
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = ContextCompat.getDrawable(context, R.drawable.bg_account_card)
                isClickable = true
                isFocusable = true
                setPadding(dp(16), dp(14), dp(16), dp(14))
                setOnClickListener { openAccount(slot.activity) }
                // Long-press: menu akun (ubah nama / ubah warna /
                // hapus akun).
                setOnLongClickListener { showAccountMenu(slotId, name); true }
            }
            if (rippleOut.resourceId != 0) {
                card.foreground = ContextCompat.getDrawable(this, rippleOut.resourceId)
            }

            // Baris 1: avatar warna + nama + badge status + AKTIF.
            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val slotIndex = AccountRegistry.slots.indexOf(slot)
            val colorIndex = stats.colorIndex
            val avatarColorRes = avatarColors[
                if (colorIndex in avatarColors.indices) colorIndex
                else (if (slotIndex >= 0) slotIndex else 0) % avatarColors.size
            ]
            val avatarColor = ContextCompat.getColor(this, avatarColorRes)
            val avatar = TextView(this).apply {
                text = name.firstOrNull()?.uppercase() ?: "?"
                textSize = 20f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(avatarColor)
                }
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
            }
            val nameView = TextView(this).apply {
                text = name
                textSize = 17f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                ellipsize = TextUtils.TruncateAt.END
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f,
                )
                setPadding(dp(16), 0, dp(4), 0)
            }
            val statusPill = makePill(
                if (stats.loggedIn) "Online" else "Perlu login",
                ContextCompat.getColor(
                    this,
                    if (stats.loggedIn) R.color.badge_online else R.color.badge_offline,
                ),
            )
            topRow.addView(avatar)
            topRow.addView(nameView)
            topRow.addView(statusPill)
            if (slotId == activeSlotId) {
                topRow.addView(
                    makePill(
                        "AKTIF",
                        ContextCompat.getColor(this, R.color.accent),
                    ),
                )
            }
            val deleteView = TextView(this).apply {
                text = "×"
                textSize = 22f
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(8), 0, dp(8))
                setOnClickListener { showDeleteDialog(slotId, name) }
            }
            topRow.addView(deleteView)
            card.addView(topRow)

            // Baris 2: statistik akun.
            val statsView = TextView(this).apply {
                text = "Balasan hari ini: ${stats.repliesToday} • Belum dibaca: ${stats.unread} • Terakhir dibuka: ${formatLastOpened(stats.lastOpenedAt)}"
                textSize = 13f
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                setPadding(0, dp(10), 0, dp(12))
            }
            card.addView(statsView)

            // Baris 3: aksi cepat.
            val actionsRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val openButton = Button(this).apply {
                text = "Buka"
                isAllCaps = false
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                background = ContextCompat.getDrawable(context, R.drawable.bg_add_button)
                setPadding(0, dp(8), 0, dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f,
                ).apply { marginEnd = dp(6) }
                setOnClickListener { openAccount(slot.activity) }
            }
            val reloadButton = Button(this).apply {
                text = "Muat ulang"
                isAllCaps = false
                textSize = 13f
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                background = ContextCompat.getDrawable(context, R.drawable.bg_account_card)
                setPadding(0, dp(8), 0, dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f,
                ).apply {
                    marginStart = dp(3)
                    marginEnd = dp(3)
                }
                setOnClickListener { openAccount(slot.activity, reload = true) }
            }
            val muteButton = Button(this).apply {
                text = if (stats.muted) "🔕 Dibisukan" else "🔔 Bisukan"
                isAllCaps = false
                textSize = 13f
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                background = ContextCompat.getDrawable(context, R.drawable.bg_account_card)
                setPadding(0, dp(8), 0, dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f,
                ).apply { marginStart = dp(6) }
                setOnClickListener {
                    DashboardStore.setMuted(this@MainActivity, slotId, !stats.muted)
                    refresh()
                }
            }
            actionsRow.addView(openButton)
            actionsRow.addView(reloadButton)
            actionsRow.addView(muteButton)
            card.addView(actionsRow)

            val cardParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
            listLayout.addView(card, cardParams)
        }

        // Tombol tambah akun
        val addButton = Button(this).apply {
            text = "＋ Tambah akun Muse"
            isAllCaps = false
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = ContextCompat.getDrawable(context, R.drawable.bg_add_button)
            setPadding(0, dp(16), 0, dp(16))
            setOnClickListener { showAddDialog() }
        }
        val addParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(8) }
        listLayout.addView(addButton, addParams)

        // Diagnostik notifikasi (v0.16): kirim satu notifikasi tes
        // langsung, tanpa nunggu Muse selesai menjawab. Kalau tes ini
        // muncul, berarti izin + channel notifikasi beres dan masalahnya
        // ada di deteksi tombol Stop di halaman muse.ai. Kalau tes ini
        // TIDAK muncul, berarti izin notifikasi mati — hidupkan di
        // Settings → Aplikasi → Muse Multi → Notifikasi.
        val testNotifButton = Button(this).apply {
            text = "🔔 Tes notifikasi"
            isAllCaps = false
            textSize = 14f
            setTextColor(Color.WHITE)
            background = ContextCompat.getDrawable(context, R.drawable.bg_add_button)
            setPadding(0, dp(12), 0, dp(12))
            setOnClickListener {
                val first = AccountStore.load(this@MainActivity).firstOrNull()
                val slot = first?.let { AccountRegistry.slotById(it.first) }
                    ?: AccountRegistry.slots[0]
                val slotIndex = AccountRegistry.slots.indexOf(slot)
                val name = first?.second ?: slot.defaultName
                NotificationHelper.notifyReplyDone(
                    this@MainActivity,
                    name,
                    slotIndex,
                    "Ini notifikasi tes — kalau ini muncul, izin notifikasi beres.",
                    slot.activity,
                )
                Toast.makeText(
                    this@MainActivity,
                    "Notifikasi tes dikirim. Kalau tidak muncul, cek Settings → Aplikasi → Muse Multi → Notifikasi.",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
        val testNotifParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(8) }
        listLayout.addView(testNotifButton, testNotifParams)

        // Periksa update manual (v0.21): memaksa cek ke GitHub.
        // Hasil: toast "Update tersedia vX.XX" / "Sudah versi terbaru";
        // gagal (offline) = diam, sesuai spek.
        val checkUpdateButton = Button(this).apply {
            text = "Periksa update"
            isAllCaps = false
            textSize = 14f
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            background = ContextCompat.getDrawable(context, R.drawable.bg_account_card)
            setPadding(0, dp(12), 0, dp(12))
            setOnClickListener { v ->
                val btn = v as Button
                btn.text = "Memeriksa update…"
                btn.isEnabled = false
                Thread {
                    val result = UpdateChecker.checkNow(this@MainActivity, force = true)
                    runOnUiThread {
                        btn.text = "Periksa update"
                        btn.isEnabled = true
                        when (result) {
                            is UpdateChecker.CheckResult.UpdateAvailable -> {
                                Toast.makeText(
                                    this@MainActivity,
                                    "Update tersedia ${result.info.tag}",
                                    Toast.LENGTH_LONG,
                                ).show()
                                refresh()
                            }
                            UpdateChecker.CheckResult.UpToDate -> Toast.makeText(
                                this@MainActivity,
                                "Sudah versi terbaru",
                                Toast.LENGTH_SHORT,
                            ).show()
                            else -> { /* Gagal (offline / error API): diam. */ }
                        }
                    }
                }.start()
            }
        }
        val checkUpdateParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(8) }
        listLayout.addView(checkUpdateButton, checkUpdateParams)

        // Footer
        val footer = TextView(this).apply {
            text = "Maksimal ${AccountRegistry.slots.size} akun · tiap akun punya proses & cookie sendiri"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            setPadding(0, dp(20), 0, 0)
        }
        listLayout.addView(footer)

        // Badge ikon launcher (v0.21): sinkronkan setiap kali dashboard
        // digambar ulang (dibuka, bisukan diubah, akun dihapus).
        BadgeHelper.syncBadge(this)
    }

    /** Badge kecil berbentuk pil (status Online / Perlu login / AKTIF). */
    private fun makePill(text: String, color: Int): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(color)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(6) }
        }
    }

    /** "Terakhir dibuka": jam kalau hari ini, "Kemarin jam" kalau
     * kemarin, tanggal kalau lebih lama. */
    private fun formatLastOpened(millis: Long): String {
        if (millis <= 0L) return "belum pernah"
        val timeFmt = SimpleDateFormat("HH:mm", Locale("id"))
        val dateFmt = SimpleDateFormat("d MMM", Locale("id"))
        val startOfToday = (Calendar.getInstance() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val startOfYesterday = startOfToday - 24L * 60L * 60L * 1000L
        return when {
            millis >= startOfToday -> timeFmt.format(Date(millis))
            millis >= startOfYesterday -> "Kemarin ${timeFmt.format(Date(millis))}"
            else -> dateFmt.format(Date(millis))
        }
    }

    /** Long-press kartu akun: ubah nama / ubah warna / hapus akun. */
    private fun showAccountMenu(slotId: String, name: String) {
        val items = arrayOf("Ubah nama", "Ubah warna", "Hapus akun")
        AlertDialog.Builder(this)
            .setTitle(name)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showRenameDialog(slotId, name)
                    1 -> showColorDialog(slotId, name)
                    2 -> showDeleteDialog(slotId, name)
                }
            }
            .show()
    }

    private fun showColorDialog(slotId: String, name: String) {
        val colorNames = arrayOf("Biru", "Teal", "Oranye", "Merah muda", "Ungu")
        val current = DashboardStore.getStats(this, slotId).colorIndex
        AlertDialog.Builder(this)
            .setTitle("Warna akun $name")
            .setSingleChoiceItems(colorNames, current) { dialog, which ->
                DashboardStore.setColorIndex(this, slotId, which)
                refresh()
                dialog.dismiss()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showAddDialog() {
        val input = EditText(this).apply {
            hint = "Nama profil, mis. Dhy"
        }
        AlertDialog.Builder(this)
            .setTitle("Tambah akun Muse")
            .setMessage("Nama profil bebas, sesuai keinginan sendiri. Akun baru dapat slot proses sendiri, loginnya tidak akan menimpa akun lain.")
            .setView(input)
            .setPositiveButton("Tambah & buka") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) {
                    Toast.makeText(this, "Isi dulu namanya", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val slotId = AccountStore.addAccount(this, name)
                if (slotId == null) {
                    Toast.makeText(
                        this,
                        "Slot penuh — maksimal ${AccountRegistry.slots.size} akun",
                        Toast.LENGTH_LONG,
                    ).show()
                    return@setPositiveButton
                }
                val slot = AccountRegistry.slotById(slotId)!!
                refresh()
                openAccount(slot.activity)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showRenameDialog(slotId: String, name: String) {
        val input = EditText(this).apply {
            setText(name)
            selectAll()
        }
        AlertDialog.Builder(this)
            .setTitle("Ubah nama akun")
            .setMessage("Nama ini yang tampil di menu utama. Biasanya nama akun Muse yang login di sesi ini.")
            .setView(input)
            .setPositiveButton("Simpan") { _, _ ->
                val newName = input.text.toString().trim()
                if (newName.isEmpty()) {
                    Toast.makeText(this, "Nama tidak boleh kosong", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                AccountStore.renameAccount(this, slotId, newName)
                refresh()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showDeleteDialog(slotId: String, name: String) {
        AlertDialog.Builder(this)
            .setTitle("Hapus akun $name?")
            .setMessage("Akun dihapus dari daftar dan sesi loginnya ikut kehapus. Kalau nanti ditambah lagi, harus login ulang.")
            .setPositiveButton("Hapus") { _, _ ->
                AccountStore.removeAccount(this, slotId)
                AccountStore.deleteAccountData(this, slotId)
                DashboardStore.clearSlot(this, slotId)
                refresh()
                Toast.makeText(this, "Akun $name dihapus", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun openAccount(activity: Class<out MuseActivity>, reload: Boolean = false) {
        val intent = Intent(this, activity).apply {
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            if (reload) putExtra(MuseActivity.EXTRA_RELOAD, true)
        }
        startActivity(intent)
    }

    companion object {
        private const val REQUEST_POST_NOTIFICATIONS = 3001
    }
}
