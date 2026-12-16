# AGENTS.md — PocketShare

Instruksi ini berlaku untuk semua agent yang bekerja di repo ini. Baca juga
`README.md`, `app/build.gradle.kts`, `docs/RELEASE_CHECKLIST.md`, dan
`.github/workflows/ci.yml` sebelum mengubah kode.

## 1. Lingkungan kerja

- Repo: PocketShare, branch utama `master`. Remote masih menyimpan `main` yang
  tertinggal; jangan memakai atau push ke `main`.
- Multi-modul: `:app` (Compose UI, MVVM + Hilt, FGS), `:core` (model, token,
  PBKDF2, rate limiter, sanitasi), `:data` (Room, DataStore, SAF, Keystore, log
  redacted), `:server` (Ktor CIO, rute `/s/{token}`, streaming, ZIP, pratinjau),
  `:tunnel` (supervisi `cloudflared`, backoff, parser log).
- Package `dev.pocketshare`, JDK 17, compileSdk/targetSdk 36, minSdk 26.
- Versi aplikasi ada di `app/build.gradle.kts` (`versionCode`, `versionName`).
  Nilai default saat ini `10110` / `1.1.10`; CI menurunkannya dari tag, jadi
  default lokal wajib ikut dinaikkan saat rilis.
- Changelog aplikasi ada di `app/src/main/assets/changelog.json`, bukan di
  `README.md`, dan dibaca About screen.
- Workflow CI/release: `.github/workflows/ci.yml` (job `check`,
  `build-and-test`, `release`).
- Alat yang tersedia: `git`, `gh` (sudah terautentikasi), `curl`. File sementara
  gunakan `/tmp/pocketshare`.
- Lingkungan agent tidak punya Android SDK. **Jangan menjalankan Gradle, build,
  atau test secara lokal** kecuali diminta eksplisit. Validasi hanya lewat
  GitHub Actions.
- Jangan menyentuh atau menghapus perubahan pengguna yang tidak terkait.
- Jangan commit `local.properties`, `*.jks`, `*.keystore`,
  `keystore.properties`, `build/`, `.gradle/`, `.build/`,
  `app/src/main/jniLibs/`, `*.apk`, `*.aab`, atau file secret.
- Jangan pernah menampilkan isi secret, token tunnel, token share, atau password
  di log maupun jawaban.

## 2. Alur kerja

1. Baca file terkait, `git status`, dan `git log -5`.
2. Buat perubahan sekecil mungkin. Ikuti arsitektur, nama, dan gaya yang sudah
   ada. Jangan refactor di luar kebutuhan.
3. Cek statis: `git diff --check`, cari `TODO`/placeholder, dan pastikan tidak
   ada file yang tidak sengaja ikut berubah.
4. Commit dengan pesan ringkas. Repo ini memakai bahasa Inggris untuk commit
   (contoh: `Include ...`, `Drop ...`, `Fix ...`). Commit rilis memakai format
   `Release <versi>: <ringkasan>`.
5. Push ke `master`, lalu tunggu CI hijau.
6. Jangan membuat tag sebelum test di commit yang sama hijau.
7. Tidak ada jalur build signed manual di CI; build signed hanya dibuat job
   `release` saat tag. Kalau perlu build signed lokal, minta pengguna dan pakai
   env `POCKETSHARE_KEYSTORE*` seperti di `docs/RELEASE_CHECKLIST.md`, lalu
   pastikan tidak ada secret yang tercetak.
8. Baru buat tag `v<versi>` dan push tag.
9. Tunggu job release hijau. Unduh dan verifikasi artefak.
10. Minta pengguna menguji di perangkat. Jangan klaim "sudah dites" jika belum.

## 3. Versi dan changelog

- Satu rilis = satu versi. Naikkan patch satu langkah setiap rilis.
- `versionCode` diturunkan dari tag dengan rumus
  `major * 10000 + minor * 100 + patch` (contoh `v1.1.7` → `10107`), selalu naik,
  dan tidak pernah dipakai ulang.
- Jangan memakai suffix `-fix`, `-patch`, atau tanggal.
- Jangan lompat ke minor/major (misalnya `1.2.0` atau `2.0.0`) tanpa persetujuan
  eksplisit.
- `versionName` harus sama persis dengan tag tanpa prefix `v` dan field
  `version` di `changelog.json`.
- Setiap rilis wajib punya entri di `app/src/main/assets/changelog.json` dengan
  field `version`, `date` (`YYYY-MM-DD`), `title`, `title_id`, `highlights`, dan
  `highlights_id`. Teks Inggris dan Indonesia sama-sama wajib.
- Entri terbaru berada di **paling atas** array `releases`; About screen membaca
  urutan file apa adanya. Jangan menulis ulang entri lama; hanya boleh merapikan
  urutan atau typo.
- Catatan rilis menjelaskan dampak ke pengguna, bukan detail internal, dan harus
  jujur: jangan mengklaim fitur yang belum diuji di perangkat.
- GitHub Release memakai `generate_release_notes: true`; `changelog.json` adalah
  changelog dalam aplikasi.

## 4. CI/CD dan signing

- Test berjalan pada push/PR non-tag ke `master` (juga `main`/`develop`).
- Job `release` berjalan pada tag `v*` (atau saat GitHub Release published);
  tag melewati `check` dan `build-and-test`, jadi test harus hijau di `master`
  sebelum tag dibuat.
- CI menurunkan `POCKETSHARE_VERSION_NAME`/`POCKETSHARE_VERSION_CODE` dari tag
  dan gagal jika tag bukan `vMAJOR.MINOR.PATCH`.
