// Procedural textures, painted on canvases at start: nothing to download, and every wood plank,
// rug band and page edge is drawn for this room.
import * as THREE from 'three';

export const INKS = { red: '#FF4152', amber: '#FFB511', teal: '#19C2B2', pink: '#FF6FB5', blue: '#7D96FF' };
export const PAPER = '#F7EAD9';
export const PLUM = '#170A10';

// ---- small seeded random and value noise ----
export function rng(seed) {
  let s = (seed >>> 0) || 1;
  return () => { s ^= s << 13; s >>>= 0; s ^= s >> 17; s ^= s << 5; s >>>= 0; return s / 4294967296; };
}
export function hash(str) {
  let h = 2166136261;
  for (let i = 0; i < str.length; i++) { h ^= str.charCodeAt(i); h = Math.imul(h, 16777619); }
  return h >>> 0;
}
function makeNoise(seed) {
  const r = rng(seed), P = new Uint8Array(512), G = new Float32Array(256);
  for (let i = 0; i < 256; i++) { P[i] = i; G[i] = r(); }
  for (let i = 255; i > 0; i--) { const j = Math.floor(r() * (i + 1)); [P[i], P[j]] = [P[j], P[i]]; }
  for (let i = 0; i < 256; i++) P[i + 256] = P[i];
  const f = t => t * t * (3 - 2 * t);
  return (x, y) => {
    const xi = Math.floor(x) & 255, yi = Math.floor(y) & 255, xf = x - Math.floor(x), yf = y - Math.floor(y);
    const a = G[P[P[xi] + yi]], b = G[P[P[xi + 1] + yi]], c = G[P[P[xi] + yi + 1]], d = G[P[P[xi + 1] + yi + 1]];
    const u = f(xf), v = f(yf);
    return a + (b - a) * u + (c - a) * v + (a - b - c + d) * u * v;
  };
}
function fbm(n, x, y, oct = 4) {
  let s = 0, a = 0.5, f = 1;
  for (let i = 0; i < oct; i++) { s += a * n(x * f, y * f); a *= 0.5; f *= 2; }
  return s / (1 - Math.pow(0.5, oct));
}

function canvas(w, h) { const c = document.createElement('canvas'); c.width = w; c.height = h; return c; }
function hex(c) { const v = parseInt(c.slice(1), 16); return [(v >> 16) & 255, (v >> 8) & 255, v & 255]; }

export function tex(c, { repeat = [1, 1], srgb = true, aniso = 8 } = {}) {
  const t = new THREE.CanvasTexture(c);
  t.wrapS = t.wrapT = THREE.RepeatWrapping;
  t.repeat.set(repeat[0], repeat[1]);
  t.anisotropy = aniso;
  if (srgb) t.colorSpace = THREE.SRGBColorSpace;
  return t;
}

// ---- walnut: long grain with knots and medullary flecks; a roughness map follows the grain ----
export function wood({ base = '#3b2116', seed = 3, size = 512, stretch = 10 } = {}) {
  const c = canvas(size, size), r = canvas(size, size);
  const g = c.getContext('2d'), gr = r.getContext('2d');
  const img = g.createImageData(size, size), ri = gr.createImageData(size, size);
  const n = makeNoise(seed), b = hex(base);
  for (let y = 0; y < size; y++) for (let x = 0; x < size; x++) {
    const u = x / size, v = y / size;
    const warp = fbm(n, u * 3, v * 0.4, 3) * 2.2;
    const ring = Math.sin((u * stretch + warp) * Math.PI * 2);
    const fine = fbm(n, u * 60, v * 4, 2);
    let k = 0.78 + 0.16 * ring + 0.18 * (fine - 0.5) + 0.12 * (fbm(n, u * 6, v * 1.2) - 0.5);
    const fleck = n(u * 220, v * 30) > 0.86 ? 0.035 : 0;
    k += fleck;
    const i = (y * size + x) * 4;
    img.data[i] = Math.min(255, b[0] * k * 1.05); img.data[i + 1] = Math.min(255, b[1] * k); img.data[i + 2] = Math.min(255, b[2] * k * 0.95); img.data[i + 3] = 255;
    const rv = 150 + 60 * (ring * 0.5 + 0.5) - fleck * 600;
    ri.data[i] = ri.data[i + 1] = ri.data[i + 2] = rv; ri.data[i + 3] = 255;
  }
  g.putImageData(img, 0, 0); gr.putImageData(ri, 0, 0);
  return { map: tex(c), roughnessMap: tex(r, { srgb: false }) };
}

