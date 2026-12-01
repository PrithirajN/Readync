// Hand-painted canvas textures: floorboards, the view outside, rugs, paintings, fabric. All drawn
// in the same flat comic colours, with ink lines where a pen would put them.
import * as THREE from 'three';

export function rng(seed) {
  let s = (seed * 2654435761) >>> 0 || 1;
  return () => { s ^= s << 13; s >>>= 0; s ^= s >> 17; s ^= s << 5; s >>>= 0; return s / 4294967296; };
}
const hex = (c) => '#' + new THREE.Color(c).getHexString();
const INK = '#1b1622';

function canvas(w, h) { const c = document.createElement('canvas'); c.width = w; c.height = h; return [c, c.getContext('2d')]; }
function tex(c, repeat) {
  const t = new THREE.CanvasTexture(c);
  t.colorSpace = THREE.SRGBColorSpace;
  t.anisotropy = 4;
  if (repeat) { t.wrapS = t.wrapT = THREE.RepeatWrapping; t.repeat.set(repeat[0], repeat[1]); }
  return t;
}
function mixHex(a, b, k) { return '#' + new THREE.Color(a).lerp(new THREE.Color(b), k).getHexString(); }

export const FLOORS = {
  oak: { name: 'Oak boards', base: '#e0aa70', alt: '#cf9660', line: '#8a5a3c' },
  honey: { name: 'Honey', base: '#f0bd76', alt: '#e2a95e', line: '#9a6232' },
  walnut: { name: 'Walnut', base: '#9a6648', alt: '#8a593d', line: '#4a2c1e' },
  whitewash: { name: 'Whitewashed', base: '#efe3d0', alt: '#e3d4bd', line: '#a9927a' },
  terracotta: { name: 'Terracotta tiles', base: '#e98d62', alt: '#dc7d55', line: '#8a4632', tiles: true },
  checker: { name: 'Checker tiles', base: '#f6efe2', alt: '#5cc4bd', line: '#2e5f5c', tiles: true, checker: true },
};

/** Floorboards (or tiles), 1 texture = 1 m × 1 m. */
export function floorTexture(kind) {
  const f = FLOORS[kind] || FLOORS.oak;
  const [c, g] = canvas(512, 512);
  const r = rng(kind.length * 31 + 7);
  g.fillStyle = f.base; g.fillRect(0, 0, 512, 512);
  if (f.tiles) {
    const n = f.checker ? 4 : 3, s = 512 / n;
    for (let i = 0; i < n; i++) for (let j = 0; j < n; j++) {
      g.fillStyle = f.checker ? ((i + j) % 2 ? f.alt : f.base) : (r() < 0.5 ? f.base : f.alt);
      g.fillRect(i * s, j * s, s, s);
    }
    g.strokeStyle = f.line; g.lineWidth = 4;
    for (let i = 0; i <= n; i++) { g.beginPath(); g.moveTo(i * s, 0); g.lineTo(i * s, 512); g.stroke(); g.beginPath(); g.moveTo(0, i * s); g.lineTo(512, i * s); g.stroke(); }
    return tex(c);
  }
  // Boards 12.8 cm wide, staggered joints, a few grain strokes.
  const bw = 64;
  for (let x = 0; x < 512; x += bw) {
    const off = Math.floor(r() * 512);
    for (let y = -512; y < 512; y += 512) {
      g.fillStyle = r() < 0.5 ? f.base : f.alt;
      g.fillRect(x, y + off, bw, 512);
    }
    g.strokeStyle = f.line; g.globalAlpha = 0.25; g.lineWidth = 1.5;
    for (let k = 0; k < 3; k++) {
      const gx = x + 10 + r() * (bw - 20);
      g.beginPath(); g.moveTo(gx, 0);
      for (let y = 0; y <= 512; y += 32) g.lineTo(gx + Math.sin(y * 0.02 + k) * 3, y);
      g.stroke();
    }
    g.globalAlpha = 1;
    g.fillStyle = f.line; g.fillRect(x, 0, 3, 512);
    g.fillRect(x, (off % 512), bw, 3);
  }
  return tex(c);
}

