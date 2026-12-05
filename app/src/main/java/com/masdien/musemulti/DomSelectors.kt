package com.masdien.musemulti

/**
 * Kontrak DOM muse.ai — SATU file (Fase 5, IMPLEMENTATION_SPEC.md 4).
 *
 * SEMUA selector halaman muse.ai tinggal di sini. Kalau muse.ai
 * mengubah tampilan, yang diperbaiki cukup file ini (selector di
 * bawah), bukan mencari-cari string JS yang tersebar.
 *
 * SEND_MESSAGE_JS dan NOTIFY_JS TIDAK ditulis ulang sebagai string
 * mentah: keduanya DIBANGUN dari daftar selector di bawah lewat
 * jsArray(), jadi JS yang di-inject selalu memakai selector yang
 * sama dengan yang tertulis di sini. Hasil bangunannya sudah
 * diverifikasi byte-identik dengan string Fase 1/2 yang teruji
 * (cek lewat simulasi builder + node --check saat persiapan).
 *
 * REPLY_TEXT_JS (baru, Fase 3): mengambil teks balasan terakhir
 * Muse secara utuh (JSON.stringify) untuk disimpan sebagai pesan
 * agent di room. Logika pencariannya sama dengan lastReplyText di
 * NOTIFY_JS (selector yang sama, ambil elemen terakhir yang
 * teksnya > 10 karakter).
 *
 * Fallback (spec §4): kalau selector tidak ketemu, pemanggil
 * (MuseActivity) retry sampai 5x tiap 1,5 detik mengikuti pola
 * Fase 1 yang sudah terverifikasi, lalu agent ditandai "butuh cek
 * manual" — JANGAN diam-diam gagal. Angka 2x di spec diganti 5x
 * karena pola 5x sudah terbukti di Fase 1; yang dipegang adalah
 * perilaku menandai gagalnya, bukan angka retrynya.
 */
object DomSelectors {

    /** Kolom ketik chat (dipakai SEND_MESSAGE_JS). */
    val COMPOSER_SELECTORS = listOf("textarea", "[contenteditable=\"true\"]", "[data-testid*=\"composer\" i]", "[data-testid*=\"chat-input\" i]", "[placeholder*=\"tanya\" i]", "[placeholder*=\"ask\" i]", "[placeholder*=\"message\" i]")
    /** Tombol kirim chat (dipakai SEND_MESSAGE_JS). */
    val SEND_BUTTON_SELECTORS = listOf("[aria-label*=\"kirim\" i]", "[aria-label*=\"send\" i]", "[data-testid*=\"send\" i]", "[title*=\"kirim\" i]", "[title*=\"send\" i]")
    /** Tombol Stop / berhenti menghasilkan (dipakai NOTIFY_JS). */
    val STOP_SELECTORS = listOf("[aria-label*=\"Stop\" i]", "[aria-label*=\"Berhenti\" i]", "[aria-label*=\"Hentikan\" i]", "[title*=\"Stop\" i]", "[title*=\"Berhenti\" i]", "[title*=\"Hentikan\" i]")
    /** Pesan balasan assistant terakhir (dipakai NOTIFY_JS + REPLY_TEXT_JS). */
    val ASSISTANT_MESSAGE_SELECTORS = listOf("[data-message-author-role=\"assistant\"]", "[data-role=\"assistant\"]", "[class*=\"assistant\"]")

    /**
     * Bentuk literal array JS dari daftar selector, dengan indentasi
     * yang sama seperti string Fase 1/2 (item 18 spasi, tutup 16
     * spasi), supaya hasil bangunan byte-identik dengan aslinya.
     */
    private fun jsArray(items: List<String>): String {
        val pad = " ".repeat(18)
        val close = " ".repeat(16)
        return "[\n" + items.joinToString(",\n") { "$pad'$it'" } + "\n$close]"
    }

