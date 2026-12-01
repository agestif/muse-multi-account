package com.masdien.musemulti

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/**
 * Menu utama: daftar akun (dinamis, dari AccountStore) + tombol
 * tambah akun. Jalan di proses utama — TIDAK membuat WebView.
 *
 * Switch akun = bawa Activity akun itu ke depan
 * (FLAG_ACTIVITY_REORDER_TO_FRONT) supaya prosesnya tetap hidup dan
 * session-nya kesimpen, tanpa login ulang.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var layout: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
        }
        setContentView(layout)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        layout.removeAllViews()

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

        for ((slotId, name) in AccountStore.load(this)) {
            val slot = AccountRegistry.slotById(slotId) ?: continue
            val button = Button(this).apply {
                text = "Buka Muse — $name"
                setOnClickListener { openAccount(slot.activity) }
            }
            layout.addView(button)
        }

        val addButton = Button(this).apply {
            text = "＋ Tambah akun Muse"
            setOnClickListener { showAddDialog() }
        }
        layout.addView(addButton)
    }

    private fun showAddDialog() {
        val input = EditText(this).apply {
            hint = "Nama akun, mis. Akun Kerja"
        }
        AlertDialog.Builder(this)
            .setTitle("Tambah akun Muse")
            .setMessage("Akun baru dapat slot proses sendiri, loginnya tidak akan menimpa akun lain.")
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

    private fun openAccount(activity: Class<out MuseActivity>) {
        val intent = Intent(this, activity).apply {
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        startActivity(intent)
    }
}
