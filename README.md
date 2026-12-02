# Muse Multi-Account

Satu aplikasi Android untuk membuka banyak akun Muse (muse.ai)
sekaligus — tiap akun login sendiri-sendiri, dan loginnya tidak
saling menimpa.

Dibuat 1 Desember 2026, karena satu aplikasi Muse biasa cuma bisa
satu akun: begitu login akun kedua, akun pertama ketendang. Aplikasi
ini menyelesaikan masalah itu.

## Download

Ambil APK terbaru di halaman Releases:

**[Halaman Releases](https://github.com/sansandyy162-stack/muse-multi-account/releases)**

Versi terbaru saat ini **v0.20**, link langsung:

**[Download v0.20](https://github.com/sansandyy162-stack/muse-multi-account/releases/download/v0.20/MuseMultiAccount-v0.20.apk)**

Cara pasang:

1. Buka link di atas dari Chrome di HP.
2. Kalau HP minta izin "instal dari sumber tidak dikenal", izinkan.
3. Pasang seperti aplikasi biasa.

Syarat: Android 9 ke atas. Ukuran APK sekitar 6 MB.

## Fitur

- **Banyak akun, login terpisah.** Tiap akun punya tempat simpan
  sendiri, jadi cookie akun satu tidak menimpa akun lain.
- **Menu utama mulai kosong.** Tidak ada akun bawaan — semua akun
  ditambah sendiri.
- **Tambah akun sampai 10.** Ketuk "＋ Tambah akun Muse", ketik
  nama, lalu login seperti biasa di halaman Muse.
- **Nama akun bebas.** Nama ditulis sendiri saat tambah akun, dan
  bisa diubah kapan saja dengan tahan lama (long-press) kartu akun
  di menu utama.
- **Pindah akun tanpa balik ke menu.** Ada tombol nama akun di dalam
  sesi — ketuk untuk pindah ke akun lain.
- **Tombol pindah akun bisa digeser.** Tahan tombolnya lalu seret ke
  mana saja di layar. Posisi terakhir tersimpan, walau HP diputar.
- **Hapus akun dari menu utama.** Ketuk tombol × di kartu akun.
  Sesi login akun itu ikut terhapus, dan tidak bisa dibatalkan.
  Slot yang kosong bisa dipakai akun baru.
- **Enter = baris baru.** Di keyboard, Enter pindah ke baris baru,
  bukan mengirim pesan. Pesan dikirim lewat tombol kirim di layar.
- **Notifikasi saat Muse selesai menjawab.** Kalau Muse di salah
  satu akun selesai menjawab perintahmu, muncul notifikasi dengan
  nama akun itu (misal judulnya "Dhy", isinya cuplikan jawaban).
  Ketuk notifikasi untuk langsung membuka sesi akun itu.
  Sejak v0.19 notifikasi live sudah terverifikasi jalan.
- **Dashboard akun (v0.20).** Menu utama menampilkan ringkasan
  (jumlah akun, yang online, balasan hari ini, belum dibaca) dan
  satu kartu per akun: titik warna + nama + badge status (Online /
  Perlu login / AKTIF), statistik (balasan hari ini, belum dibaca,
  terakhir dibuka), dan aksi cepat (Buka, Muat ulang, Bisukan).
  Kartu diurutkan: akun aktif dulu, lalu yang ada belum dibaca,
  lalu sisanya. Status login bersifat terakhir diketahui — tidak
  ada pengecekan background. Tahan lama kartu untuk ubah nama,
  ubah warna, atau hapus akun.
- **Tombol + bisa kirim file.** Lampiran dari chat bisa di-upload
  dari HP.
- **Download file apa saja.** File dari Muse — termasuk lampiran
  chat — tersimpan ke folder Downloads di HP. Ada notifikasi kalau
  sudah selesai.
- **Update tanpa login ulang.** Mulai v0.12, update tinggal timpa
  saja, sesi yang sudah login tetap aman.

## Cara pakai

### Tambah akun

1. Di menu utama, ketuk **"＋ Tambah akun Muse"**.
2. Ketik nama akunnya (bebas, misal Dhy) lalu ketuk
   **"Tambah & buka"**.
3. Login ke Muse seperti biasa di halaman yang terbuka.
4. Ulangi untuk akun lain, sampai 10 akun.

### Pindah akun

Ketuk tombol nama akun (misal "Dhy ▾") di layar, lalu pilih akun
lain. Tidak perlu kembali ke menu utama.

### Ubah nama akun

Di menu utama, tahan lama kartu akunnya, lalu ketik nama baru dan
simpan.

### Hapus akun

Di menu utama, ketuk tombol **×** di kartu akun, lalu konfirmasi.
Akun dan sesi loginnya ikut terhapus. Tidak ada tombol undo.

### Notifikasi "Muse selesai menjawab"

Tidak perlu diatur apa-apa. Begitu Muse selesai menjawab di akun
mana pun, muncul notifikasi: judulnya nama akun (misal "Dhy"),
isinya cuplikan awal jawabannya. Kalau cuplikan tidak ketemu,
isinya "Muse selesai menjawab".

- Notifikasi cuma muncul kalau sesi akun itu **tidak sedang dibuka**
  — kalau kamu sedang melihat jawabannya langsung, tidak ada notif.
- Ketuk notifikasi untuk membuka sesi akun itu.
- Tiap akun punya notifikasinya sendiri-sendiri, jadi notif Dhy
  dan Myon tidak saling menimpa.
- Di Android 13 ke atas, aplikasi minta izin notifikasi sekali saat
  pertama dibuka. Kalau ditolak, aplikasi tetap jalan, cuma tidak
  ada notif — izinnya bisa dihidupkan lagi dari Pengaturan HP.

Jujur saja: deteksi "selesai"-nya menebak dari tombol Stop di
halaman muse.ai (tombol itu cuma ada selama Muse masih menjawab).
Kalau Muse mengubah tampilan halamannya, deteksi bisa gagal dan
notif tidak muncul. Aplikasi tetap jalan normal.

## Penting: kalau update dari v0.10 ke bawah

Versi lama (v0.1–v0.10) memakai kunci penanda yang dibuat baru
setiap kali build, jadi Android menolak update-nya. Sekali ini saja,
update dari versi lama harus **uninstall dulu, lalu pasang ulang dan
login ulang**. Sesudah pakai v0.11 ke atas, semua update berikutnya
tinggal timpa — sesi tetap aman.

## Kenapa login-nya tidak ketuker

Di Android, satu aplikasi cuma punya satu tempat simpan cookie.
Kalau dua akun dibuka dalam satu tempat, login akun kedua menimpa
yang pertama.

Aplikasi ini memisah tempat simpanannya: tiap akun jalan di
"ruangan" sendiri (proses dan folder data sendiri), jadi cookie,
cache, dan data login masing-masing akun tidak saling sentuh.
Itulah kenapa satu akun bisa tetap login walau akun lain dibuka.

## Batasan

- **Maksimal 10 akun.** Android tidak bisa menambah proses baru
  sambil jalan, jadi jumlah akun harus ditentukan dari awal. Kalau
  butuh lebih, slotnya harus ditambah di code.
- **Minimal Android 9.** Di bawah itu, fitur pemisah data WebView
  tidak tersedia.
- **Makan RAM.** Tiap akun yang terbuka makan sekitar 80–150 MB.
  Tiga akun jalan bareng sekitar 250–450 MB.
- **Ini pembungkus web muse.ai, bukan aplikasi resmi Muse.** Kalau
  Muse mengubah sistem loginnya, sesi bisa ke-logout dan harus
  login ulang.
- **Download file yang sangat besar bisa lambat.** File yang
  di-download lewat lampiran chat dikirim lewat memori dulu,
  jadi file ratusan MB bisa terasa lambat.
- **Enter kirim pesan itu best-effort.** Kalau muse.ai mengubah
  tombol kirimnya, fitur ini perlu disesuaikan lagi.
- **Notifikasi juga best-effort.** Deteksinya mengawasi tombol Stop
  di halaman muse.ai; kalau tampilan halaman berubah, notif bisa
  tidak muncul.

## Yang berubah di tiap versi

- **v0.1** — Rilis pertama: 3 akun (Dhy, Elio, Myon), login terpisah.
- **v0.2** — Perbaikan bug: ketuk akun Dhy malah membuka sesi Elio.
- **v0.3** — Ada menu pindah akun di dalam sesi + tambah akun dinamis.
- **v0.4** — Tombol pindah akun pindah ke pojok kanan atas.
- **v0.5** — Menu utama dipercantik (kartu akun + avatar huruf).
- **v0.6** — Akun bisa dihapus dari menu utama.
- **v0.7** — Akun yang sudah dihapus tidak balik lagi.
- **v0.8** — Nama akun sepenuhnya manual (tebak nama otomatis dicabut).
- **v0.9** — Tidak ada lagi akun bawaan; menu utama mulai kosong.
- **v0.10** — Download file ke folder Downloads.
- **v0.11** — Enter kirim pesan, tombol + bisa attach file, dan
  build memakai kunci penanda tetap (update tidak reset sesi).
  (Perilaku Enter dibatalkan di v0.14: Enter kembali jadi baris baru.)
- **v0.12** — Tombol pindah akun bisa di-drag ke mana saja.
- **v0.13** — Download file apa saja, termasuk lampiran chat
  (link blob: dan data:).
- **v0.14** — Notifikasi saat Muse selesai menjawab, per akun
  (judul = nama akun, isi = cuplikan jawaban, ketuk untuk membuka
  sesi akun itu). Enter di keyboard dikembalikan jadi baris baru,
  bukan kirim pesan.
- **v0.15** — Icon launcher baru: gambar logo kiriman user (ungu /
  biru / oranye + cincin). Latar icon disamakan dengan warna sudut
  gambar (#01011E) supaya menyatu; gambar foreground diinset 85%
  supaya cincinnya tidak terpotong mask lingkaran launcher.

## Buat yang mau ngoprek

Build otomatis jalan di GitHub Actions setiap push ke `main`
(workflow `Build Muse Multi-Account APK`). Hasilnya APK release
yang sudah ditandatangani.

Mau build sendiri:

1. Clone repo ini.
2. Buka di Android Studio (atau `./gradlew assembleDebug` kalau
   sudah ada Java 17 + Android SDK 35).
3. Build release butuh keystore — lihat `signingConfigs` di
   `app/build.gradle` dan Secrets `ANDROID_KEYSTORE_*` di repo.

Struktur proyek:

| File | Isinya |
|---|---|
| `app/src/main/AndroidManifest.xml` | Launcher + 10 activity akun (satu proses per akun) |
| `app/src/main/java/.../MuseApplication.kt` | Atur folder data per proses, sebelum WebView dibuat |
| `app/src/main/java/.../AccountRegistry.kt` | Daftar 10 slot akun |
| `app/src/main/java/.../AccountStore.kt` | Daftar akun aktif + tambah / hapus / ubah nama |
| `app/src/main/java/.../MainActivity.kt` | Menu utama |
| `app/src/main/java/.../MuseActivity.kt` | Layar Muse + tombol pindah akun + 10 subclass akun |
| `.github/workflows/build-apk.yml` | Build APK release di GitHub Actions |