/** What you see through the window: an Alpine valley under a big comic sky. tod 0 day, 1 dusk, 2 night. */
export function viewTexture(tod = 0, seed = 3) {
  const [c, g] = canvas(1024, 512);
  const r = rng(seed);
  const skies = [['#8fd1f2', '#d7f1ff'], ['#ff9f7a', '#ffe0a6'], ['#1e2350', '#3a3f7a']];
  const [top, bottom] = skies[tod];
  const sg = g.createLinearGradient(0, 0, 0, 340); sg.addColorStop(0, top); sg.addColorStop(1, bottom);
  g.fillStyle = sg; g.fillRect(0, 0, 1024, 512);
  if (tod === 2) {
    g.fillStyle = '#fff6d6';
    for (let i = 0; i < 90; i++) { const x = r() * 1024, y = r() * 260; g.fillRect(x, y, 2, 2); }
    g.beginPath(); g.arc(780, 90, 26, 0, Math.PI * 2); g.fill();
    g.fillStyle = top; g.beginPath(); g.arc(792, 82, 24, 0, Math.PI * 2); g.fill();
  } else {
    // Sun and puffy clouds with an ink edge.
    g.fillStyle = tod === 1 ? '#fff0b0' : '#fff8d8';
    g.beginPath(); g.arc(tod === 1 ? 300 : 820, tod === 1 ? 250 : 70, 34, 0, Math.PI * 2); g.fill();
    for (let k = 0; k < 6; k++) {
      const cx = r() * 1024, cy = 50 + r() * 150, s = 30 + r() * 40;
      g.fillStyle = tod === 1 ? '#ffd2b8' : '#ffffff'; g.strokeStyle = INK; g.lineWidth = 3;
      g.beginPath();
      for (let b = 0; b < 5; b++) g.arc(cx + (b - 2) * s * 0.7, cy + Math.sin(b * 2.1) * s * 0.2, s * (0.55 + 0.25 * Math.sin(b * 1.7 + k)), 0, Math.PI * 2);
      g.fill();
      g.globalCompositeOperation = 'source-atop'; g.globalCompositeOperation = 'source-over';
    }
  }
  // Mountains: far pale, near darker, snow caps, an ink line on the ridge.
  const ranges = [
    { y: 300, h: 190, col: tod === 2 ? '#2c3266' : tod === 1 ? '#c98aa8' : '#a9c4e8', snow: tod === 2 ? '#8b93c9' : '#ffffff' },
    { y: 350, h: 130, col: tod === 2 ? '#262a52' : tod === 1 ? '#9b6a8e' : '#7fa7d6', snow: tod === 2 ? '#6d75ad' : '#f4fbff' },
  ];
  for (const m of ranges) {
    const pts = [];
    let x = -40;
    while (x < 1080) { pts.push([x, m.y - r() * m.h]); x += 70 + r() * 110; pts.push([x, m.y - r() * m.h * 0.35]); x += 50 + r() * 80; }
    g.fillStyle = m.col; g.beginPath(); g.moveTo(-40, 512);
    for (const p of pts) g.lineTo(p[0], p[1]);
    g.lineTo(1080, 512); g.closePath(); g.fill();
    g.fillStyle = m.snow;
    for (let i = 0; i < pts.length - 1; i += 2) {
      const [px, py] = pts[i]; if (py > m.y - m.h * 0.45) continue;
      g.beginPath(); g.moveTo(px, py); g.lineTo(px - 26, py + 30); g.lineTo(px - 8, py + 22); g.lineTo(px + 4, py + 34); g.lineTo(px + 24, py + 26); g.closePath(); g.fill();
    }
    g.strokeStyle = INK; g.lineWidth = 3; g.beginPath(); g.moveTo(pts[0][0], pts[0][1]); for (const p of pts) g.lineTo(p[0], p[1]); g.stroke();
  }
  // Meadow, a chalet, pines.
  g.fillStyle = tod === 2 ? '#1f3a3a' : tod === 1 ? '#8fae6a' : '#8fd27a';
  g.beginPath(); g.moveTo(0, 512); g.lineTo(0, 380); g.quadraticCurveTo(300, 340, 600, 380); g.quadraticCurveTo(850, 410, 1024, 370); g.lineTo(1024, 512); g.fill();
  g.strokeStyle = INK; g.lineWidth = 3; g.beginPath(); g.moveTo(0, 380); g.quadraticCurveTo(300, 340, 600, 380); g.quadraticCurveTo(850, 410, 1024, 370); g.stroke();
  for (let i = 0; i < 26; i++) {
    const x = r() * 1024, y = 390 + r() * 100, s = 14 + r() * 22;
    g.fillStyle = tod === 2 ? '#13282a' : '#3f7d5a'; g.beginPath(); g.moveTo(x, y - s * 2.2); g.lineTo(x - s * 0.7, y); g.lineTo(x + s * 0.7, y); g.closePath(); g.fill();
    g.strokeStyle = INK; g.lineWidth = 2; g.stroke();
  }
  const hx = 640, hy = 392;
  g.fillStyle = '#f3e1c0'; g.fillRect(hx, hy, 60, 34); g.fillStyle = '#c4553e';
  g.beginPath(); g.moveTo(hx - 10, hy); g.lineTo(hx + 30, hy - 26); g.lineTo(hx + 70, hy); g.closePath(); g.fill();
  g.fillStyle = tod === 2 ? '#ffd56b' : '#5a3a2a'; g.fillRect(hx + 10, hy + 10, 10, 10); g.fillRect(hx + 38, hy + 10, 10, 10);
  g.strokeStyle = INK; g.lineWidth = 2.5; g.strokeRect(hx, hy, 60, 34);
  g.beginPath(); g.moveTo(hx - 10, hy); g.lineTo(hx + 30, hy - 26); g.lineTo(hx + 70, hy); g.stroke();
  return tex(c);
}

