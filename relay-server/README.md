# CCTV Native — Relay Server

Server relay sederhana untuk streaming kamera CCTV melalui internet.

## Deploy ke Railway.app (GRATIS)

### Langkah 1 — Buat akun Railway
1. Buka https://railway.app
2. Klik "Start a New Project"
3. Login dengan akun GitHub

### Langkah 2 — Deploy relay server
1. Di dashboard Railway, klik **"New Project"**
2. Pilih **"Deploy from GitHub repo"**
3. Klik **"Configure GitHub App"** → pilih repo atau upload langsung
   
   **Cara cepat (tanpa GitHub):**
   - Klik "Empty Project" → "+ New" → "GitHub Repo"  
   - Atau gunakan Railway CLI: `npm install -g @railway/cli` lalu `railway up`

### Langkah 3 — Upload file
Upload 2 file ini ke Railway:
- `server.js`
- `package.json`

### Langkah 4 — Dapatkan URL publik
1. Di Railway dashboard, masuk ke project kamu
2. Klik tab **"Settings"** → **"Networking"** → **"Generate Domain"**
3. URL kamu akan menjadi sesuatu seperti:
   `https://cctv-native-relay-production.up.railway.app`

### Langkah 5 — Test server
Buka URL di browser, harusnya tampil: `CCTV Native Relay OK`

## Endpoint

| Method | Path | Keterangan |
|--------|------|------------|
| GET | `/health` | Cek server aktif |
| POST | `/push?token=XXX` | Host upload frame (body: JPEG bytes) |
| GET | `/stream?token=XXX` | Viewer terima MJPEG stream |
| GET | `/frame?token=XXX` | Viewer ambil 1 frame snapshot |

## Keamanan
- Token 8 karakter di-generate oleh app host
- Server tidak menyimpan data permanen (memory only)
- Frame lama otomatis dihapus setelah 15 detik tidak ada update
