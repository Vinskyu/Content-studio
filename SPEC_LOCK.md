# SPEC_LOCK.md — ContentStudio Backend Rebuild (V3.7) · Patokan Permanen

> Base: commit `0030fe1` → branch `rebuild-v37`.
> DILARANG merge / cherry-pick dari `main` (`a41abeb`, `db09b5f`) ke branch ini.
> Fokus Backend: `engine/`, `studio-bridge.js`, `tests/`, `.github/workflows/`, `SPEC_LOCK.md`.
> JANGAN sentuh kode UI Android di `android/app/src/main/java/` di Tahap 1.

## 1. Base & Lingkup
- Seluruh rework backend berasal dari `0030fe1` (V3.7) di branch `rebuild-v37`.
- Tahap 1 = otak backend, hierarki data, isolasi sesi, referensi jangkar, routing model, CI & tes.
- Tahap 2 = UI Android (Clean Flat Light, Bottom Nav, Pengaturan 2 blok). Belum disentuh di sini.

## 2. UI target (Tahap 2)
- Tema: Clean Flat Light — `#FFFFFF`, `#F5F6F8`, `#ECEEF2`, divider `0.5dp #E2E5EB`, corner radius `6–8dp`.
- DILARANG: neon, glossy, emoji sebagai ikon fungsional, floating overlay, tombol mati, error merah prematur.
- Bottom Nav: `Beranda`, `Galeri`, `Pengaturan`, terkunci di dasar layar, sembunyi otomatis saat keyboard muncul.
- Pengaturan: hanya 2 blok — `AI & API Key` dan `Runtime`. Buang `Ekstensi` dan `Voiceover Cepat`.

## 3. UX target
- Gate Install Baru vs Update aman data.
- Beranda Chat-first sebagai jembatan:
  - `Tanpa Workspace` → riset / bedah kreatif / rancang Workspace + konfirmasi.
  - Pesan ke target `<Workspace>` → buat 1 Project baru di Workspace itu, lalu simpan & proses pesan pertama di `chat.json` milik Project baru dengan otomatis muat Aturan + Referensi Jangkar Workspace induk.
- Hierarki tegas: `Workspace → Multi-Project → 1 Hasil Jadi`.
- Tiap Workspace: `Aturan` + **Referensi Jangkar** opsional (cukup diset sekali di Workspace, diwariskan otomatis ke semua Project; agen mandiri riset bila user tidak memberi link).
- Agen: jalur pembeda **Klise vs Kreatif** + bedah konten kompleks lintas platform tanpa memblokir topik/niche apa pun.
- Galeri terisolasi per Workspace: `Hasil Jadi` vs `Bahan Mentah` + filter lengkap, 0 sampah internal.
- Panel `Siap Upload`: Judul, Deskripsi, Tag.
- Penamaan bebas (anti-`eps` otomatis).
- Seluruh model free & BYOK tetap dipertahankan.

## 4. Aturan Otak Agen (Backend)

### 4.A Konteks terisolasi & fakta eksplisit
Agen HANYA boleh membaca 3 sumber konteks sah untuk sesi aktif:
1. `chat.json` milik sesi/Project yang sedang dibuka SAJA (isolasi mutlak: HARAM baca riwayat Beranda, Project lain, atau Workspace lain).
2. Aturan induk `workspace.json` + **Referensi Jangkar** milik Workspace tersebut (hanya jika sesi di dalam Workspace itu).
3. Instruksi eksplisit user + data asli link/media/hasil riset yang benar-benar berhasil diambil di sesi ini.
- DILARANG menebak-nebak "maksud tersirat" atau menambah asumsi topik yang tidak tertulis.
- Agen tetap luwes diskusi/riset ide; DILARANG langsung produksi skrip/video saat user baru berdiskusi/bertanya.

