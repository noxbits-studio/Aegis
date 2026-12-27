# Aegis v1.0.3-alpha

## Perbaikan & Peningkatan

### Keybox Gist Sync
- Memperbarui default URL Gist ke endpoint `/raw` dinamis tanpa *commit hash* dan tanpa nama file tetap agar update Gist selanjutnya tidak kena `404 Not Found`.
- Menambahkan normalisasi dan migrasi otomatis untuk konfigurasi `keybox_url` lama (`Keybox-001.xml`), tautan halaman `gist.github.com`, maupun URL dengan *commit hash* 40-karakter.
- Menambahkan *cache-buster* (`?_cb=<timestamp>`) serta header `Cache-Control: no-cache` di `keybox_fetch.sh` dan sinkronisasi langsung dari APK (`fetchAndInstallAutoKeybox`).
- Menambahkan kolom edit **URL Raw Gist (Otomatis)** dan tombol sinkronisasi langsung di bottom sheet *Pengelolaan Keybox*.

### Validator Sertifikat Keybox
- Parsing X.509 per blok `<Key>` (DOM XML dengan fallback regex) termasuk pengecekan keberadaan `<PrivateKey>` dan normalisasi PEM.
- Mencocokkan serial number ke Google Attestation Status JSON dalam format **hex**, **even-length hex**, dan **desimal** serta memeriksa field `status` dan `reason`.
- Menambahkan pemeriksaan **X.509 CRL Distribution Points (`OID 2.5.29.31`)** langsung dari ekstensi sertifikat (termasuk `key_ca1.crl` dan CRL PrivateCA) dengan upgrade HTTPS dan fallback root shell.
- Menambahkan verifikasi rantai tanda tangan kriptografi (`cert.verify()`), pemeriksaan `notBefore`/`notAfter`, serta klasifikasi Root CA (**Google Hardware**, **Google RKP (CA1)**, **AOSP Software**, atau **Custom / Unverified**).
- Menambahkan status `INVALID` dan tampilan badge Root CA, jumlah CRL terverifikasi, serta catatan peringatan (seperti keybox EC-only tanpa RSA) pada UI inspeksi Keybox.

### Pembaruan Otomatis & Notifikasi
- Menambahkan dukungan `updateJson` pada `module.prop` untuk notifikasi pembaruan otomatis di **KernelSU**, Magisk, dan APatch.
- Meningkatkan pemeriksa rilis GitHub di aplikasi Aegis agar mendukung *pre-release* (`/releases?per_page=5`) dan fallback ke `update.json`.
- Menambahkan pengecekan pembaruan berkala di latar belakang tiap 6 jam via `JobScheduler` (*persisted* setelah reboot) dengan notifikasi status bar Android, deep-link langsung ke dialog pembaruan, serta sakelar pengaturan **Notifikasi pembaruan** di tab Setelan.
- Memperbarui terjemahan UI untuk semua bahasa yang didukung (ID, EN, ES, ZH-CN, HI, AR, PT-BR).