/** A rug: round or rectangular, a patterned field with a border. */
export function rugTexture(color, seed, round) {
  const [c, g] = canvas(512, 512);
  const r = rng(seed);
  const base = hex(color);
  const pal = [mixHex(color, '#ffffff', 0.55), mixHex(color, '#1b1622', 0.25), '#fff1d6', ['#f0645a', '#ffe08a', '#5cc4bd', '#8aa6ff', '#f7a8c4'][Math.floor(r() * 5)]];
  g.fillStyle = base; g.fillRect(0, 0, 512, 512);
  const style = Math.floor(r() * 4);
  g.save();
  if (round) { g.beginPath(); g.arc(256, 256, 250, 0, Math.PI * 2); g.clip(); }
  if (style === 0) { // concentric
    for (let k = 9; k > 0; k--) { g.fillStyle = pal[k % pal.length]; g.beginPath(); if (round) g.arc(256, 256, k * 26, 0, Math.PI * 2); else g.rect(256 - k * 26, 256 - k * 26, k * 52, k * 52); g.fill(); }
  } else if (style === 1) { // diamonds
    g.fillStyle = pal[0];
    for (let y = 0; y < 512; y += 64) for (let x = (y / 64) % 2 * 32; x < 512; x += 64) { g.beginPath(); g.moveTo(x, y - 22); g.lineTo(x + 22, y); g.lineTo(x, y + 22); g.lineTo(x - 22, y); g.fill(); }
    g.fillStyle = pal[3]; for (let y = 32; y < 512; y += 64) for (let x = 32 - (y / 32 % 2) * 32; x < 512; x += 64) { g.beginPath(); g.arc(x, y, 6, 0, Math.PI * 2); g.fill(); }
  } else if (style === 2) { // stripes
    for (let x = 0; x < 512; x += 48) { g.fillStyle = pal[(x / 48) % 4 | 0]; g.fillRect(x, 0, 24, 512); }
  } else { // flowers
    for (let i = 0; i < 40; i++) { const x = r() * 512, y = r() * 512, s = 10 + r() * 14; g.fillStyle = pal[i % 4];
      for (let p = 0; p < 5; p++) { g.beginPath(); g.arc(x + Math.cos(p * 1.256) * s, y + Math.sin(p * 1.256) * s, s * 0.6, 0, Math.PI * 2); g.fill(); }
      g.fillStyle = '#ffe08a'; g.beginPath(); g.arc(x, y, s * 0.45, 0, Math.PI * 2); g.fill(); }
  }
  g.restore();
  g.strokeStyle = pal[1]; g.lineWidth = 14;
  if (round) { g.beginPath(); g.arc(256, 256, 236, 0, Math.PI * 2); g.stroke(); } else g.strokeRect(20, 20, 472, 472);
  g.strokeStyle = INK; g.lineWidth = 3;
  if (round) { g.beginPath(); g.arc(256, 256, 248, 0, Math.PI * 2); g.stroke(); } else g.strokeRect(4, 4, 504, 504);
  return tex(c);
}