### 4.B Referensi Jangkar Workspace (cukup 1x, opsional, transkrip rapi) & kemandirian
- Anti-Suap Berulang (Wajib Mandiri): user TIDAK boleh dipaksa terus-terusan menyetor link di setiap Project.
  - Jika user memberi referensi saat merancang Workspace (atau menambahkannya sekali di `Aturan` Workspace), sistem memprosesnya **sekali**, simpan permanen sebagai **Referensi Jangkar** (`reference_anchors` di `workspace.json` atau `references_anchor.json` milik Workspace).
  - Di setiap Project berikutnya dalam Workspace itu, agen OTOMATIS berpegang pada Referensi Jangkar + Aturan Workspace tanpa minta referensi ulang. User cukup perintah/topik singkat atau minta agen cari ide baru.
  - Jika user TIDAK memberi link/referensi, agen WAJIB mandiri riset ide, tren, pola format, dan pencarian bahan media sendiri sesuai niche/Aturan Workspace.
- Standar Transkrip & Pembedahan Referensi Jangkar:
  1. Transkrip Bersih & Terstruktur:
     - Referensi berucapan/narasi: transkrip utuh bersih, runtut per segmen/beat, bebas noise/halusinasi.
     - Referensi visual murni/proses/ambient/musik tanpa ucapan: tandai eksplisit `tanpa_narasi`, tulis transkrip alur visual/aksi/transisi/sound-cue terstruktur (DILARANG memaksa STT ngawur atau mengarang dialog).
  2. Pembedahan 3 Dimensi Terkunci:
     - Domain/Subjek Asli (contoh: menggambar).
     - Mekanik/Cara Kerja Konten (contoh: progresi 4 Tier Simple→Normal→Pro→Expert/Legend, transisi/eskalasi/eksekusi tier — bukan sekadar menyebut objek).
     - Gaya Penyajian (contoh: visual proses murni tanpa narasi vs narasi/voiceover).
  3. Konfirmasi & Edit: transkrip + pembedahan ditampilkan di Kartu Usulan Workspace / `Aturan` Workspace; user cek, koreksi, konfirmasi sebelum dikunci permanen. Referensi Jangkar terisolasi penuh per Workspace.

### 4.C Pembaca Link Nyata & Riset Mandiri (`engine/url_reader.py`)
- Web/artikel: ekstrak judul, meta description, isi teks bersih (buang script/style).
- Video/YouTube/sosial media: metadata lengkap (judul, deskripsi, kanal, tag), caption/transkrip publik bersih HANYA bila memang berisi ucapan relevan (abaikan transkrip kosong/acak pada video musik/ambient/proses visual), ekstraksi/inspeksi keyframe visual bila media/video & model vision tersedia.
- ATURAN KEJUJURAN MUTLAK: jika link gagal dibaca (403/paywall/timeout/offline) atau sumber riset gagal diakses, agen WAJIB melapor jujur bagian mana berhasil & bagian mana gagal — HARAM menambal ketidaktahuan dengan mengarang isi/topik.

### 4.D Domain Lock Ketat (perbaikan kasus 4-Tier Menggambar → Memasak Mie)
- DILARANG mengganti Domain/Subjek sepihak (contoh: referensi/niche 4-Tier Menggambar melenceng jadi 4-Tier Memasak) KECUALI user eksplisit minta adaptasi ke niche lain, atau sedang di Workspace yang aturan & Referensi Jangkar-nya khusus niche lain.
- DILARANG memaksakan skrip penjelasan atau voiceover pada referensi/Workspace berkarakter visual murni, proses menggambar, ambient, atau musik.

### 4.E Gate Anti-Asumsi yang Cerdas
- Jika instruksi user sudah jelas (atau sudah terkunci oleh Aturan & Referensi Jangkar Workspace), langsung kerjakan mandiri tanpa rewel minta referensi/pertanya ulang.
- Jika input benar-benar ambigu (misal `Tanpa Workspace` user hanya tempel link mentah "4 Tier Menggambar" tanpa perintah), agen DILARANG nekat mengarang topik. Tampilkan ringkasan singkat transkrip & 3 dimensi referensi, lalu ajukan tepat 1 pertanyaan klarifikasi singkat.
- (Contoh: mau dijadikan Referensi Jangkar untuk Workspace menggambar, atau ambil format 4-tier-nya untuk niche lain?)

