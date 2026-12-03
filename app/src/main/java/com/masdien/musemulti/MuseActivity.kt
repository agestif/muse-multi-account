package com.masdien.musemulti

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.view.Gravity
import android.view.Menu
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.ValueCallback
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
import java.io.File
import kotlin.math.abs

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
 * Tombolnya bisa DIGESER (drag) ke mana saja di layar; posisinya
 * tersimpan (fraksi dari ukuran layar, jadi tetap proporsional walau
 * layar diputar). Tap tanpa geser tetap membuka menu.
 *
 * Download: WebView bawaan tidak menangani download sendiri, jadi
 * DownloadListener meneruskan file ke DownloadManager Android —
 * tersimpan di folder Downloads publik, memakai cookie sesi akun
 * yang sedang dibuka (tiap proses punya CookieManager sendiri).
 *
 * Notifikasi (v0.14): saat Muse selesai menjawab di akun ini,
 * aplikasi menampilkan notifikasi dengan nama akun — ketuk untuk
 * membuka sesi akun itu. Deteksi "selesai" mengawasi tombol Stop
 * di halaman (best-effort, lihat NOTIFY_JS). Kalau sesi ini sedang
 * dibuka, notif dilewati karena user sudah melihat jawabannya.
 *
 * Enter di keyboard = baris baru (v0.14; v0.11–v0.13 Enter malah
 * mengirim pesan). Pesan dikirim lewat tombol kirim di layar.
 */
