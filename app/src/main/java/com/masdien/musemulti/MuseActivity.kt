package com.masdien.musemulti

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.Menu
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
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
 * Tombol "≡ Akun" di pojok kanan atas membuka menu pindah akun
 * tanpa kembali ke menu utama.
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
            // Bridge JS -> Kotlin: halaman muse.ai melaporkan nama akun
            // yang login, supaya label di menu utama cocok dengan nama
            // agen Muse-nya (bukan cuma nama yang diketik pas nambah).
            addJavascriptInterface(MuseBridge(), "MuseBridge")
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    super.onPageFinished(view, url)
                    view.evaluateJavascript(PROBE_JS, null)
                }
            }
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
        // Nama akun bisa berubah (auto-detect dari sesi) — segarkan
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

    /**
     * Dipanggil halaman muse.ai kalau nama akun yang login ketemu.
     * Jalan di thread WebView (bukan UI) — cuma tulis SharedPreferences,
     * jadi aman. Label tombol/menu ikut ke-refresh lewat onResume.
     */
    private inner class MuseBridge {
        @JavascriptInterface
        fun onAccountName(name: String) {
            try {
                val clean = name.trim().take(60)
                if (clean.isEmpty()) return
                val mySlotId = AccountRegistry.slots
                    .firstOrNull { it.activity == this@MuseActivity::class.java }?.id
                    ?: return
                val old = AccountStore.load(this@MuseActivity)
                    .firstOrNull { it.first == mySlotId }?.second
                if (old != clean) {
                    AccountStore.renameAccount(this@MuseActivity, mySlotId, clean)
                }
            } catch (_: Exception) {
                // Abaikan — nama ketikan tetap dipakai kalau deteksi gagal.
            }
        }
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

        /**
         * Probe nama akun di halaman muse.ai (best effort — struktur
         * halaman tidak didokumentasikan, jadi dicoba beberapa sumber:
         * data __NEXT_DATA__, localStorage user/profile/account, lalu
         * tombol profil di DOM). Dipoll tiap 1,5 dtk, maks 10x, supaya
         * sempat kebaca setelah redirect login. Kalau tidak ketemu,
         * nama ketikan tetap dipakai; rename manual tersedia lewat
         * long-press kartu akun di menu utama.
         */
        private const val PROBE_JS = """
            (function() {
              if (window.__museNameProbe) return;
              window.__museNameProbe = true;
              function deepFind(obj, depth) {
                if (!obj || typeof obj !== 'object' || depth > 6) return null;
                if (typeof obj.displayName === 'string' && obj.displayName.trim()) return obj.displayName.trim();
                if (typeof obj.name === 'string' && obj.name.trim() && (obj.email || obj.id || obj.userId || obj.uuid)) return obj.name.trim();
                for (var k in obj) {
                  try { var v = deepFind(obj[k], depth + 1); if (v) return v; } catch (e) {}
                }
                return null;
              }
              function findName() {
                try {
                  var nd = document.getElementById('__NEXT_DATA__');
                  if (nd && nd.textContent) {
                    var n = deepFind(JSON.parse(nd.textContent), 0);
                    if (n) return n;
                  }
                } catch (e) {}
                try {
                  for (var i = 0; i < localStorage.length; i++) {
                    var key = localStorage.key(i);
                    if (!/user|profile|account/i.test(key)) continue;
                    try {
                      var n2 = deepFind(JSON.parse(localStorage.getItem(key)), 0);
                      if (n2) return n2;
                    } catch (e2) {}
                  }
                } catch (e3) {}
                var sels = ['button[aria-label*="rofil"]', '[aria-label*="ccount"]', 'header button[aria-label]', '[data-testid*="profile"]', '[data-testid*="account"]', '[data-testid*="user"]'];
                for (var s = 0; s < sels.length; s++) {
                  try {
                    var el = document.querySelector(sels[s]);
                    if (el) {
                      var t = (el.getAttribute('aria-label') || el.textContent || '').trim();
                      if (t && t.length > 0 && t.length < 60) return t;
                    }
                  } catch (e4) {}
                }
                return null;
              }
              var tries = 0;
              var timer = setInterval(function() {
                tries++;
                var n = findName();
                if (n) { clearInterval(timer); try { MuseBridge.onAccountName(n); } catch (e) {} }
                else if (tries >= 10) { clearInterval(timer); }
              }, 1500);
            })();
        """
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