// ---- herringbone parquet, oak in warm tones, with gaps darkened ----
// Planks of 1 x 4 units laid as pairs (one along, one across) on the lattice (1,1), (4,-4), turned
// 45 degrees: that lattice turns into an upright one, so the square canvas tiles without a seam.
export function parquet({ size = 1024, seed = 11 } = {}) {
  const c = canvas(size, size), g = c.getContext('2d');
  const r = canvas(size, size), gr = r.getContext('2d');
  const R = rng(seed);
  const w = size / (16 * Math.SQRT2), L = 4 * w;
  const woodC = wood({ base: '#80573a', seed: 5, size: 256, stretch: 3 });
  const src = woodC.map.image;
  g.fillStyle = '#24160d'; g.fillRect(0, 0, size, size);
  gr.fillStyle = '#d0d0d0'; gr.fillRect(0, 0, size, size);
  for (const ctx of [g, gr]) { ctx.save(); ctx.rotate(-Math.PI / 4); }
  const plank = (x, y, horizontal) => {
    const tone = 0.78 + R() * 0.36, sat = 0.8 + R() * 0.35, sx = R() * 190;
    const pw = horizontal ? L : w, ph = horizontal ? w : L;
    g.save(); g.translate(x * w, y * w);
    g.filter = `brightness(${tone.toFixed(3)}) saturate(${sat.toFixed(3)})`;
    if (horizontal) { g.translate(0, ph); g.rotate(-Math.PI / 2); g.drawImage(src, sx, 0, 64, 256, 1.2, 1.2, ph - 2.4, pw - 2.4); }
    else g.drawImage(src, sx, 0, 64, 256, 1.2, 1.2, pw - 2.4, ph - 2.4);
    g.filter = 'none'; g.restore();
    const rv = 120 + R() * 70 | 0;
    gr.fillStyle = `rgb(${rv},${rv},${rv})`; gr.fillRect(x * w + 1.2, y * w + 1.2, pw - 2.4, ph - 2.4);
  };
  for (let m = -12; m <= 12; m++) for (let k = -40; k <= 40; k++) {
    const x = k + 4 * m, y = k - 4 * m;
    // Only planks that can land on the canvas.
    const cx = (x + y) * w / Math.SQRT2, cy = (y - x) * w / Math.SQRT2;
    if (cx < -2 * L || cx > size + 2 * L || cy < -2 * L || cy > size + 2 * L) continue;
    plank(x, y, true);
    plank(x, y + 1, false);
  }
  for (const ctx of [g, gr]) ctx.restore();
  return { map: tex(c, { repeat: [3, 3] }), roughnessMap: tex(r, { srgb: false, repeat: [3, 3] }) };
}

// ---- plaster: plum limewash, mottled ----
export function plaster({ base = '#3a1a28', size = 512, seed = 21 } = {}) {
  const c = canvas(size, size), g = c.getContext('2d'), img = g.createImageData(size, size);
  const n = makeNoise(seed), b = hex(base);
  for (let y = 0; y < size; y++) for (let x = 0; x < size; x++) {
    const u = x / size * 4, v = y / size * 4;
    const k = 0.86 + 0.22 * (fbm(n, u, v, 5) - 0.5) + 0.06 * (n(u * 20, v * 20) - 0.5);
    const i = (y * size + x) * 4;
    img.data[i] = b[0] * k; img.data[i + 1] = b[1] * k; img.data[i + 2] = b[2] * k; img.data[i + 3] = 255;
  }
  g.putImageData(img, 0, 0);
  return tex(c, { repeat: [3, 2] });
}

