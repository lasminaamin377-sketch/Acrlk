# ACOR USB Soundcard — Checklist Pemeriksaan dan Penerapan

Target: Samsung M31 bertindak sebagai USB Audio Device untuk komputer dan HP Android lain. Sasaran fungsi: playback M31 → host dan capture host → M31, bila dukungan kernel dan audio backend memungkinkan.

## A. Pemeriksaan prasyarat
- [ ] Pastikan model, build Android, versi kernel, dan arsitektur perangkat tercatat.
- [ ] Pastikan USB controller perangkat (UDC) muncul.
- [ ] Pastikan ConfigFS USB Gadget tersedia dan dapat dibaca.
- [ ] Identifikasi gadget vendor yang sedang aktif dan fungsi USB yang dipakai (MTP, ADB, RNDIS, dan lainnya).
- [ ] Cari dukungan fungsi USB Audio Gadget UAC1.
- [ ] Cari dukungan fungsi USB Audio Gadget UAC2.
- [ ] Periksa apakah fungsi UAC dibangun sebagai modul atau built-in.
- [ ] Periksa batasan SELinux dan izin akses terhadap konfigurasi gadget.
- [ ] Simpan hasil pemeriksaan sebagai baseline sebelum perubahan.

## B. Keputusan jalur penerapan
- [ ] **Jalur A:** UDC + ConfigFS + UAC tersedia. Lanjutkan integrasi gadget dan audio bridge.
- [ ] **Jalur B:** UDC + ConfigFS tersedia, tetapi UAC tidak tersedia. Siapkan dukungan kernel/vendor yang kompatibel; aplikasi tidak dapat menciptakan fungsi kernel.
- [ ] **Jalur C:** gadget vendor tidak dapat dikelola dengan aman. Jangan mengambil alih UDC; evaluasi integrasi vendor/kernel khusus atau perangkat USB audio eksternal.
- [ ] Pastikan ada cara pemulihan USB yang dapat dilakukan tanpa mengandalkan koneksi ADB yang sedang dipakai.

## C. Penerapan USB Audio Gadget (hanya Jalur A)
- [ ] Dokumentasikan konfigurasi gadget Samsung saat ini sebelum membuat perubahan.
- [ ] Tentukan profil UAC paling kompatibel yang benar-benar didukung kernel dan host.
- [ ] Tetapkan descriptor USB, identitas produk ACOR, format PCM, sample rate, resolusi sampel, dan jumlah kanal.
- [ ] Siapkan konfigurasi terpisah dan mekanisme rollback.
- [ ] Pastikan fungsi MTP/ADB/vendor yang penting tidak tertimpa.
- [ ] Hubungkan fungsi UAC ke konfigurasi gadget melalui mekanisme yang sesuai dengan implementasi Samsung.
- [ ] Bind ke UDC hanya setelah pemeriksaan konflik dan rollback lulus.
- [ ] Verifikasi descriptor USB dari sisi host; jangan mengandalkan nama tampilan aplikasi.

## D. Penerapan audio bridge
- [ ] Identifikasi endpoint PCM USB UAC yang dibuat kernel.
- [ ] Identifikasi jalur ALSA/Audio HAL yang dapat mengakses endpoint tersebut.
- [ ] Buat bridge playback ACOR → USB.
- [ ] Buat bridge capture USB → ACOR bila endpoint capture tersedia.
- [ ] Negosiasikan format, sample rate, kanal, dan clock.
- [ ] Terapkan buffering yang stabil dan penanganan underrun/overrun.
- [ ] Ukur latensi dan sinkronisasi dua arah.
- [ ] Tangani start/stop, suspend/resume, disconnect, dan reconnect.
- [ ] Jangan tandai backend siap sebelum aliran PCM nyata berhasil.

## E. Pengujian kompatibilitas
- [ ] Uji deteksi pada komputer Windows dengan driver USB Audio Class bawaan.
- [ ] Uji deteksi pada macOS.
- [ ] Uji deteksi pada Linux.
- [ ] Uji HP Android yang mendukung USB Host dan USB audio eksternal.
- [ ] Uji playback dari M31 ke host.
- [ ] Uji capture dari host ke M31.
- [ ] Uji pemutusan dan penyambungan ulang.
- [ ] Uji pergantian mode USB serta fungsi MTP/ADB.
- [ ] Catat perangkat/format yang tidak kompatibel dan sesuaikan profil secara terukur.

## F. Pemulihan dan kriteria selesai
- [ ] Uji prosedur unbind dan pemulihan gadget vendor.
- [ ] Pastikan perangkat tetap dapat diisi daya dan kembali ke mode USB normal.
- [ ] Pastikan kegagalan audio tidak membuat USB macet.
- [ ] Pastikan ACOR menampilkan status gagal/siap berdasarkan bukti backend, bukan asumsi.
- [ ] Nyatakan **USB SOUNDCARD AKTIF** hanya jika host mendeteksi descriptor UAC dan playback/capture yang ditargetkan benar-benar mengalir.

## Batas teknis
UAC1/UAC2 harus tersedia pada kernel/implementasi USB Gadget perangkat. Shizuku atau aplikasi Android tidak dapat menambahkan fungsi kernel yang tidak dikompilasi. Konfigurasi gadget Samsung bersifat vendor-specific; jangan menerapkan konfigurasi generik secara membabi buta karena dapat mengganggu ADB, MTP, atau fungsi USB lainnya.

## Urutan kerja setelah paket dipasang
1. Jalankan tombol **DIAGNOSTIK USB GADGET / UAC (ROOT)** pada ACOR.
2. Salin seluruh hasil diagnostik.
3. Cocokkan hasil dengan Jalur A/B/C di atas.
4. Baru siapkan patch penerapan spesifik berdasarkan hasil perangkat nyata.
