package com.masdien.musemulti

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.Menu
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.PopupMenu
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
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
 *
 * Download: WebView bawaan tidak menangani download sendiri, jadi
 * DownloadListener meneruskan file ke DownloadManager Android —
 * tersimpan di folder Downloads publik, memakai cookie sesi akun
 * yang sedang dibuka (tiap proses punya CookieManager sendiri).
 */
open class MuseActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var switchButton: Button

    /** Download yang tertunda karena menunggu izin tulis (Android 9 saja). */
    private var pendingDownload: DownloadRequest? = null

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
            // Tanpa listener ini, tap link download di WebView tidak
            // menghasilkan apa-apa — file tidak ke mana-mana.
            setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
                onDownloadRequested(url, userAgent, contentDisposition, mimetype)
            }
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

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_WRITE_STORAGE) {
            val req = pendingDownload
            pendingDownload = null
            if (grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED && req != null
            ) {
                startDownload(req.url, req.userAgent, req.contentDisposition, req.mimetype)
            } else {
                Toast.makeText(
                    this,
                    "Izin penyimpanan ditolak — download dibatalkan",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private fun onDownloadRequested(
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimetype: String,
    ) {
        // DownloadManager hanya bisa URL http/https biasa. Link blob:
        // atau data: (sebagian file hasil generate di web) tidak bisa
        // diunduh lewat jalur ini.
        if (!URLUtil.isNetworkUrl(url)) {
            Toast.makeText(
                this,
                "File ini tidak bisa di-download dari aplikasi",
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        // Android 9 (API 28) masih butuh izin tulis untuk folder publik;
        // Android 10+ tidak butuh.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(
                this,
                android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownload = DownloadRequest(url, userAgent, contentDisposition, mimetype)
            ActivityCompat.requestPermissions(
                this,
                arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE),
                REQUEST_WRITE_STORAGE,
            )
            return
        }
        startDownload(url, userAgent, contentDisposition, mimetype)
    }

    private fun startDownload(
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimetype: String,
    ) {
        try {
            val filename = URLUtil.guessFileName(url, contentDisposition, mimetype)
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setMimeType(mimetype)
                addRequestHeader("User-Agent", userAgent)
                // Cookie sesi akun yang sedang dibuka — penting supaya
                // file yang butuh login tetap bisa diunduh.
                CookieManager.getInstance().getCookie(url)?.let {
                    addRequestHeader("Cookie", it)
                }
                setTitle(filename)
                setDescription("Download dari Muse")
                setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED,
                )
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename)
                setAllowedOverMetered(true)
                setAllowedOverRoaming(true)
            }
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(request)
            Toast.makeText(this, "Download dimulai: $filename", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, "Download gagal dimulai", Toast.LENGTH_SHORT).show()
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
        private const val REQUEST_WRITE_STORAGE = 2001
    }

    /** Satu permintaan download yang menunggu izin tulis (Android 9 saja). */
    private data class DownloadRequest(
        val url: String,
        val userAgent: String,
        val contentDisposition: String,
        val mimetype: String,
    )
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
