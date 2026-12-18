# ACORLINK 0.8.0 — ACOR + AndroLink dalam satu aplikasi

ACORLINK adalah ACOR 0.7.2 yang diupgrade: seluruh kemampuan AndroLink v2 (Patchbay 8x8, Router, Monitor Mixer)
dipindahkan ke dalam aplikasi sebagai port native sendiri, dan Pipeline ACOR diperluas menjadi rantai 15 unit
dengan sumber/tujuan kartu ALSA. Package tetap `com.acor.audio`, jadi memasangnya menimpa ACOR lama.

## Yang baru
- **Port AndroLink (mandiri, tanpa Termux):** `androlink_engine` (matriks 8x8), `router`, `monitor_mixer`,
  `androlink_test` dibuild dari sumber asli (tidak diubah) lewat `native/build_native.sh` dan dibungkus ke APK.
  Dua server lokal: Patchbay `127.0.0.1:8899`, Router+Monitor `127.0.0.1:8898`, dibuka dari layar ACORLINK.
  Server hanya melayani WebView aplikasi ini (cookie token + cek Host).
- **Jembatan ALSA baru:** `acor_src` (kartu -> Pipeline) dan `acor_sink` (Pipeline -> kartu).
- **Pipeline 15 unit:** 13 unit baru + ACOR MIX + ACOR EQ lama. Urutan bisa digeser, semua tersimpan.
  Cara menambah unit lagi: `docs/UNIT-GUIDE.md`.
- Sumber Pipeline: aplikasi (AudioPlaybackCapture) **atau** kartu ALSA. Tujuan: perangkat Android **atau** kartu ALSA.
- Layanan ACORLINK bisa menyala otomatis saat boot (hanya jika Anda mengaktifkannya).

## Syarat
- Android 8.0+ (Pipeline sumber aplikasi: Android 10+), arm64.
- Root (Magisk) untuk Patchbay, Router, Monitor, dan sumber/tujuan ALSA. Tanpa root, Pipeline aplikasi -> perangkat Android tetap jalan.
- Jangan jalankan server Python AndroLink di Termux bersamaan (port 8899/8898 bentrok).

## Build
CI (`.github/workflows/build.yml`): build biner native (NDK + tinyalsa) -> `bin/`, lalu `gradle assembleDebug`.
Artefak: `ACORLINK-APK`, `ACORLINK-biner`. Gradle 8.7, AGP 8.6.1, Kotlin 2.0.21, Java 17, compileSdk 35.

## Status pengujian (jujur)
- Teruji otomatis di PC: semua logika DSP 15 unit + penyimpanan rantai (`tools/dsp-test`), logika `acor_sink`/`acor_src` (`tools/native-test`), semua C native terkompilasi.
- **Belum teruji:** kompilasi Kotlin/Android penuh dan jalannya di perangkat (tidak ada Android SDK/NDK di lingkungan penyusun). Build pertama di CI bisa menampilkan galat kecil; kirim log `ACORLINK-build-log`.
- Nomor kartu bawaan ALSA (kartu 2, perangkat 1 untuk masuk / 0 untuk keluar, 8 kanal) meniru AndroLink untuk Samsung M31; ubah di layar Pipeline bila perangkat lain.
- Peringatan keselamatan ACOR tetap berlaku: USB Soundcard (UAC) belum aktif; lihat `USB-SOUNDCARD-IMPLEMENTATION.md`.
