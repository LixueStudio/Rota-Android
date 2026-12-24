// QR code reader written from scratch (no library): binarise → find the three finder
// patterns → perspective-sample the grid → format info → unmask → Reed-Solomon → decode.
// Used when Chromium's BarcodeDetector is missing (it is on Windows/Linux Electron builds).
// Loaded only when you ask Rota to read a QR code.

// ---------------------------------------------------------------- GF(256) and Reed-Solomon
const EXP = new Uint8Array(512);
const LOG = new Uint8Array(256);
(() => {
  let x = 1;
  for (let i = 0; i < 255; i++) {
    EXP[i] = x;
    LOG[x] = i;
    x <<= 1;
    if (x & 0x100) x ^= 0x11d;
  }
  for (let i = 255; i < 512; i++) EXP[i] = EXP[i - 255];
})();
const mul = (a, b) => (a && b ? EXP[LOG[a] + LOG[b]] : 0);
const inv = (a) => EXP[255 - LOG[a]];

// Polynomials are arrays, highest degree first, without leading zeros (except [0]).
function trim(p) {
  let i = 0;
  while (i < p.length - 1 && p[i] === 0) i++;
  return i ? p.slice(i) : p;
}
const deg = (p) => p.length - 1;
const isZero = (p) => p[0] === 0;
const coef = (p, d) => p[p.length - 1 - d];
function add(a, b) {
  if (isZero(a)) return b;
  if (isZero(b)) return a;
  const [s, l] = a.length < b.length ? [a, b] : [b, a];
  const out = l.slice();
  const off = l.length - s.length;
  for (let i = 0; i < s.length; i++) out[off + i] ^= s[i];
  return trim(out);
}
function pmul(a, b) {
  if (isZero(a) || isZero(b)) return [0];
  const out = new Array(a.length + b.length - 1).fill(0);
  for (let i = 0; i < a.length; i++) for (let j = 0; j < b.length; j++) out[i + j] ^= mul(a[i], b[j]);
  return trim(out);
}
const scale = (p, s) => (s === 0 ? [0] : trim(p.map((c) => mul(c, s))));
function monomial(d, c) {
  if (c === 0) return [0];
  const out = new Array(d + 1).fill(0);
  out[0] = c;
  return out;
}
const shift = (p, d, s) => (s === 0 ? [0] : trim([...p.map((c) => mul(c, s)), ...new Array(d).fill(0)]));
function evalAt(p, x) {
  if (x === 0) return coef(p, 0);
  let r = 0;
  for (const c of p) r = mul(r, x) ^ c;
  return r;
}

// Corrects `data` (Uint8Array, data + EC bytes) in place; false when too damaged.
function rsCorrect(data, ecLen) {
  const poly = trim(Array.from(data));
  const synd = new Array(ecLen);
  let clean = true;
  for (let i = 0; i < ecLen; i++) {
    synd[ecLen - 1 - i] = evalAt(poly, EXP[i]);
    if (synd[ecLen - 1 - i]) clean = false;
  }
  if (clean) return true;
  // Extended Euclid: sigma (error locator), omega (error evaluator).
  let rLast = monomial(ecLen, 1);
  let r = trim(synd);
  let tLast = [0];
  let t = [1];
  while (2 * deg(r) >= ecLen) {
    const rLastLast = rLast;
    const tLastLast = tLast;
    rLast = r;
    tLast = t;
    if (isZero(rLast)) return false;
    r = rLastLast;
    let q = [0];
    const dlt = inv(coef(rLast, deg(rLast)));
    while (deg(r) >= deg(rLast) && !isZero(r)) {
      const dd = deg(r) - deg(rLast);
      const sc = mul(coef(r, deg(r)), dlt);
      q = add(q, monomial(dd, sc));
      r = add(r, shift(rLast, dd, sc));
    }
    t = add(pmul(q, tLast), tLastLast);
    if (deg(r) >= deg(rLast)) return false;
  }
  const s0 = coef(t, 0);
  if (!s0) return false;
  const k = inv(s0);
  const sigma = scale(t, k);
  const omega = scale(r, k);
  const n = deg(sigma);
  const locs = [];
  if (n === 1) locs.push(coef(sigma, 1));
  else for (let i = 1; i < 256 && locs.length < n; i++) if (evalAt(sigma, i) === 0) locs.push(inv(i));
  if (locs.length !== n) return false;
  for (let i = 0; i < n; i++) {
    const xi = inv(locs[i]);
    let den = 1;
    for (let j = 0; j < n; j++) if (i !== j) den = mul(den, 1 ^ mul(locs[j], xi));
    const mag = mul(evalAt(omega, xi), inv(den));
    const pos = data.length - 1 - LOG[locs[i]];
    if (pos < 0) return false;
    data[pos] ^= mag;
  }
  return true;
}

