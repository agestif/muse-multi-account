package com.masdien.musemulti

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.Menu
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.PopupMenu
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/**
 * Satu WebView = satu akun. Activity ini selalu jalan di proses
 * :acc_* (satu subclass per akun, masing-masing proses sendiri),
 * jadi CookieManager di proses ini cuma melihat cookie akun ini saja.
 *
 * Suffix data directory sudah di-set di MuseApplication.onCreate()
 * sebelum WebView pertama dibuat — jangan panggil
 * WebView.setDataDirectorySuffix() lagi di sini.
 *
 * Tombol pill nama akun di pojok kanan atas membuka menu pindah akun
 * tanpa kembali ke menu utama. Nama akun diatur manual oleh pengguna
 * (saat tambah akun / long-press kartu di menu utama) — aplikasi
 * tidak menebak nama dari sesi Muse (auto-detect dicabut di v0.8:
 * terlalu rapuh, struktur halaman muse.ai tidak didokumentasikan).
 */
open class MuseActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var switchButton: Button

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true // muse.ai butuh JS
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            webViewClient = WebViewClient() // tautan tetap di dalam app
            webChromeClient = WebChromeClient()
            loadUrl("https://muse.ai")
        }

        // Tombol switch akun: pill gelap di pojok kanan atas,
        // menampilkan nama akun yang sedang dibuka.
        val currentName = AccountStore.load(this)
            .firstOrNull { (slotId, _) ->
                AccountRegistry.slotById(slotId)?.activity == this::class.java
            }?.second ?: "Akun"
        switchButton = Button(this).apply {
            text = "$currentName ▾"
            isAllCaps = false
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = ContextCompat.getDrawable(context, R.drawable.bg_switch_button)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            elevation = dp(6).toFloat()
            alpha = 0.95f
            setOnClickListener { showSwitchMenu() }
        }

        val root = FrameLayout(this).apply {
            addView(
                webView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
            val margin = (16 * resources.displayMetrics.density).toInt()
            val params = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                setMargins(margin, margin, margin, margin)
            }
            addView(switchButton, params)
        }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        // Kalau akun ini sudah dihapus dari menu utama selagi sesinya
        // masih kebuka di belakang, tutup sesi ini — jangan biarkan
        // akun yang sudah dihapus tetap bisa dibuka.
        val mySlotId =
            AccountRegistry.slots.firstOrNull { it.activity == this::class.java }?.id
        if (mySlotId != null &&
            AccountStore.load(this).none { it.first == mySlotId }
        ) {
            finish()
            return
        }
        // Nama akun bisa berubah (rename manual) — segarkan
        // label tombol switch setiap kali sesi ini dibuka lagi.
        if (::switchButton.isInitialized) {
            val currentName = AccountStore.load(this)
                .firstOrNull { (slotId, _) ->
                    AccountRegistry.slotById(slotId)?.activity == this::class.java
                }?.second ?: "Akun"
            switchButton.text = "$currentName ▾"
        }
    }

    override fun onPause() {
        super.onPause()
        // Simpan cookie ke disk setiap kali sesi ditinggalkan, supaya
        // login tidak hilang kalau proses dimatikan Android.
        CookieManager.getInstance().flush()
    }

    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        // Jangan destroy WebView saat switch akun: MainActivity memakai
        // REORDER_TO_FRONT, jadi proses ini tetap hidup di background.
        if (::webView.isInitialized) {
            webView.destroy()
        }
        super.onDestroy()
    }

    private fun showSwitchMenu() {
        val popup = PopupMenu(this, switchButton)
        val accounts = AccountStore.load(this)
        val currentSlotId =
            AccountRegistry.slots.firstOrNull { it.activity == this::class.java }?.id
        accounts.forEachIndexed { index, (slotId, name) ->
            val label = if (slotId == currentSlotId) "✓ $name" else name
            popup.menu.add(Menu.NONE, index, Menu.NONE, label)
        }
        popup.menu.add(Menu.NONE, MENU_MAIN, Menu.NONE, "Menu utama")
        popup.menu.add(Menu.NONE, MENU_ADD, Menu.NONE, "＋ Tambah akun")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_MAIN, MENU_ADD -> {
                    // "Tambah akun" adanya di menu utama — buka menu utama,
                    // tombolnya ada di sana.
                    startActivity(
                        Intent(this, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        },
                    )
                    true
                }
                else -> {
                    val (slotId, _) = accounts[item.itemId]
                    val slot = AccountRegistry.slotById(slotId)
                        ?: return@setOnMenuItemClickListener false
                    startActivity(
                        Intent(this, slot.activity).apply {
                            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                        },
                    )
                    true
                }
            }
        }
        popup.show()
    }

    companion object {
        private const val MENU_MAIN = 1001
        private const val MENU_ADD = 1002
    }
}

// Satu subclass per akun — WAJIB beda class, bukan activity-alias.
// Alasannya: MainActivity memakai FLAG_ACTIVITY_REORDER_TO_FRONT, dan
// Android mencocokkan activity yang sudah jalan lewat "real activity"
// (class target), bukan lewat alias. Kalau ketiga akun berbagi satu
// class MuseActivity, tap "Dhy" malah memajukan instance Elio yang
// sudah kebuka duluan — persis bug yang dilaporkan 1 Des 16:24.
// Dengan class beda, tiap akun dicocokkan ke instance-nya sendiri.
class MuseDhyActivity : MuseActivity()
class MuseElioActivity : MuseActivity()
class MuseMyonActivity : MuseActivity()
class MuseAcc04Activity : MuseActivity()
class MuseAcc05Activity : MuseActivity()
class MuseAcc06Activity : MuseActivity()
class MuseAcc07Activity : MuseActivity()
class MuseAcc08Activity : MuseActivity()
class MuseAcc09Activity : MuseActivity()
class MuseAcc10Activity : MuseActivity()
