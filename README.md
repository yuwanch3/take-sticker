# Take Sticker (POC)

Aplikasi Android **proof-of-concept** untuk mengumpulkan stiker WhatsApp dan
menyimpannya sebagai gambar asli (PNG / WebP).

Aplikasi ini membungkus `web.whatsapp.com` di dalam WebView, menyuntikkan hook
kecil, lalu menangkap WebP yang sudah didekripsi WhatsApp. Tidak ada server,
tidak ada upload — semua diproses di HP.

> Bukan aplikasi resmi WhatsApp. Gunakan dengan akun sendiri dan wajar.

## Status

POC. Tujuannya membuktikan bahwa:

1. WhatsApp Web bisa login dan berjalan di WebView Android.
2. Stiker bisa ditangkap sebagai WebP asli (bukan screenshot).
3. Hasilnya bisa ditampilkan dan diekspor dengan kualitas utuh.

## Kebutuhan

- Android 8.0+ (minSdk 26)
- WebView/Chrome modern (disarankan update lewat Play Store)
- Akun WhatsApp aktif (disarankan nomor cadangan untuk eksperimen)

## Build lewat GitHub Actions

1. Upload folder ini ke repository GitHub.
2. Buka tab **Actions** → workflow **Build APK**.
3. Tunggu selesai, lalu unduh artifact `take-sticker-debug-<nomor>`.
4. Di dalam ZIP artifact ada `app-debug.apk` — pasang di HP (izinkan
   "Install unknown apps").

Workflow berjalan otomatis saat push ke `main`/`master`, saat pull request, atau
manual lewat **Run workflow**.

## Build manual

```powershell
# butuh JDK 17+ dan Android SDK (platform 36, build-tools 36)
.\gradlew.bat :app:assembleDebug

# hasil
app\build\outputs\apk\debug\app-debug.apk

adb install -r app\build\outputs\apk\debug\app-debug.apk
```

## Cara pakai

1. Buka aplikasi → halaman WhatsApp Web muncul.
2. Login:
   - Scan QR dari HP/perangkat lain, **atau**
   - pilih **Link with phone number** di WhatsApp Web, lalu masukkan kode 8 digit
     dari WhatsApp di HP yang sama.
3. Buka chat yang ada stikernya, atau buka panel stiker dan pilih tiap pack.
4. Stiker otomatis terkumpul. Tombol **Stiker (n)** di kanan atas membuka galeri.
5. Pilih **Simpan PNG** (gambar statis, transparan) atau **Simpan WebP**
   (mempertahankan animasi). File masuk ke `Pictures/TakeSticker`.
6. Tekan lama tombol **Stiker (n)** untuk melihat versi WebView dan status hook.

## Kriteria lolos POC

- [ ] WhatsApp Web terbuka dan bisa login.
- [ ] Sesi tetap login setelah aplikasi ditutup-buka.
- [ ] Stiker statis tertangkap sebagai WebP.
- [ ] Stiker animasi tertangkap dan file `.webp` masih bergerak.
- [ ] Export PNG punya area transparan.
- [ ] Pindah pack di panel stiker menambah stiker baru.
- [ ] Tidak crash setelah ±50 stiker.

Kalau salah satu gagal, proyek berhenti di POC (sesuai keputusan awal).

## Batasan

- Hanya stiker yang **dimuat WhatsApp Web** yang tertangkap. Stiker yang tidak
  pernah tampil di Web tidak akan terdeteksi.
- Ini bukan akses ke penyimpanan privat WhatsApp di HP.
- Animasi tidak bisa jadi PNG beranimasi (PNG hanya frame pertama); gunakan WebP
  untuk animasi.
- WhatsApp bisa mengubah halaman sewaktu-waktu, sehingga hook perlu dirawat.
- WebView tertentu bisa ditolak WhatsApp. Kalau terjadi, update WebView/Chrome.

## Struktur

```
app/src/main/
├─ java/com/takesticker/
│  ├─ TakeStickerApp.kt
│  ├─ MainActivity.kt              # WebView + injeksi + tombol galeri
│  ├─ web/StickerBridge.kt         # JS -> Kotlin
│  ├─ data/Sticker.kt
│  ├─ data/StickerRepository.kt    # simpan + dedupe SHA-256
│  ├─ data/WebpInfo.kt             # parser header WebP
│  ├─ ui/GalleryActivity.kt
│  ├─ ui/StickerAdapter.kt
│  └─ export/StickerExporter.kt    # PNG / WebP ke MediaStore
├─ res/raw/hook.js                 # hook createObjectURL + DOM fallback
└─ res/layout/...
```

## Privasi

- Tidak ada permission jaringan selain `INTERNET` (untuk WhatsApp Web).
- Tidak ada analytics, tidak ada server.
- File stiker disimpan di storage privat aplikasi, lalu disalin ke galeri saat
  kamu menekan tombol simpan.