// ---------------------------------------------------------------- QR tables (index 0 unused; L, M, Q, H)
const ECC = [
  [-1, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18, 20, 24, 26, 30, 22, 24, 28, 30, 28, 28, 28, 28, 30, 30, 26, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30],
  [-1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26, 26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28],
  [-1, 13, 22, 18, 26, 18, 24, 18, 22, 20, 24, 28, 26, 24, 20, 30, 24, 28, 28, 26, 30, 28, 30, 30, 30, 30, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30],
  [-1, 17, 28, 22, 16, 22, 28, 26, 26, 24, 28, 24, 28, 22, 24, 24, 30, 28, 28, 26, 28, 30, 24, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30],
];
const BLOCKS = [
  [-1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6, 6, 6, 6, 7, 8, 8, 9, 9, 10, 12, 12, 12, 13, 14, 15, 16, 17, 18, 19, 19, 20, 21, 22, 24, 25],
  [-1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16, 17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49],
  [-1, 1, 1, 2, 2, 4, 4, 6, 6, 8, 8, 8, 10, 12, 16, 12, 17, 16, 18, 21, 20, 23, 23, 25, 27, 29, 34, 34, 35, 38, 40, 43, 45, 48, 51, 53, 56, 59, 62, 65, 68],
  [-1, 1, 1, 2, 4, 4, 4, 5, 6, 8, 8, 11, 11, 16, 16, 18, 16, 19, 21, 25, 25, 25, 34, 30, 32, 35, 37, 40, 42, 45, 48, 51, 54, 57, 60, 63, 66, 70, 74, 77, 81],
];
// Format bits store the level as M=00, L=01, H=10, Q=11; our tables are ordered L, M, Q, H.
const LEVEL_FROM_BITS = [1, 0, 3, 2];

function rawModules(ver) {
  let r = (16 * ver + 128) * ver + 64;
  if (ver >= 2) {
    const n = Math.floor(ver / 7) + 2;
    r -= (25 * n - 10) * n - 55;
    if (ver >= 7) r -= 36;
  }
  return r;
}

function alignPositions(ver) {
  if (ver === 1) return [];
  const n = Math.floor(ver / 7) + 2;
  const size = ver * 4 + 17;
  const step = ver === 32 ? 26 : Math.ceil((ver * 4 + 4) / (n * 2 - 2)) * 2;
  const out = [6];
  for (let pos = size - 7; out.length < n; pos -= step) out.splice(1, 0, pos);
  return out;
}

