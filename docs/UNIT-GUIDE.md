# Menambah unit Pipeline ACORLINK

Pipeline membaca semua unit dari satu katalog (`UnitCatalog` di `DspUnits.kt`). Layar Pipeline, penyimpanan
pengaturan, urutan rantai, dan label di Peta Jalur mengikuti katalog itu otomatis. Menambah unit = 2 langkah:

1. **Tulis kelas** yang mengimplementasikan `ChainUnit`:
   ```kotlin
   class ContohUnit(private val rate: Int) : ChainUnit {
       private var gain = 1f
       override fun update(v: FloatArray) { gain = v[0] }       // urutan sama dengan daftar params
       override fun reset() {}                                   // dipanggil saat unit diaktifkan lagi
       override fun process(buf: FloatArray, frames: Int) {      // stereo interleaved L,R,L,R... float -1..1
           for (i in 0 until frames * 2) buf[i] *= gain
       }
   }
   ```
2. **Daftarkan** satu baris di `UnitCatalog.all`:
   ```kotlin
   UnitSpec("contoh", "CONTOH", "Penjelasan singkat",
       listOf(ParamSpec("gain", "Penguatan", 0f, 2f, 1f, "", 0.05f))) { ContohUnit(it) }
   ```
   `ParamSpec(toggle = true)` membuat kotak centang (nilai 0/1) alih-alih penggeser.

Aturan: jangan alokasi memori di `process()` (jalan di thread audio tiap 20 ms), pakai `rate` untuk waktu dalam ms,
dan jaga keluaran tetap finit (tidak NaN). Unit baru otomatis ditambahkan di akhir rantai pengguna yang sudah ada.
Tambahkan uji di `tools/dsp-test/Test.kt` lalu jalankan `tools/dsp-test/run.sh`.

## Unit bawaan (15)
DC BLOCK, LOW CUT, NOISE GATE, ACOR EQ (3 pita), KOMPRESOR, DRIVE, LEBAR STEREO, BALANCE L/R, BALIK FASE,
TUKAR L/R, MONO, DELAY / GEMA, HIGH CUT, ACOR MIX, LIMITER. Urutan itu juga urutan bawaan sinyal.