### 4.F Pre-Execution Alignment Check (Cek Kesesuaian Sebelum Jalan)
Sebelum keluarkan `[WORKSPACE_PROPOSAL]`, rencana Project, atau panggil tool produksi, wajib validasi:
1. Subjek/Domain cocok 100% dengan instruksi eksplisit user atau `workspace.json` + Referensi Jangkar aktif?
2. Mekanik/Cara Kerja & Gaya Penyajian (visual-only vs narasi/VO) sesuai tanpa dipaksakan?
3. 0 fakta, 0 transkrip, 0 isi link, 0 topik yang dikarang?
- Jika terdeteksi melenceng, hentikan & luruskan sebelum merespons/mengeksekusi.

### 4.G Jalur Pembeda Klise vs Kreatif & Bedah Konten Kompleks Lintas Platform
- TIDAK ADA LARANGAN TOPIK/NICHE: semua niche (populer/mainstream: keuangan, motivasi, edukasi, sejarah, hiburan; maupun langka/eksperimental) terbuka penuh.
- JALUR EVALUASI KLISE VS KREATIF (agen dibekali kerangka eksplisit):
  1. Identifikasi Lapisan Klise (Permukaan/Template): ciri eksekusi jenuh — premis terlalu umum, daftar klise tanpa konflik ("5 tips...", "fakta unik..."), hook generik, struktur datar mudah ditebak, pola daur ulang ribuan kreator tanpa pembeda.
  2. Jalur Elevasi ke Lapisan Kreatif (Kompleks/Berkarakter):
     - Premis & Sudut Pandang Non-Klise: paradoks, anomali, sisi tersembunyi, eksperimen konkret, cross-format mechanics, cara eksekusi baru di dalam topik.
     - Arsitektur Retensi & Psikologi Penonton: bedah hook 0–3 detik (visual shock, kontras, pertanyaan diam, ketegangan), open loop, kurva eskalasi (progresi skill/tier, transformasi proses, perbandingan ekstrem, twist struktural), ritme pacing, payoff penutup pemicu putar ulang (replay) atau debat organik.
     - Adaptasi Mekanik Lintas Platform: bedakan struktur & pemicu algoritma tiap platform — YT Shorts (retensi tinggi + bingeability), YT Long-Form (struktur bab, kedalaman riset, tension arc), Facebook Reels (pemicu share, komentar, kedekatan kontekstual), Instagram Reels (estetika visual & saveability), TikTok (ritme cepat & pola tren).
     - Spektrum Format Luas: dukung eksplorasi penuh dari format narasi mendalam hingga konten non-verbal, visual murni, proses/craft, ambient, eksperimental.
  3. Pemetaan Terbuka: saat user cari ide/membedah topik, agen mampu bedakan jelas mana klise vs kreatif beserta alasan teknis kenapa versi kreatif lebih kuat, sehingga user bebas pilih eksekusi.
- Tetap patuh Domain Lock: di dalam Workspace aktif, jalur ini dipakai untuk naikkan kedalaman/kualitas eksekusi DI DALAM niche/aturan Workspace tersebut tanpa membelokkan domain.

### 4.H Auto-Install Skill/MCP, Sourcing Media & Konfirmasi Konten Sensitif
- Auto-Install Skill & MCP: deteksi kebutuhan + instalasi otomatis Skill/MCP aman di runtime Android (proot/Node/Python), validasi hasil nyata (HARAM klaim terpasang/aktif bila gagal), kirim event progres pemasangan.
- Multi-Platform Social Media Sourcing: perluas jalur pencarian/pengambilan bahan media lintas platform sosial secara mandiri, dengan pelaporan jujur jika sumber diblokir/gagal diakses.
- Konfirmasi Konten Sensitif: jangan blokir sepihak; kirim event/kartu konfirmasi eksplisit ke user dulu, lalu eksekusi penuh bila disetujui.