function formatCodes() {
  const out = [];
  for (let v = 0; v < 32; v++) {
    let rem = v;
    for (let i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
    out.push([((v << 10) | rem) ^ 0x5412, v]);
  }
  return out;
}
const FORMATS = formatCodes();

function versionCodes() {
  const out = [];
  for (let v = 7; v <= 40; v++) {
    let rem = v;
    for (let i = 0; i < 12; i++) rem = (rem << 1) ^ ((rem >>> 11) * 0x1f25);
    out.push([(v << 12) | rem, v]);
  }
  return out;
}
const VERSIONS = versionCodes();

const popcount = (x) => {
  let c = 0;
  while (x) {
    x &= x - 1;
    c++;
  }
  return c;
};

const MASKS = [
  (x, y) => (x + y) % 2 === 0,
  (x, y) => y % 2 === 0,
  (x) => x % 3 === 0,
  (x, y) => (x + y) % 3 === 0,
  (x, y) => (Math.floor(x / 3) + Math.floor(y / 2)) % 2 === 0,
  (x, y) => ((x * y) % 2) + ((x * y) % 3) === 0,
  (x, y) => (((x * y) % 2) + ((x * y) % 3)) % 2 === 0,
  (x, y) => (((x + y) % 2) + ((x * y) % 3)) % 2 === 0,
];

// ---------------------------------------------------------------- grid → text
// grid(x, y) → true for dark; size = 4·version + 17.
function readGrid(grid, size) {
  const ver = (size - 17) / 4;
  if (ver < 1 || ver > 40 || ver % 1) return null;
  // Format info: two copies, take the closest valid code.
  let f1 = 0;
  let f2 = 0;
  for (let i = 0; i <= 5; i++) f1 |= grid(8, i) << i;
  f1 |= grid(8, 7) << 6;
  f1 |= grid(8, 8) << 7;
  f1 |= grid(7, 8) << 8;
  for (let i = 9; i < 15; i++) f1 |= grid(14 - i, 8) << i;
  for (let i = 0; i < 8; i++) f2 |= grid(size - 1 - i, 8) << i;
  for (let i = 8; i < 15; i++) f2 |= grid(8, size - 15 + i) << i;
  let best = null;
  let bestD = 99;
  for (const [code, v] of FORMATS) {
    for (const f of [f1, f2]) {
      const d = popcount(code ^ f);
      if (d < bestD) {
        bestD = d;
        best = v;
      }
    }
  }
  if (bestD > 3) return null;
  const level = LEVEL_FROM_BITS[best >> 3];
  const mask = MASKS[best & 7];

  // Which modules carry data.
  const fn = new Uint8Array(size * size);
  const mark = (x, y, w, h) => {
    for (let j = y; j < y + h; j++) for (let i = x; i < x + w; i++) if (i >= 0 && j >= 0 && i < size && j < size) fn[j * size + i] = 1;
  };
  mark(0, 0, 9, 9);
  mark(size - 8, 0, 8, 9);
  mark(0, size - 8, 9, 8);
  mark(6, 0, 1, size);
  mark(0, 6, size, 1);
  const al = alignPositions(ver);
  for (const ay of al) {
    for (const ax of al) {
      if ((ax === 6 && ay === 6) || (ax === 6 && ay === al[al.length - 1]) || (ay === 6 && ax === al[al.length - 1])) continue;
      mark(ax - 2, ay - 2, 5, 5);
    }
  }
  if (ver >= 7) {
    mark(size - 11, 0, 3, 6);
    mark(0, size - 11, 6, 3);
  }

  const total = Math.floor(rawModules(ver) / 8);
  const bytes = new Uint8Array(total);
  let bit = 0;
  for (let right = size - 1; right >= 1; right -= 2) {
    if (right === 6) right = 5;
    for (let vert = 0; vert < size; vert++) {
      for (let j = 0; j < 2; j++) {
        const x = right - j;
        const up = ((right + 1) & 2) === 0;
        const y = up ? size - 1 - vert : vert;
        if (fn[y * size + x]) continue;
        if (bit >= total * 8) continue;
        const dark = grid(x, y) ^ mask(x, y);
        if (dark) bytes[bit >> 3] |= 0x80 >> (bit & 7);
        bit++;
      }
    }
  }

  // De-interleave the blocks and correct each one.
  const numBlocks = BLOCKS[level][ver];
  const ecLen = ECC[level][ver];
  const shortLen = Math.floor(total / numBlocks);
  const numShort = numBlocks - (total % numBlocks);
  const blocks = [];
  for (let i = 0; i < numBlocks; i++) {
    const len = shortLen + (i < numShort ? 0 : 1);
    blocks.push({ dataLen: len - ecLen, bytes: new Uint8Array(len) });
  }
  let k = 0;
  const maxData = shortLen + 1 - ecLen;
  for (let i = 0; i < maxData; i++) for (const b of blocks) if (i < b.dataLen) b.bytes[i] = bytes[k++];
  for (let i = 0; i < ecLen; i++) for (const b of blocks) b.bytes[b.dataLen + i] = bytes[k++];
  const data = [];
  for (const b of blocks) {
    if (!rsCorrect(b.bytes, ecLen)) return null;
    for (let i = 0; i < b.dataLen; i++) data.push(b.bytes[i]);
  }
  return decodeSegments(data, ver);
}

function decodeSegments(data, ver) {
  let pos = 0;
  const read = (n) => {
    let v = 0;
    for (let i = 0; i < n; i++) {
      const byte = data[(pos + i) >> 3];
      if (byte === undefined) throw new Error('eof');
      v = (v << 1) | ((byte >> (7 - ((pos + i) & 7))) & 1);
    }
    pos += n;
    return v;
  };
  const left = () => data.length * 8 - pos;
  const cc = (a, b, c) => (ver <= 9 ? a : ver <= 26 ? b : c);
  const AN = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:';
  const bytes = [];
  let text = '';
  const flush = () => {
    if (!bytes.length) return;
    const buf = Buffer.from(bytes);
    const utf = buf.toString('utf8');
    text += utf.includes('�') ? buf.toString('latin1') : utf;
    bytes.length = 0;
  };
  try {
    while (left() >= 4) {
      const mode = read(4);
      if (mode === 0) break;
      if (mode === 7) {
        // ECI: the designator is 1–3 bytes; UTF-8 / Latin-1 are handled by the guess above.
        const first = read(8);
        if ((first & 0xc0) === 0x80) read(8);
        else if ((first & 0xe0) === 0xc0) read(16);
        continue;
      }
      if (mode === 1) {
        flush();
        let n = read(cc(10, 12, 14));
        while (n >= 3) {
          text += String(read(10)).padStart(3, '0');
          n -= 3;
        }
        if (n === 2) text += String(read(7)).padStart(2, '0');
        else if (n === 1) text += String(read(4));
      } else if (mode === 2) {
        flush();
        let n = read(cc(9, 11, 13));
        while (n >= 2) {
          const v = read(11);
          text += AN[Math.floor(v / 45)] + AN[v % 45];
          n -= 2;
        }
        if (n === 1) text += AN[read(6)];
      } else if (mode === 4) {
        const n = read(cc(8, 16, 16));
        for (let i = 0; i < n; i++) bytes.push(read(8));
      } else if (mode === 8) {
        flush();
        // Kanji (Shift-JIS): decoded to the raw double bytes, then shown as latin1 — rare.
        const n = read(cc(8, 10, 12));
        for (let i = 0; i < n; i++) {
          let v = read(13);
          v = Math.floor(v / 0xc0) * 0x100 + (v % 0xc0);
          v += v < 0x1f00 ? 0x8140 : 0xc140;
          text += String.fromCharCode(v);
        }
      } else if (mode === 3 || mode === 5 || mode === 9) {
        // structured append / FNC1: skip their parameters
        if (mode === 3) read(16);
        if (mode === 9) read(8);
      } else {
        break;
      }
    }
  } catch (e_) {
    // ran out of bits — keep what was read
  }
  flush();
  return text;
}

// ---------------------------------------------------------------- image → bits
function toGray(pixels, w, h, bgra) {
  const g = new Uint8Array(w * h);
  const [r, b] = bgra ? [2, 0] : [0, 2];
  for (let i = 0, p = 0; i < g.length; i++, p += 4) {
    const a = pixels[p + 3];
    // Transparent pixels count as white (PNG codes on a transparent background).
    const v = (pixels[p + r] * 77 + pixels[p + 1] * 150 + pixels[p + b] * 29) >> 8;
    g[i] = a === 255 ? v : Math.round((v * a + 255 * (255 - a)) / 255);
  }
  return g;
}

function otsu(g) {
  const hist = new Array(256).fill(0);
  for (const v of g) hist[v]++;
  let sum = 0;
  for (let i = 0; i < 256; i++) sum += i * hist[i];
  let sumB = 0;
  let wB = 0;
  let best = 0;
  let t = 128;
  for (let i = 0; i < 256; i++) {
    wB += hist[i];
    if (!wB) continue;
    const wF = g.length - wB;
    if (!wF) break;
    sumB += i * hist[i];
    const mB = sumB / wB;
    const mF = (sum - sumB) / wF;
    const between = wB * wF * (mB - mF) ** 2;
    if (between > best) {
      best = between;
      t = i;
    }
  }
  return t;
}

// 3×3 box blur.
function blur(g, w, h) {
  const out = new Uint8Array(w * h);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      let s = 0;
      let n = 0;
      for (let j = Math.max(0, y - 1); j <= Math.min(h - 1, y + 1); j++) {
        for (let i = Math.max(0, x - 1); i <= Math.min(w - 1, x + 1); i++) {
          s += g[j * w + i];
          n++;
        }
      }
      out[y * w + x] = s / n;
    }
  }
  return out;
}

