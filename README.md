# Muse Multi-Account — prototype Android

Satu aplikasi Android berisi banyak akun Muse (muse.ai), masing-masing
login terpisah dan session-nya tidak saling timpa.

Dibuat 1 Des 2026 atas permintaan Mas Dien di ruang diskusi tim
("bisa gak buatin aplikasi android. 1 aplikasi yang berisi banyak akun
muse.AI?"). **v0.9: tidak ada lagi akun bawaan — menu utama mulai
benar-benar kosong; semua akun ditambah manual dari tombol
"＋ Tambah akun Muse", sampai 10 slot. v0.10: file yang di-download
dari Muse tersimpan di folder Downloads Android** (DownloadManager,
pakai cookie sesi akun yang sedang dibuka). **v0.11: Enter di keyboard
mengirim pesan (Shift+Enter tetap newline), tombol + di chat bisa
attach file, DAN build sudah ditandatangani keystore tetap — update
tidak lagi reset sesi. v0.12: tombol switch akun bisa di-drag ke mana
saja di layar (tap tetap buka menu, posisi tersimpan). v0.13: download
file APAPUN — link blob: (lampiran chat) + data: ikut bisa, lewat
JS bridge ke folder Downloads.** 3 slot pertama (Dhy/Elio/Myon) memakai suffix lama supaya sesi yang sudah login tidak hilang;
slot 4–10 untuk akun baru. **v0.4: tombol switch pindah ke pojok
kanan atas. v0.5: menu utama dipercantik (kartu + avatar huruf) dan
tombol switch jadi pill berisi nama akun. v0.6: akun bisa dihapus dari
menu utama (tombol ×, sesi ikut terhapus). v0.7: daftar kosong tidak
seed ulang. v0.8: auto-detect nama dicabut — nama profil sepenuhnya
custom/manual (saat tambah akun / long-press kartu), tanpa
tebak-tebakan dari sesi.** Batas 10 slot itu bawaan Android: proses baru tidak bisa dibuat sambil jalan, jadi
slot harus dideklarasikan di Manifest — kalau butuh lebih, tambah slot
di `AccountRegistry.kt` + Manifest + satu subclass di `MuseActivity.kt`.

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
| `app/src/main/AndroidManifest.xml` | Launcher + 10 activity akun (satu proses per akun) |
| `app/src/main/java/.../MuseApplication.kt` | Set suffix data directory per proses, sebelum WebView dibuat |
| `app/src/main/java/.../AccountRegistry.kt` | Daftar 10 slot akun (id, nama default, class activity) |
| `app/src/main/java/.../AccountStore.kt` | Daftar akun aktif di SharedPreferences + tambah / hapus / rename akun |
| `app/src/main/java/.../MainActivity.kt` | Menu utama: kartu akun + avatar huruf + tambah, hapus & rename akun |
| `app/src/main/java/.../MuseActivity.kt` | Base WebView muse.ai + tombol pill "Nama ▾" + 10 subclass akun |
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

## Riwayat perbaikan

- **v0.2 (1 Des):** semua akun berbagi satu class `MuseActivity` +
  `FLAG_ACTIVITY_REORDER_TO_FRONT` → tap "Dhy" malah memajukan
  instance Elio. Diperbaiki dengan satu subclass activity per akun.
- **v0.7 (1 Des):** `AccountStore.load()` seed ulang 3 akun lama setiap
  kali daftar tersimpan kosong — jadi akun yang sudah dihapus balik
  lagi. Sekarang seed hanya sekali (saat key belum pernah ditulis);
  daftar kosong tetap kosong.
- **v0.8 (1 Des):** auto-detect nama akun dari sesi Muse (JS bridge
  `MuseBridge` + probe halaman) **dicabut** atas permintaan user —
  terlalu rapuh, struktur halaman muse.ai tidak didokumentasikan.
  Nama profil sepenuhnya custom/manual: diisi saat tambah akun,
  diubah lewat long-press kartu akun di menu utama. Tidak ada lagi
  kode JS bridge di aplikasi.
- **v0.9 (1 Des):** seed 3 akun bawaan (Dhy/Elio/Myon) **dihapus** —
  install baru mulai dari menu utama yang benar-benar kosong.
  Migrasi satu kali: kalau daftar tersimpan masih persis seed lama
  yang belum pernah diubah, daftar + sesi login ketiganya ikut
  dihapus (flag `seed_cleared_v09`, tidak jalan dua kali). Akun yang
  sempat di-rename atau ditambah manual tidak kena.
- **v0.10 (1 Des):** fitur download — tap link download di muse.ai
  menyimpan file ke folder Downloads Android via DownloadManager
  (notifikasi saat selesai, cookie sesi akun yang sedang dibuka ikut
  dikirim supaya file yang butuh login tetap ter-download). Izin
  tulis hanya diminta di Android 9; Android 10+ tidak butuh.
  Batasan: link `blob:` / `data:` tidak didukung DownloadManager.
- **v0.11 (1 Des):** (1) Enter di keyboard mengirim pesan
  (Shift+Enter tetap newline) via JS injection yang mengeklik tombol
  kirim — best-effort, kalau muse.ai mengubah label tombolnya perlu
  disesuaikan lagi. (2) Tombol + di chat bisa attach file via
  `WebChromeClient.onShowFileChooser` (pemilih file sistem Android,
  tanpa izin tambahan). (3) **Build beralih dari debug ke release
  signed keystore tetap** — v0.1–v0.10 memakai debug key yang dibuat
  baru tiap run CI (terbukti: sertifikat v0.9 ≠ v0.10), jadi install
  update selalu gagal dan harus uninstall + login ulang. Mulai v0.11
  semua build pakai satu keystore yang sama (GitHub Secrets
  `ANDROID_KEYSTORE_*`, backup lokal
  `~/workspace/secure/muse-multi-account-release.keystore` — jangan
  commit). **Satu kali install ulang terakhir:** karena v0.10 di HP
  ditandatangani debug key lama yang sudah hilang, update ke v0.11/v0.12
  TIDAK bisa menimpa — harus uninstall dulu (sesi ikut hilang, login
  ulang sekali), dan sesudah itu semua update berikutnya aman
  menimpa tanpa reset sesi. Catatan build: v0.11 GAGAL di CI
  (`validateSigningRelease`: storeFile di-resolve dari folder app/,
  padahal keystore ditulis di root repo — diperbaiki di v0.12 dengan
  `rootProject.file(...)`).
- **v0.12 (1 Des):** tombol switch akun bisa di-drag ke mana saja di
  layar — tap tanpa geser tetap buka menu; posisi tersimpan di
  SharedPreferences sebagai fraksi ukuran layar (tetap proporsional
  walau HP diputar). Sudah termasuk semua isi v0.11 (Enter kirim
  pesan + attach file + signing tetap); v0.11 tidak dikirim terpisah.
- **v0.13 (1 Des):** download file APAPUN. Penyebab v0.12 tidak bisa
  di-download dari dalam aplikasi: lampiran chat disajikan sebagai
  link `blob:` dan DownloadManager tidak bisa mengambil blob: —
  v0.10 cuma menampilkan toast "tidak bisa di-download". Sekarang
  ada JS bridge `MuseDownloadBridge`: klik link blob: ditangkap,
  isinya diambil lewat fetch lalu dikirim sebagai base64 dan disimpan
  ke folder Downloads (MediaStore Android 10+, file langsung di
  Android 9). Link `data:` juga disimpan langsung; link http/https
  biasa tetap lewat DownloadManager. Batasan: isi lewat bridge
  (base64) — file yang sangat besar bisa lambat; blob: yang sudah
  dicabut halamannya sebelum fetch jalan juga gagal. **APK dirilis di
  GitHub Releases:** https://github.com/sansandyy162-stack/muse-multi-account/releases/tag/v0.13
  (link download langsung, permanen — tidak perlu login GitHub).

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