## 5. Hierarki Data, Jembatan, Isolasi Sesi & Penamaan
- Endpoint Workspace, Referensi Jangkar & Project: buat/kelola Workspace; tambah/edit/hapus Referensi Jangkar per Workspace (opsional); buat Project di dalam Workspace; dukung alur jembatan Beranda.
- Isolasi Sesi Mutlak: sesi Beranda (`Tanpa Workspace`) dan setiap `chat.json` milik masing-masing Project terpisah 100% di penyimpanan maupun memori konteks.
- Kartu Usulan Workspace: agen keluarkan draf `[WORKSPACE_PROPOSAL] {json}` (sertakan `reference_anchors` jika ada referensi yang diberikan/ditemukan), simpan sebagai draf `proposal.json`; `workspace.json` HANYA boleh ditulis lewat endpoint konfirmasi setelah user menyetujui. Blokir penulisan langsung tanpa konfirmasi.
- Penamaan Bebas: DILARANG nama Project otomatis berpola `eps` (`eps-1`, `Episode 1`, dst.) kecuali user minta eksplisit atau tertulis di `Aturan` Workspace. Gunakan judul singkat sesuai topik nyata.
- Galeri Terisolasi per Workspace: endpoint media terpisah per Workspace, otomatis pisahkan `Hasil Jadi` vs `Bahan Mentah`, dukung filter (`jenis`, `project`, `rasio`), saring 0 file sampah internal (`_attachments`, `cache`, `tmp`, `segments`, `contact_sheet*`, `seg_*`, `temp_*`, `thumb_*`, `.json`, `.txt`, `.py`, `.log`, `.md`).
- Output `Siap Upload`: tiap Project selesai menghasilkan 1 `Hasil Jadi` lengkap dengan Judul, Deskripsi, Tag siap upload.

## 6. Kejujuran Status, Routing Model (Pertahankan Free + Prioritas Kualitas) & Anti-Hang
- PERTAHANKAN SEMUA MODEL FREE & PROVIDER GRATIS: DILARANG hapus dukungan model free-tier maupun provider gratis (Gemini free tier, Groq, OpenRouter free, Kilo, dll.). Semua tetap tersedia di daftar model dan bisa dipakai penuh (mode Rp0 tetap jalan).
- Pilihan Model Manual: model free maupun ber-API-key yang dipilih Manual wajib dipatuhi 100% (DILARANG ditimpa diam-diam oleh fallback).
- Mode Auto Berbasis Kualitas & Keahlian:
  - Pilih model dengan kemampuan reasoning & kualitas terbaik yang tersedia & aktif (prioritaskan provider BYOK/ber-API-key milik user yang aktif dengan model terkuatnya, termasuk tier gratisnya; jika hanya ada model free tanpa key lain, tetap pilih **model free dengan kualitas/reasoning tertinggi** yang sesuai tugas).
  - JANGAN urut pilihan berdasarkan latensi tercepat ke model lemah/kecil, dan JANGAN paksa seluruh permintaan masuk ke satu gateway Kilo saja (yang buat kualitas anjlok/mentok limit) saat masih ada provider/model lain yang lebih cerdas & aktif.
  - Label model yang tampil di setiap balasan WAJIB nama model asli yang benar-benar menjawab.
- Status Jujur 100%: Status Runtime, Agen, dan Provider CLI (termasuk Antigravity) wajib dicek dari biner + login + koneksi nyata (0 titik hijau palsu).
- Kontrol Proses Panjang: terapkan batas `max_provider_switches`, streaming progres nyata per langkah (hilangkan timeout mati 20 detik / gantung 2 menit), dan endpoint `Stop` yang benar-benar membatalkan proses agen/render di backend.

## 7. Verifikasi, CI & Push
- `.github/workflows/` aktif di branch `rebuild-v37`; otomatis jalankan `sh scripts/sync-studio-core.sh` sebelum `./gradlew assembleDebug` (kecualikan data user: `workspaces/*`, `library/media/*`, `library/sessions/*`, `library/topic_history.json`, `config/providers.json`).
- Unit test Python nyata untuk semua poin kritis (lihat `tests/`).
- Jalankan `python3 -m unittest discover -s tests` dan `node --check android/app/src/main/assets/studio-bridge.js` sampai 100% lulus.
- Commit rapi, `git push -u origin rebuild-v37`, laporkan: commit hash, jumlah tes lulus, status CI, daftar endpoint siap pakai untuk UI Tahap 2.