// Local mean threshold (large window) with a global fallback in flat areas.
function binarize(g, w, h) {
  const W = w + 1;
  const sum = new Float64Array(W * (h + 1));
  const sq = new Float64Array(W * (h + 1));
  for (let y = 0; y < h; y++) {
    let rs = 0;
    let rq = 0;
    for (let x = 0; x < w; x++) {
      const v = g[y * w + x];
      rs += v;
      rq += v * v;
      sum[(y + 1) * W + x + 1] = sum[y * W + x + 1] + rs;
      sq[(y + 1) * W + x + 1] = sq[y * W + x + 1] + rq;
    }
  }
  const global = otsu(g);
  const r = Math.max(8, Math.floor(Math.min(w, h) / 10));
  const bits = new Uint8Array(w * h);
  for (let y = 0; y < h; y++) {
    const y0 = Math.max(0, y - r);
    const y1 = Math.min(h, y + r + 1);
    for (let x = 0; x < w; x++) {
      const x0 = Math.max(0, x - r);
      const x1 = Math.min(w, x + r + 1);
      const n = (x1 - x0) * (y1 - y0);
      const s = sum[y1 * W + x1] - sum[y0 * W + x1] - sum[y1 * W + x0] + sum[y0 * W + x0];
      const q = sq[y1 * W + x1] - sq[y0 * W + x1] - sq[y1 * W + x0] + sq[y0 * W + x0];
      const mean = s / n;
      const sd = Math.sqrt(Math.max(0, q / n - mean * mean));
      const v = g[y * w + x];
      bits[y * w + x] = sd < 14 ? (v < global ? 1 : 0) : v < mean - 2 ? 1 : 0;
    }
  }
  return bits;
}

