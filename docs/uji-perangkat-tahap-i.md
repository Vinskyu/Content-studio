# Uji Perangkat Tahap I

Daftar 10 baris untuk diuji manual di perangkat Android (APK ARM64 dari CI).
Belum ada baris yang diklaim terverifikasi: kolom **Hasil** diisi setelah uji
nyata di perangkat, bukan dari CI.

| No | Layar | Langkah | Harapan | Hasil |
|----|-------|---------|---------|-------|
| 1 | Beranda | Buka aplikasi dengan kunci API kosong, lalu buka daftar proyek | Beranda tampil, proyek lama terbaca, tidak ada galat kunci yang memblokir navigasi | Belum diuji |
| 2 | Ide → Brief | Tulis ide singkat, kirim, tunggu kartu Brief; tekan **Batal** saat masih memuat | Loading berhenti cepat dengan pesan "Brief dibatalkan.", layar tidak menunggu tanpa akhir | Belum diuji |
| 3 | Ide → Brief | Kirim ide dengan satu agen berkunci terisi | Kartu Brief menampilkan "Model: <nama dari provider>", 3 poin utama, platform/format/rasio/durasi terisi | Belum diuji |
| 4 | Ide → Brief | Kirim ide saat tidak ada agen siap (semua kunci kosong) | Brief deterministik muncul dengan label "Draf otomatis", tombol Buat proyek tetap aktif | Belum diuji |
| 5 | Ide → Proyek | Tekan **Buat proyek** dari kartu Brief | Proyek dan cabang pertama dibuat, layar pindah ke chat cabang, proyek muncul di daftar | Belum diuji |
| 6 | Chat Proyek | Kirim pesan; matikan jaringan/kuota provider utama saat balasan berjalan | Chat berpindah ke agen lain atau menampilkan galat singkat, chat tidak putus dan tetap bisa lanjut | Belum diuji |
| 7 | Agent Hub | Buka Agent Hub tanpa kunci, lalu isi satu kunci dan jalankan tes model | Hanya agen resmi tampil; status siap berubah; nama model yang tampil berasal dari respons provider | Belum diuji |
| 8 | Cabang | Buat cabang baru dari proyek, lalu hapus cabang itu | Cabang mewarisi aturan induk, ID proyek/cabang tercatat, induk tetap ada setelah cabang dihapus | Belum diuji |
| 9 | Galeri | Buka Galeri setelah render satu cabang | File selesai hanya muncul di cabang pemiliknya, bukan di cabang proyek lain | Belum diuji |
| 10 | Referensi | Tambah 1–2 tautan di thread ide, lalu tekan Lewati saat masih menganalisis | Analisis berhenti tanpa memblokir Brief; ringkasan DNA masuk ke prompt Brief bila selesai | Belum diuji |

Tambahan saat uji: catat merek/perangkat, versi APK, dan tangkapan layar untuk
setiap baris yang gagal agar bisa direproduksi.