// ---- leather: green, with fine pores ----
export function leather({ base = '#1f4a3a', size = 256, seed = 31 } = {}) {
  const c = canvas(size, size), g = c.getContext('2d'), img = g.createImageData(size, size);
  const n = makeNoise(seed), b = hex(base);
  for (let y = 0; y < size; y++) for (let x = 0; x < size; x++) {
    const k = 0.8 + 0.3 * (fbm(n, x / 24, y / 24, 4) - 0.5) + 0.1 * (n(x / 1.7, y / 1.7) - 0.5);
    const i = (y * size + x) * 4;
    img.data[i] = b[0] * k; img.data[i + 1] = b[1] * k; img.data[i + 2] = b[2] * k; img.data[i + 3] = 255;
  }
  g.putImageData(img, 0, 0);
  return tex(c, { repeat: [2, 2] });
}

// ---- page edges: cream with fine leaf lines (used on books' tops and fore-edges) ----
export function pageEdges(g, x, y, w, h, vertical = false) {
  g.fillStyle = '#efe4cc'; g.fillRect(x, y, w, h);
  const R = rng(7);
  const n = vertical ? w : h;
  for (let i = 0; i < n; i += 1) {
    const a = 0.05 + R() * 0.12;
    g.fillStyle = `rgba(90,70,40,${a})`;
    if (vertical) g.fillRect(x + i, y, 1, h); else g.fillRect(x, y + i, w, 1);
  }
  const grd = vertical ? g.createLinearGradient(x, 0, x + w, 0) : g.createLinearGradient(0, y, 0, y + h);
  grd.addColorStop(0, 'rgba(60,40,20,0.35)'); grd.addColorStop(0.12, 'rgba(60,40,20,0)'); grd.addColorStop(0.88, 'rgba(60,40,20,0)'); grd.addColorStop(1, 'rgba(60,40,20,0.35)');
  g.fillStyle = grd; g.fillRect(x, y, w, h);
}