// ---------------------------------------------------------------- finder patterns
function ratioOk(c, strict = 1) {
  const total = c[0] + c[1] + c[2] + c[3] + c[4];
  if (total < 7) return false;
  const m = total / 7;
  const v = (m / 2) * strict + 0.5;
  return Math.abs(m - c[0]) < v && Math.abs(m - c[1]) < v && Math.abs(3 * m - c[2]) < 3 * v && Math.abs(m - c[3]) < v && Math.abs(m - c[4]) < v;
}

function crossCheck(bits, w, h, cx, cy, dx, dy, maxCount) {
  const at = (x, y) => (x >= 0 && y >= 0 && x < w && y < h ? bits[y * w + x] : -1);
  const c = [0, 0, 0, 0, 0];
  let x = cx;
  let y = cy;
  while (at(x, y) === 1) {
    c[2]++;
    x -= dx;
    y -= dy;
  }
  if (at(x, y) === -1) return null;
  while (at(x, y) === 0 && c[1] <= maxCount) {
    c[1]++;
    x -= dx;
    y -= dy;
  }
  if (at(x, y) === -1 || c[1] > maxCount) return null;
  while (at(x, y) === 1 && c[0] <= maxCount) {
    c[0]++;
    x -= dx;
    y -= dy;
  }
  if (c[0] > maxCount) return null;
  x = cx + dx;
  y = cy + dy;
  while (at(x, y) === 1) {
    c[2]++;
    x += dx;
    y += dy;
  }
  if (at(x, y) === -1) return null;
  while (at(x, y) === 0 && c[3] < maxCount) {
    c[3]++;
    x += dx;
    y += dy;
  }
  if (at(x, y) === -1 || c[3] >= maxCount) return null;
  while (at(x, y) === 1 && c[4] < maxCount) {
    c[4]++;
    x += dx;
    y += dy;
  }
  if (c[4] >= maxCount || !ratioOk(c)) return null;
  // centre along this line, as an offset from (cx, cy)
  const end = dx ? x - cx : y - cy;
  return { center: end - c[4] - c[3] - c[2] / 2, total: c.reduce((a, b) => a + b, 0) };
}

