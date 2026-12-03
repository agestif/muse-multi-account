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

Versi terbaru saat ini **v0.26**, link langsung:

**[Download v0.26](https://github.com/sansandyy162-stack/muse-multi-account/releases/download/v0.26/MuseMultiAccount-v0.26.apk)**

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
- **Dashboard akun (v0.23).** Menu utama menampilkan 4 tile
  ringkasan (jumlah akun, yang online, balasan hari ini, belum
  dibaca) dan satu kartu per akun: titik warna + nama + badge status
  (Online / Perlu login / AKTIF), mini-stat (balasan hari ini,
  belum dibaca, terakhir dibuka), bar sisa token, dan aksi cepat
  (Buka, Bisukan, Cek token). Kartu diurutkan: akun
  aktif dulu, lalu yang ada belum dibaca, lalu sisanya. Status
  login bersifat terakhir diketahui — tidak ada pengecekan
  background. Tahan lama kartu untuk ubah nama, ubah warna, atau
  hapus akun.
- **Sisa token per akun (v0.23, diperbaiki v0.24, v0.25, v0.26).** Tiap kartu menampilkan bar sisa
  token mingguan Muse: persen sisa + bar warna (hijau di atas 50%,
  kuning 20–50%, merah di bawah 20%) + teks reset dan saldo token
  tambahan kalau terbaca. Ketuk **"Cek token"** di kartu untuk
  membuka panel Usage akun itu dan membaca meternya; kalau berhasil
  muncul toast mis. "Token Dhy: sisa 26%". Kalau belum pernah
  terbaca, kartu menampilkan "Token: belum terbaca" — aplikasi
  tidak pernah menebak angka. Jujur saja: Muse tidak menyediakan
  API untuk angka ini, jadi pembacaannya best-effort dari tampilan
  panel Usage dan bisa gagal kalau Muse mengubah tampilannya.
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

### Sisa token

Di tiap kartu akun ada bar token. Supaya angkanya terbaca, ketuk
**"Cek token"** di kartu itu — sesi akun dibuka, aplikasi
**memandu membuka Settings > General/Umum** (tempat panel Usage
berada), membaca meternya, lalu kembali ke dashboard (ketuk tombol
kembali di sesi kalau mau balik ke chat). Kalau berhasil, muncul
toast "Token <nama>: sisa X%" dan bar di kartu terisi. Angka
terakhir yang berhasil dibaca tersimpan, jadi dashboard tetap
menampilkannya walau aplikasi ditutup.

Catatan: meter token BUKAN di URL tersendiri — dia panel di dalam
dialog Settings > General/Umum. v0.23 sempat membuka URL
`muse.ai/settings/usage` langsung dan itu kemungkinan besar salah
alamat; sejak v0.24 aplikasi memakai guided-click (klik Settings
lalu tab General) seperti versi Windows. **v0.25 memperbaiki
guided-click itu**: v0.24 hanya mengenali tombol Settings dari
teksnya saja, padahal tombol Settings di halaman chat kemungkinan
tombol ikon gerigi tanpa teks — jadi panduan macet dan tidak terjadi
apa-apa ("tdk menju halaman umum"). Sekarang aplikasi mengenali
tombol dari teks, aria-label, title, dan ikonnya, dengan jalur
darurat lewat menu profil/avatar; ketuk "Cek token" langsung
menampilkan toast "Membuka Settings…", dan kalau setelah 30 detik
panel Usage belum terbaca muncul toast agar dibuka sendiri
(Settings → General). **v0.26 menambah kandidat hamburger**:
dari screenshot layar chat user, halaman chat punya tombol menu
hamburger ☰ di pojok kiri atas dan ≡ di bottom-nav — Settings
kemungkinan ada di balik salah satu drawer/menu itu. Urutan
pencarian kini: (a) tombol Settings langsung, (b) tombol
hamburger → cari Settings di drawer, (c) profil/avatar.

Kalau kartunya masih "belum terbaca", berarti meternya tidak
ketemu di panel Usage — biasanya karena Muse mengubah tampilan
halamannya. Coba lagi lain waktu; aplikasi tidak akan menampilkan
angka tebakan.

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
- **Sisa token juga best-effort.** Angkanya dibaca dari tampilan
  layar Usage di dalam sesi login tiap akun — tidak ada API resmi.
  Kalau Muse mengubah tampilan Usage, bar token menampilkan
  "belum terbaca" sampai pembacaan berhasil lagi.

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
- **v0.16** — Deteksi selesai-menjawab diperkuat (selector tombol
  Stop lebih lebar) + tombol Tes notifikasi.
- **v0.17** — Deteksi selesai-menjawab ditulis ulang: tidak lagi
  menebak DOM, memakai pertumbuhan teks halaman.
- **v0.18** — Versi debug: Toast diagnostik untuk melacak kenapa
  notif live tidak muncul di HP user.
- **v0.19** — Notifikasi live terverifikasi bekerja di HP user.
  Toast diagnostik dihapus.
- **v0.20** — Dashboard jadi menu utama: ringkasan, kartu akun,
  statistik, aksi cepat, urutan aktif → belum dibaca → sisanya.
- **v0.21** — Badge jumlah belum dibaca di icon launcher + cek
  update otomatis (GitHub, max 1x/hari) + banner update + tombol
  "Periksa update".
- **v0.22** — Tombol "Tes notifikasi" dihapus (diagnostik sudah
  tidak diperlukan — notifikasi live terverifikasi bekerja).
- **v0.23** — Dashboard dirombak (4 tile ringkasan, mini-stat per
  kartu, header lebih bersih, tombol aksi sekunder terlihat jelas)
  + fitur sisa token per akun: bar persen sisa + teks reset +
  saldo token tambahan, tombol "Cek token" di tiap kartu
  (best-effort, dibaca dari layar Usage).
- **v0.24** — Perbaiki "Cek token": meter token ternyata ada di
  dalam Settings > General/Umum, bukan URL tersendiri — v0.23
  salah alamat (membuka `muse.ai/settings/usage` langsung).
  Sekarang aplikasi memandu klik Settings → General/Umum dan
  memindai panel Usage saat muncul (cara yang sama dengan
  Windows v1.1.0); ekstraksi difokuskan ke blok Usage + dukung
  urutan "Terpakai 74%" dan paket unlimited.
- **v0.25** — Perbaiki bug "Cek token tidak menuju halaman Umum":
  pencari tombol v0.24 hanya membaca teks persis, padahal tombol
  Settings di chat kemungkinan tombol ikon gerigi tanpa teks.
  Sekarang tombol dikenali dari teks, aria-label, title, dan
  ikonnya, plus jalur darurat lewat menu profil/avatar; pemicu
  pengecekan diperbaiki dari race (retry sampai fungsi TOKEN_JS
  ada); ada toast "Membuka Settings…" dan peringatan 30 detik
  kalau panel Usage belum terbaca.
- **v0.26** — Tombol "Muat ulang" dihapus dari kartu akun
  (permintaan user) — aksi cepat kini Buka / Bisukan / Cek token.
  "Cek token" ditambah kandidat hamburger: dari screenshot layar
  chat user, halaman chat punya tombol menu ☰ di pojok kiri atas
  dan ≡ di bottom-nav — Settings kemungkinan ada di balik salah
  satu drawer/menu itu. Urutan pencarian: (a) tombol Settings
  langsung, (b) hamburger → cari Settings di drawer (satu klik
  per tombol), (c) profil/avatar.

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
