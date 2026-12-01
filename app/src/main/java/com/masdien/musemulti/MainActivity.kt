package com.masdien.musemulti

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

/**
 * Layar pilih akun. Jalan di proses utama — TIDAK membuat WebView.
 *
 * Switch akun = bawa Activity akun itu ke depan
 * (FLAG_ACTIVITY_REORDER_TO_FRONT) supaya prosesnya tetap hidup dan
 * session-nya kesimpen, tanpa login ulang.
 */
class MainActivity : AppCompatActivity() {

    data class Account(val label: String, val aliasClass: String)

    private val accounts = listOf(
        Account("Dhy", ".MuseDhy"),
        Account("Elio", ".MuseElio"),
        Account("Myon", ".MuseMyon"),
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
        }

        val title = TextView(this).apply {
            text = "Muse — pilih akun"
            textSize = 22f
        }
        val hint = TextView(this).apply {
            text = "Tiap akun login terpisah di prosesnya sendiri. " +
                "Login pertama kali satu-satu, termasuk 2FA kalau ada."
            textSize = 14f
        }
        layout.addView(title)
        layout.addView(hint)

        for (account in accounts) {
            val button = Button(this).apply {
                text = "Buka Muse — ${account.label}"
                setOnClickListener { openAccount(account) }
            }
            layout.addView(button)
        }

        setContentView(layout)
    }

    private fun openAccount(account: Account) {
        // Explicit intent ke activity-alias akun itu. Alias-lah yang
        // menentukan proses (:acc_dhy / :acc_elio / :acc_myon).
        val intent = Intent().apply {
            component = ComponentName(this@MainActivity, packageName + account.aliasClass)
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        startActivity(intent)
    }
}