function findFinders(bits, w, h) {
  const found = [];
  const add = (x, y, size) => {
    for (const f of found) {
      if (Math.abs(f.x - x) <= size && Math.abs(f.y - y) <= size && Math.abs(f.size - size) <= Math.max(1, f.size * 0.6)) {
        const n = f.count + 1;
        f.x = (f.x * f.count + x) / n;
        f.y = (f.y * f.count + y) / n;
        f.size = (f.size * f.count + size) / n;
        f.count = n;
        return;
      }
    }
    found.push({ x, y, size, count: 1 });
  };
  const step = Math.max(1, Math.floor(h / 400));
  for (let y = 0; y < h; y += step) {
    const c = [0, 0, 0, 0, 0];
    let state = 0;
    for (let x = 0; x <= w; x++) {
      const b = x < w ? bits[y * w + x] : 0;
      if (b === 1) {
        if (state & 1) state++;
        c[state]++;
      } else if (!(state & 1)) {
        if (state === 4) {
          if (ratioOk(c)) {
            const total = c.reduce((a, b2) => a + b2, 0);
            const cxF = x - c[4] - c[3] - c[2] / 2;
            const cx = Math.floor(cxF);
            const v = crossCheck(bits, w, h, cx, y, 0, 1, c[2] * 2);
            if (v) {
              const cy = Math.floor(y + v.center);
              const hz = crossCheck(bits, w, h, cx, cy, 1, 0, c[2] * 2);
              if (hz && Math.abs(hz.total - total) < total * 0.8) add(cx + hz.center + 0.5, cy + 0.5, (hz.total + v.total) / 14);
            }
          }
          c[0] = c[2];
          c[1] = c[3];
          c[2] = c[4];
          c[3] = 1;
          c[4] = 0;
          state = 3;
          continue;
        }
        state++;
        c[state]++;
      } else {
        c[state]++;
      }
    }
  }
  return found;
}

// Best three finders: similar module size, right angle at the top-left one.
function pickThree(found) {
  const list = found.slice().sort((a, b) => b.count - a.count).slice(0, 12);
  const out = [];
  for (let i = 0; i < list.length; i++) {
    for (let j = i + 1; j < list.length; j++) {
      for (let k = j + 1; k < list.length; k++) {
        const p = [list[i], list[j], list[k]];
        const sizes = p.map((q) => q.size);
        const ms = (sizes[0] + sizes[1] + sizes[2]) / 3;
        if (Math.max(...sizes) > Math.min(...sizes) * 1.6) continue;
        const d = (a, b) => Math.hypot(a.x - b.x, a.y - b.y);
        const sides = [[d(p[1], p[2]), 0], [d(p[0], p[2]), 1], [d(p[0], p[1]), 2]].sort((a, b) => b[0] - a[0]);
        const [hyp, a, b] = sides.map((s) => s[0]);
        if (a < ms * 14) continue;
        const rightAngle = Math.abs(hyp * hyp - a * a - b * b) / (hyp * hyp);
        const iso = Math.abs(a - b) / a;
        if (rightAngle > 0.25 || iso > 0.3) continue;
        const tl = p[sides[0][1]];
        let [bl, tr] = p.filter((q) => q !== tl);
        // orient: cross product decides which is top-right
        if ((tr.x - tl.x) * (bl.y - tl.y) - (tr.y - tl.y) * (bl.x - tl.x) < 0) [bl, tr] = [tr, bl];
        const score = rightAngle + iso + (Math.max(...sizes) - Math.min(...sizes)) / ms - (p[0].count + p[1].count + p[2].count) * 0.01;
        out.push({ tl, tr, bl, ms, score });
      }
    }
  }
  return out.sort((a, b) => a.score - b.score).slice(0, 4);
}

