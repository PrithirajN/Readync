// Spines, painted into atlases: each book's spine at its true proportions (its width in the atlas
// follows its thickness, so the lettering is never stretched), coloured from its cover, lettered
// in a face and layout chosen by its author or series, so a series stands together like a set.
import * as THREE from 'three';
import { hash, rng, INKS } from './textures.js';

export const ATLAS = 2048, SLOT_H = 512, ROWS_PER_ATLAS = 4, TOP_BAND = 8;

const FACES = [
  { f: 'Bodoni', w: 'normal', caps: false },
  { f: 'YoungSerif', w: 'normal', caps: false },
  { f: 'Tektur', w: 'normal', caps: true },
  { f: 'Literata', w: 'normal', caps: false },
  { f: 'OldStandard', w: 'normal', caps: true },
  { f: 'Instrument', w: 'normal', caps: false },
  { f: 'Jura', w: 'normal', caps: true },
  { f: 'Plex', w: 'normal', caps: true },
  { f: 'Spectral', w: 'normal', caps: false },
  { f: 'Inter', w: 'bold', caps: true },
];

/** Packs spine slots into atlases: rows 512 px tall, slots as wide as each book is thick. */
export class SpineAtlases {
  constructor(renderer) {
    this.renderer = renderer;
    this.atlases = [];
    this.cursor = { atlas: -1, row: ROWS_PER_ATLAS, x: ATLAS };
    this.dirty = new Set();
  }
  newAtlas() {
    const c = document.createElement('canvas'); c.width = ATLAS; c.height = ATLAS;
    const g = c.getContext('2d');
    g.fillStyle = '#efe4cc'; g.fillRect(0, 0, ATLAS, ATLAS);
    const t = new THREE.CanvasTexture(c);
    t.colorSpace = THREE.SRGBColorSpace;
    t.anisotropy = Math.min(8, this.renderer.capabilities.getMaxAnisotropy());
    t.generateMipmaps = true; t.minFilter = THREE.LinearMipmapLinearFilter;
    // A page-edge swatch in each atlas, for books' tops and fore-edges (the strip at the far right).
    paintPages(g, ATLAS - 48, 0, 48, SLOT_H);
    this.atlases.push({ canvas: c, g, texture: t, pages: { x: ATLAS - 48, y: 0, w: 48, h: SLOT_H } });
    return this.atlases.length - 1;
  }
  /** A slot [w] px wide: {atlas, x, y, w, h}. */
  alloc(w) {
    const c = this.cursor;
    const limit = (row) => (row === 0 ? ATLAS - 52 : ATLAS);
    if (c.atlas < 0 || c.x + w > limit(c.row)) { c.row++; c.x = 0; }
    if (c.row >= ROWS_PER_ATLAS) { c.atlas = this.newAtlas(); c.row = 0; c.x = 0; }
    const slot = { atlas: c.atlas, x: c.x, y: c.row * SLOT_H, w, h: SLOT_H };
    c.x += w + 2;
    return slot;
  }
  flush() {
    for (const i of this.dirty) this.atlases[i].texture.needsUpdate = true;
    this.dirty.clear();
  }
}

function paintPages(g, x, y, w, h) {
  g.fillStyle = '#f1e7d0'; g.fillRect(x, y, w, h);
  const R = rng(5);
  for (let i = 0; i < w; i++) {
    g.fillStyle = `rgba(110,85,50,${0.05 + R() * 0.16})`; g.fillRect(x + i, y, 1, h);
  }
  for (let j = 0; j < h; j += 3) { g.fillStyle = `rgba(110,85,50,${R() * 0.05})`; g.fillRect(x, y + j, w, 1); }
}