/** A painting for the wall: an Alpine landscape, a still life or abstract shapes. */
export function paintingTexture(color, seed, variant = 'landscape') {
  if (variant === 'landscape') return viewTexture(seed % 2 ? 0 : 1, seed);
  const [c, g] = canvas(512, 384);
  const r = rng(seed);
  g.fillStyle = mixHex(color, '#fff1d6', 0.6); g.fillRect(0, 0, 512, 384);
  const pal = ['#f0645a', '#ffe08a', '#5cc4bd', '#8aa6ff', '#f7a8c4', '#5a9a6e', hex(color)];
  if (variant === 'abstract') {
    for (let i = 0; i < 9; i++) {
      g.fillStyle = pal[Math.floor(r() * pal.length)]; g.strokeStyle = INK; g.lineWidth = 4;
      g.beginPath();
      const k = Math.floor(r() * 3), x = r() * 512, y = r() * 384, s = 40 + r() * 110;
      if (k === 0) g.arc(x, y, s / 2, 0, Math.PI * 2); else if (k === 1) g.rect(x - s / 2, y - s / 3, s, s * 0.66); else { g.moveTo(x, y - s / 2); g.lineTo(x + s / 2, y + s / 2); g.lineTo(x - s / 2, y + s / 2); g.closePath(); }
      g.fill(); g.stroke();
    }
  } else { // still life: a jug and fruit
    g.fillStyle = mixHex(color, '#1b1622', 0.15); g.fillRect(0, 260, 512, 124);
    g.strokeStyle = INK; g.lineWidth = 4;
    g.fillStyle = pal[2]; g.beginPath(); g.ellipse(200, 210, 70, 90, 0, 0, Math.PI * 2); g.fill(); g.stroke();
    g.fillRect(170, 100, 60, 40); g.strokeRect(170, 100, 60, 40);
    for (let i = 0; i < 4; i++) { g.fillStyle = pal[[0, 1, 4, 0][i]]; g.beginPath(); g.arc(310 + i * 40, 280 - (i % 2) * 20, 26, 0, Math.PI * 2); g.fill(); g.stroke(); }
  }
  return tex(c);
}

/** Fabric for blankets, cushions and curtains: plain, stripes, checks or dots. */
export function fabricTexture(color, seed, scale = 1) {
  const [c, g] = canvas(256, 256);
  const r = rng(seed);
  const base = hex(color), dark = mixHex(color, '#1b1622', 0.22), light = mixHex(color, '#ffffff', 0.5);
  g.fillStyle = base; g.fillRect(0, 0, 256, 256);
  const k = Math.floor(r() * 4);
  if (k === 1) { g.fillStyle = light; for (let y = 0; y < 256; y += 32) g.fillRect(0, y, 256, 12); }
  else if (k === 2) { g.fillStyle = dark; g.globalAlpha = 0.35; for (let x = 0; x < 256; x += 64) { g.fillRect(x, 0, 28, 256); g.fillRect(0, x, 256, 28); } g.globalAlpha = 1; }
  else if (k === 3) { g.fillStyle = light; for (let y = 16; y < 256; y += 32) for (let x = 16 + (y / 32 % 2) * 16; x < 256; x += 32) { g.beginPath(); g.arc(x, y, 5, 0, Math.PI * 2); g.fill(); } }
  return tex(c, [scale, scale]);
}