// ---------------------------------------------------------------- perspective
function squareToQuad(x0, y0, x1, y1, x2, y2, x3, y3) {
  const dx3 = x0 - x1 + x2 - x3;
  const dy3 = y0 - y1 + y2 - y3;
  if (dx3 === 0 && dy3 === 0) return [x1 - x0, x2 - x1, x0, y1 - y0, y2 - y1, y0, 0, 0, 1];
  const dx1 = x1 - x2;
  const dx2 = x3 - x2;
  const dy1 = y1 - y2;
  const dy2 = y3 - y2;
  const den = dx1 * dy2 - dx2 * dy1;
  const a13 = (dx3 * dy2 - dx2 * dy3) / den;
  const a23 = (dx1 * dy3 - dx3 * dy1) / den;
  return [x1 - x0 + a13 * x1, x3 - x0 + a23 * x3, x0, y1 - y0 + a13 * y1, y3 - y0 + a23 * y3, y0, a13, a23, 1];
}
function adjoint(m) {
  const [a11, a21, a31, a12, a22, a32, a13, a23, a33] = m;
  return [
    a22 * a33 - a23 * a32, a23 * a31 - a21 * a33, a21 * a32 - a22 * a31,
    a13 * a32 - a12 * a33, a11 * a33 - a13 * a31, a12 * a31 - a11 * a32,
    a12 * a23 - a13 * a22, a13 * a21 - a11 * a23, a11 * a22 - a12 * a21,
  ];
}
function times(a, b) {
  const [a11, a21, a31, a12, a22, a32, a13, a23, a33] = a;
  const [b11, b21, b31, b12, b22, b32, b13, b23, b33] = b;
  return [
    a11 * b11 + a21 * b12 + a31 * b13, a11 * b21 + a21 * b22 + a31 * b23, a11 * b31 + a21 * b32 + a31 * b33,
    a12 * b11 + a22 * b12 + a32 * b13, a12 * b21 + a22 * b22 + a32 * b23, a12 * b31 + a22 * b32 + a32 * b33,
    a13 * b11 + a23 * b12 + a33 * b13, a13 * b21 + a23 * b22 + a33 * b23, a13 * b31 + a23 * b32 + a33 * b33,
  ];
}
// Maps grid coordinates (q points) to image coordinates (p points).
function transform(q, p) {
  const qToS = adjoint(squareToQuad(...q));
  const sToP = squareToQuad(...p);
  const m = times(sToP, qToS);
  return (x, y) => {
    const [a11, a21, a31, a12, a22, a32, a13, a23, a33] = m;
    const den = a13 * x + a23 * y + a33;
    return [(a11 * x + a21 * y + a31) / den, (a12 * x + a22 * y + a32) / den];
  };
}

function findAlignment(bits, w, h, ex, ey, ms) {
  const at = (x, y) => (x >= 0 && y >= 0 && x < w && y < h ? bits[y * w + x] : 0);
  // Through the centre: dark (1 module) · light (1) · dark, on both sides, with loose run lengths.
  const lo = ms * 0.4;
  const hi = ms * 1.9;
  const run = (x, y, dx, dy, v, max) => {
    let n = 0;
    while (n <= max && at(x + dx * n, y + dy * n) === v) n++;
    return n;
  };
  const ok = (x, y, dx, dy) => {
    if (!at(x, y)) return false;
    const a = run(x, y, dx, dy, 1, hi);
    const b = run(x, y, -dx, -dy, 1, hi);
    const center = a + b - 1;
    if (center < lo || center > hi) return false;
    const wa = run(x + dx * a, y + dy * a, dx, dy, 0, hi);
    const wb = run(x - dx * b, y - dy * b, -dx, -dy, 0, hi);
    if (wa < lo || wa > hi || wb < lo || wb > hi) return false;
    return at(x + dx * (a + wa), y + dy * (a + wa)) === 1 && at(x - dx * (b + wb), y - dy * (b + wb)) === 1;
  };
  let best = null;
  for (let rad = 0; rad <= Math.round(ms * 5); rad++) {
    for (let y = Math.round(ey - rad); y <= Math.round(ey + rad); y++) {
      for (let x = Math.round(ex - rad); x <= Math.round(ex + rad); x++) {
        if (Math.max(Math.abs(x - Math.round(ex)), Math.abs(y - Math.round(ey))) !== rad) continue;
        if (ok(x, y, 1, 0) && ok(x, y, 0, 1)) {
          // Move to the middle of the centre module (the first hit is often on its edge).
          let px = x;
          let py = y;
          for (let k = 0; k < 2; k++) {
            px += (run(px, py, 1, 0, 1, hi) - run(px, py, -1, 0, 1, hi)) / 2;
            px = Math.round(px);
            py += (run(px, py, 0, 1, 1, hi) - run(px, py, 0, -1, 1, hi)) / 2;
            py = Math.round(py);
          }
          best = [px + 0.5, py + 0.5];
          break;
        }
      }
      if (best) break;
    }
    if (best) break;
  }
  return best;
}

