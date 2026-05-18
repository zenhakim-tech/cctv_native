/**
 * CCTV Native — Relay Server
 * Deploy ke Railway.app (gratis, tanpa kartu kredit)
 *
 * Host  → POST /push?token=XXX   (body: raw JPEG bytes)
 * Viewer → GET  /stream?token=XXX (response: MJPEG stream)
 */

const http = require('http');
const PORT = process.env.PORT || 3000;
const MAX_FRAME_BYTES = 3 * 1024 * 1024; // 3 MB max per frame
const FRAME_TTL_MS    = 15_000;           // hapus frame jika host diam > 15 detik

// Map<token, { frame: Buffer, ts: number }>
const store = new Map();

// ── Bersihkan token mati setiap 2 menit ──────────────
setInterval(() => {
  const cutoff = Date.now() - FRAME_TTL_MS;
  for (const [token, entry] of store.entries()) {
    if (entry.ts < cutoff) store.delete(token);
  }
}, 2 * 60 * 1000);

// ── HTTP handler ─────────────────────────────────────
const server = http.createServer((req, res) => {
  const url    = new URL(req.url, `http://localhost`);
  const path   = url.pathname;
  const token  = url.searchParams.get('token') || '';

  // ── Health check ─────────────────────────────────
  if (path === '/' || path === '/health') {
    res.writeHead(200, { 'Content-Type': 'text/plain' });
    res.end('CCTV Native Relay OK');
    return;
  }

  // ── HOST: upload frame ────────────────────────────
  if (req.method === 'POST' && path === '/push') {
    if (!token) { res.writeHead(400); res.end('token required'); return; }

    const chunks = [];
    let size = 0;

    req.on('data', chunk => {
      size += chunk.length;
      if (size > MAX_FRAME_BYTES) { req.destroy(); return; }
      chunks.push(chunk);
    });

    req.on('end', () => {
      if (chunks.length) {
        store.set(token, { frame: Buffer.concat(chunks), ts: Date.now() });
      }
      res.writeHead(200);
      res.end('OK');
    });

    req.on('error', () => {});
    return;
  }

  // ── VIEWER: MJPEG stream ──────────────────────────
  if (req.method === 'GET' && path === '/stream') {
    if (!token) { res.writeHead(400); res.end('token required'); return; }

    const boundary = 'CCTVframe';
    res.writeHead(200, {
      'Content-Type':  `multipart/x-mixed-replace; boundary=${boundary}`,
      'Cache-Control': 'no-cache, no-store',
      'Pragma':        'no-cache',
      'Connection':    'keep-alive',
    });

    let alive = true;
    req.on('close', () => { alive = false; });

    const push = () => {
      if (!alive) return;

      const entry = store.get(token);
      if (entry && Date.now() - entry.ts < FRAME_TTL_MS) {
        const { frame } = entry;
        try {
          res.write(
            `--${boundary}\r\n` +
            `Content-Type: image/jpeg\r\n` +
            `Content-Length: ${frame.length}\r\n\r\n`
          );
          res.write(frame);
          res.write('\r\n');
        } catch (_) { alive = false; return; }
      }

      if (alive) setTimeout(push, 40); // ~25 fps output
    };

    push();
    return;
  }

  // ── VIEWER: snapshot (single frame) ──────────────
  if (req.method === 'GET' && path === '/frame') {
    if (!token) { res.writeHead(400); res.end('token required'); return; }
    const entry = store.get(token);
    if (!entry || Date.now() - entry.ts > FRAME_TTL_MS) {
      res.writeHead(503); res.end('no frame'); return;
    }
    res.writeHead(200, {
      'Content-Type':   'image/jpeg',
      'Content-Length': entry.frame.length,
      'Cache-Control':  'no-cache',
    });
    res.end(entry.frame);
    return;
  }

  res.writeHead(404); res.end('not found');
});

server.listen(PORT, () => {
  console.log(`CCTV Relay Server running on port ${PORT}`);
});
