package com.acor.audio

/**
 * ACOR is the parent manager. Units are independent capabilities owned by ACOR.
 * This registry describes unit identity and readiness; it does not pretend to
 * register a system audio device.
 */
data class ACORUnitDescriptor(
    val id: String,
    val title: String,
    val description: String,
    val statusLabel: String,
    val inputChannels: Int,
    val outputChannels: Int,
    val backendReady: Boolean
)

object ACORUnitRegistry {
    val units: List<ACORUnitDescriptor> = listOf(
        ACORUnitDescriptor(
            id = "virtual_soundcard",
            title = "UNIT 01 • VIRTUAL SOUNDCARD",
            description = "Unit ini ditujukan untuk menggabungkan sumber audio fisik dan internal, lalu menyediakan jalur audio dua arah pada tingkat sistem Android. Registrasi perangkat sistem belum diaktifkan pada versi ini.",
            statusLabel = "RANCANGAN UNIT • BACKEND SISTEM BELUM TERSEDIA",
            inputChannels = 2,
            outputChannels = 2,
            backendReady = false
        ),
        ACORUnitDescriptor(
            id = "link_patchbay",
            title = "UNIT 02 • LINK PATCHBAY 8x8",
            description = "Matriks routing 8 masuk x 8 keluar (engine native androlink_engine, kartu ALSA 2). Diambil dari AndroLink v2 dan dikendalikan lewat halaman web lokal :8899.",
            statusLabel = "NATIVE • BUTUH ROOT • TERUJI DI PERANGKAT SAAT DIJALANKAN",
            inputChannels = 8,
            outputChannels = 8,
            backendReady = true
        ),
        ACORUnitDescriptor(
            id = "link_router",
            title = "UNIT 03 • LINK ROUTER + MONITOR",
            description = "Router stereo satu jalur antar dua kartu ALSA (router) dan pemantau sakelar mixer real-time (monitor_mixer). Halaman web lokal :8898.",
            statusLabel = "NATIVE • BUTUH ROOT • TERUJI DI PERANGKAT SAAT DIJALANKAN",
            inputChannels = 2,
            outputChannels = 2,
            backendReady = true
        ),
        ACORUnitDescriptor(
            id = "alsa_bridge",
            title = "UNIT 04 • JEMBATAN ALSA UNTUK PIPELINE",
            description = "acor_src dan acor_sink membawa audio antara kartu ALSA dan Pipeline, sehingga rantai 15 unit bisa memproses sumber/tujuan fisik tanpa bergantung pada rute Android.",
            statusLabel = "NATIVE • BUTUH ROOT • DIPILIH DI LAYAR PIPELINE",
            inputChannels = 2,
            outputChannels = 2,
            backendReady = true
        )
    )
}