function sampleAndRead(bits, w, h, t, dim) {
  const ver = (dim - 17) / 4;
  const { tl, tr, bl, ms } = t;
  let br;
  let brGrid;
  if (ver >= 2) {
    const bx = tr.x - tl.x + bl.x;
    const by = tr.y - tl.y + bl.y;
    const corr = 1 - 3 / (dim - 7);
    const ex = tl.x + corr * (bx - tl.x);
    const ey = tl.y + corr * (by - tl.y);
    const a = findAlignment(bits, w, h, ex, ey, ms);
    br = a || [ex, ey];
    brGrid = dim - 6.5;
  } else {
    br = [tr.x - tl.x + bl.x, tr.y - tl.y + bl.y];
    brGrid = dim - 3.5;
  }
  const map = transform(
    [3.5, 3.5, dim - 3.5, 3.5, brGrid, brGrid, 3.5, dim - 3.5],
    [tl.x, tl.y, tr.x, tr.y, br[0], br[1], bl.x, bl.y],
  );
  const cells = new Uint8Array(dim * dim);
  // Big modules: majority vote of 9 points in the middle of the module (noise, JPEG blocks).
  const offs = ms >= 4 ? [0.3, 0.5, 0.7] : [0.5];
  const need = (offs.length * offs.length) / 2;
  for (let y = 0; y < dim; y++) {
    for (let x = 0; x < dim; x++) {
      let dark = 0;
      for (const oy of offs) {
        for (const ox of offs) {
          const [px, py] = map(x + ox, y + oy);
          const ix = Math.floor(px);
          const iy = Math.floor(py);
          if (ix >= 0 && iy >= 0 && ix < w && iy < h && bits[iy * w + ix]) dark++;
        }
      }
      cells[y * dim + x] = dark > need ? 1 : 0;
    }
  }
  const grid = (x, y) => cells[y * dim + x];
  // Version 7+: trust the version block over the measured size when they disagree.
  if (ver >= 7) {
    let v1 = 0;
    for (let i = 0; i < 18; i++) v1 |= grid(dim - 11 + (i % 3), Math.floor(i / 3)) << i;
    let bestV = null;
    let bestD = 99;
    for (const [code, v] of VERSIONS) {
      const d = popcount(code ^ v1);
      if (d < bestD) {
        bestD = d;
        bestV = v;
      }
    }
    if (bestD <= 3 && bestV !== ver) return { retryDim: bestV * 4 + 17 };
  }
  const text = readGrid(grid, dim);
  return text == null ? null : { text, corners: [tl, tr, bl, br] };
}

function tryBits(bits, w, h) {
  const triples = pickThree(findFinders(bits, w, h));
  for (const t of triples) {
    const d = (a, b) => Math.hypot(a.x - b.x, a.y - b.y);
    let dim = Math.round((d(t.tl, t.tr) / t.ms + d(t.tl, t.bl) / t.ms) / 2) + 7;
    if ((dim & 3) === 0) dim++;
    else if ((dim & 3) === 2) dim--;
    else if ((dim & 3) === 3) dim -= 2;
    const tried = new Set();
    const queue = [dim, dim + 4, dim - 4];
    while (queue.length) {
      const dm = queue.shift();
      if (tried.has(dm) || dm < 21 || dm > 177) continue;
      tried.add(dm);
      const r = sampleAndRead(bits, w, h, t, dm);
      if (r && r.retryDim) queue.unshift(r.retryDim);
      else if (r) return r;
    }
  }
  return null;
}

// pixels: RGBA (or BGRA with bgra = true, as nativeImage.toBitmap() gives). Returns the text or null.
function decode(pixels, w, h, { bgra = false } = {}) {
  // Very large screenshots are scaled down by an integer step first (speed).
  let g = toGray(pixels, w, h, bgra);
  let W = w;
  let H = h;
  const results = [];
  const attempt = (gray, ww, hh) => {
    for (const src of [gray, blur(gray, ww, hh)]) {
      // second pass: a slightly blurred copy (speckles, photos, JPEG noise)
      const bits = binarize(src, ww, hh);
      let r = tryBits(bits, ww, hh);
      if (r) return r;
      for (let i = 0; i < bits.length; i++) bits[i] ^= 1; // light code on a dark background
      r = tryBits(bits, ww, hh);
      if (r) return r;
    }
    return null;
  };
  let r = attempt(g, W, H);
  if (!r && Math.max(W, H) > 1400) {
    const s = Math.ceil(Math.max(W, H) / 1000);
    const w2 = Math.floor(W / s);
    const h2 = Math.floor(H / s);
    const g2 = new Uint8Array(w2 * h2);
    for (let y = 0; y < h2; y++) for (let x = 0; x < w2; x++) g2[y * w2 + x] = g[y * s * W + x * s];
    r = attempt(g2, w2, h2);
  }
  if (r) results.push(r.text);
  g = null;
  return results[0] || null;
}


