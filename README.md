# Screen Story

Pembaca layar Android ringan untuk novel di aplikasi lain.

## Tiga mode membaca
1. **Select Area** — tarik kotak untuk memilih bagian teks yang dibaca.
2. **Full Screen** — membaca area aplikasi dengan mengecualikan area status bar dan navigation bar.
3. **Novel Auto Page** — OCR dan baca halaman, tunggu TTS selesai, geser ke kiri, tunggu transisi halaman, lalu ulangi sampai dihentikan.

Mode Novel Auto Page memerlukan izin Accessibility yang diaktifkan sendiri oleh pengguna. Layanan ini hanya mengirim gesture geser dan tidak mengambil isi jendela aplikasi. Mode otomatis ditujukan untuk aplikasi novel yang berpindah halaman dengan geser ke kiri; aplikasi yang memakai scroll vertikal atau kontrol halaman berbeda mungkin tidak cocok.

Pilih mesin TTS Android, bahasa suara Indonesia/Inggris, ukuran teks, dan mode sebelum memulai. Mode juga dapat diganti dari panel mengambang. OCR ML Kit Latin berjalan di perangkat dan mengenali teks Indonesia serta Inggris. Pilihan bahasa hanya mengatur suara TTS. Tidak ada cloud, LLM, API terjemahan, akun, atau API key.

Memerlukan Android 8.0 (API 26), izin overlay, dan persetujuan screen capture setiap sesi. Aplikasi yang memakai FLAG_SECURE tidak dapat ditangkap.

Lisensi Apache-2.0; lihat LICENSE dan NOTICE.
