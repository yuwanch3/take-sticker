# Take Sticker

Aplikasi Android untuk menyimpan stiker WhatsApp sebagai gambar asli **PNG / WebP**.

Versi 0.2.0 tidak memakai WhatsApp Web, WebView, login, QR, atau nomor telepon.
Aplikasi membaca file `.webp` yang WhatsApp sudah simpan di HP, lewat pemilih
folder bawaan Android (Storage Access Framework).

> Bukan aplikasi resmi WhatsApp. Gunakan dengan wajar.

## Cara kerja

WhatsApp Android menyimpan stiker yang pernah dikirim/diterima sebagai `.webp`:

```
Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Stickers
```

Stiker dari pack yang ditambahkan ada di:

```
Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Backup Excluded Stickers
```

Kamu memilih folder itu **sekali** di aplikasi. Setelah izin folder tersimpan,
aplikasi bisa memindai dan mengekspor stiker kapan saja tanpa login.

- Tanpa root
- Tanpa WebView
- Tanpa split-screen
- Tanpa HP kedua
- Tanpa izin internet
- File WebP asli, animasi tetap utuh

## Kebutuhan

- Android 8.0+ (minSdk 26)
- WhatsApp atau WhatsApp Business sudah pernah mengirim/menerima stiker
- File manager bawaan Android (untuk pemilih folder)

## Cara pakai

1. Kirim atau terima stiker di WhatsApp supaya filenya tersimpan.
2. Buka **Take Sticker**.
3. Tekan **Pilih folder stiker**.
4. Masuk ke:
   `Android → media → com.whatsapp → WhatsApp → Media → WhatsApp Stickers`
5. Tekan **Use this folder / Gunakan folder ini** lalu **Allow**.
6. Untuk stiker pack, tekan **Tambah folder lain** dan pilih:
   `Android → media → com.whatsapp → WhatsApp → Media → WhatsApp Backup Excluded Stickers`
7. Tekan **Pindai ulang**.
8. Buka **Galeri**. Ketuk satu stiker untuk menyimpannya, atau tekan
   **Simpan semua PNG** / **Simpan semua WebP**.
9. File masuk ke `Pictures/TakeSticker`.

Untuk WhatsApp Business, folder ada di `com.whatsapp.w4b`.

## Build lewat GitHub Actions

Workflow ada di `.github/workflows/build-apk.yml`.

1. Push ke branch `main`/`master`, atau jalankan **Build APK** manual dari tab
   **Actions**.
2. Setelah selesai, buka artifact `take-sticker-debug-apk`.
3. Di dalamnya ada `app-debug.apk` — pasang di HP (izinkan "Install unknown
   apps").

Untuk membuat release baru, push tag:

```powershell
git tag -a v0.2.0 -m "Take Sticker v0.2.0"
git push origin v0.2.0
```

Workflow akan build APK, upload artifact, lalu membuat GitHub Release otomatis.

## Build manual

```powershell
# butuh JDK 17+ dan Android SDK (platform 36, build-tools 36)
.\gradlew.bat :app:assembleDebug

# hasil
app\build\outputs\apk\debug\app-debug.apk

adb install -r app\build\outputs\apk\debug\app-debug.apk
```

## Batasan

- Hanya stiker yang **pernah dikirim/diterima** atau **pernah diunduh** yang ada
  di folder. Stiker yang belum pernah muncul di chat tidak bisa dibaca.
- Aplikasi tidak mengubah atau menghapus file asli WhatsApp.
- PNG hanya menyimpan frame pertama. Gunakan WebP untuk stiker animasi.
- Kalau folder dipindahkan/dihapus, pilih ulang foldernya.
- Beberapa file manager/OS bisa menyembunyikan folder `Android/media`; gunakan
  pemilih folder dari aplikasi ini, bukan file manager biasa.

## Struktur

```
app/src/main/
├─ java/com/takesticker/
│  ├─ TakeStickerApp.kt
│  ├─ MainActivity.kt              # pilih folder + status scan
│  ├─ data/Sticker.kt
│  ├─ data/StickerFolder.kt
│  ├─ data/ScanState.kt
│  ├─ data/StickerRepository.kt    # baca folder SAF + index stiker
│  ├─ data/WebpInfo.kt             # parser header WebP
│  ├─ ui/GalleryActivity.kt
│  ├─ ui/StickerAdapter.kt
│  └─ export/StickerExporter.kt    # PNG / WebP ke MediaStore
├─ res/layout/...
└─ res/values/strings.xml
```

## Privasi

- Tidak ada permission `INTERNET`.
- Tidak ada analytics, server, atau upload.
- Aplikasi hanya membaca folder yang kamu pilih.
- File asli stiker tidak diubah/dihapus.
- File hasil ekspor ditulis ke `Pictures/TakeSticker` lewat MediaStore.
