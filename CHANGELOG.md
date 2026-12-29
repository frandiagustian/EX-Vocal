# Changelog Ex-Vocal

## v1.0.4 (2026-12-29)
- **Pemutar & Navigasi Beranda**:
  - Memastikan pemutaran lagu langsung masuk ke mode layar penuh (fullscreen), termasuk saat menekan tombol `Next`.
  - Memperbaiki transisi video ke kolom Beranda agar tidak terjeda saat pindah tampilan: status menampilkan `Sedang Memutar` dan tombol footer berubah menjadi `Pause` saat video berjalan.
  - Pada overlay Back di mode fullscreen: menambahkan tombol `Hapus` sebelum kolom pencarian, mengubah hint pencarian menjadi `Cari Judul Lagu atau Artis`, dan menghapus tombol `Play/Pause` setelah tombol `Cari`.
- **Logo & Ikon**:
  - Memperbesar logo `Ex-Vocal` di header dan Beranda tanpa background tambahan.
  - Menyeragamkan ukuran dan proporsi ikon installer `Ex-Vocal` dengan ikon navigasi `Ex-TV`.

## v1.0.3 (2026-12-29)
- **Pemutar Berkelanjutan (Seamless Beranda & Fullscreen)**:
  - Tombol `Beranda` saat memutar lagu tidak lagi mematikan musik; video tetap berjalan dan tampil di kolom Selamat Datang pada Beranda, serta otomatis mengosongkan kolom pencarian.
  - Mini-player di bawah menampilkan tombol `Play/Pause`, `Stop`, dan `Next` dengan bentuk dan warna seragam.
  - Peningkatan penghapusan header YouTube & auto-unmute pada pemutaran WebView.
- **Dialog & Tombol**:
  - Tombol `OK` / `Tutup` pada dialog `Update`, `Donasi`, dan `QR Remote` berwarna putih agar kontras dan jelas.
  - Dialog `Donasi` menampilkan QRIS penuh di tengah layar tanpa scroll.
  - Dialog `QR Remote` dibuat horizontal agar QR Code tidak terpotong di layar HP landscape.
  - Tombol `+ Antrian` tidak lagi memunculkan pop-up toast.

## v1.0.2 (2026-12-29)
- **Tampilan Header & Sidebar**:
  - Menampilkan logo penuh `Ex-Vocal` seukuran Ex-TV di header kiri beserta keterangan `by Frandi Agustian` di bawah logo.
  - Menyejajarkan seluruh tombol header (`QR Remote`, jam, `Donasi`, `Update`) menggunakan `ConstraintLayout` dengan versi `v1.0.2` tepat di bawah tombol `Update`.
  - Memperbarui ikon tombol `Update` menggunakan ikon awan unduhan.
  - Menghapus `QR Remote` dari sidebar kiri agar sidebar lebih ringkas.
- **Pop-up & Tema Gelap**:
  - Mengubah seluruh pop-up (`Update`, `QR Remote`, `Donasi`) menggunakan tema gelap (`Theme.ExVocal.Dialog`) yang serasi dengan aplikasi.
  - Menghapus pop-up toast `"Memeriksa pembaruan di GitHub..."` saat menekan tombol `Update`.
  - Menghapus judul pop-up Donasi dan menampilkan QRIS penuh dalam satu layar tanpa scroll.
  - Pop-up update otomatis muncul setiap membuka aplikasi jika tersedia versi baru di GitHub.
- **Antrian & Kategori**:
  - Memperbesar ikon nada (`♪`) pada tampilan Antrian Kosong.
  - Mengubah warna teks tombol `Kosongkan` menjadi ungu.
  - Merapikan ikon panah pada tombol `Kembali`.
- **Pemutar YouTube**:
  - Menambahkan sentuhan sistem tepat di koordinat tombol `AKTIFKAN SUARA` agar suara otomatis aktif tanpa perlu klik manual, serta memperkuat penghapusan topbar YouTube.

## v1.0.1 (2026-12-29)
- Penambahan kategori `Top Dunia`, tombol `Kembali` sejajar judul hasil, dan perataan tengah teks kategori.
- Penyesuaian logo & ikon baru `Ex-Vocal` seragam dengan `Ex-TV`, plus QRIS Donasi.
- Penambahan pemblokir iklan & auto-skip/fast-forward iklan YouTube.
- Kunci orientasi landscape (`sensorLandscape`) di STB TV & HP.

## v1.0.0 (2026-12-29)
- Rilis awal Ex-Vocal Karaoke untuk STB TV & Android.
- Pencarian lagu langsung dari YouTube (otomatis kata kunci `Karaoke`).
- Pemutar layar penuh, overlay Antrian saat Pause, dan sidebar Pencarian + Antrian saat Back 1x.
- QR Remote HTTP server untuk kontrol dan pencarian dari HP.
- Auto-updater dari GitHub Releases (`frandiagustian/EX-Vocal`).
