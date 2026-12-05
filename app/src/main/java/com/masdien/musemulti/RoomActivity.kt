package com.masdien.musemulti

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Layar roomchat (Fase 2 Ruang Muse).
 *
 * Menampilkan: roster 3 agent (Riset/Bangun/Review) dengan warna +
 * status, riwayat pesan room yang tersimpan di RoomStore, dan kolom
 * tulis pesan. Ketuk agent di roster untuk membuka sesi WebView agent
 * itu langsung (MuseActivity yang sudah ada).
 *
 * BELUM ADA dispatch di Fase 2 (IMPLEMENTATION_SPEC.md 5): pesan yang
 * dikirim Adna di room ini HANYA disimpan dan ditampilkan, belum
 * diteruskan ke agent mana pun. Balasan otomatis agent (dispatch,
 * Router, loop Builder -> Reviewer) itu Fase 3-4. Supaya tidak ada
 * kesan palsu, pesan pertama di room disertai satu catatan sistem
 * yang menjelaskan hal ini (sekali saja, RoomStore).
 *
 * Activity ini jalan di proses utama dan TIDAK membuat WebView
 * (proses utama tidak boleh membuat WebView — lihat AndroidManifest).
 * Sesi agent selalu dibuka lewat MuseActivity di prosesnya sendiri.
 */
class RoomActivity : AppCompatActivity() {

    private lateinit var rosterRow: LinearLayout
    private lateinit var messagesLayout: LinearLayout
    private lateinit var messagesScroll: ScrollView
    private lateinit var input: EditText