/** Colours of a cover: its average, its most vivid, and whether it's dark. */
export function coverColours(img) {
  const c = document.createElement('canvas'); c.width = 16; c.height = 24;
  const g = c.getContext('2d', { willReadFrequently: true });
  g.drawImage(img, 0, 0, 16, 24);
  const d = g.getImageData(0, 0, 16, 24).data;
  let r = 0, gg = 0, b = 0, best = null, bestScore = -1;
  for (let i = 0; i < d.length; i += 4) {
    r += d[i]; gg += d[i + 1]; b += d[i + 2];
    const mx = Math.max(d[i], d[i + 1], d[i + 2]), mn = Math.min(d[i], d[i + 1], d[i + 2]);
    const sat = mx ? (mx - mn) / mx : 0, score = sat * (mx / 255) * (mx > 40 ? 1 : 0.2);
    if (score > bestScore) { bestScore = score; best = [d[i], d[i + 1], d[i + 2]]; }
  }
  const n = d.length / 4;
  const avg = [r / n, gg / n, b / n];
  // The left edge, often the spine's own artwork wrapped round.
  const e = g.getImageData(0, 0, 2, 24).data;
  let er = 0, eg = 0, eb = 0;
  for (let i = 0; i < e.length; i += 4) { er += e[i]; eg += e[i + 1]; eb += e[i + 2]; }
  const edge = [er / (e.length / 4), eg / (e.length / 4), eb / (e.length / 4)];
  return { avg, vivid: bestScore > 0.18 ? best : avg, edge };
}

const css = (c, k = 1) => `rgb(${Math.min(255, c[0] * k) | 0},${Math.min(255, c[1] * k) | 0},${Math.min(255, c[2] * k) | 0})`;
const lum = c => (0.299 * c[0] + 0.587 * c[1] + 0.114 * c[2]) / 255;

/** Colours for a book without a cover (yet): from its title, in deep library tones. */
function fallback(seed) {
  const R = rng(seed);
  const tones = [[92, 28, 38], [24, 52, 74], [30, 66, 50], [70, 44, 22], [40, 30, 70], [110, 70, 28], [22, 22, 26], [128, 32, 30], [190, 160, 110], [52, 82, 96]];
  const a = tones[Math.floor(R() * tones.length)];
  return { avg: a, vivid: a, edge: a };
}

/**
 * Paints one book's spine into its slot. [book]: {title, author, rating, volume, manga, family};
 * [colours]: from its cover, or null.
 */