// ---- the rug: printed like a riso zine, five inks in rings on paper, each ink a halftone a
// little out of register, worn at the middle where the chair turns ----
export function rug({ size = 2048, seed = 41 } = {}) {
  const c = canvas(size, size), g = c.getContext('2d');
  const n = makeNoise(seed), R = rng(seed);
  const cx = size / 2, cy = size / 2, half = size / 2;
  // Rings of ink, each a band drawn as a halftone of dots, offset a little (misregistration).
  const bands = [
    [0.96, 0.90, INKS.blue], [0.88, 0.80, INKS.red], [0.80, 0.77, INKS.amber],
    [0.74, 0.60, INKS.teal], [0.58, 0.54, INKS.pink], [0.50, 0.36, INKS.red],
    [0.33, 0.30, INKS.amber], [0.27, 0.12, INKS.blue], [0.10, 0.0, INKS.pink],
  ];
  // Everything is computed into the pixels directly, not drawn with canvas calls: on a phone's GPU
  // canvas, hundreds of thousands of little fills (or one path of them) stalled the room.
  const step = 4, G = Math.ceil(size / step) + 2;
  const B = bands.map(([o, i, ink]) => {
    const off = [(R() - 0.5) * 5, (R() - 0.5) * 5];
    const rgb = [1, 3, 5].map(k => parseInt(ink.slice(k, k + 2), 16) / 255);
    // Each dot's radius, worked out once at its centre (0 = no dot).
    const rad = new Float32Array(G * G);
    const r0 = Math.max(0, Math.floor((cy - o * half) / step) - 1), r1 = Math.min(G - 1, Math.ceil((cy + o * half) / step) + 1);
    for (let j = r0; j <= r1; j++) {
      const y = j * step;
      for (let k = 0; k < G; k++) {
        const x = k * step + (j % 2 ? step / 2 : 0);
        const dx = (x - cx) / half, dy = (y - cy) / half, d = Math.hypot(dx, dy);
        if (d > o || d < i) continue;
        // Dot size: denser in the band's middle, with a pattern of petals going round.
        const ang = Math.atan2(dy, dx);
        const mid = 1 - Math.abs((d - (o + i) / 2) / ((o - i) / 2));
        const petal = 0.5 + 0.5 * Math.cos(ang * (ink === INKS.teal ? 16 : 8) + d * 30);
        let sz = (0.35 + 0.65 * Math.min(1, mid * 1.6)) * (ink === INKS.teal || ink === INKS.blue ? 0.55 + 0.45 * petal : 1);
        sz *= 0.75 + 0.5 * fbm(n, x / 140, y / 140, 2);
        if (d < 0.25) sz *= 0.75 + 0.25 * n(x / 30, y / 30);
        const rr = step * 0.62 * Math.min(1, sz);
        if (rr >= 0.45) rad[j * G + k] = rr;
      }
    }
    return { o, i, off, rgb, rad };
  });
  const img = g.createImageData(size, size), D = img.data;
  const base = [0xef, 0xe2, 0xcb];
  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      const p = (y * size + x) * 4;
      // Paper fibre.
      const f = 0.94 + 0.08 * (n(x / 3, y / 3) - 0.5) + 0.05 * (fbm(n, x / 90, y / 90, 3) - 0.5);
      let r = base[0] * f, gg = base[1] * f, b = base[2] * f;
      const d0 = Math.hypot(x - cx, y - cy) / half;
      for (const q of B) {
        if (d0 > q.o + 0.004 || d0 < q.i - 0.004) continue;
        const px = x - q.off[0], py = y - q.off[1];
        const d = Math.hypot(px - cx, py - cy) / half;
        if (d > q.o || d < q.i) continue;
        // A pale wash of the ink under its dots, so close up the band reads as woven colour.
        let a = 0.28;
        // The nearest dot: in this staggered row or the next.
        const j0 = Math.floor(py / step);
        for (let j = j0; j <= j0 + 1; j++) {
          if (j < 0 || j >= G) continue;
          const sx = j % 2 ? step / 2 : 0;
          const k = Math.round((px - sx) / step);
          if (k < 0 || k >= G) continue;
          const rr = q.rad[j * G + k];
          if (!rr) continue;
          const dist = Math.hypot(px - (k * step + sx), py - j * step);
          const cov = Math.min(1, Math.max(0, rr - dist + 0.5));
          if (cov > 0) a = a + (1 - a) * cov;
        }
        r *= 1 - a + a * q.rgb[0]; gg *= 1 - a + a * q.rgb[1]; b *= 1 - a + a * q.rgb[2];
      }
      D[p] = r; D[p + 1] = gg; D[p + 2] = b; D[p + 3] = 255;
    }
  }
  g.putImageData(img, 0, 0);
  // Fringe-free edge: soft fade at the rim so the round rug sits on the floor.
  const edge = g.createRadialGradient(cx, cy, size * 0.47, cx, cy, size * 0.5);
  edge.addColorStop(0, 'rgba(0,0,0,0)'); edge.addColorStop(1, 'rgba(0,0,0,1)');
  g.globalCompositeOperation = 'destination-out'; g.fillStyle = edge; g.fillRect(0, 0, size, size);
  g.globalCompositeOperation = 'source-over';
  const t = tex(c, { aniso: 16 });
  t.wrapS = t.wrapT = THREE.ClampToEdgeWrapping;
  return t;
}

// ---- engraved brass plaque text ----
export function plaque(text, { w = 512, h = 96, italic = true, font = 'Bodoni' } = {}) {
  const c = canvas(w, h), g = c.getContext('2d');
  const grd = g.createLinearGradient(0, 0, 0, h);
  grd.addColorStop(0, '#d9b45a'); grd.addColorStop(0.45, '#b38b35'); grd.addColorStop(1, '#7a5a1c');
  g.fillStyle = grd; g.fillRect(0, 0, w, h);
  g.strokeStyle = 'rgba(60,40,10,0.7)'; g.lineWidth = 3; g.strokeRect(6, 6, w - 12, h - 12);
  let size = h * 0.48;
  g.font = `${italic ? 'italic ' : ''}${size}px ${font}`;
  while (g.measureText(text).width > w - 40 && size > 10) { size -= 2; g.font = `${italic ? 'italic ' : ''}${size}px ${font}`; }
  g.textAlign = 'center'; g.textBaseline = 'middle';
  g.fillStyle = 'rgba(255,240,200,0.55)'; g.fillText(text, w / 2, h / 2 + 2);
  g.fillStyle = '#3a2708'; g.fillText(text, w / 2, h / 2);
  return tex(c);
}

export { canvas, makeNoise, fbm };
