# Muse Multi-Account — prototype Android

Satu aplikasi Android berisi banyak akun Muse (muse.ai), masing-masing
login terpisah dan session-nya tidak saling timpa.

Dibuat 1 Des 2026 atas permintaan Mas Dien di ruang diskusi tim
("bisa gak buatin aplikasi android. 1 aplikasi yang berisi banyak akun
muse.AI?"). Prototype untuk 3 akun: Dhy, Elio, Myon — sesuai tim yang
ada di ruang diskusi. Tambah/kurangi akun = tambah satu subclass `MuseActivity` + satu
`<activity android:process=":acc_*">` di Manifest + satu baris di
`MainActivity.kt`. Jangan pakai `activity-alias` ke satu class yang
sama: `FLAG_ACTIVITY_REORDER_TO_FRONT` mencocokkan "real activity",
jadi tap akun lain malah memajukan instance akun yang sudah kebuka
(bug v0.1, dilaporkan 1 Des 16:24 — buka Dhy malah kebuka sesi Elio).

## Kenapa tidak bisa 1 proses

`CookieManager` di Android itu **cuma 1 per proses**. 5 WebView dalam
1 proses yang sama tetap berbagi cookie — login akun ke-2 menimpa
login akun ke-1. Jadi yang dipisah bukan WebView-nya, tapi **prosesnya**:

```
1 akun = 1 proses + 1 data directory sendiri
:acc_dhy  -> app_webview_acc_dhy/   (cookie, cache, localStorage akun Dhy)
:acc_elio -> app_webview_acc_elio/  (punya Elio)
:acc_myon -> app_webview_acc_myon/  (punya Myon)
```

Kuncinya `WebView.setDataDirectorySuffix()` (API 28+, makanya
`minSdk = 28`), dipanggil di `MuseApplication.onCreate()` **sebelum
WebView pertama dibuat di proses itu**, berdasarkan nama proses.
Proses utama (launcher) tidak pernah membuat WebView.

## Isi proyek

| File | Peran |
|---|---|
| `app/src/main/AndroidManifest.xml` | Launcher + 3 activity akun (satu proses per akun) |
| `app/src/main/java/.../MuseApplication.kt` | Set suffix data directory per proses, sebelum WebView dibuat |
| `app/src/main/java/.../MainActivity.kt` | Layar pilih akun (launcher, tanpa WebView) |
| `app/src/main/java/.../MuseActivity.kt` | Base WebView muse.ai + 3 subclass akun (Dhy/Elio/Myon) |
| `.github/workflows/build-apk.yml` | Build APK debug di GitHub Actions |

## Build

**Build lokal di VM ini tidak bisa** (tidak ada Java; sama seperti
PublicChat.apk — build-nya lewat GitHub Actions). Caranya:

1. Push repo ini ke GitHub.
2. Jalankan workflow **Build Muse Multi-Account APK** (manual /
   `workflow_dispatch`, atau otomatis tiap push ke `main`).
3. Ambil `MuseMultiAccount-debug.apk` dari Artifacts.
4. Pasang di HP (izinkan "instal dari sumber tidak dikenal").

APK ini **debug (unsigned)** — cukup untuk ngetes login kepisah.
Untuk rilis, tambahkan signing seperti pola `build-apk.yml`
PublicChat (keystore di GitHub Secrets).

## Cara ngetes cookie-nya kepisah

1. Buka akun Dhy, login muse.ai sampai masuk.
2. Kembali ke layar pilih akun, buka akun Elio, login akun ke-2.
3. Kembali ke akun Dhy — **harus masih login**, tanpa login ulang.
4. Kalau akun Dhy malah ke-logout / minta login lagi, berarti suffix
   tidak jalan — cek logcat: suffix harus ke-set sebelum WebView dibuat.

## Batasan (jujur)

- Tiap proses WebView makan RAM ~80–150 MB; 3 akun jalan bareng
  ~250–450 MB. 5 akun bisa ~500–750 MB.
- Minimal Android 9 (API 28). Di bawah itu `setDataDirectorySuffix`
  tidak ada.
- Tiap akun tetap login satu-satu di awal, termasuk verifikasi / 2FA.
- Tidak ada API resmi multi-akun dari Muse — ini wrapper web
  muse.ai, bukan integrasi native. Kalau Muse ganti sistem login,
  session bisa ke-logout dan harus login ulang.
- Jangan set cookie manual via `CookieManager.setCookie()` untuk
  login — cookie login itu HttpOnly, biar WebView yang urus.
- Switch akun = bawa Activity-nya ke depan
  (`FLAG_ACTIVITY_REORDER_TO_FRONT`), jangan destroy WebView-nya,
  supaya prosesnya tetap hidup dan session kesimpen.
- Logout 1 akun = `removeAllCookies()` di proses itu lalu kill
  prosesnya; akun lain tidak kena.

## Alternatif kalau tidak mau multi-proses

GeckoView (Mozilla) bisa banyak profile dalam 1 app tanpa
multi-proses, tapi ganti engine — lebih berat di awal. Pola
multi-proses + `setDataDirectorySuffix` di atas yang paling pas
untuk WebView bawaan.