## 11. Kunci Alur 4 Layar UI (Tahap B)

### 11.A Bottom Navigation
- Tab terkunci di dasar layar: `Beranda` (Layar 1), `Workspace` (Layar 3), `Galeri` (Galeri Umum).
- Bottom nav SEMBUNYI di Layar 2 (Chat Riset), Layar 4 (Chat Produksi), layar Pengaturan, dan saat keyboard muncul.
- DILARANG: emoji di label/tombol/header, dark mode, gradasi neon, tombol mati, nama Workspace diulang 3-4 kali.

### 11.B Cabang Tegas Layar 1 (Beranda)
- Header 1 baris: pil pemilih Workspace (`Tanpa Workspace` / `<Nama> v`) + 1 ikon bulat Pengaturan.
- Kotak prompt utama: placeholder dinamis, `[+]` lampiran/tautan, pil model (`Otomatis`/Manual), tombol `[↑]`.
- Kirim dengan target `Tanpa Workspace` -> Layar 2 (Chat Riset) membawa pesan pertama.
- Kirim dengan target `<Workspace>` -> `POST /api/workspace/bridge` (Project baru, anti-`eps`) -> Layar 4.
- Logika cabang murni: `StudioFlow.planHomeSend` (diuji JVM di `StageBFlowTest`).

### 11.C Layar 2 (Chat Riset)
- Header: `[X]`, pil `Riset Ide v`, ikon riwayat sesi.
- Percakapan terisolasi `/api/home/chat`; progres agen bisa dibuka-tutup; label model asli + salin teks.
- Kartu Usulan Workspace: tombol `Buat Workspace` (`/api/workspace/proposal` + `/confirm`) dan `Revisi`.
- Setelah berhasil: tombol `Buka Workspace` dan `Lanjut Riset`.
- Input menempel di atas keyboard dengan `[+]`, teks, dan `[↑]`/`[■]` (`POST /api/run/stop`).

### 11.D Layar 3 (Workspace)
- Tanpa Workspace: state kosong + `+ Buat Workspace` dan `Rancang Bareng AI` (tanpa dropdown kosong).
- Header: pil `<Nama Workspace> v` + ikon cari; segmen flat `Project | Galeri | Aturan`.
- Project: daftar + badge `Memproses...`, menu `Ubah Nama` (anti-`eps`), `Media Project`, `Siap Upload`, `Hapus Project` (konfirmasi).
- Tombol `+ Proyek baru` membuka Layar 4 Mode Draf.
- Galeri: media terisolasi Workspace aktif. Aturan: form edit Aturan + CRUD Referensi Jangkar (`narasi` / `tanpa_narasi`, pembedahan 3 dimensi).

### 11.E Layar 4 (Chat Produksi) + Mode Draf
- Header: `[X]`, pil `<Nama Project> v` (Sheet Menu Project), `[>]` Pratinjau & Siap Upload.
- Chat terisolasi `/api/workspace/chat`, mewarisi Aturan + Referensi Jangkar Workspace induk.
- Sheet Menu: Siap Upload, Media Project, Galeri Workspace, Galeri Umum, Aturan Workspace, Referensi Jangkar, AI & API Key, Status Runtime.
- Mode Draf: `project` kosong, TIDAK ada tulisan ke disk. Pesan pertama membuat Project nyata (`POST /api/workspace/projects`, nama dari topik, anti-`eps`) lalu memprosesnya. `[X]` batal = 0 folder sampah (diuji di `StageBFlowTest`).

### 11.F Pengaturan
- Hanya 2 blok aktif: `AI & API Key` (semua model free + BYOK, mode Auto/Manual) dan `Runtime` (`/api/runtime/verify`, OAuth PTY 90 detik, Mulai/Restart/Perbaiki).
- `Ekstensi` dan `Voiceover Cepat` tetap terhapus.

