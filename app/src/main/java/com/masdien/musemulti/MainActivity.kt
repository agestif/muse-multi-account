package com.masdien.musemulti

import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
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

        val accounts = AccountStore.load(this)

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

        // Kartu akun: avatar huruf + nama + chevron
        val avatarColors = listOf(
            R.color.avatar_1,
            R.color.avatar_2,
            R.color.avatar_3,
            R.color.avatar_4,
            R.color.avatar_5,
        )
        val rippleOut = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, rippleOut, true)
        accounts.forEachIndexed { index, (slotId, name) ->
            val slot = AccountRegistry.slotById(slotId) ?: return@forEachIndexed
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = ContextCompat.getDrawable(context, R.drawable.bg_account_card)
                isClickable = true
                isFocusable = true
                setPadding(dp(16), dp(14), dp(16), dp(14))
                setOnClickListener { openAccount(slot.activity) }
                // Long-press: ubah nama profil (nama bebas, sesuai
                // keinginan sendiri — aplikasi tidak menebak nama).
                setOnLongClickListener { showRenameDialog(slotId, name); true }
            }
            if (rippleOut.resourceId != 0) {
                row.foreground = ContextCompat.getDrawable(this, rippleOut.resourceId)
            }

            val avatarColor =
                ContextCompat.getColor(this, avatarColors[index % avatarColors.size])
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
            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f,
                )
                setPadding(dp(16), 0, dp(12), 0)
            }
            val nameView = TextView(this).apply {
                text = name
                textSize = 17f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            }
            val subView = TextView(this).apply {
                text = "Ketuk untuk membuka"
                textSize = 13f
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            }
            texts.addView(nameView)
            texts.addView(subView)
            val deleteView = TextView(this).apply {
                text = "×"
                textSize = 22f
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setOnClickListener { showDeleteDialog(slotId, name) }
            }
            val chevron = TextView(this).apply {
                text = "›"
                textSize = 24f
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            }
            row.addView(avatar)
            row.addView(texts)
            row.addView(deleteView)
            row.addView(chevron)
            val rowParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
            listLayout.addView(row, rowParams)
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

        // Footer
        val footer = TextView(this).apply {
            text = "Maksimal ${AccountRegistry.slots.size} akun · tiap akun punya proses & cookie sendiri"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            setPadding(0, dp(20), 0, 0)
        }
        listLayout.addView(footer)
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
                refresh()
                Toast.makeText(this, "Akun $name dihapus", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun openAccount(activity: Class<out MuseActivity>) {
        val intent = Intent(this, activity).apply {
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        startActivity(intent)
    }

    companion object {
        private const val REQUEST_POST_NOTIFICATIONS = 3001
    }
}