- Build release ditandatangani dengan secret:
  - `POCKETSHARE_KEYSTORE_BASE64`
  - `POCKETSHARE_KEYSTORE_PASSWORD`
  - `POCKETSHARE_KEY_ALIAS`
  - `POCKETSHARE_KEY_PASSWORD`
- Artefak rilis: `PocketShare-<versi>.apk` dan `PocketShare-<versi>.aab`,
  ditempel ke GitHub Release (bukan workflow artifact).
- Jangan publikasikan APK unsigned.
- Verifikasi rilis: `apksigner verify --print-certs`, pastikan
  `libcloudflared.so` ada di APK, unduh aset, jalankan `sha256sum`, dan catat
  ukuran byte APK/AAB.
- Workflow menghapus workflow artifact lama dari run sebelumnya; kebijakan prune
  ini jangan diubah tanpa diminta. GitHub Release tidak ikut dihapus.
- Jika CI gagal: baca log lengkap, perbaiki file terkait saja, push ulang, dan
  ulangi. Jangan menurunkan versi atau menghapus test hanya agar hijau.

## 5. Build release dan ukuran APK

- Release memakai R8: `isMinifyEnabled = true` dan `isShrinkResources = true`.
- Jangan menambah aturan ProGuard yang terlalu luas. Aturan Ktor dan coroutines
  yang sudah ada di `app/proguard-rules.pro` dipertahankan; untuk kode baru yang
  diakses lewat reflection, tambahkan keep rule spesifik untuk class/constructor
  tersebut, bukan seluruh package.
- Aturan keep yang wajib dipertahankan adalah aturan serialisasi
  `kotlinx.serialization` untuk `dev.pocketshare.**` (Companion, `$$serializer`,
  dan `KSerializer`), karena model disimpan sebagai JSON.
- APK membawa `lib/arm64-v8a/libcloudflared.so` dan `lib/x86_64/libcloudflared.so`
  (`useLegacyPackaging = true`); jangan menghapus salah satu ABI.
- Baseline v1.1.6: APK signed sekitar 23,3 MB (23.330.982 byte), AAB sekitar
  27,7 MB (27.654.158 byte). Kenaikan wajar berasal dari binary cloudflared.
  Jika ukuran melonjak, periksa `classes.dex`, `resources.arsc`, dan aset besar
  sebelum menambah dependency baru.
- Binary cloudflared diambil lewat `./scripts/fetch-cloudflared.sh` (source
  ter-pin, patch DNS Android, verifikasi SHA-256) dan tidak di-commit.
- Dukungan bahasa: `values/` (Inggris) dan `values-in/` (Indonesia). Setiap
  string baru harus ada di keduanya; jangan menambah bahasa baru tanpa diminta.
- Jangan mengorbankan kompatibilitas data pengguna demi mengecilkan APK.

## 6. Kompatibilitas data

- Share, riwayat, dan pengaturan disimpan lewat Room, DataStore, dan JSON hasil
  ekspor (`PortableSettings`). Jangan mengganti nama kolom, enum, atau key JSON
  tanpa migrasi.
- Data lama harus tetap terbaca setelah update. Jika format berubah, tulis
  migrasi dan unit test untuk data versi lama.
- Ekspor pengaturan memuat hostname dan token named tunnel sebagai teks biasa.
  Perlakukan file itu sebagai rahasia: jangan mencetak isinya, jangan mengunggah
  ke mana pun, dan jangan mengubah format tanpa migrasi impor.
- File pengguna diakses lewat SAF dan tidak boleh dihapus atau dipindahkan tanpa
  aksi eksplisit dari pengguna.
- Jangan menambahkan analytics, telemetri, akun, atau pengumpulan data. Satu-
  satunya pihak ketiga adalah Cloudflare Tunnel.

## 7. Gaya komunikasi

- Bahasa Indonesia, ringkas, langsung ke hasil.
- Laporkan: apa yang berubah, bukti CI (run ID/status), hash dan ukuran APK,
  serta hal yang perlu dites.
- Jangan mengklaim sukses tanpa bukti CI. Jika belum bisa diverifikasi, katakan
  terus terang.
- Jika ada keputusan desain yang berisiko, jelaskan pilihan dan konsekuensinya
  sebelum menerapkannya.

## 8. Checklist rilis

- [ ] Perubahan sesuai permintaan, tanpa regresi yang diketahui.
- [ ] `git diff --check` bersih.
- [ ] Tidak ada secret atau artefak build (APK/AAB/jniLibs) yang ikut ter-commit.
- [ ] `versionCode` dan `versionName` default di `app/build.gradle.kts`
      dinaikkan.
- [ ] Entri `changelog.json` untuk versi baru ada di paling atas, lengkap
      Inggris + Indonesia.
- [ ] Unit test CI hijau di `master`.
- [ ] Tag `v<versi>` dibuat dan job release hijau.
- [ ] APK dan AAB tersedia; hash cocok; ukuran dilaporkan.
- [ ] Pengguna diberi checklist tes perangkat (lihat `docs/TEST_MATRIX.md`).

## 9. Perintah referensi

```bash
# Cek perubahan
git status
git diff --check

# Push dan tunggu test
git push origin master
gh run list --workflow=ci.yml --branch master --limit 3
gh run watch <run-id> --exit-status

# Rilis
git tag -a v<versi> -m "Release <versi>: <ringkasan>"
git push origin v<versi>

# Verifikasi rilis
gh release view v<versi> --json tagName,assets
gh release download v<versi> --pattern 'PocketShare-*' --dir /tmp/pocketshare
sha256sum /tmp/pocketshare/PocketShare-<versi>.apk
```

Test suite lengkap yang dijalankan CI:

```bash
./gradlew :core:test :server:test :data:testDebugUnitTest \
  :app:testDebugUnitTest :tunnel:test
```
