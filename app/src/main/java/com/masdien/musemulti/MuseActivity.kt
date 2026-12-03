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
            // "Cek token" dari dashboard: buka langsung layar Usage.
            // Kalau tidak ada extra itu, buka chat seperti biasa.
            loadUrl(if (intent.getBooleanExtra(EXTRA_USAGE, false)) USAGE_URL else "https://muse.ai")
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

    /** Slot akun sesi ini (dari class activity-nya). */
    private fun mySlotId(): String? =
        AccountRegistry.slots.firstOrNull { it.activity == this::class.java }?.id

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // "Muat ulang" dari kartu dashboard: activity sudah jalan
        // (REORDER_TO_FRONT), jadi muat ulang WebView-nya di sini.
        if (intent.getBooleanExtra(EXTRA_RELOAD, false) && ::webView.isInitialized) {
            webView.reload()
        }
        // "Cek token" dari kartu dashboard saat sesi sudah jalan:
        // arahkan WebView yang sama ke layar Usage (sesi/login
        // tidak disentuh, cuma pindah halaman).
        if (intent.getBooleanExtra(EXTRA_USAGE, false) && ::webView.isInitialized) {
            webView.loadUrl(USAGE_URL)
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
            if (!isUsagePage || pct < 0 || !changed) return
            val name = AccountStore.load(this@MuseActivity)
                .firstOrNull { (id, _) ->
                    AccountRegistry.slotById(id)?.activity ==
                        this@MuseActivity::class.java
                }?.second ?: "Muse"
            runOnUiThread {
                Toast.makeText(
                    this@MuseActivity,
                    "Token $name: sisa $pct%",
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
        /** Intent extra dari dashboard: muat ulang WebView akun ini. */
        const val EXTRA_RELOAD = "extra_reload"
        /** Intent extra dari dashboard: buka sesi langsung ke layar
         * Usage ("Cek token"). */
        const val EXTRA_USAGE = "extra_usage"
        /** Layar Usage muse.ai (Settings → Usage). URL best-effort:
         * kalau Muse memindahkannya, WebView tetap membuka halaman
         * settings dan TOKEN_JS memindai teks apa pun yang termuat. */
        const val USAGE_URL = "https://muse.ai/settings/usage"

        /**
         * Pembaca meter token (v0.23).
         *
         * Muse TIDAK punya API publik untuk sisa token — satu-satunya
         * sumber adalah meter pemakaian di layar Usage (Settings →
         * Usage) di dalam sesi login akun itu. Script ini memindai
         * teks halaman secara defensif: beberapa pola sekaligus
         * (baris berisi kata kunci + angka %, pola "X% remaining",
         * progressbar aria), karena struktur DOM muse.ai tidak
         * didokumentasikan dan bisa berubah kapan saja.
         *
         * Aturan main: cuma baris yang mengandung kata kunci
         * pemakaian (token/usage/remaining/sisa/kuota/pemakaian)
         * + angka % yang dihitung — isi chat biasa tidak ikut
         * terbaca. "remaining/sisa/left" = persen itu sisa;
         * "used/terpakai" = sisa dihitung 100 - terpakai.
         * Dipanggil max 1x per 5 detik (throttle) supaya tidak
         * membebani tiap load halaman. Kalau tidak ada yang cocok,
         * script diam — dashboard menampilkan "belum terbaca".
         */
        private const val TOKEN_JS = """
            (function() {
              var now = Date.now();
              if (window.__museTokenLastScan && now - window.__museTokenLastScan < 5000) return;
              window.__museTokenLastScan = now;
              var href = (location.href || '').toLowerCase();
              var isUsage = href.indexOf('usage') !== -1 || href.indexOf('settings') !== -1 || href.indexOf('token') !== -1;
              var text = '';
              try { text = document.body ? (document.body.innerText || '') : ''; } catch (e) { return; }
              if (!text) return;
              var low = text.toLowerCase();
              var hasKeyword = low.indexOf('token') !== -1 || low.indexOf('usage') !== -1 ||
                low.indexOf('remaining') !== -1 || low.indexOf('sisa') !== -1 ||
                low.indexOf('pemakaian') !== -1 || low.indexOf('kuota') !== -1;
              if (!hasKeyword && !isUsage) return;
              var remaining = -1;
              var resetText = '';
              var extraText = '';
              var lines = text.split('\n');
              var i, line, ll, m, pct, hasTokenWord;
              for (i = 0; i < lines.length; i++) {
                line = lines[i].trim();
                if (!line) continue;
                ll = line.toLowerCase();
                m = line.match(/(\d{1,3})\s*%/);
                if (!m) continue;
                pct = parseInt(m[1], 10);
                if (isNaN(pct) || pct < 0 || pct > 100) continue;
                hasTokenWord = ll.indexOf('token') !== -1 || ll.indexOf('usage') !== -1 ||
                  ll.indexOf('pemakaian') !== -1 || ll.indexOf('kuota') !== -1 ||
                  ll.indexOf('remaining') !== -1 || ll.indexOf('sisa') !== -1 ||
                  ll.indexOf('left') !== -1 || ll.indexOf('tersisa') !== -1 ||
                  ll.indexOf('used') !== -1 || ll.indexOf('terpakai') !== -1 ||
                  ll.indexOf('digunakan') !== -1;
                if (!hasTokenWord) continue;
                if (ll.indexOf('remaining') !== -1 || ll.indexOf('sisa') !== -1 ||
                    ll.indexOf('left') !== -1 || ll.indexOf('tersisa') !== -1) {
                  remaining = pct;
                } else if (ll.indexOf('used') !== -1 || ll.indexOf('terpakai') !== -1 ||
                           ll.indexOf('digunakan') !== -1) {
                  remaining = 100 - pct;
                } else if (remaining < 0) {
                  remaining = pct;
                }
              }
              if (remaining < 0) {
                var r1 = text.match(/(\d{1,3})\s*%\s*(remaining|sisa|left|tersisa)/i);
                var r2 = text.match(/(remaining|sisa|tersisa|left)[^0-9]{0,30}(\d{1,3})\s*%/i);
                var r3 = text.match(/(used|terpakai|digunakan)[^0-9]{0,30}(\d{1,3})\s*%/i);
                if (r1) remaining = parseInt(r1[1], 10);
                else if (r2) remaining = parseInt(r2[2], 10);
                else if (r3) remaining = 100 - parseInt(r3[2], 10);
              }
              if (remaining < 0) {
                var bars = document.querySelectorAll('[role="progressbar"]');
                for (var b = 0; b < bars.length; b++) {
                  var el = bars[b];
                  var label = ((el.getAttribute('aria-label') || '') + ' ' + (el.getAttribute('aria-valuetext') || '')).toLowerCase();
                  var val = parseFloat(el.getAttribute('aria-valuenow') || '');
                  var max = parseFloat(el.getAttribute('aria-valuemax') || '100');
                  if (isNaN(val) || !max) continue;
                  if (label.indexOf('remain') !== -1 || label.indexOf('sisa') !== -1) {
                    remaining = Math.round(val / max * 100);
                    break;
                  }
                  if (label.indexOf('used') !== -1 || label.indexOf('terpakai') !== -1) {
                    remaining = Math.round(100 - val / max * 100);
                    break;
                  }
                }
              }
              var j, l2, l2l;
              for (j = 0; j < lines.length; j++) {
                l2 = lines[j].trim();
                l2l = l2.toLowerCase();
                if (l2.length > 80) continue;
                if (l2l.indexOf('reset') !== -1 || l2l.indexOf('refresh') !== -1 ||
                    l2l.indexOf('berikutnya') !== -1) {
                  resetText = l2;
                  break;
                }
              }
              var k, l3, l3l;
              for (k = 0; k < lines.length; k++) {
                l3 = lines[k].trim();
                l3l = l3.toLowerCase();
                if (l3.length > 80) continue;
                if ((l3l.indexOf('additional') !== -1 || l3l.indexOf('tambahan') !== -1 ||
                     l3l.indexOf('extra') !== -1) && /\d/.test(l3)) {
                  extraText = l3;
                  break;
                }
              }
              if (remaining < 0 && !resetText && !extraText) return;
              try {
                window.MuseTokenBridge.onTokenFound(remaining, resetText, extraText, isUsage);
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
