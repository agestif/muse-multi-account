package com.masdien.musemulti

import android.app.Application
import android.os.Build
import android.webkit.WebView

/**
 * Dipanggil di SETIAP proses (utama + tiap :acc_*).
 *
 * Kunci pemisah cookie: WebView.setDataDirectorySuffix() HARUS dipanggil
 * sebelum WebView pertama dibuat di proses itu, dan cuma bisa sekali
 * per proses. Karena tiap akun jalan di proses sendiri, tiap proses
 * dapat suffix sendiri -> cookie, cache, localStorage dan IndexedDB
 * kepisah di folder app_webview_<suffix>/ masing-masing.
 *
 * Proses utama (launcher) tidak punya suffix -> tidak set apa-apa dan
 * tidak pernah membuat WebView.
 */
class MuseApplication : Application() {

    override fun onCreate() {
        super.onCreate()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val suffix = suffixForProcess(Application.getProcessName())
            if (suffix != null) {
                WebView.setDataDirectorySuffix(suffix)
            }
        }
    }

    private fun suffixForProcess(processName: String?): String? = when {
        processName == null -> null
        processName.endsWith(":acc_dhy") -> "acc_dhy"
        processName.endsWith(":acc_elio") -> "acc_elio"
        processName.endsWith(":acc_myon") -> "acc_myon"
        else -> null // proses utama: jangan set suffix, jangan buat WebView
    }
}