    /** Lebar maksimum gelembung pesan (85% lebar layar). */
    private var maxBubbleWidth: Int = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        maxBubbleWidth = (resources.displayMetrics.widthPixels * 0.85).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(context, R.color.app_background))
            setPadding(dp(20), dp(24), dp(20), dp(12))
        }

        // Header: tombol kembali + judul room + tombol hapus riwayat.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = TextView(this).apply {
            text = "‹"
            textSize = 30f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            gravity = Gravity.CENTER
            setPadding(0, 0, dp(12), 0)
            setOnClickListener { finish() }
        }
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f,
            )
        }
        val title = TextView(this).apply {
            text = RoomStore.getRoomName(this@RoomActivity)
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val subtitle = TextView(this).apply {
            text = "Roomchat · 3 agent"
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
        }
        titles.addView(title)
        titles.addView(subtitle)
        val clearButton = Button(this).apply {
            text = "Hapus riwayat"
            isAllCaps = false
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            background = ContextCompat.getDrawable(context, R.drawable.bg_action_secondary)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { showClearDialog() }
        }
        header.addView(back)
        header.addView(titles)
        header.addView(clearButton)
        root.addView(header)

        // Label roster.
        val rosterLabel = TextView(this).apply {
            text = "AGENT"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            setPadding(0, dp(20), 0, dp(10))
        }
        root.addView(rosterLabel)

        // Baris roster (diisi ulang di refresh()).
        rosterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        root.addView(
            rosterRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        // Label riwayat.
        val historyLabel = TextView(this).apply {
            text = "RIWAYAT"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            setPadding(0, dp(20), 0, dp(10))
        }
        root.addView(historyLabel)

        // Daftar pesan (diisi ulang di refresh()).
        messagesLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        messagesScroll = ScrollView(this).apply {
            addView(
                messagesLayout,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        root.addView(
            messagesScroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ),
        )

        // Chip @mention: menyisipkan "@Riset " dkk ke kolom input.
        // Di Fase 2 ini HANYA teks (belum mengarahkan pesan — routing
        // itu Fase 4). Chip tetap berguna sebagai penanda untuk siapa
        // pesan itu ditujukan saat dibaca di sesi agent.
        val chipsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, dp(8))
        }
        listOf("Riset", "Bangun", "Review").forEach { roleName ->
            val role = AgentRole.fromId(roleName.lowercase(Locale("id")))
            val chip = Button(this).apply {
                text = "@$roleName"
                isAllCaps = false
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(role?.color ?: ContextCompat.getColor(context, R.color.accent))
                background = ContextCompat.getDrawable(context, R.drawable.bg_action_secondary)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = dp(8) }
                setOnClickListener {
                    val pos = input.selectionStart.coerceAtLeast(0)
                    input.text?.insert(pos, "@$roleName ")
                    input.requestFocus()
                }
            }
            chipsRow.addView(chip)
        }
        root.addView(chipsRow)

        // Baris input: kolom tulis + tombol kirim.
        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        input = EditText(this).apply {
            hint = "Tulis pesan ke room…"
            textSize = 15f
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            background = ContextCompat.getDrawable(context, R.drawable.bg_account_card)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f,
            ).apply { marginEnd = dp(8) }
        }
        val sendButton = Button(this).apply {
            text = "Kirim"
            isAllCaps = false
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = ContextCompat.getDrawable(context, R.drawable.bg_add_button)
            setPadding(dp(18), dp(12), dp(18), dp(12))
            setOnClickListener { sendMessage() }
        }
        inputRow.addView(input)
        inputRow.addView(sendButton)
        root.addView(inputRow)

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /** Gambar ulang roster + riwayat dari RoomStore, lalu gulir ke bawah. */
    private fun refresh() {
        rosterRow.removeAllViews()
        RoomStore.getAgents(this).forEachIndexed { index, agent ->
            val cardParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f,
            ).apply {
                if (index > 0) marginStart = dp(6)
                if (index < 2) marginEnd = dp(6)
            }
            rosterRow.addView(makeAgentCard(agent), cardParams)
        }

        messagesLayout.removeAllViews()
        val messages = RoomStore.loadMessages(this)
        if (messages.isEmpty()) {
            val empty = TextView(this).apply {
                text = "Belum ada pesan. Tulis pesan pertama di bawah, " +
                    "atau ketuk agent di atas untuk membuka sesinya."
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                setPadding(dp(16), dp(24), dp(16), dp(24))
            }
            messagesLayout.addView(empty)
        } else {
            messages.forEach { msg -> messagesLayout.addView(makeMessageView(msg)) }
        }
        scrollToBottom()
    }

    private fun scrollToBottom() {
        messagesScroll.post { messagesScroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    /** Satu kartu agent di roster: lingkaran warna + nama role + akun + status. */
    private fun makeAgentCard(agent: RoomStore.RoomAgent): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = ContextCompat.getDrawable(context, R.drawable.bg_account_card)
            isClickable = true
            isFocusable = true
            setPadding(dp(8), dp(12), dp(8), dp(12))
            setOnClickListener { openAgent(agent) }
        }
        val initials = agent.role.displayName.take(2).uppercase(Locale("id"))
        val avatar = TextView(this).apply {
            text = initials
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(agent.role.color)
            }
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        }
        val roleView = TextView(this).apply {
            text = agent.role.displayName
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(6), 0, 0)
        }
        val accountView = TextView(this).apply {
            text = agent.accountName ?: "belum ada akun"
            textSize = 11f
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val (statusText, statusColor) = when (agent.status) {
            RoomStore.RoomAgentStatus.ONLINE ->
                "online" to ContextCompat.getColor(this@RoomActivity, R.color.badge_online)
            RoomStore.RoomAgentStatus.PERLU_LOGIN ->
                "perlu login" to ContextCompat.getColor(this@RoomActivity, R.color.badge_offline)
            RoomStore.RoomAgentStatus.BUTUH_CEK_MANUAL ->
                "butuh cek manual" to ContextCompat.getColor(this@RoomActivity, R.color.token_warn)
            RoomStore.RoomAgentStatus.BELUM_ADA_AKUN ->
                "belum ada akun" to ContextCompat.getColor(this@RoomActivity, R.color.badge_offline)
        }
        val statusView = TextView(this).apply {
            text = statusText
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(statusColor)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        card.addView(avatar)
        card.addView(roleView)
        card.addView(accountView)
        card.addView(statusView)
        return card
    }

    /** Satu baris pesan: user (kanan, biru), agent (kiri, kartu), sistem (tengah). */
    private fun makeMessageView(msg: RoomStore.RoomMessage): LinearLayout {
        val time = SimpleDateFormat("HH:mm", Locale("id")).format(Date(msg.timeMs))
        return when {
            msg.sender == RoomStore.SENDER_USER -> {
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.END
                    setPadding(0, dp(4), 0, dp(4))
                    val bubble = TextView(context).apply {
                        text = msg.text
                        textSize = 15f
                        setTextColor(Color.WHITE)
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(16).toFloat()
                            setColor(ContextCompat.getColor(context, R.color.accent))
                        }
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        maxWidth = maxBubbleWidth
                    }
                    addView(bubble)
                    val timeView = TextView(context).apply {
                        text = time
                        textSize = 10f
                        setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                        setPadding(0, dp(2), dp(4), 0)
                    }
                    addView(timeView)
                }
            }
            msg.sender == RoomStore.SENDER_SYSTEM -> {
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(16), dp(6), dp(16), dp(6))
                    val body = TextView(context).apply {
                        text = msg.text
                        textSize = 12f
                        setTypeface(null, Typeface.ITALIC)
                        gravity = Gravity.CENTER
                        setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                    }
                    addView(body)
                }
            }
            else -> {
                // Pesan agent: pengirim = slotId. Nama + role + warna
                // dihitung dari keadaan sekarang (lihat RoomStore).
                val agent = RoomStore.getAgents(this@RoomActivity)
                    .firstOrNull { it.slotId == msg.sender }
                val role = agent?.role
                val roleName = role?.displayName ?: "Agent"
                val roleColor = role?.color
                    ?: ContextCompat.getColor(this@RoomActivity, R.color.text_secondary)
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(4), 0, dp(4))
                }
                val initials = roleName.take(2).uppercase(Locale("id"))
                val avatar = TextView(this@RoomActivity).apply {
                    text = initials
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(roleColor)
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
                }
                val bubble = LinearLayout(this@RoomActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = ContextCompat.getDrawable(context, R.drawable.bg_account_card)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { marginStart = dp(8) }
                }
                val headerRow = LinearLayout(this@RoomActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val nameView = TextView(this@RoomActivity).apply {
                    text = roleName
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(roleColor)
                }
                val timeView = TextView(this@RoomActivity).apply {
                    text = " • $time"
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                }
                headerRow.addView(nameView)
                headerRow.addView(timeView)
                val body = TextView(this@RoomActivity).apply {
                    text = msg.text
                    textSize = 15f
                    setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                    maxWidth = maxBubbleWidth
                }
                bubble.addView(headerRow)
                bubble.addView(body)
                row.addView(avatar)
                row.addView(bubble)
                row
            }
        }
    }

    /** Kirim pesan: simpan sebagai pesan user, lalu gambar ulang. */
    private fun sendMessage() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        RoomStore.addMessage(this, RoomStore.SENDER_USER, text)
        input.setText("")
        // Catatan jujur, sekali saja: dispatch belum ada di Fase 2.
        if (!RoomStore.isDispatchNoteShown(this)) {
            RoomStore.addSystemMessage(
                this,
                "Pesan tersimpan di room. Balasan otomatis agent belum " +
                    "aktif (menyusul di Fase 3) — untuk sekarang, ketuk " +
                    "agent di atas untuk membuka sesinya dan membalas " +
                    "langsung di sana.",
            )
            RoomStore.markDispatchNoteShown(this)
        }
        refresh()
        scrollToBottom()
    }

    /** Buka sesi WebView agent itu (MuseActivity di prosesnya sendiri). */
    private fun openAgent(agent: RoomStore.RoomAgent) {
        if (!agent.hasAccount) {
            Toast.makeText(
                this,
                "Slot ${agent.role.displayName} belum ada akun — tambah dulu di dashboard",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        val slot = AccountRegistry.slotById(agent.slotId) ?: return
        val intent = Intent(this, slot.activity).apply {
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        startActivity(intent)
    }

    private fun showClearDialog() {
        AlertDialog.Builder(this)
            .setTitle("Hapus riwayat room?")
            .setMessage("Semua pesan di room ini dihapus. Agent dan akun tidak berubah.")
            .setPositiveButton("Hapus") { _, _ ->
                RoomStore.clearMessages(this)
                refresh()
                Toast.makeText(this, "Riwayat room dihapus", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }
}
