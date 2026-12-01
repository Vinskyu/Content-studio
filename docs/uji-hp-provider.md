# Uji di HP: provider baru (maksimal 8 langkah)

1. Buka Pengaturan → API Keys. Kilo sudah siap tanpa kunci; untuk Cloudflare isi `ACCOUNT_ID:TOKEN`, untuk Cohere tempel trial key, lalu ketuk **Tes model**.
2. Buka Pengaturan → Agen: tiap provider harus tertulis "siap", "belum login", "tanpa kunci", atau "limit sampai HH.MM".
3. Kembali ke proyek, kirim pesan "Tes". Balasan harus datang sendiri, tanpa menunggu antrean.
4. Di bawah balasan, periksa baris **Model:** — harus muncul model yang menjawab dan penyedia yang melayaninya (mis. `kilo/...:free`, penyedia `Baidu`).
5. Saat Kilo pertama kali menjawab, muncul satu peringatan data; tutup dengan "Mengerti" dan pastikan tidak muncul lagi di pesan berikutnya.
6. Uji tugas ringan ("rapikan teks ini") dan tugas berat ("tulis naskah lengkap"): yang ringan memakai model cepat, yang berat memakai Antigravity lebih dulu.
7. Ketuk **Ulangi dengan model lain** pada balasan: pesan dikirim ulang sekali dengan model berbeda, bukan otomatis.
8. Bila balasan menyebut "belum diklasifikasi", artinya tidak ada model bertier dari provider siap — Auto tetap menjawab, bukan kosong.