open class MuseActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var switchButton: Button
    private lateinit var rootLayout: FrameLayout

    /** Status drag tombol switch (dipakai OnTouchListener). */
    private var dragDownRawX = 0f
    private var dragDownRawY = 0f
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragMoved = false

    /** Download yang tertunda karena menunggu izin tulis (Android 9 saja). */
    private var pendingDownload: DownloadRequest? = null

    /** Callback file chooser yang menunggu hasil pemilih file. */
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null

    /** True saat sesi ini sedang tampil di depan (dipakai NotifyBridge:
     * kalau user sedang melihat sesi ini, tidak perlu notif). */
    private var isForeground = false

    /** True saat "Cek token" diminta dari dashboard tapi TOKEN_JS
     * belum terpasang (halaman belum selesai dimuat) — diproses di
     * onPageFinished (v0.24). */
    private var tokenCheckPending = false

    /** Hitungan retry pemanggil __museRequestTokenCheck (v0.25).
     * evaluateJavascript jalan async, jadi panggilan langsung
     * setelah inject TOKEN_JS bisa jadi no-op kalau fungsinya
     * belum terdefinisi — tokenCheckPending sudah di-false-kan
     * dan tidak ada yang mencoba lagi (bug v0.24). */
    private var tokenCheckRetryCount = 0
    /** True selama satu permintaan "Cek token" masih berjalan —
     * dipakai watchdog 30 detik (v0.25). Diakses dari thread
     * bridge juga, jadi volatile. */
    @Volatile
    private var tokenCheckActive = false
    @Volatile
    private var tokenCheckFound = false
    private val tokenCheckHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var tokenCheckWatchdog: Runnable? = null

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true // muse.ai butuh JS
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    super.onPageFinished(view, url)
                    // Status login terakhir diketahui (dashboard
                    // v0.20): halaman login/auth berarti sesi mati;
                    // halaman muse.ai lain berarti sesi masih hidup.
                    // Heuristik URL saja — tidak menebak DOM.
                    mySlotId()?.let { slotId ->
                        val lower = url.lowercase()
                        val onLoginPage = "login" in lower ||
                            "signin" in lower ||
                            "sign-in" in lower ||
                            "/auth" in lower
                        DashboardStore.setLoggedIn(this@MuseActivity, slotId, !onLoginPage)
                    }
                    // Enter di keyboard = baris baru (bukan kirim
                    // pesan). Di-inject sekali per dokumen; listener-
                    // nya menempel di document jadi tetap jalan
                    // walau muse.ai pindah halaman ala SPA.
                    view.evaluateJavascript(ENTER_NEWLINE_JS, null)
                    // Penangkap klik link download blob: + pengirim isi
                    // file ke aplikasi (lihat DOWNLOAD_BRIDGE_JS).
                    view.evaluateJavascript(DOWNLOAD_BRIDGE_JS, null)
                    // Pengawas jawaban Muse: saat Muse selesai
                    // menjawab, bridge "MuseNotifyBridge" dipanggil
                    // (lihat NOTIFY_JS).
                    view.evaluateJavascript(NOTIFY_JS, null)
                    // Pembaca meter token (v0.23): mencoba membaca
                    // persen sisa + reset dari layar Usage — lihat
                    // TOKEN_JS. Best-effort, diam kalau tidak ketemu.
                    view.evaluateJavascript(TOKEN_JS, null)
                    // "Cek token" dari dashboard (v0.24, diperkuat
                    // v0.25): minta TOKEN_JS memandu buka Settings →
                    // General. startTokenCheck() menampilkan toast
                    // langsung + watchdog 30 detik, dan memanggil
                    // TOKEN_JS dengan retry (v0.25).
                    if (tokenCheckPending) {
                        tokenCheckPending = false
                        startTokenCheck()
                    }
                }
            }
            webChromeClient = object : WebChromeClient() {
                // Tanpa ini, tap tombol + (attach file) di chat tidak
                // menghasilkan apa-apa — WebView tidak membuka pemilih
                // file sendiri.
                override fun onShowFileChooser(
                    view: WebView,
                    filePathCallback: ValueCallback<Array<Uri>>,
                    fileChooserParams: FileChooserParams,
                ): Boolean {
                    fileChooserCallback?.onReceiveValue(null)
                    fileChooserCallback = filePathCallback
                    val intent = fileChooserParams.createIntent().apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                    }
                    return try {
                        startActivityForResult(intent, FILE_CHOOSER_REQUEST)
                        true
                    } catch (_: Exception) {
                        fileChooserCallback = null
                        Toast.makeText(
                            this@MuseActivity,
                            "Tidak bisa membuka pemilih file",
                            Toast.LENGTH_SHORT,
                        ).show()
                        false
                    }
                }
            }
            // Tanpa listener ini, tap link download di WebView tidak
            // menghasilkan apa-apa — file tidak ke mana-mana.
            setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
                onDownloadRequested(url, userAgent, contentDisposition, mimetype)
            }
            // Bridge untuk download blob:/data: — DownloadManager tidak
            // bisa mengambil URL seperti itu, jadi isi file dikirim
            // lewat sini sebagai base64 lalu disimpan ke Downloads.
            addJavascriptInterface(DownloadBridge(), "MuseDownloadBridge")
            // Bridge untuk notif "Muse selesai menjawab" (lihat
            // NOTIFY_JS + NotifyBridge).
            addJavascriptInterface(NotifyBridge(), "MuseNotifyBridge")
            // Bridge untuk pembaca token (v0.23, lihat TOKEN_JS).
            addJavascriptInterface(TokenBridge(), "MuseTokenBridge")
            // "Cek token" dari dashboard (v0.24): JANGAN lagi memuat
            // URL settings/usage langsung — koreksi user 3 Des: meter
            // token ada di dalam dialog Settings > General/Umum,
            // bukan URL tersendiri. Jadi buka chat seperti biasa,
            // lalu TOKEN_JS memandu klik Settings → General setelah
            // halaman dimuat (tokenCheckPending + onPageFinished).
            if (intent.getBooleanExtra(EXTRA_USAGE, false)) tokenCheckPending = true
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
            // Tap = buka menu; geser = pindah posisi tombol. Klik
            // biasa tidak dipakai — OnTouchListener yang membedakan
            // tap vs drag (lihat onSwitchButtonTouch).
            setOnTouchListener { v, event -> onSwitchButtonTouch(v, event) }
        }

        rootLayout = FrameLayout(this).apply {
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
        setContentView(rootLayout)
        // Tempelkan posisi tombol yang terakhir disimpan (kalau ada);
        // kalau belum pernah digeser, tetap di pojok kanan atas.
        rootLayout.post { restoreSwitchButtonPosition() }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Rotasi mengubah ukuran layar — tempelkan lagi posisi tombol
        // yang tersimpan (disimpan sebagai fraksi, jadi proporsional).
        if (::rootLayout.isInitialized) {
            rootLayout.post { restoreSwitchButtonPosition() }
        }
    }

    /**
     * Tap tombol switch = buka menu; geser = pindah posisi tombol.
     * Yang membedakan keduanya: kalau jari bergerak melewati ambang
     * sentuh sistem, itu drag; kalau tidak, itu tap. Posisi hasil
     * drag disimpan supaya tetap di tempat yang sama saat sesi
     * dibuka lagi.
     */
    private fun onSwitchButtonTouch(v: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragDownRawX = event.rawX
                dragDownRawY = event.rawY
                dragStartX = v.x
                dragStartY = v.y
                dragMoved = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - dragDownRawX
                val dy = event.rawY - dragDownRawY
                val slop = ViewConfiguration.get(this).scaledTouchSlop
                if (!dragMoved && (abs(dx) > slop || abs(dy) > slop)) {
                    dragMoved = true
                }
                if (dragMoved) {
                    val parent = v.parent as View
                    val maxX = (parent.width - v.width).toFloat().coerceAtLeast(0f)
                    val maxY = (parent.height - v.height).toFloat().coerceAtLeast(0f)
                    v.x = (dragStartX + dx).coerceIn(0f, maxX)
                    v.y = (dragStartY + dy).coerceIn(0f, maxY)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!dragMoved) {
                    showSwitchMenu()
                } else {
                    saveSwitchButtonPosition()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> return true
            else -> return false
        }
    }

    private fun saveSwitchButtonPosition() {
        if (!::rootLayout.isInitialized || !::switchButton.isInitialized) return
        val w = rootLayout.width
        val h = rootLayout.height
        if (w <= 0 || h <= 0) return
        getSharedPreferences(PREFS_SWITCH_POS, Context.MODE_PRIVATE).edit()
            .putFloat(KEY_POS_X_FRAC, switchButton.x / w)
            .putFloat(KEY_POS_Y_FRAC, switchButton.y / h)
            .apply()
    }

    private fun restoreSwitchButtonPosition() {
        if (!::rootLayout.isInitialized || !::switchButton.isInitialized) return
        val w = rootLayout.width
        val h = rootLayout.height
        if (w <= 0 || h <= 0) return
        val prefs = getSharedPreferences(PREFS_SWITCH_POS, Context.MODE_PRIVATE)
        if (!prefs.contains(KEY_POS_X_FRAC)) return
        val fx = prefs.getFloat(KEY_POS_X_FRAC, 1f).coerceIn(0f, 1f)
        val fy = prefs.getFloat(KEY_POS_Y_FRAC, 0f).coerceIn(0f, 1f)
        val maxX = (w - switchButton.width).toFloat().coerceAtLeast(0f)
        val maxY = (h - switchButton.height).toFloat().coerceAtLeast(0f)
        switchButton.x = (fx * w).coerceIn(0f, maxX)
        switchButton.y = (fy * h).coerceIn(0f, maxY)
    }

    override fun onResume() {
        super.onResume()
        isForeground = true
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
        // Dashboard (v0.20): sesi ini dibuka = tandai sudah dibaca +
        // catat waktu dibuka. Mencakup semua jalur masuk (tap kartu
        // di dashboard, menu pill, ketuk notifikasi).
        mySlotId?.let { DashboardStore.markOpened(this, it) }
        BadgeHelper.syncBadge(this)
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

    /** Mulai satu permintaan "Cek token" (v0.25): toast langsung
     * supaya user tahu aplikasi sedang bekerja (v0.24 diam total
     * saat guided-click gagal — user melapor "tdk menuju halaman
     * umum" tanpa tahu apa yang terjadi), lalu panggil TOKEN_JS
     * dengan retry dan pasang watchdog 30 detik. */
    private fun startTokenCheck() {
        if (!::webView.isInitialized) return
        tokenCheckActive = true
        tokenCheckFound = false
        tokenCheckRetryCount = 0
        Toast.makeText(this, "Membuka Settings…", Toast.LENGTH_SHORT).show()
        tokenCheckWatchdog?.let { tokenCheckHandler.removeCallbacks(it) }
        val watchdog = Runnable {
            if (tokenCheckActive && !tokenCheckFound) {
                tokenCheckActive = false
                Toast.makeText(
                    this,
                    "Tidak bisa membuka Settings otomatis — buka sendiri Settings → General",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
        tokenCheckWatchdog = watchdog
        tokenCheckHandler.postDelayed(watchdog, 30_000)
        requestTokenCheck()
    }

    /** Minta TOKEN_JS memandu buka Settings → General/Umum
     * ("Cek token", v0.24, diperkuat v0.25). evaluateJavascript
     * jalan async — panggilan langsung setelah inject TOKEN_JS
     * bisa jadi no-op kalau __museRequestTokenCheck belum
     * terdefinisi (bug v0.24: tokenCheckPending sudah di-false-kan,
     * tidak ada yang mencoba lagi). Karena itu dicek dulu apakah
     * fungsinya ada, dan diulang sampai 5x tiap 800 ms. Kalau
     * tetap tidak ada, TOKEN_JS dipasang ulang lalu dipanggil. */
    private fun requestTokenCheck() {
        if (!::webView.isInitialized) return
        webView.evaluateJavascript(
            "typeof window.__museRequestTokenCheck === 'function' ? 'ok' : 'missing';",
        ) { result ->
            if (result?.contains("ok") == true) {
                tokenCheckRetryCount = 0
                webView.evaluateJavascript("window.__museRequestTokenCheck();", null)
            } else if (tokenCheckRetryCount < 5) {
                tokenCheckRetryCount++
                tokenCheckHandler.postDelayed({ requestTokenCheck() }, 800)
            } else {
                // TOKEN_JS belum terpasang (mis. halaman dimuat ulang
                // sebelum inject selesai) — pasang ulang lalu panggil.
                tokenCheckRetryCount = 0
                webView.evaluateJavascript(TOKEN_JS, null)
                webView.evaluateJavascript(
                    "window.__museRequestTokenCheck && window.__museRequestTokenCheck();",
                    null,
                )
            }
        }
    }

    /** Slot akun sesi ini (dari class activity-nya). */
    private fun mySlotId(): String? =
        AccountRegistry.slots.firstOrNull { it.activity == this::class.java }?.id

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // "Cek token" dari kartu dashboard saat sesi sudah jalan
        // (v0.24, diperkuat v0.25): JANGAN arahkan ke URL
        // settings/usage lagi — meter token ada di dialog Settings
        // > General/Umum. Sesi sudah dimuat, jadi langsung mulai
        // permintaan (toast + watchdog + retry di startTokenCheck);
        // tokenCheckPending tidak dipakai di jalur ini supaya
        // onPageFinished berikutnya tidak memicu pengecekan basi.
        if (intent.getBooleanExtra(EXTRA_USAGE, false)) {
            startTokenCheck()
        }
    }

    override fun onPause() {
        super.onPause()
        isForeground = false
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

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == FILE_CHOOSER_REQUEST) {
            val result = WebChromeClient.FileChooserParams.parseResult(resultCode, data)
            fileChooserCallback?.onReceiveValue(result)
            fileChooserCallback = null
        }
    }

    private fun onDownloadRequested(
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimetype: String,
    ) {
        // blob: — DownloadManager tidak bisa mengambilnya; isi file
        // masih hidup di halaman, jadi ambil lewat JS lalu kirim ke
        // aplikasi lewat bridge. Nama file diambil dari anchor yang
        // terakhir diklik (kalau ada).
        if (url.startsWith("blob:")) {
            val safeUrl = url.replace("\\", "\\\\").replace("'", "\\'")
            webView.evaluateJavascript(
                "(function(){var a=window.__lastAnchor;" +
                    "var n=(a&&a.href==='$safeUrl'&&a.download)?a.download:'download';" +
                    "window.__museFetchAndSend('$safeUrl',n);})();",
                null,
            )
            return
        }
        // data: — isinya sudah ada di URL-nya (base64), simpan langsung.
        if (url.startsWith("data:")) {
            val comma = url.indexOf(',')
            if (comma > 0) {
                val meta = url.substring(5, comma)
                val mime = meta.substringBefore(';').ifEmpty { "application/octet-stream" }
                val bytes = try {
                    Base64.decode(url.substring(comma + 1), Base64.DEFAULT)
                } catch (_: Exception) {
                    null
                }
                if (bytes != null) {
                    val name = sanitizeFilename("download", mime)
                    val ok = saveBytesToDownloads(bytes, name, mime)
                    Toast.makeText(
                        this,
                        if (ok) "Download selesai: $name" else "Download gagal",
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    Toast.makeText(this, "Download gagal", Toast.LENGTH_SHORT).show()
                }
            }
            return
        }
        // DownloadManager hanya bisa URL http/https biasa.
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

    /**
     * Dipanggil halaman web lewat JavascriptInterface "MuseDownloadBridge".
     * Berjalan di thread background (bukan UI) — Toast harus lewat
     * runOnUiThread. Dipakai untuk file blob: yang tidak bisa
     * diambil DownloadManager: halaman mengirim isinya sebagai base64.
     */
    private inner class DownloadBridge {
        @JavascriptInterface
        fun onFileData(base64: String, filename: String, mimeType: String) {
            try {
                val bytes = Base64.decode(base64, Base64.DEFAULT)
                val name = sanitizeFilename(filename, mimeType)
                val ok = saveBytesToDownloads(bytes, name, mimeType)
                runOnUiThread {
                    Toast.makeText(
                        this@MuseActivity,
                        if (ok) "Download selesai: $name" else "Download gagal",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            } catch (_: Exception) {
                runOnUiThread {
                    Toast.makeText(this@MuseActivity, "Download gagal", Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun onFileError(message: String) {
            runOnUiThread {
                Toast.makeText(
                    this@MuseActivity,
                    "Download gagal: $message",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    /**
     * Dipanggil halaman web lewat JavascriptInterface "MuseNotifyBridge"
     * saat Muse selesai menjawab (lihat NOTIFY_JS). Berjalan di thread
     * background — NotificationManager boleh dipanggil dari thread
     * mana saja. Kalau sesi ini sedang dibuka (foreground), user
     * sudah melihat jawabannya, jadi notif dilewati.
     */
    private inner class NotifyBridge {
        @JavascriptInterface
        fun onReplyStarted() {
            // Sinyal deteksi saja; tidak ada aksi (dulu Toast diagnostik v0.18-debug, dihapus di v0.19).
        }

        @JavascriptInterface
        fun onReplyFinished(snippet: String) {
            val slotId =
                AccountRegistry.slots.firstOrNull {
                    it.activity == this@MuseActivity::class.java
                }?.id ?: return
            val fg = isForeground
            // Statistik dashboard (v0.20) selalu dicatat: balasan
            // dihitung walau sedang dibuka; "belum dibaca" cuma naik
            // kalau user tidak sedang melihat sesi ini.
            DashboardStore.recordReply(this@MuseActivity, slotId, markUnread = !fg)
            BadgeHelper.syncBadge(this@MuseActivity)
            if (fg) return
            // Akun yang dibisukan tetap menghitung statistik tapi
            // tidak memunculkan notifikasi.
            if (DashboardStore.getStats(this@MuseActivity, slotId).muted) return
            val slotIndex =
                AccountRegistry.slots.indexOfFirst {
                    it.activity == this@MuseActivity::class.java
                }
            if (slotIndex < 0) return
            val name = AccountStore.load(this@MuseActivity)
                .firstOrNull { (id, _) ->
                    AccountRegistry.slotById(id)?.activity ==
                        this@MuseActivity::class.java
                }?.second ?: "Muse"
            NotificationHelper.notifyReplyDone(
                this@MuseActivity,
                name,
                slotIndex,
                snippet.trim(),
                this@MuseActivity::class.java,
            )
        }
    }

    /**
     * Dipanggil halaman web lewat JavascriptInterface
     * "MuseTokenBridge" saat TOKEN_JS berhasil membaca meter
     * pemakaian dari layar Usage (lihat TOKEN_JS). Berjalan di
     * thread background — Toast harus lewat runOnUiThread.
     *
     * Toast HANYA saat pembacaan terjadi di halaman Usage (tombol
     * "Cek token" di dashboard) dan angkanya berubah / baru pertama
     * kali terbaca — supaya buka chat biasa tidak memunculkan toast
     * acak. Nilai yang disimpan dipakai kartu dashboard.
     */
    private inner class TokenBridge {
        @JavascriptInterface
        fun onTokenFound(
            remainingPct: Int,
            resetText: String,
            extraText: String,
            isUsagePage: Boolean,
        ) {
            val slotId =
                AccountRegistry.slots.firstOrNull {
                    it.activity == this@MuseActivity::class.java
                }?.id ?: return
            val pct = remainingPct.coerceIn(-1, 100)
            val prev = DashboardStore.getToken(this@MuseActivity, slotId)
            val changed = pct != prev.remainingPct ||
                resetText != prev.resetText || extraText != prev.extraText
            DashboardStore.saveToken(
                this@MuseActivity,
                slotId,
                DashboardStore.TokenInfo(
                    remainingPct = if (pct >= 0) pct else prev.remainingPct,
                    resetText = resetText.ifEmpty { prev.resetText },
                    extraText = extraText.ifEmpty { prev.extraText },
                    checkedAt = System.currentTimeMillis(),
                ),
            )
            // "Cek token" berhasil (v0.25): matikan watchdog 30 detik
            // supaya toast "tidak bisa membuka Settings" tidak muncul
            // padahal angkanya sudah terbaca.
            if (tokenCheckActive) {
                tokenCheckFound = true
                tokenCheckActive = false
                tokenCheckWatchdog?.let { tokenCheckHandler.removeCallbacks(it) }
            }
            if (!isUsagePage || pct < 0 || !changed) return
            val name = AccountStore.load(this@MuseActivity)
                .firstOrNull { (id, _) ->
                    AccountRegistry.slotById(id)?.activity ==
                        this@MuseActivity::class.java
                }?.second ?: "Muse"
            runOnUiThread {
                // Paket unlimited dilaporkan TOKEN_JS sebagai sisa
                // 100% + extraText "Tanpa batas" — toast-nya jangan
                // bilang "sisa 100%".
                val msg = if (extraText.startsWith("Tanpa batas", ignoreCase = true)) {
                    "Token $name: tanpa batas"
                } else {
                    "Token $name: sisa $pct%"
                }
                Toast.makeText(
                    this@MuseActivity,
                    msg,
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    /** Simpan byte ke folder Downloads publik. Android 10+ pakai
     * MediaStore (tanpa izin); Android 9 tulis langsung ke file
     * (butuh izin tulis — kalau belum ada, tulisnya gagal). */
    private fun saveBytesToDownloads(bytes: ByteArray, filename: String, mimeType: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, filename)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    values,
                ) ?: return false
                contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return false
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
                true
            } else {
                val dir = Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS,
                )
                if (!dir.exists()) dir.mkdirs()
                File(dir, filename).outputStream().use { it.write(bytes) }
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun sanitizeFilename(filename: String, mimeType: String): String {
        var name = filename.substringAfterLast('/').substringAfterLast('\\').trim()
        if (name.isEmpty()) name = "download"
        if (!name.contains('.')) {
            val ext = when (mimeType) {
                "application/vnd.android.package-archive" -> ".apk"
                "image/png" -> ".png"
                "image/jpeg" -> ".jpg"
                "application/pdf" -> ".pdf"
                "video/mp4" -> ".mp4"
                "audio/mpeg" -> ".mp3"
                "text/plain" -> ".txt"
                "application/zip" -> ".zip"
                else -> ""
            }
            name += ext
        }
        return name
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
        private const val FILE_CHOOSER_REQUEST = 2002
        /** Intent extra dari dashboard: minta sesi akun ini membuka
         * panel Usage ("Cek token") — v0.24: via guided-click
         * Settings → General/Umum, bukan navigasi URL. */
        const val EXTRA_USAGE = "extra_usage"
        /** JALUR LAMA (v0.23, SUDAH TIDAK DIPAKAI): layar Usage
         * diduga ada di URL "https://muse.ai/settings/usage".
         * Koreksi user 3 Des: meter token sebenarnya ada di dalam
         * dialog Settings > General/Umum (panel Usage di dalam
         * SPA), bukan URL tersendiri — jadi memuat URL ini
         * kemungkinan besar salah alamat. Konstanta dipertahankan
         * hanya sebagai referensi/fallback dokumentasi; alur utama
         * v0.24 adalah guided-click di TOKEN_JS. */
        const val USAGE_URL = "https://muse.ai/settings/usage"

        /**
         * Pembaca meter token (v0.27, ditulis ulang dari v0.26).
         *
         * KOREKSI USER 3 Des: meter token BUKAN di URL tersendiri —
         * dia ada di dalam dialog Settings > General/Umum (panel
         * Usage di dalam SPA muse.ai). v0.23 salah alamat karena
         * membuka "https://muse.ai/settings/usage" langsung.
         *
         * Muse TIDAK punya API publik untuk sisa token — satu-satunya
         * sumber adalah panel Usage di dalam sesi login akun itu.
         *
         * v0.27 (user 3 Des: "masih belum bisa cek token", rujuk
         * proyek referensi MusangAPI — TEKNIKNYA dipelajari, kode
         * ditulis ulang sendiri, bukan salinan): tiga perbaikan
         * utama. (1) Pintu masuk Settings kini tombol "more" di
         * dock bawah (data-testid hatch-dock-more) DULUAN, lalu
         * tombol yang aria-label-nya persis Settings/設定/设置,
         * baru cara lama (teks/ikon gerigi/hamburger/profil) —
         * v0.24–v0.26 tidak pernah menargetkan dock-more, itu
         * kemungkinan besar penyebab gagal di HP user. (2) Item
         * Settings di dalam menu dicocokkan per anak span/div,
         * karena teksnya membawa akhiran shortcut (mis.
         * "設定Ctrl+,"). (3) Pembacaan Usage diambil dari
         * DIALOG-nya saja ([role=dialog]/[aria-modal=true] yang
         * terlihat), dibatasi baris "Usage" sampai "Language":
         * persen mingguan dari baris sebelum "Additional tokens",
         * persen + "(... left)" token tambahan dari baris
         * sesudahnya. Klik dua cara (el.click() dulu, fallback
         * event mouse sintetis di titik tengah — WebView tidak
         * punya CDP). Tiap langkah ditunggu polling interval
         * pendek + timeout sendiri (8/6/5/10 detik, total
         * ~29 detik, masih di dalam watchdog 30 detik); kalau
         * gagal total, menu/dialog sisa ditutup dengan Escape.
         * Tetap dipertahankan: toast "Membuka Settings…",
         * watchdog 30 detik + pesan buka manual (Kotlin), scan
         * berkala + MutationObserver (throttle 2 detik), dedupe
         * bridge, dukungan "Terpakai 74%", dan "belum terbaca"
         * tanpa angka tebakan.
         */
        private const val TOKEN_JS = """
            (function() {
              if (window.__museTokenReader) return;
              window.__museTokenReader = true;
              var lastSentKey = '';
              var checkRequested = false;
              var phase = 0;
              var phaseStart = 0;
              var phaseDeadline = 0;
              var phaseClicked = false;
              var phaseRetried = false;
              var phaseEl = null;
              var burgerTried = false;
              var profileTried = false;
              var ENTRY_MS = 8000;
              var MENU_MS = 6000;
              var GENERAL_MS = 5000;
              var DIALOG_MS = 10000;
              function now() { return Date.now(); }
              function clean(s, max) {
                return String(s || '').replace(/\s+/g, ' ').trim().slice(0, max || 120);
              }
              function visible(el) {
                try {
                  if (!el.getClientRects || el.getClientRects().length === 0) return false;
                  var cs = getComputedStyle(el);
                  if (cs && cs.visibility === 'hidden') return false;
                  return true;
                } catch (e) { return false; }
              }
              function attr(el, name) {
                try { return el.getAttribute(name) || ''; } catch (e) { return ''; }
              }
              function signals(el) {
                try {
                  var parts = [
                    el.innerText || '',
                    attr(el, 'aria-label'),
                    attr(el, 'title'),
                    attr(el, 'data-testid'),
                    el.id || '',
                    (typeof el.className === 'string' ? el.className : '')
                  ];
                  return parts.join(' ').toLowerCase();
                } catch (e) { return ''; }
              }
              // Satu klik, dua cara: el.click() dulu; kalau itu lempar error,
              // kirim event mouse sintetis (mousedown + mouseup + click) di
              // titik tengah elemen. WebView Android tidak punya CDP, jadi
              // tidak ada klik koordinat asli — ini padanannya.
              function press(el, syntheticOnly) {
                if (!syntheticOnly) {
                  try { el.click(); return true; } catch (e) {}
                }
                try {
                  var r = el.getBoundingClientRect();
                  var x = r.left + r.width / 2;
                  var y = r.top + r.height / 2;
                  var opts = { bubbles: true, cancelable: true, view: window, button: 0, clientX: x, clientY: y };
                  el.dispatchEvent(new MouseEvent('mousedown', opts));
                  el.dispatchEvent(new MouseEvent('mouseup', opts));
                  el.dispatchEvent(new MouseEvent('click', opts));
                  return true;
                } catch (e) { return false; }
              }
              // Pintu masuk Settings, urutan prioritas (v0.27):
              // 1) tombol "more" di dock bawah (data-testid hatch-dock-more) —
              //    ini yang selama ini tidak pernah dicoba dan kemungkinan
              //    besar penyebab gagal di HP user;
              // 2) tombol yang aria-label-nya persis Settings / 設定 / 设置;
              // 3) tombol berteks settings/pengaturan atau ikon gerigi (cara lama).
              function findDockMore() {
                try {
                  var els = document.querySelectorAll('[data-testid="hatch-dock-more"]');
                  for (var i = 0; i < els.length; i++) {
                    if (visible(els[i])) return els[i];
                  }
                } catch (e) {}
                return null;
              }
              function findAriaSettings() {
                try {
                  var els = document.querySelectorAll('button, [role="button"]');
                  var labels = ['settings', '設定', '设置'];
                  for (var i = 0; i < els.length; i++) {
                    var el = els[i];
                    if (!visible(el)) continue;
                    var lab = attr(el, 'aria-label').trim().toLowerCase();
                    if (labels.indexOf(lab) !== -1) return el;
                  }
                } catch (e) {}
                return null;
              }
              function findTextSettings() {
                try {
                  var els = document.querySelectorAll('button, [role="button"], a, [role="menuitem"], [role="tab"]');
                  var tiers = [
                    /(^|[\s"'])(settings|pengaturan)([\s"']|$)/,
                    /(settings|pengaturan)/,
                    /(setting|gear)/
                  ];
                  for (var m = 0; m < tiers.length; m++) {
                    for (var i = 0; i < els.length; i++) {
                      var el = els[i];
                      if (!visible(el)) continue;
                      if (tiers[m].test(signals(el))) return el;
                    }
                  }
                } catch (e) {}
                return null;
              }
              function findEntryButton() {
                return findDockMore() || findAriaSettings() || findTextSettings();
              }
              // Tombol menu hamburger (v0.26) — bukti screenshot user 3 Des:
              // halaman chat punya hamburger di pojok kiri atas dan di
              // bottom-nav; Settings kemungkinan ada di balik salah satu
              // drawer/menu itu. Tombol yang sudah diklik sekali ditandai dan
              // dilewati supaya tidak diklik berulang (toggle tutup).
              function findBurger() {
                try {
                  var els = document.querySelectorAll('button, [role="button"], a, [role="menuitem"]');
                  var matchers = [
                    /(^|[\s"'])(menu|navigation|nav|sidebar|drawer|hamburger)([\s"']|$)/,
                    /(menu|navigation|sidebar|drawer|hamburger)/
                  ];
                  for (var m = 0; m < matchers.length; m++) {
                    for (var i = 0; i < els.length; i++) {
                      var el = els[i];
                      try { if (el.dataset && el.dataset.__museMenuTried) continue; } catch (e) {}
                      if (!visible(el)) continue;
                      if (!matchers[m].test(signals(el))) continue;
                      return el;
                    }
                  }
                } catch (e) {}
                return null;
              }
              // Tombol menu profil/avatar — jalur darurat kalau tombol
              // Settings tidak ketemu langsung.
              function findProfile() {
                try {
                  var els = document.querySelectorAll('button, [role="button"], a, [role="menuitem"]');
                  var tiers = [
                    /(^|[\s"'])(profile|account|akun)([\s"']|$)/,
                    /(profile|account|akun)/
                  ];
                  for (var m = 0; m < tiers.length; m++) {
                    for (var i = 0; i < els.length; i++) {
                      if (!visible(els[i])) continue;
                      if (tiers[m].test(signals(els[i]))) return els[i];
                    }
                  }
                } catch (e) {}
                return null;
              }
              // Item "Settings" di dalam menu: teksnya bisa membawa akhiran
              // shortcut (mis. "設定Ctrl+,") — jadi yang diperiksa teks elemen
              // DAN teks tiap anak span/div-nya satu per satu, bukan hanya
              // innerText utuh yang persis. Cari juga di dalam [role=menu].
              var SETTINGS_LABELS = ['settings', '設定', '设置'];
              function menuItemMatches(el) {
                var own = '';
                try { own = (el.textContent || '').trim().toLowerCase(); } catch (e) {}
                if (SETTINGS_LABELS.indexOf(own) !== -1) return true;
                try {
                  var kids = el.querySelectorAll('span, div');
                  for (var i = 0; i < kids.length; i++) {
                    var t = (kids[i].textContent || '').trim().toLowerCase();
                    if (SETTINGS_LABELS.indexOf(t) !== -1) return true;
                  }
                } catch (e) {}
                return false;
              }
              function findMenuSettings() {
                try {
                  var items = document.querySelectorAll('[role="menuitem"]');
                  for (var i = 0; i < items.length; i++) {
                    if (visible(items[i]) && menuItemMatches(items[i])) return items[i];
                  }
                  var inner = document.querySelectorAll('[role="menu"] button, [role="menu"] span, [role="menu"] div');
                  for (var j = 0; j < inner.length; j++) {
                    if (visible(inner[j]) && menuItemMatches(inner[j])) return inner[j];
                  }
                } catch (e) {}
                return null;
              }
              function findGeneralTab() {
                try {
                  var els = document.querySelectorAll('button, [role="button"], a, [role="tab"], [role="menuitem"]');
                  var tiers = [
                    /(^|[\s"'])(general|umum)([\s"']|$)/,
                    /(general|umum)/
                  ];
                  for (var m = 0; m < tiers.length; m++) {
                    for (var i = 0; i < els.length; i++) {
                      if (!visible(els[i])) continue;
                      if (tiers[m].test(signals(els[i]))) return els[i];
                    }
                  }
                } catch (e) {}
                return null;
              }
              // Dialog Settings yang sedang terlihat — SATU-SATUNYA sumber
              // bacaan Usage (v0.27). Dulu scan membaca seluruh body, jadi
              // teks chat biasa bisa ikut terbaca; sekarang hanya isi dialog.
              function findDialog() {
                try {
                  var ds = document.querySelectorAll('[role="dialog"], [aria-modal="true"]');
                  for (var i = 0; i < ds.length; i++) {
                    if (visible(ds[i])) return ds[i];
                  }
                } catch (e) {}
                return null;
              }
              function dialogText() {
                var d = findDialog();
                if (!d) return '';
                try { return d.innerText || d.textContent || ''; } catch (e) { return ''; }
              }
              function toPct(s) {
                var v = parseFloat(s);
                if (isNaN(v) || v < 0 || v > 100) return null;
                return v;
              }
              function usedPctOf(line) {
                var m = line.match(/(\d{1,3}(?:\.\d+)?)\s*%\s*(used|terpakai|digunakan)\b/i);
                if (m) return toPct(m[1]);
                m = line.match(/(used|terpakai|digunakan)[^\d]{0,20}(\d{1,3}(?:\.\d+)?)\s*%/i);
                if (m) return toPct(m[2]);
                return null;
              }
              function remPctOf(line) {
                var m = line.match(/(\d{1,3}(?:\.\d+)?)\s*%\s*(sisa|remaining|tersisa|left|remains)\b/i);
                if (m) return toPct(m[1]);
                m = line.match(/(sisa|remaining|tersisa|left|remains)[^\d]{0,20}(\d{1,3}(?:\.\d+)?)\s*%/i);
                if (m) return toPct(m[2]);
                return null;
              }
              // Parse teks dialog Usage, dibatasi dari baris "Usage" sampai
              // baris "Language" supaya teks akun/profil di luar bagian itu
              // tidak ikut terbaca. Persen mingguan diambil dari baris SEBELUM
              // "Additional tokens"; persen + "(... left)" token tambahan dari
              // baris SESUDAHNYA. Dukung urutan Indonesia ("Terpakai 74%").
              function parseDialogText(text) {
                var raw = String(text || '');
                if (!/usage|pemakaian|penggunaan/i.test(raw)) return null;
                var lines = [];
                var parts = raw.split('\n');
                for (var i = 0; i < parts.length; i++) {
                  var ln = parts[i].replace(/\s+/g, ' ').trim();
                  if (ln) lines.push(ln);
                }
                var start = 0;
                for (var s = 0; s < lines.length; s++) {
                  var l = lines[s].toLowerCase();
                  if (l === 'usage' || l === 'pemakaian' || l === 'penggunaan') { start = s + 1; break; }
                }
                var end = lines.length;
                for (var e = start; e < lines.length; e++) {
                  var l2 = lines[e].toLowerCase();
                  if (l2 === 'language' || l2 === 'bahasa' || l2 === '语言' || l2 === '語言') { end = e; break; }
                }
                var seg = lines.slice(start, end);
                if (seg.length === 0) return null;
                var joined = seg.join('\n');
                if (!/token|remaining|sisa|left|used|terpakai|digunakan|kuota|unlimited/i.test(joined)) return null;
                var plan = '';
                for (var p = 0; p < seg.length; p++) {
                  var pm = seg[p].match(/^(free|power|maximum)\s+plan$/i);
                  if (pm) { plan = pm[1].charAt(0).toUpperCase() + pm[1].slice(1).toLowerCase(); break; }
                }
                var unlimited = /unlimited/i.test(joined);
                var resetText = '';
                var rm = joined.match(/weekly\s+limit\s+resets?\s*(?:on|in|at)?\s*([^\n]{1,60})/i) ||
                  joined.match(/batas\s+mingguan[^\n]*?(?:direset|reset)[^\n]*?(?:pada|tanggal)?\s*:?\s*([^\n]{1,60})/i) ||
                  joined.match(/resets?\s*(?:on|in|at)?\s*([^\n]{1,60})/i) ||
                  joined.match(/reset\s*(?:pada|tanggal)?\s*:?\s*([^\n]{1,60})/i);
                if (rm) {
                  var r = clean(rm[1] || rm[0], 60).replace(/^(on|in|at|pada|tanggal)\s+/i, '');
                  r = r.split(/\.|Additional|Token tambahan|Upgrade|Language|Bahasa|Appearance/i)[0].trim();
                  if (r) resetText = 'Reset ' + r;
                }
                var extraAt = seg.length;
                for (var a = 0; a < seg.length; a++) {
                  if (/^(additional|extra)\s+tokens/i.test(seg[a]) || /^token\s+tambahan/i.test(seg[a])) { extraAt = a; break; }
                }
                var usedPct = null;
                var remainingPct = null;
                for (var w = 0; w < extraAt; w++) {
                  var u = usedPctOf(seg[w]);
                  if (u !== null) { usedPct = u; break; }
                  var rr = remPctOf(seg[w]);
                  if (rr !== null) { remainingPct = rr; break; }
                }
                if (remainingPct === null && usedPct !== null) remainingPct = 100 - usedPct;
                if (usedPct === null && remainingPct !== null) usedPct = 100 - remainingPct;
                var extraUsed = null;
                var extraLeft = '';
                for (var x = extraAt; x < seg.length; x++) {
                  var eu = usedPctOf(seg[x]);
                  if (eu !== null) {
                    extraUsed = eu;
                    var lm = seg[x].match(/\(([^)]+)\)/);
                    if (lm) extraLeft = clean(lm[1], 60);
                    break;
                  }
                }
                if (!unlimited && remainingPct === null) return null;
                var additionalText = '';
                if (extraAt < seg.length) {
                  additionalText = clean(seg.slice(extraAt, extraAt + 3).join(' '), 140)
                    .split(/Never expires|Upgrade|Language|Bahasa|Appearance/i)[0].trim();
                  if (extraLeft && additionalText.indexOf(extraLeft) === -1) {
                    additionalText = (additionalText + ' (' + extraLeft + ')').trim();
                  }
                }
                return {
                  remainingPct: remainingPct,
                  usedPct: usedPct,
                  plan: plan,
                  resetText: resetText,
                  additionalText: additionalText,
                  extraUsedPct: extraUsed,
                  unlimited: !!unlimited
                };
              }
              window.__museTokenExtract = parseDialogText;
              function scan() {
                try {
                  var txt = dialogText();
                  if (!txt) return false;
                  var data = parseDialogText(txt);
                  if (!data) return false;
                  var key = JSON.stringify([
                    data.remainingPct, data.usedPct, data.resetText,
                    data.additionalText, data.unlimited, data.plan
                  ]);
                  if (key === lastSentKey) return true;
                  lastSentKey = key;
                  var remaining = data.remainingPct;
                  if (remaining === null && data.unlimited) remaining = 100;
                  if (remaining !== null) remaining = Math.round(remaining);
                  var extra = data.additionalText || '';
                  if (data.plan) extra = extra ? data.plan + ' plan \u2022 ' + extra : data.plan + ' plan';
                  if (data.unlimited) extra = extra ? 'Tanpa batas \u2022 ' + extra : 'Tanpa batas';
                  try {
                    window.MuseTokenBridge.onTokenFound(remaining, data.resetText, extra, true);
                  } catch (e) {}
                  return true;
                } catch (e) {
                  return false;
                }
              }
              // Gagal total: tutup sisa menu/dialog dengan Escape supaya UI
              // tidak nyangkut setengah terbuka (menu drawer / dialog Settings
              // ketinggalan buka di layar chat).
              function dismissUi() {
                try {
                  for (var round = 0; round < 2; round++) {
                    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true, cancelable: true }));
                    document.dispatchEvent(new KeyboardEvent('keyup', { key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true, cancelable: true }));
                  }
                } catch (e) {}
              }
              function setPhase(p, timeoutMs) {
                phase = p;
                phaseStart = now();
                phaseDeadline = phaseStart + timeoutMs;
                phaseClicked = false;
                phaseRetried = false;
                phaseEl = null;
              }
              // Mesin fase (v0.27): tiap langkah ditunggu dengan polling
              // interval pendek + timeout sendiri, bukan hitungan tick kaku.
              // 0 = cari + klik pintu masuk Settings (8 detik)
              // 1 = cari + klik item Settings di menu (6 detik)
              // 2 = cari + klik tab General/Umum (5 detik)
              // 3 = tunggu dialog Usage terbaca (10 detik)
              // Total terburuk ~29 detik — masih di dalam watchdog 30 detik.
              function step() {
                if (!checkRequested) return;
                var t = now();
                if (phase === 0) {
                  var entry = findEntryButton();
                  if (entry) {
                    if (!phaseClicked) {
                      phaseClicked = true;
                      phaseEl = entry;
                      press(entry, false);
                      return;
                    }
                    if (findMenuSettings() || findDialog() || findGeneralTab()) {
                      setPhase(1, MENU_MS);
                      return;
                    }
                    if (t >= phaseDeadline) {
                      if (!phaseRetried && phaseEl) {
                        phaseRetried = true;
                        press(phaseEl, true);
                        phaseDeadline = t + 2000;
                        return;
                      }
                      setPhase(1, MENU_MS);
                    }
                    return;
                  }
                  if (!burgerTried && t - phaseStart > 3000) {
                    var burger = findBurger();
                    if (burger) {
                      burgerTried = true;
                      try { burger.dataset.__museMenuTried = '1'; } catch (e) {}
                      press(burger, false);
                      return;
                    }
                  }
                  if (!profileTried && t - phaseStart > 5000) {
                    var prof = findProfile();
                    if (prof) {
                      profileTried = true;
                      press(prof, false);
                      return;
                    }
                  }
                  if (t >= phaseDeadline) {
                    checkRequested = false;
                    dismissUi();
                  }
                  return;
                }
                if (phase === 1) {
                  var item = findMenuSettings();
                  if (item) {
                    press(item, false);
                    setPhase(2, GENERAL_MS);
                    return;
                  }
                  if (findDialog() || findGeneralTab()) {
                    setPhase(2, GENERAL_MS);
                    return;
                  }
                  if (t >= phaseDeadline) setPhase(2, GENERAL_MS);
                  return;
                }
                if (phase === 2) {
                  var tab = findGeneralTab();
                  if (tab) {
                    press(tab, false);
                    setPhase(3, DIALOG_MS);
                    return;
                  }
                  if (t >= phaseDeadline) setPhase(3, DIALOG_MS);
                  return;
                }
                if (t >= phaseDeadline) {
                  checkRequested = false;
                  dismissUi();
                }
              }
              function tick() {
                if (scan()) {
                  checkRequested = false;
                  return;
                }
                if (checkRequested) step();
              }
              window.__museRequestTokenCheck = function() {
                checkRequested = true;
                burgerTried = false;
                profileTried = false;
                setPhase(0, ENTRY_MS);
                tick();
              };
              setInterval(tick, 400);
              var lastObserverRun = 0;
              try {
                new MutationObserver(function() {
                  var n = Date.now();
                  if (n - lastObserverRun < 2000) return;
                  lastObserverRun = n;
                  scan();
                }).observe(document.body, { childList: true, subtree: true, characterData: true });
              } catch (e) {}
            })();
        """
        private const val PREFS_SWITCH_POS = "switch_button_pos"
        private const val KEY_POS_X_FRAC = "x_frac"
        private const val KEY_POS_Y_FRAC = "y_frac"

        /**
         * Enter di keyboard = baris baru (bukan kirim pesan).
         * v0.11–v0.13 Enter malah mengirim pesan; atas permintaan
         * user (2 Des) Enter dikembalikan ke perilaku normal:
         * pindah baris. Pesan dikirim lewat tombol kirim di layar.
         *
         * muse.ai versi web memang mengirim pesan pakai Enter, jadi
         * script ini menangkap Enter polos di kolom ketik (capture
         * phase, sebelum handler halaman) lalu menyisipkan newline
         * di posisi kursor. Dibatasi ke textarea + contenteditable
         * (kolom chat) supaya Enter di kolom lain (misal kolom cari)
         * tidak ikut diubah. Shift+Enter juga tetap newline
         * (perilaku bawaan). Best-effort: struktur halaman muse.ai
         * tidak didokumentasikan.
         */
        private const val ENTER_NEWLINE_JS = """
            (function() {
              if (window.__museEnterNewline) return;
              window.__museEnterNewline = true;
              function isComposer(el) {
                if (!el) return false;
                var tag = (el.tagName || '').toLowerCase();
                if (tag === 'textarea') return true;
                if (el.isContentEditable) return true;
                return false;
              }
              function insertNewline(el) {
                try {
                  if (document.execCommand('insertText', false, '\n')) return;
                } catch (e) {}
                if (typeof el.selectionStart === 'number') {
                  var s = el.selectionStart, e2 = el.selectionEnd;
                  el.setRangeText('\n', s, e2, 'end');
                  el.dispatchEvent(new Event('input', {bubbles:true}));
                }
              }
              document.addEventListener('keydown', function(e) {
                if (e.key !== 'Enter' || e.shiftKey || e.ctrlKey || e.metaKey || e.altKey) return;
                if (!isComposer(e.target)) return;
                e.preventDefault();
                e.stopPropagation();
                insertNewline(e.target);
              }, true);
            })();
        """

        /**
         * Notifikasi "Muse selesai menjawab" (v0.14, diperkuat v0.16,
         * ditulis ulang v0.17).
         *
         * Pelajaran dari v0.15/v0.16: dua-duanya gagal total di HP user
         * (notif live tidak pernah muncul) padahal izin nyala dan JS
         * injeksi jalan (Enter jadi baris baru terbukti). Penyebabnya:
         * deteksi lama menebak-nebak struktur DOM muse.ai — selector
         * tombol Stop dan selector balasan asisten — dan ternyata
         * keduanya tidak cocok dengan halaman aslinya.
         *
         * v0.17 tidak lagi menebak DOM. Sinyal utamanya adalah
         * pertumbuhan teks halaman itu sendiri (tidak peduli elemen
         * apa): saat Muse menjawab, teks di <main> (atau body) tumbuh
         * terus; saat berhenti tumbuh ~3 detik (2x cek 1,5 detik),
         * jawaban dianggap selesai. Teks harus tumbuh >20 karakter
         * di 2 cek berurutan baru dianggap streaming (supaya render
         * malas / perubahan kecil tidak dikira balasan baru). Cek
         * pertama cuma mencatat panjang teks awal. Tombol Stop tetap
         * dipakai sebagai sinyal tambahan (selector lebar v0.16):
         * kalau tombol Stop pernah terlihat lalu hilang, notif
         * langsung dikirim tanpa menunggu stabilisasi.
         *
         * Pengawasnya MutationObserver di body (dibatasi max 1x per
         * 500 ms supaya innerText tidak dihitung tiap mutasi) +
         * pengecekan ulang tiap 1,5 detik. Cuplikan notif tetap dari
         * selector balasan asisten; kalau tidak ketemu, aplikasi
         * menampilkan "Muse selesai menjawab".
         */
        private const val NOTIFY_JS = """
            (function() {
              if (window.__museNotifyBridge) return;
              window.__museNotifyBridge = true;
              var generating = false;
              var stopSeen = false;
              var lastLen = 0;
              var stableChecks = 0;
              var growthChecks = 0;
              var initialized = false;
              var lastRun = 0;
              var startedNotified = false;
              function notifyStarted() {
                if (startedNotified) return;
                startedNotified = true;
                try { window.MuseNotifyBridge.onReplyStarted(); } catch (e) {}
              }
              function rootEl() {
                try { return document.querySelector('main') || document.body; }
                catch (e) { return document.body; }
              }
              function rootTextLen() {
                try {
                  var r = rootEl();
                  var t = r ? (r.innerText || '') : '';
                  return t.length;
                } catch (e) { return 0; }
              }
              function stopPresent() {
                var sels = [
                  '[aria-label*="Stop" i]',
                  '[aria-label*="Berhenti" i]',
                  '[aria-label*="Hentikan" i]',
                  '[title*="Stop" i]',
                  '[title*="Berhenti" i]',
                  '[title*="Hentikan" i]'
                ];
                for (var i = 0; i < sels.length; i++) {
                  try { if (document.querySelector(sels[i])) return true; } catch (e) {}
                }
                var els = document.querySelectorAll('button, [role="button"]');
                for (var j = 0; j < els.length; j++) {
                  var t = (els[j].innerText || '').trim().toLowerCase();
                  if (t === 'stop' || t === 'berhenti' || t === 'hentikan' ||
                      t === 'stop generating' || t === 'batalkan') return true;
                }
                return false;
              }
              function lastReplyText() {
                var sels = [
                  '[data-message-author-role="assistant"]',
                  '[data-role="assistant"]',
                  '[class*="assistant"]'
                ];
                for (var i = 0; i < sels.length; i++) {
                  var els = document.querySelectorAll(sels[i]);
                  for (var j = els.length - 1; j >= 0; j--) {
                    var t = (els[j].innerText || '').replace(/\s+/g, ' ').trim();
                    if (t.length > 10) return t;
                  }
                }
                return '';
              }
              function finish() {
                generating = false;
                stopSeen = false;
                stableChecks = 0;
                growthChecks = 0;
                lastLen = 0;
                startedNotified = false;
                try { window.MuseNotifyBridge.onReplyFinished(lastReplyText().slice(0, 140)); } catch (e) {}
              }
              function check() {
                var stop = stopPresent();
                var len = rootTextLen();
                if (!initialized) {
                  initialized = true;
                  lastLen = len;
                  if (stop) { stopSeen = true; generating = true; }
                  return;
                }
                if (stop) {
                  stopSeen = true;
                  generating = true;
                  stableChecks = 0;
                  growthChecks = 0;
                  lastLen = len;
                  notifyStarted();
                  return;
                }
                if (generating && stopSeen) { finish(); return; }
                var growth = len - lastLen;
                if (growth > 0) {
                  lastLen = len;
                  stableChecks = 0;
                  if (growth > 20) {
                    growthChecks++;
                    if (growthChecks >= 2) {
                      generating = true;
                      notifyStarted();
                    }
                  }
                  return;
                }
                if (growth < 0) { lastLen = len; stableChecks = 0; return; }
                if (generating) {
                  stableChecks++;
                  if (stableChecks >= 2) finish();
                } else {
                  growthChecks = 0;
                }
              }
              function checkThrottled() {
                var now = Date.now();
                if (now - lastRun < 500) return;
                lastRun = now;
                check();
              }
              new MutationObserver(checkThrottled).observe(document.body, {
                childList: true, subtree: true, characterData: true
              });
              setInterval(check, 1500);
            })();
        """

        /**
         * Download file APAPUN dari halaman web, termasuk yang
         * DownloadManager tidak bisa ambil:
         *
         * - Link blob: (dipakai chat untuk lampiran, termasuk APK yang
         *   dikirim di chat): ditangkap saat diklik, isinya diambil
         *   lewat fetch lalu dikirim ke aplikasi sebagai base64.
         * - Link dengan atribut download juga dicatat namanya supaya
         *   fallback DownloadListener tahu nama file aslinya.
         *
         * Link http/https biasa TIDAK disentuh script ini — tetap
         * lewat DownloadManager (lebih hemat memori untuk file besar).
         * Batasan: isi file lewat bridge (base64) — file yang sangat
         * besar (ratusan MB) bisa lambat; link blob: yang sudah
         * dicabut halamannya sebelum fetch jalan juga gagal.
         */
        private const val DOWNLOAD_BRIDGE_JS = """
            (function() {
              if (window.__museDownloadBridge) return;
              window.__museDownloadBridge = true;
              document.addEventListener('click', function(e) {
                var a = e.target && e.target.closest ? e.target.closest('a') : null;
                if (a) {
                  window.__lastAnchor = {
                    href: a.getAttribute('href') || '',
                    download: a.getAttribute('download') || ''
                  };
                }
              }, true);
              document.addEventListener('click', function(e) {
                var a = e.target && e.target.closest ? e.target.closest('a') : null;
                if (!a) return;
                var href = a.getAttribute('href') || '';
                if (href.indexOf('blob:') !== 0) return;
                e.preventDefault();
                e.stopPropagation();
                var filename = a.getAttribute('download') || 'download';
                window.__museFetchAndSend(href, filename);
              }, true);
              window.__museFetchAndSend = function(url, filename) {
                fetch(url, { credentials: 'include' }).then(function(r) {
                  if (!r.ok) throw new Error('HTTP ' + r.status);
                  return r.blob();
                }).then(function(blob) {
                  var reader = new FileReader();
                  reader.onloadend = function() {
                    var base64 = String(reader.result || '').split(',')[1] || '';
                    window.MuseDownloadBridge.onFileData(
                      base64, filename, blob.type || 'application/octet-stream');
                  };
                  reader.onerror = function() {
                    window.MuseDownloadBridge.onFileError('gagal membaca file');
                  };
                  reader.readAsDataURL(blob);
                }).catch(function(err) {
                  window.MuseDownloadBridge.onFileError(
                    String(err && err.message || err));
                });
              };
            })();
        """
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
