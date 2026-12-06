# Take Sticker

Aplikasi Android untuk menyimpan stiker WhatsApp sebagai gambar asli **PNG / WebP**.

Versi 0.2.1 tidak memakai WhatsApp Web, WebView, login, QR, atau nomor telepon.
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

## Favorit

WhatsApp menyimpan daftar favoritnya di database privat aplikasi, yang tidak
bisa dibaca aplikasi lain tanpa root. Yang bisa dibaca adalah backup WhatsApp di:

```
Android/media/com.whatsapp/WhatsApp/Backups/Stickers
```

Nama setiap file di folder itu adalah **fingerprint SHA-256** dari stiker yang
disimpan WhatsApp (favorit, yang terakhir dipakai, dan yang kamu buat sendiri).
Aplikasi menghitung fingerprint yang sama untuk stiker yang ditemukan, lalu
menandainya **FAV**.

Karena itu:

- Tambahkan `Backups/Stickers` sebagai **folder favorit**.
- Nyalakan **Hanya tampilkan favorit** untuk menyaring.
- Favorit yang **belum pernah dikirim/diterima** tidak ada di folder chat,
  jadi belum bisa dibaca. Kirim sekali ke diri sendiri agar muncul.
- Daftar backup juga memuat stiker yang terakhir dipakai, bukan hanya favorit.

## Kebutuhan

- Android 8.0+ (minSdk 26)
- WhatsApp atau WhatsApp Business sudah pernah mengirim/menerima stiker
- File manager bawaan Android (untuk pemilih folder)

## Cara pakai

1. Kirim atau terima stiker di WhatsApp supaya filenya tersimpan.
2. Buka **Take Sticker**.
3. Tekan **Pilih folder stiker chat**.
4. Masuk ke:
   `Android → media → com.whatsapp → WhatsApp → Media → WhatsApp Stickers`
5. Tekan **Use this folder / Gunakan folder ini** lalu **Allow**.
6. Untuk stiker pack, tekan **Tambah folder stiker pack** dan pilih:
   `Android → media → com.whatsapp → WhatsApp → Media → WhatsApp Backup Excluded Stickers`
7. Untuk favorit, tekan **Pilih folder favorit** dan pilih:
   `Android → media → com.whatsapp → WhatsApp → Backups → Stickers`
8. Tekan **Pindai ulang**.
9. Buka **Galeri**. Ketuk satu stiker untuk menyimpannya, atau tekan
   **Simpan semua PNG** / **Simpan semua WebP**.
10. File masuk ke `Pictures/TakeSticker`.

Untuk WhatsApp Business, folder ada di `com.whatsapp.w4b` dengan nama
`WhatsApp Business ...`.

## Kalau scan menemukan 0 stiker

Kalau ada tulisan **"file dilewati"**, ketuk **Lihat detail file yang dilewati**.
Dialog itu menunjukkan alasan per file (tidak bisa dibaca, bukan WebP, terlalu
besar, header rusak) dan daftar contohnya. Tombol **Salin** menyalin detail itu
supaya mudah dilaporkan.

Penyebab umum dan solusinya:

- **Folder salah** — pastikan yang dipilih berisi file `.webp`, bukan folder
  induk `Media`.
- **Stiker belum pernah dikirim/diterima** — kirim sekali di WhatsApp.
- **Folder dipindah/dihapus** — pilih ulang foldernya.
- **Penyedia folder tidak melaporkan ukuran file** — versi 0.2.1 tidak lagi
  mewajibkan ukuran file; scanner membaca isi file langsung.

## Build lewat GitHub Actions

Workflow ada di `.github/workflows/build-apk.yml`.

1. Push ke branch `main`/`master`, atau jalankan **Build APK** manual dari tab
   **Actions**.
2. Setelah selesai, buka artifact `take-sticker-debug-apk`.
3. Di dalamnya ada `app-debug.apk` — pasang di HP (izinkan "Install unknown
   apps").

APK memakai keystore debug tetap (`keystore/debug.keystore`), jadi versi-versi
berikutnya bisa dipasang langsung di atas versi lama. Kalau kamu memasang
v0.2.0 dari build Actions sebelumnya, kuncinya berbeda: **uninstall v0.2.0
sekali**, lalu pasang v0.2.1.

Untuk membuat release baru, push tag:

```powershell
git tag -a v0.2.1 -m "Take Sticker v0.2.1"
git push origin v0.2.1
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
- Daftar favorit persis ada di database privat WhatsApp. Aplikasi memakai
  fingerprint dari `Backups/Stickers`; daftar itu juga memuat stiker yang
  terakhir dipakai dan yang kamu buat.
- Aplikasi tidak mengubah atau menghapus file asli WhatsApp.
- PNG hanya menyimpan frame pertama. Gunakan WebP untuk stiker animasi.
- Kalau folder dipindahkan/dihapus, pilih ulang foldernya.

## Struktur

```
app/src/main/
├─ java/com/takesticker/
│  ├─ TakeStickerApp.kt
│  ├─ MainActivity.kt              # pilih folder + status scan + filter favorit
│  ├─ data/Sticker.kt
│  ├─ data/StickerFolder.kt        # jenis folder: chat / pack / favorit
│  ├─ data/ScanState.kt            # hasil scan + alasan file dilewati
│  ├─ data/StickerRepository.kt    # baca folder SAF, fingerprint favorit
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