## 12. Kunci Galeri 3 Tingkat + Album + Shared Media Reference (Tahap C)

### 12.A Arsitektur Referensi Media Bersama (0 duplikasi, 0 symlink)
- DILARANG menyalin file media fisik antar-Project dan DILARANG memakai OS symlink.
- Bahan yang dipakai ulang dicatat sebagai `media_refs` di `project.json` (path kanonis absolut + nama + tipe + asal Workspace).
- `POST /api/gallery/reuse` (`source_path`, `target_workspace`, `target_project`) hanya menambah referensi; respons memuat `copied: false` dan `duplicate` bila sudah ada.
- Path sumber wajib berada di dalam `workspaces/` atau `library/media/raw/`; file sampah internal ditolak.

### 12.B Proteksi Hapus Pintar
- `GET /api/gallery/references?path=` mengembalikan `referenced_by` (Workspace + Project) sebelum hapus.
- `DELETE /api/gallery/media` menerima `paths[]`, `workspace`, `project`, `mode` (`detach` | `delete_permanent`).
- Jika masih dipakai Project lain: `status: blocked` + `referenced_by`, file TIDAK dihapus.
- UI Android menampilkan dialog: "Bahan ini masih dipakai di N Project. Lepas dari Project ini saja, atau hapus permanen?" dengan aksi `detach` vs `delete_permanent`.

### 12.C Galeri 3 Tingkat + Album + Paginasi
- Tingkat 1 `GET /api/gallery/global`: seluruh Workspace + `library/media/raw`, album `Semua Hasil Jadi`, `Semua Bahan Mentah`, `workspace:<nama>`, `library`. Filter `album`, `kind`, `workspace`, `type`, `ratio`.
- Tingkat 2 `GET /api/workspace/gallery`: terisolasi 1 Workspace, album `Hasil Jadi`, `Bahan Mentah`, `project:<nama>`. Filter `album`, `kind`, `project`, `type`, `ratio`.
- Tingkat 3 `GET /api/workspace/project/media`: media milik Project + `references` bahan yang dipakai (`exists` menandai file hilang).
- Semua endpoint mendukung `offset` + `limit` (default 24, maks 120) dan mengembalikan `albums`, `total`, `has_more`.
- 0 sampah di semua tingkat: `_attachments`, `cache`, `tmp`, `segments`, `contact_sheet*`, `seg_*`, `temp_*`, `thumb_*`, `.json`, `.txt`, `.py`, `.log`, `.md`. Folder `assets/footage/stock` = Bahan Mentah; `renders/output/publish` = Hasil Jadi.
- Aksi item: Pratinjau/Putar, `Pakai di Project` (Workspace + Project tujuan), `Simpan ke Galeri HP`, `Hapus` (proteksi referensi).
- Tingkat 3 punya `+ Ambil Bahan dari Galeri` (Galeri Workspace / Galeri Umum) yang menempelkan bahan sebagai referensi dan tampil sebagai chip di kotak input Layar 4 (chip `x` = `detach`).

### 12.D Tool Agen On-Demand
- Tool `search_gallery_assets` (scope `workspace`/`global`) + alias `list_reusable_raw_media` mencari bahan mentah hanya saat dipanggil agen.
- DILARANG menyuntik daftar galeri lengkap ke system prompt; hasil dibatasi (default 12, maks 40) dan Domain Lock tetap berlaku.
- Endpoint pemeriksaan: `GET /api/gallery/search?scope=workspace|global&q=&limit=`.

### 12.E Performa UI
- `LazyVerticalGrid` 2 kolom + paginasi bertahap 24 item saat scroll mendekati akhir; tanpa memuat seluruh galeri sekaligus.
- Thumbnail lewat Coil (cache memori/disk bawaan yang dibatasi); pemutar video dihentikan (`stopPlayback`) saat dialog pratinjau ditutup.
- Palet tetap Clean Flat Light; tanpa emoji dan tanpa tombol placeholder.