export function paintSpine(atlases, slot, book, colours, coverImg) {
  const A = atlases.atlases[slot.atlas];
  const g = A.g;
  const { x, y, w } = slot;
  const H = book.spinePx;                 // the spine's height in px (its width is slot.w)
  const top = y + TOP_BAND;
  const fam = hash(book.family || book.author || book.title || '');
  const R = rng(fam);
  const face = FACES[fam % FACES.length];
  const style = book.manga ? 'manga' : ['classic', 'band', 'cover', 'classic', 'frame'][(fam >>> 4) % 5];
  const col = colours || fallback(hash(book.title || ''));
  let bg = col.vivid;
  if (style === 'classic' || style === 'frame') bg = lum(col.avg) > 0.82 ? col.avg : (R() < 0.5 ? col.vivid : col.avg);
  if (style === 'band') bg = col.avg;
  const dark = lum(bg) < 0.55;
  const ink = dark ? [244, 234, 214] : [28, 22, 18];
  const foil = dark ? [221, 182, 98] : [92, 64, 22];

  g.save();
  g.beginPath(); g.rect(x, y, w, TOP_BAND + H); g.clip();
  // The top band: the cover's colour, used for the book's boards.
  g.fillStyle = css(col.avg, 0.92); g.fillRect(x, y, w, TOP_BAND);
  // Ground.
  g.fillStyle = css(bg); g.fillRect(x, top, w, H);
  if (style === 'cover' && coverImg) {
    // The cover's own left strip, stretched up the spine, softened.
    g.globalAlpha = 0.85;
    g.filter = 'blur(1.5px)';
    const iw = coverImg.naturalWidth || coverImg.width, ih = coverImg.naturalHeight || coverImg.height;
    g.drawImage(coverImg, 0, 0, Math.max(2, iw * 0.08), ih, x, top, w, H);
    g.filter = 'none'; g.globalAlpha = 1;
    g.fillStyle = 'rgba(0,0,0,0.28)'; g.fillRect(x, top, w, H);
  }
  // Paper grain.
  const n = rng(hash(book.title || 'x') ^ 77);
  for (let i = 0; i < w * H / 60; i++) { g.fillStyle = `rgba(${n() < 0.5 ? '0,0,0' : '255,255,255'},${n() * 0.05})`; g.fillRect(x + n() * w, top + n() * H, 1, 1 + n() * 3); }

  const tint = style === 'cover' ? [244, 234, 214] : ink;
  const caps = s => (face.caps ? s.toUpperCase() : s);
  const title = caps(book.spineTitle || book.title || '');
  const author = caps(lastName(book.author || ''));

  // Head and foot ornaments.
  let headH = Math.max(18, w * 0.5), footH = Math.max(40, w * 1.2);
  if (style === 'band') {
    const band = col.vivid !== col.avg ? col.vivid : [col.avg[0] * 0.55, col.avg[1] * 0.55, col.avg[2] * 0.55];
    g.fillStyle = css(band); g.fillRect(x, top + H * 0.08, w, H * 0.12); g.fillRect(x, top + H * 0.8, w, H * 0.12);
    headH = H * 0.22; footH = H * 0.22;
  } else if (style === 'classic' || style === 'frame') {
    g.fillStyle = css(foil);
    for (const yy of [top + 10, top + 15, top + H - 16, top + H - 11]) g.fillRect(x + 3, yy, w - 6, 1.6);
    if (style === 'frame') { g.strokeStyle = css(foil); g.lineWidth = 1.4; g.strokeRect(x + 5, top + 24, w - 10, H - 48); }
  }
  if (style === 'manga') {
    // Volume number boxed at the head, the series' colour block below.
    g.fillStyle = css(col.vivid); g.fillRect(x, top, w, w * 1.05);
    g.fillStyle = css(lum(col.vivid) < 0.55 ? [250, 245, 235] : [20, 18, 16]);
    g.font = `${w * 0.62}px Tektur`; g.textAlign = 'center'; g.textBaseline = 'middle';
    g.fillText(String(book.volume ?? ''), x + w / 2, top + w * 0.55);
    g.fillStyle = css(bg, 0.9); g.fillRect(x, top + H - w * 0.8, w, w * 0.8);
    headH = w * 1.15; footH = w * 0.9;
  }

  // The title, reading top to bottom, as large as fits; two lines when it won't fit on one.
  const avail = H - headH - footH - (author ? Math.min(H * 0.22, 90) : 0);
  g.fillStyle = css(tint);
  if (w >= 92 && !book.manga && title.split(' ').length <= 4) {
    // A thick book: the title across the spine, word by word, like a hardcover.
    const words = title.split(' ');
    let size = w * 0.36;
    g.textAlign = 'center'; g.textBaseline = 'middle';
    const fit = () => { g.font = `${face.w} ${size}px ${face.f}`; return Math.max(...words.map(s => g.measureText(s).width)) < w * 0.86 && words.length * size * 1.1 < avail; };
    while (!fit() && size > 10) size -= 1;
    const y0 = top + headH + (avail - words.length * size * 1.1) / 2 + size * 0.55;
    words.forEach((s, i) => g.fillText(s, x + w / 2, y0 + i * size * 1.1));
  } else {
    g.save();
    g.translate(x + w / 2, top + headH + avail / 2);
    g.rotate(Math.PI / 2);
    g.textAlign = 'center'; g.textBaseline = 'middle';
    let size = Math.min(w * 0.58, 46), lines = [title];
    const font = s => `${face.w} ${s}px ${face.f}`;
    g.font = font(size);
    while (g.measureText(title).width > avail * 0.94 && size > w * 0.36) { size -= 1; g.font = font(size); }
    if (g.measureText(title).width > avail * 0.94) {
      const words = title.split(' '), half = Math.ceil(words.length / 2);
      lines = [words.slice(0, half).join(' '), words.slice(half).join(' ')];
      size = Math.min(w * 0.36, 30); g.font = font(size);
      while (Math.max(...lines.map(l => g.measureText(l).width)) > avail * 0.94 && size > 8) { size -= 1; g.font = font(size); }
    }
    lines.forEach((l, i) => g.fillText(l, 0, (i - (lines.length - 1) / 2) * size * 1.08));
    g.restore();
  }
  // The author, smaller, below the title.
  if (author) {
    const aH = Math.min(H * 0.22, 90);
    g.save();
    g.translate(x + w / 2, top + H - footH - aH / 2);
    g.rotate(Math.PI / 2);
    g.textAlign = 'center'; g.textBaseline = 'middle';
    let size = Math.min(w * 0.34, 20);
    g.font = `${size}px ${face.f}`;
    while (g.measureText(author).width > aH * 0.95 && size > 7) { size -= 0.5; g.font = `${size}px ${face.f}`; }
    g.fillStyle = css(tint, dark ? 0.85 : 1.6);
    g.fillText(author, 0, 0);
    g.restore();
  }
  // Your stars, stamped in gold at the foot.
  if (book.rating) {
    const s = Math.min(w * 0.3, 11);
    const n2 = book.rating;
    const yy = top + H - footH + s * 0.9;
    for (let i = 0; i < 5; i++) {
      const filled = n2 - i;
      if (filled <= 0) break;
      starPath(g, x + w / 2, yy + i * s * 1.15, s * 0.5);
      g.fillStyle = filled >= 1 ? '#e8bd52' : 'rgba(232,189,82,0.45)';
      g.fill();
    }
  } else if (!book.manga) {
    // A little publisher's mark in the book's ink.
    const inks = Object.values(INKS);
    g.fillStyle = inks[fam % inks.length];
    g.beginPath(); g.arc(x + w / 2, top + H - footH * 0.45, Math.min(w * 0.17, 7), 0, Math.PI * 2); g.fill();
  }
  // The spine's curve: darker at both edges, a highlight just off centre.
  const sh = g.createLinearGradient(x, 0, x + w, 0);
  sh.addColorStop(0, 'rgba(0,0,0,0.42)'); sh.addColorStop(0.18, 'rgba(0,0,0,0.05)'); sh.addColorStop(0.42, 'rgba(255,255,255,0.10)');
  sh.addColorStop(0.62, 'rgba(255,255,255,0.0)'); sh.addColorStop(0.86, 'rgba(0,0,0,0.12)'); sh.addColorStop(1, 'rgba(0,0,0,0.45)');
  g.fillStyle = sh; g.fillRect(x, top, w, H);
  // Wear at the head and foot.
  const wear = g.createLinearGradient(0, top, 0, top + H);
  wear.addColorStop(0, 'rgba(0,0,0,0.3)'); wear.addColorStop(0.03, 'rgba(0,0,0,0)'); wear.addColorStop(0.97, 'rgba(0,0,0,0)'); wear.addColorStop(1, 'rgba(0,0,0,0.35)');
  g.fillStyle = wear; g.fillRect(x, top, w, H);
  g.restore();
  atlases.dirty.add(slot.atlas);
}