    /**
     * Pengirim pesan chat (Fase 1). Dibangun dari COMPOSER_SELECTORS
     * + SEND_BUTTON_SELECTORS. Logika kirim TIDAK diubah dari Fase 1:
     * cari kolom ketik (yang terlihat + tidak disabled/readOnly),
     * isi teks (setter native + event input), lalu klik tombol kirim.
     * Mengembalikan "sent" / "no-composer" / "no-send-button" /
     * "error:...". Enter TIDAK dipakai untuk mengirim (ENTER_NEWLINE_JS
     * mengubah Enter jadi baris baru).
     */
    fun buildSendMessageJs(): String = """
            (function() {
              if (window.__museSendChatMessage) return;
              function findComposer() {
                var sels = ${jsArray(COMPOSER_SELECTORS)};
                for (var i = 0; i < sels.length; i++) {
                  try {
                    var els = document.querySelectorAll(sels[i]);
                    for (var j = 0; j < els.length; j++) {
                      var el = els[j];
                      if (!el.getClientRects || el.getClientRects().length === 0) continue;
                      if (el.disabled || el.readOnly) continue;
                      return el;
                    }
                  } catch (e) {}
                }
                return null;
              }
              function setComposerText(el, text) {
                try {
                  el.focus();
                  var tag = (el.tagName || '').toLowerCase();
                  if (tag === 'textarea') {
                    var setter = Object.getOwnPropertyDescriptor(
                      window.HTMLTextAreaElement.prototype, 'value').set;
                    setter.call(el, text);
                    el.dispatchEvent(new Event('input', {bubbles:true}));
                  } else if (el.isContentEditable) {
                    if (document.execCommand('insertText', false, text)) return true;
                    el.textContent = text;
                    el.dispatchEvent(new Event('input', {bubbles:true}));
                  } else {
                    el.value = text;
                    el.dispatchEvent(new Event('input', {bubbles:true}));
                  }
                  return true;
                } catch (e) { return false; }
              }
              function findSendButton() {
                var sels = ${jsArray(SEND_BUTTON_SELECTORS)};
                for (var i = 0; i < sels.length; i++) {
                  try {
                    var el = document.querySelector(sels[i]);
                    if (el && !el.disabled) return el;
                  } catch (e) {}
                }
                var btns = document.querySelectorAll('button, [role="button"]');
                for (var j = 0; j < btns.length; j++) {
                  var t = (btns[j].getAttribute('aria-label') || btns[j].innerText || '').trim().toLowerCase();
                  if (t === 'kirim' || t === 'send' || t.indexOf('kirim pesan') === 0) return btns[j];
                }
                return null;
              }
              window.__museSendChatMessage = function(text) {
                try {
                  var composer = findComposer();
                  if (!composer) return 'no-composer';
                  if (!setComposerText(composer, text)) return 'error-set-text';
                  var btn = findSendButton();
                  if (!btn) return 'no-send-button';
                  btn.click();
                  return 'sent';
                } catch (e) {
                  return 'error:' + String(e && e.message || e);
                }
              };
            })();
        """

    /** Sama dengan string Fase 1/2 — JANGAN ubah isinya langsung, ubah selector di atas. */
    val SEND_MESSAGE_JS: String get() = buildSendMessageJs()

    /**
     * Pengawas jawaban Muse (v0.19+). Dibangun dari STOP_SELECTORS +
     * ASSISTANT_MESSAGE_SELECTORS. Logika TIDAK diubah dari Fase 2:
     * MutationObserver (throttle 500 ms) + interval 1,5 detik;
     * tombol Stop muncul = mulai menjawab (onReplyStarted), tombol
     * Stop hilang / teks stabil = selesai (onReplyFinished dengan
     * cuplikan 140 karakter untuk notifikasi).
     */
    fun buildNotifyJs(): String = """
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
                var sels = ${jsArray(STOP_SELECTORS)};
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
                var sels = ${jsArray(ASSISTANT_MESSAGE_SELECTORS)};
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

    /** Sama dengan string Fase 2 — JANGAN ubah isinya langsung, ubah selector di atas. */
    val NOTIFY_JS: String get() = buildNotifyJs()

    /**
     * Ambil teks balasan terakhir Muse secara utuh (Fase 3).
     * Dipanggil lewat evaluateJavascript saat onReplyFinished:
     * hasilnya JSON string (atau '""' kalau tidak ada), didekode
     * di Kotlin. Dibatasi 8000 karakter di JS; RoomStore memotong
     * lagi ke 4000 karakter untuk tampilan, teks utuh untuk loop
     * disimpan terpisah sebagai handoff.
     */
    fun buildReplyTextJs(): String = """
            (function() {
              function lastAssistantText() {
                var sels = ${jsArray(ASSISTANT_MESSAGE_SELECTORS)};
                for (var i = 0; i < sels.length; i++) {
                  var els = document.querySelectorAll(sels[i]);
                  for (var j = els.length - 1; j >= 0; j--) {
                    var t = (els[j].innerText || '').replace(/\s+/g, ' ').trim();
                    if (t.length > 10) return t;
                  }
                }
                return '';
              }
              try { return JSON.stringify(lastAssistantText().slice(0, 8000)); } catch (e) { return '""'; }
            })();
        """

    /** Sama — JANGAN ubah isinya langsung, ubah selector di atas. */
    val REPLY_TEXT_JS: String get() = buildReplyTextJs()
}