/** A book's spine: comic flat colour, bands, the title and author lettered down it. */
export function paintSpine(g, x, y, w, h, book, seed) {
  const r = rng(seed);
  const SP = ['#f0645a', '#ff8f73', '#ffbf8f', '#ffe08a', '#9fe0bf', '#5cc4bd', '#8fd1f2', '#8aa6ff', '#c8a8f0', '#f7a8c4', '#8a4f7d', '#5a9a6e', '#e0a640', '#3d5a8a', '#2e2a3a', '#fff1d6'];
  const base = SP[Math.floor(r() * SP.length)];
  const dark = new THREE.Color(base).getHSL({}).l < 0.4;
  g.fillStyle = base; g.fillRect(x, y, w, h);
  const band = SP[Math.floor(r() * SP.length)];
  const style = Math.floor(r() * 4);
  g.fillStyle = band;
  if (style === 0) { g.fillRect(x, y + h * 0.08, w, h * 0.05); g.fillRect(x, y + h * 0.86, w, h * 0.05); }
  else if (style === 1) g.fillRect(x, y + h * 0.78, w, h * 0.22);
  else if (style === 2) { g.fillRect(x, y, w, h * 0.12); }
  // Lettering, down the spine.
  g.save();
  g.translate(x + w / 2, y + h * 0.5); g.rotate(Math.PI / 2);
  g.fillStyle = dark ? '#fff1d6' : '#1b1622';
  const title = (book.title || '').toUpperCase();
  let fs = Math.min(w * 0.62, 26);
  g.font = `700 ${fs}px YoungSerif, Georgia, serif`;
  const maxW = h * 0.68;
  while (g.measureText(title).width > maxW && fs > 7) { fs -= 1; g.font = `700 ${fs}px YoungSerif, Georgia, serif`; }
  g.textAlign = 'center'; g.textBaseline = 'middle';
  g.fillText(title, -h * 0.04, 0, maxW);
  g.restore();
  // Ink edges so neighbouring books read as separate.
  g.fillStyle = INK; g.fillRect(x, y, Math.max(1, w * 0.06), h); g.fillRect(x + w - Math.max(1, w * 0.06), y, Math.max(1, w * 0.06), h);
  return base;
}

export const makeTexture = tex;
export const makeCanvas = canvas;

const shared = {};
/** Wood grain to multiply over a wood colour: pale with darker growth lines and a few knots. */
export function grain() {
  if (shared.grain) return shared.grain;
  const [c, g] = canvas(256, 512);
  const r = rng(77);
  g.fillStyle = '#ffffff'; g.fillRect(0, 0, 256, 512);
  for (let k = 0; k < 90; k++) {
    const x0 = r() * 256, amp = 3 + r() * 8, f = 0.008 + r() * 0.01, ph = r() * 6;
    g.strokeStyle = `rgba(120,80,45,${0.04 + r() * 0.08})`; g.lineWidth = 0.6 + r() * 1.2;
    g.beginPath();
    for (let y = -4; y <= 516; y += 6) { const x = x0 + Math.sin(y * f + ph) * amp + Math.sin(y * f * 3.1) * amp * 0.25; y < 0 ? g.moveTo(x, y) : g.lineTo(x, y); }
    g.stroke();
  }
  for (let k = 0; k < 3; k++) { const x = r() * 256, y = r() * 512; g.strokeStyle = 'rgba(120,80,45,0.12)'; g.lineWidth = 1.2; for (let e = 1; e < 4; e++) { g.beginPath(); g.ellipse(x, y, 3 * e, 9 * e, 0, 0, Math.PI * 2); g.stroke(); } }
  const t = tex(c, [1, 1]); t.wrapS = t.wrapT = THREE.RepeatWrapping;
  return (shared.grain = t);
}

/** A fine fabric weave to multiply over upholstery. */
export function weave() {
  if (shared.weave) return shared.weave;
  const [c, g] = canvas(128, 128);
  g.fillStyle = '#ffffff'; g.fillRect(0, 0, 128, 128);
  // Soft mottling rather than threads (threads shimmer at a distance on a phone).
  const r = rng(5);
  for (let k = 0; k < 500; k++) { g.fillStyle = `rgba(60,40,70,${0.01 + r() * 0.02})`; g.beginPath(); g.arc(r() * 128, r() * 128, 1.5 + r() * 4, 0, Math.PI * 2); g.fill(); }
  for (let k = 0; k < 200; k++) { g.fillStyle = `rgba(255,255,255,${r() * 0.07})`; g.beginPath(); g.arc(r() * 128, r() * 128, 2 + r() * 4, 0, Math.PI * 2); g.fill(); }
  const t = tex(c, [2, 2]);
  return (shared.weave = t);
}