function starPath(g, cx, cy, r) {
  g.beginPath();
  for (let i = 0; i < 10; i++) {
    const a = -Math.PI / 2 + i * Math.PI / 5, rr = i % 2 ? r * 0.45 : r;
    const px = cx + Math.cos(a) * rr, py = cy + Math.sin(a) * rr;
    i ? g.lineTo(px, py) : g.moveTo(px, py);
  }
  g.closePath();
}

function lastName(a) {
  const first = a.split(/,|&| and /)[0].trim();
  const parts = first.split(/\s+/);
  return parts.length > 1 ? parts[parts.length - 1] : first;
}

/** Your own copy's spine, photographed, into its slot: a touch of shade at the edges where it rounds. */
export function paintSpinePhoto(atlases, slot, spinePx, img) {
  const A = atlases.atlases[slot.atlas];
  const g = A.g;
  const { x, y, w } = slot;
  g.save();
  g.drawImage(img, x, y + TOP_BAND, w, spinePx);
  const sh = g.createLinearGradient(x, 0, x + w, 0);
  sh.addColorStop(0, 'rgba(0,0,0,0.28)'); sh.addColorStop(0.18, 'rgba(0,0,0,0)');
  sh.addColorStop(0.82, 'rgba(0,0,0,0)'); sh.addColorStop(1, 'rgba(0,0,0,0.28)');
  g.fillStyle = sh; g.fillRect(x, y + TOP_BAND, w, spinePx);
  // The band above (the top of the book) in the photo's own colour at its top.
  g.drawImage(img, 0, 0, img.width, Math.max(1, img.height * 0.02), x, y, w, TOP_BAND);
  g.restore();
  atlases.dirty.add(slot.atlas);
}
