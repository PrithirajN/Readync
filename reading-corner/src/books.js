// Your books on the BILLYs. By default they go by genre (a genre starts on a fresh shelf when the
// last one is nearly full) and books you're reading lie in a pile on a table by a seat. Any book can
// be moved on its own (to another shelf or a table, sofa or bed) and stays there until moved again.
import * as THREE from 'three';
import { mergeGeometries } from 'three/examples/jsm/utils/BufferGeometryUtils.js';
import { cel } from './toon.js';
import { paintSpine, rng, makeTexture } from './textures.js';

export const GENRES = [
  ['Fantasy', /fantas|myth|fairy|sword|epic|grimdark/i],
  ['Science fiction', /science fiction|sci-fi|scifi|space|cyberpunk|dystop|post-apoc|time travel/i],
  ['Mystery & thriller', /myster|thrill|crime|detective|suspense|noir/i],
  ['Horror', /horror|ghost|gothic|vampire/i],
  ['Romance', /romanc|love/i],
  ['Literary', /literary|classic|fiction|contemporary|historical fiction/i],
  ['Poetry', /poet/i],
  ['Nonfiction', /non-?fiction|history|biograph|memoir|science|philosoph|essay|self|business|psycholog|travel|politic/i],
];

export function genreOf(b) {
  if (b.manga) return 'Manga & comics';
  const g = (b.genres || []).join(' | ');
  for (const [name, re] of GENRES) if (re.test(g)) return name;
  return g ? 'Other' : 'Unsorted';
}
const ORDER = GENRES.map((g) => g[0]).concat(['Manga & comics', 'Other', 'Unsorted']);

function hashStr(s) { let h = 2166136261; for (let i = 0; i < s.length; i++) { h ^= s.charCodeAt(i); h = Math.imul(h, 16777619); } return h >>> 0; }

/** A book's size in metres: thickness from its pages, height and depth from its kind. */
export function bookSize(b) {
  const r = rng(hashStr(b.id) % 100000 + 3);
  if (b.manga) return { t: 0.014 + r() * 0.004, h: 0.182, d: 0.128 };
  const pages = b.pages || 300 + Math.floor(r() * 200);
  const t = Math.max(0.012, Math.min(0.068, 0.006 + pages * 0.000062));
  const h = 0.198 + r() * 0.04, d = 0.13 + r() * 0.025;
  return { t, h, d };
}

const CELL_W = 64, CELL_H = 256, ATLAS = 2048, PER_ROW = ATLAS / CELL_W, PER_ATLAS = PER_ROW * (ATLAS / CELL_H) - 1;

export class Books {
  constructor(scene) {
    this.scene = scene;
    this.group = new THREE.Group(); scene.add(this.group);
    this.books = [];
    this.byId = new Map();
    this.atlases = [];
    this.meshes = [];
    this.lying = [];
    this.tags = new THREE.Group(); this.group.add(this.tags);
    this.decor = new THREE.Group(); this.group.add(this.decor);
    this.coverCache = new Map();
  }

  setBooks(list) {
    this.books = list.filter((b) => b.status !== 'DNF');
    this.byId = new Map(this.books.map((b) => [b.id, b]));
    this.paintAtlases();
  }

  /** One spine per cell; the last cell of each atlas is paper (page edges). */
  paintAtlases() {
    for (const a of this.atlases) a.tex.dispose();
    this.atlases = [];
    this.cell = new Map();
    const n = Math.ceil(this.books.length / PER_ATLAS) || 1;
    for (let k = 0; k < n; k++) {
      const c = document.createElement('canvas'); c.width = ATLAS; c.height = ATLAS;
      const g = c.getContext('2d');
      g.fillStyle = '#fff1d6'; g.fillRect(0, 0, ATLAS, ATLAS);
      // Paper cell: page lines.
      const px = (PER_ATLAS % PER_ROW) * CELL_W, py = Math.floor(PER_ATLAS / PER_ROW) * CELL_H;
      g.fillStyle = '#fbeed2'; g.fillRect(px, py, CELL_W, CELL_H);
      g.strokeStyle = 'rgba(120,90,60,0.35)'; g.lineWidth = 1;
      for (let i = 2; i < CELL_W; i += 4) { g.beginPath(); g.moveTo(px + i, py); g.lineTo(px + i, py + CELL_H); g.stroke(); }
      this.atlases.push({ canvas: c, g, tex: null, paper: [px, py] });
    }
    this.books.forEach((b, i) => {
      const k = Math.floor(i / PER_ATLAS), j = i % PER_ATLAS;
      const A = this.atlases[k];
      const x = (j % PER_ROW) * CELL_W, y = Math.floor(j / PER_ROW) * CELL_H;
      const s = bookSize(b);
      b._size = s;
      // Paint at the spine's true proportions, squeezed into the cell; the face un-squeezes it.
      const pw = 64, ph = Math.round(64 * s.h / s.t);
      A.g.save(); A.g.translate(x, y); A.g.scale(CELL_W / pw, (CELL_H - 8) / ph);
      const base = paintSpine(A.g, 0, 0, pw, ph, b, hashStr(b.id));
      A.g.restore();
      // A strip of plain board colour under the spine, for the covers' sides.
      A.g.fillStyle = base; A.g.fillRect(x, y + CELL_H - 8, CELL_W, 8);
      b._base = base;
      this.cell.set(b.id, { k, x, y });
    });
    for (const A of this.atlases) { A.tex = makeTexture(A.canvas); A.tex.anisotropy = 8; A.mat = cel(0xffffff, { map: A.tex, hatch: 0.6, unique: true }); }
  }

  /** Where every book goes: shelves' levels in reading order, then surfaces. */
  arrange(layout, furniture) {
    const units = [...furniture.built.values()].filter((r) => r.info.levels);
    // Reading order round the room: by wall, then along it; a stacked extension comes after its base's levels? No: top first is odd; base levels first, top shelf last.
    const key = (r) => { const p = r.group.position; return Math.atan2(p.x, -p.z); };
    units.sort((a, b) => {
      const ba = a.item.on ? furniture.built.get(a.item.on) : a, bb = b.item.on ? furniture.built.get(b.item.on) : b;
      const d = key(ba) - key(bb); if (Math.abs(d) > 1e-3) return d;
      return (a.item.on ? 1 : 0) - (b.item.on ? 1 : 0);
    });
    // Levels top to bottom inside a stack (eye level reads first), then unit by unit.
    const levels = [];
    const stacks = new Map();
    for (const u of units) { const base = u.item.on || u.item.id; if (!stacks.has(base)) stacks.set(base, []); stacks.get(base).push(u); }
    for (const stack of stacks.values()) {
      const all = [];
      for (const u of stack) u.info.levels.forEach((lv, i) => all.push({ unit: u, i, lv, wy: u.group.position.y + lv.y }));
      // From eye level down, then the ones above eye level.
      all.sort((a, b) => Math.abs(a.wy - 1.2) - Math.abs(b.wy - 1.2));
      levels.push(...all);
    }
    for (const L of levels) { L.books = []; L.used = 0; L.width = L.lv.x1 - L.lv.x0; L.key = L.unit.item.id + ':' + L.i; }
    const levelByKey = new Map(levels.map((l) => [l.key, l]));
    const placed = layout.books || {};
    const surfaces = [...furniture.built.values()].filter((r) => r.info.surface);
    const onSurface = new Map();
    // Books you placed yourself go first, where you put them.
    const free = [];
    for (const b of this.books) {
      const p = placed[b.id];
      if (p && p.level && levelByKey.has(p.level)) { const L = levelByKey.get(p.level); L.books.push({ b, idx: p.idx ?? 999 }); continue; }
      if (p && p.on && furniture.built.get(p.on)?.info.surface) { if (!onSurface.has(p.on)) onSurface.set(p.on, []); onSurface.get(p.on).push({ b, p }); continue; }
      free.push(b);
    }
    for (const L of levels) { L.books.sort((a, b) => a.idx - b.idx); L.books = L.books.map((x) => x.b); L.used = L.books.reduce((s, b) => s + b._size.t + 0.0015, 0); }
    // Books being read lie on the nearest table to a seat.
    const reading = free.filter((b) => b.status === 'READING');
    const rest = free.filter((b) => b.status !== 'READING');
    const table = this.readingTable(furniture);
    if (table) for (const b of reading.slice(0, 6)) { if (!onSurface.has(table)) onSurface.set(table, []); onSurface.get(table).push({ b, p: null }); }
    else rest.unshift(...reading);
    if (table) rest.unshift(...reading.slice(6));
    // The rest by genre, then author, then title.
    rest.sort((a, b) => (ORDER.indexOf(genreOf(a)) - ORDER.indexOf(genreOf(b))) || (a.author || '').localeCompare(b.author || '') || a.title.localeCompare(b.title));
    let li = 0, lastGenre = null;
    const overflow = [];
    this.genreStarts = [];
    for (let b of rest) {
      const g = genreOf(b), t = b._size.t + 0.0015;
      // A new genre starts on a fresh shelf unless this one is still mostly empty.
      if (g !== lastGenre && lastGenre !== null && levels[li] && levels[li].used > levels[li].width * 0.3) li++;
      while (levels[li] && (levels[li].used + t > levels[li].width || b._size.h > levels[li].lv.h + 0.02)) {
        if (b._size.h > levels[li].lv.h + 0.02 && levels[li].used + t <= levels[li].width) { // too tall here: try later levels without giving up this one
          const k = levels.findIndex((L, j) => j > li && L.used + t <= L.width && b._size.h <= L.lv.h + 0.02);
          if (k >= 0) { levels[k].books.push(b); levels[k].used += t; b = null; }
          break;
        }
        li++;
      }
      if (!b) continue;
      if (!levels[li]) { overflow.push(b); continue; }
      if (g !== lastGenre) this.genreStarts.push({ level: levels[li], at: levels[li].used, genre: g });
      lastGenre = g;
      levels[li].books.push(b); levels[li].used += t;
    }
    this.levels = levels; this.levelByKey = levelByKey;
    this.onSurface = onSurface; this.overflow = overflow;
  }

  /** A table next to a seat, else any table. */
  readingTable(furniture) {
    const all = [...furniture.built.values()];
    const tables = all.filter((r) => r.info.surface && !r.info.surface.soft);
    const seats = all.filter((r) => r.info.seat);
    let best = null, bd = 1e9;
    for (const t of tables) for (const s of seats) { const d = t.group.position.distanceTo(s.group.position); if (d < bd) { bd = d; best = t; } }
    return (best || tables[0])?.item.id ?? null;
  }

  build(layout, furniture) {
    for (const m of this.meshes) { m.geometry.dispose(); m.removeFromParent(); }
    for (const m of this.lying) { m.geometry.dispose(); m.removeFromParent(); }
    this.tags.clear();
    this.decor.traverse((o) => o.geometry?.dispose()); this.decor.clear();
    this.meshes = []; this.lying = [];
    this.arrange(layout, furniture);
    // Upright books, merged per atlas.
    const parts = this.atlases.map(() => ({ geos: [], ids: [] }));
    for (const L of this.levels) {
      const u = L.unit.group; u.updateMatrixWorld(true);
      let x = L.lv.x0;
      const slack = L.width - L.used;
      // A stack of 2–4 books lying flat at the end of a roomy shelf, now and then.
      let stackN = 0, stackY = 0, x0Stack = 0;
      if (slack > 0.2 && L.books.length > 6 && hashStr(L.key) % 3 === 0) {
        stackN = 2 + hashStr(L.key + 's') % 3;
        const tall = L.books.slice(-stackN).reduce((m, b) => Math.max(m, b._size.d), 0);
        const standW = L.books.slice(0, -stackN).reduce((s, b) => s + b._size.t + 0.0015, 0);
        x0Stack = L.lv.x0 + standW + 0.03 + tall / 2;
        if (x0Stack + tall / 2 > L.lv.x1) stackN = 0;
      }
      L.books.forEach((b, i) => {
        const s = b._size;
        const geo = this.bookGeo(b);
        const m = new THREE.Matrix4();
        // A few books at the end of a roomy shelf lie in a stack; otherwise the last one leans.
        const stackFrom = stackN ? L.books.length - stackN : 1e9;
        if (i >= stackFrom) {
          const k = i - stackFrom;
          const pos = new THREE.Vector3(x0Stack, L.lv.y + stackY + s.t / 2 + 0.0005, L.lv.z + L.lv.d / 2 - s.h / 2 - 0.006 + (k % 2) * 0.004);
          m.compose(pos, new THREE.Quaternion().setFromEuler(new THREE.Euler(0, Math.PI / 2 + (k % 3 - 1) * 0.06, Math.PI / 2, 'YXZ')), new THREE.Vector3(1, 1, 1));
          stackY += s.t + 0.0008;
          geo.applyMatrix4(m); geo.applyMatrix4(u.matrixWorld);
          const kk = this.cell.get(b.id).k;
          parts[kk].geos.push(geo); parts[kk].ids.push(b.id);
          b._where = { level: L.key, idx: i };
          return;
        }
        const lean = !stackN && i === L.books.length - 1 && slack > 0.06 && L.books.length > 3 ? 0.22 : 0;
        const pos = new THREE.Vector3(x + s.t / 2 + (lean ? Math.sin(lean) * s.h * 0.5 : 0), L.lv.y + s.h / 2 * (lean ? Math.cos(lean) : 1) + 0.0005, L.lv.z + L.lv.d / 2 - s.d / 2 - 0.004);
        m.compose(pos, new THREE.Quaternion().setFromEuler(new THREE.Euler(0, 0, -lean)), new THREE.Vector3(1, 1, 1));
        geo.applyMatrix4(m); geo.applyMatrix4(u.matrixWorld);
        const k = this.cell.get(b.id).k;
        parts[k].geos.push(geo); parts[k].ids.push(b.id);
        b._where = { level: L.key, idx: i };
        x += s.t + 0.0015 + (lean ? s.h * Math.sin(lean) : 0);
      });
    }
    parts.forEach((p, k) => {
      if (!p.geos.length) return;
      // Where each book's triangles start, for picking.
      const starts = []; let tri = 0;
      for (const gg of p.geos) { starts.push(tri); tri += (gg.index ? gg.index.count : gg.attributes.position.count) / 3; }
      const g = mergeGeometries(p.geos.map((x) => x.index ? x.toNonIndexed() : x), false);
      p.geos.forEach((x) => x.dispose());
      const mesh = new THREE.Mesh(g, this.atlases[k].mat);
      mesh.castShadow = true; mesh.receiveShadow = true;
      mesh.userData.kind = 'books'; mesh.userData.ids = p.ids; mesh.userData.starts = starts; mesh.userData.inkId = 0.5 + k * 0.01;
      this.group.add(mesh); this.meshes.push(mesh);
    });
    // Empty shelf space gets a few cosy things (the same ones each time for the same shelf).
    for (const L of this.levels) {
      const free = L.width - L.used;
      if (free < 0.16) continue;
      const r = rng(hashStr(L.key) % 100000 + 17);
      if (L.books.length && r() < 0.45) continue;
      let x = L.lv.x0 + L.used + (L.books.length ? 0.05 : 0.03);
      const end = L.lv.x1 - 0.02;
      while (x < end - 0.1) {
        const d = shelfThing(r, Math.min(L.lv.h - 0.02, 0.3), L.lv.d);
        if (x + d.w > end) break;
        d.group.position.set(x + d.w / 2, L.lv.y, L.lv.z);
        d.group.applyMatrix4(L.unit.group.matrixWorld);
        this.decor.add(d.group);
        x += d.w + 0.08 + r() * 0.16;
        if (r() < 0.4) x += 0.18;
      }
    }
    // Genre tags: a little paper label on the shelf's front edge.
    for (const gs of this.genreStarts) this.tag(gs);
    // Books lying on tables, sofas, beds.
    for (const [sid, list] of this.onSurface) {
      const rec = furniture.built.get(sid); if (!rec) continue;
      const sf = rec.info.surface; rec.group.updateMatrixWorld(true);
      let pileY = 0;
      list.forEach(({ b, p }, i) => {
        const s = b._size;
        const mesh = this.lyingBook(b);
        const lx = p ? p.x : (sf.w / 2 - s.h / 2 - 0.04) * (rec.info.surface.soft ? 0.4 : 0.55);
        const lz = p ? p.z : (sf.z ?? 0);
        const y = p ? (p.y ?? 0) : pileY;
        mesh.position.set(lx, sf.y + y + s.t / 2 + 0.001, lz);
        mesh.rotation.set(0, (p?.rot ?? (i * 0.37 % 0.5 - 0.25)), 0);
        if (!p) pileY += s.t + 0.001;
        mesh.applyMatrix4(rec.group.matrixWorld);
        mesh.userData = { kind: 'book', id: b.id, inkId: 0.6 + (hashStr(b.id) % 1000) / 3000 };
        b._where = { on: sid };
        this.group.add(mesh); this.lying.push(mesh);
      });
    }
  }

  /** A book's box with its spine, sides and page edges from the atlas. Spine faces +z. (Used for books lying flat.) */
  bookBox(b) {
    const s = b._size, c = this.cell.get(b.id), A = this.atlases[c.k];
    const g = new THREE.BoxGeometry(s.t, s.h, s.d);
    const uv = g.attributes.uv;
    const U = (px) => px / ATLAS, V = (py) => 1 - py / ATLAS;
    const rect = (face, x0, y0, x1, y1) => {
      const i = face * 4;
      uv.setXY(i + 0, U(x0), V(y0)); uv.setXY(i + 1, U(x1), V(y0)); uv.setXY(i + 2, U(x0), V(y1)); uv.setXY(i + 3, U(x1), V(y1));
    };
    rect(4, c.x, c.y, c.x + CELL_W, c.y + CELL_H - 8);
    rect(0, c.x + 2, c.y + CELL_H - 7, c.x + CELL_W - 2, c.y + CELL_H - 1);
    rect(1, c.x + 2, c.y + CELL_H - 7, c.x + CELL_W - 2, c.y + CELL_H - 1);
    const [px, py] = A.paper;
    rect(2, px, py, px + CELL_W, py + CELL_H); rect(3, px, py, px + CELL_W, py + CELL_H); rect(5, px, py, px + CELL_W, py + CELL_H);
    uv.needsUpdate = true;
    return g;
  }

  /**
   * A real-looking book standing on a shelf, spine to +z: two boards a little bigger than the page
   * block (hardcover) or flush with it (paperback), a rounded or flat spine with its lettering, and
   * the page block's paper edges set back between the boards.
   */
  bookGeo(b) {
    const s = b._size, c = this.cell.get(b.id), A = this.atlases[c.k];
    const hard = b._hard ?? (b._hard = !b.manga && (hashStr(b.id + 'h') % 10) < 6);
    const U = (px) => px / ATLAS, V = (py) => 1 - py / ATLAS;
    const setRect = (g, x0, y0, x1, y1) => { const uv = g.attributes.uv; for (let i = 0; i < uv.count; i++) uv.setXY(i, U(x0 + (x1 - x0) * uv.getX(i)), V(y0 + (y1 - y0) * (1 - uv.getY(i)))); };
    const parts = [];
    const bt = hard ? 0.0022 : 0.0008, over = hard ? 0.003 : 0.0;
    // Boards.
    for (const side of [-1, 1]) {
      const g = new THREE.BoxGeometry(bt, s.h, s.d - (hard ? 0.002 : 0));
      setRect(g, c.x + 2, c.y + CELL_H - 7, c.x + CELL_W - 2, c.y + CELL_H - 1);
      g.translate(side * (s.t / 2 - bt / 2), 0, -(hard ? 0.001 : 0));
      parts.push(g);
    }
    // Page block, set back and in from the boards' edges.
    const pb = new THREE.BoxGeometry(s.t - bt * 2, s.h - over * 2, s.d - over - 0.003);
    const [px, py] = A.paper; setRect(pb, px, py, px + CELL_W, py + CELL_H);
    pb.translate(0, 0, -over / 2 - 0.0015 - (hard ? 0.002 : 0)); parts.push(pb);
    // Spine: a half cylinder (hardcover, rounded) or a thin flat strip (paperback).
    let sp;
    if (hard) {
      sp = new THREE.CylinderGeometry(s.t / 2, s.t / 2, s.h, 10, 1, true, -Math.PI / 2, Math.PI);
      sp.scale(1, 1, Math.min(1, 0.0045 / (s.t / 2)));
      sp.rotateY(Math.PI / 2); // the half faces +z
      // u runs round the spine (across its width), v up its height.
      const uv = sp.attributes.uv; for (let i = 0; i < uv.count; i++) uv.setXY(i, 1 - uv.getX(i), uv.getY(i));
      setRect(sp, c.x, c.y, c.x + CELL_W, c.y + CELL_H - 8);
      sp.translate(0, 0, s.d / 2 - 0.0035);
    } else {
      sp = new THREE.BoxGeometry(s.t, s.h, 0.0012);
      const uv = sp.attributes.uv; // only its front face matters; map the whole box to the spine
      setRect(sp, c.x, c.y, c.x + CELL_W, c.y + CELL_H - 8);
      sp.translate(0, 0, s.d / 2 - 0.0006);
    }
    parts.push(sp);
    const g = mergeGeometries(parts.map((x) => x.index ? x.toNonIndexed() : x), false);
    parts.forEach((x) => x.dispose());
    return g;
  }

  /** A book lying flat, cover up: its own mesh with the cover art when there is one. */
  lyingBook(b) {
    const s = b._size;
    const g = new THREE.BoxGeometry(s.d, s.t, s.h);
    const c = this.cell.get(b.id), A = this.atlases[c.k];
    const atlasMat = A.mat;
    const coverMat = this.coverMaterial(b);
    // Faces: +x fore-edge (pages), -x spine, +y cover, -y back, +z/-z page ends.
    const spineGeo = this.bookBox(b); // reuse its UVs: map spine to -x and pages to others
    const uv = g.attributes.uv, suv = spineGeo.attributes.uv;
    const copy = (to, from) => { for (let k = 0; k < 4; k++) uv.setXY(to * 4 + k, suv.getX(from * 4 + k), suv.getY(from * 4 + k)); };
    copy(0, 2); copy(4, 2); copy(5, 2); copy(3, 0);
    // Spine on -x: rotate the spine rect a quarter turn.
    const i = 1 * 4, sp = 4 * 4;
    uv.setXY(i + 0, suv.getX(sp + 0), suv.getY(sp + 0)); uv.setXY(i + 1, suv.getX(sp + 2), suv.getY(sp + 2));
    uv.setXY(i + 2, suv.getX(sp + 1), suv.getY(sp + 1)); uv.setXY(i + 3, suv.getX(sp + 3), suv.getY(sp + 3));
    spineGeo.dispose();
    const mats = [atlasMat, atlasMat, coverMat, atlasMat, atlasMat, atlasMat];
    const m = new THREE.Mesh(g, mats); m.castShadow = true; m.receiveShadow = true;
    return m;
  }

  coverMaterial(b) {
    if (this.coverCache.has(b.id)) return this.coverCache.get(b.id);
    const mat = cel(new THREE.Color(b._base || '#f0645a').getHex(), { hatch: 0.4, unique: true });
    this.coverCache.set(b.id, mat);
    if (b.cover) {
      new THREE.TextureLoader().load(b.cover, (t) => {
        t.colorSpace = THREE.SRGBColorSpace; t.anisotropy = 4;
        mat.map = t; mat.color.setHex(0xffffff); mat.userData.uniforms.uShadow.value.set(0.62, 0.58, 0.8); mat.needsUpdate = true;
        this.onChange?.();
      }, undefined, () => { });
    }
    return mat;
  }

  tag(gs) {
    const L = gs.level, u = L.unit.group;
    const c = document.createElement('canvas'); c.width = 256; c.height = 48;
    const g = c.getContext('2d');
    g.fillStyle = '#fff8e6'; g.fillRect(0, 0, 256, 48); g.strokeStyle = '#1b1622'; g.lineWidth = 4; g.strokeRect(2, 2, 252, 44);
    g.fillStyle = '#1b1622'; g.font = '30px Caveat, cursive'; g.textAlign = 'center'; g.textBaseline = 'middle'; g.fillText(gs.genre, 128, 26, 240);
    const t = makeTexture(c);
    const m = new THREE.Mesh(new THREE.PlaneGeometry(0.11, 0.021), cel(0xffffff, { map: t, flat: 1, unique: true }));
    m.position.set(L.lv.x0 + gs.at + 0.06, L.lv.y - 0.012, L.lv.z + L.lv.d / 2 + 0.017);
    m.position.applyMatrix4(u.matrixWorld); m.rotation.y = u.rotation.y;
    m.userData.kind = 'tag';
    this.tags.add(m);
  }

  /** Which book a ray hit, if any. */
  pick(hit) {
    const o = hit.object;
    if (o.userData.kind === 'books') {
      const st = o.userData.starts; let lo = 0, hi = st.length - 1;
      while (lo < hi) { const mid = (lo + hi + 1) >> 1; if (st[mid] <= hit.faceIndex) lo = mid; else hi = mid - 1; }
      return o.userData.ids[lo];
    }
    if (o.userData.kind === 'book') return o.userData.id;
    return null;
  }

  /** Where a book could go on a shelf level near a world point: {level, idx}. */
  slotAt(point, unitId) {
    let best = null, bd = 1e9;
    for (const L of this.levels) {
      if (unitId && L.unit.item.id !== unitId) continue;
      const u = L.unit.group;
      const local = u.worldToLocal(point.clone());
      if (local.x < L.lv.x0 - 0.05 || local.x > L.lv.x1 + 0.05) continue;
      const dy = local.y - (L.lv.y + L.lv.h * 0.4);
      if (Math.abs(dy) < bd) {
        bd = Math.abs(dy);
        let x = L.lv.x0, idx = 0;
        for (const b of L.books) { if (local.x < x + b._size.t / 2) break; x += b._size.t + 0.0015; idx++; }
        best = { level: L.key, idx, full: L.used + 0.02 > L.width };
      }
    }
    return best;
  }
}

const DECOR_COLS = [0xf0645a, 0xffe08a, 0x5cc4bd, 0x8aa6ff, 0xf7a8c4, 0xc8a8f0, 0x9fe0bf, 0xfff1d6, 0xff8f73];
/** A small thing for a shelf: a succulent, storage boxes, a framed photo, a candle, a little globe or a clock. */
function shelfThing(r, maxH, depth) {
  const g = new THREE.Group();
  const col = () => DECOR_COLS[Math.floor(r() * DECOR_COLS.length)];
  const k = Math.floor(r() * 6);
  const mesh = (geo, mat, x = 0, y = 0, z = 0) => { const m = new THREE.Mesh(geo, mat); m.position.set(x, y, z); m.castShadow = true; m.receiveShadow = true; g.add(m); return m; };
  if (k === 0) { // succulent in a pot
    mesh(new THREE.CylinderGeometry(0.05, 0.04, 0.07, 16), cel(col(), { rim: 0.6 }), 0, 0.035);
    const leaf = cel(0x7fbf6a, { rim: 0.4 });
    for (let i = 0; i < 7; i++) { const l = mesh(new THREE.SphereGeometry(0.02, 8, 6), leaf, Math.cos(i * 0.9) * 0.022, 0.085 + (i % 3) * 0.008, Math.sin(i * 0.9) * 0.022); l.scale.set(0.6, 1.4, 0.6); l.rotation.z = Math.cos(i * 0.9) * 0.5; l.rotation.x = Math.sin(i * 0.9) * 0.5; }
    return { group: g, w: 0.11 };
  }
  if (k === 1) { // storage boxes, one on another
    const w = 0.24, h = Math.min(maxH * 0.55, 0.13), c = col();
    mesh(new THREE.BoxGeometry(w, h, depth * 0.85), cel(c, { hatch: 0.5 }), 0, h / 2);
    mesh(new THREE.BoxGeometry(0.05, 0.02, 0.005), cel(0x2e2a3a), 0, h * 0.6, depth * 0.43);
    if (r() < 0.6 && maxH > h * 2) mesh(new THREE.BoxGeometry(w * 0.9, h * 0.8, depth * 0.8), cel(col(), { hatch: 0.5 }), 0.005, h + h * 0.4);
    return { group: g, w: w };
  }
  if (k === 2) { // framed photo, leaning
    const h = Math.min(maxH * 0.8, 0.18), w = h * 0.78;
    const f = new THREE.Group(); g.add(f);
    const fm = new THREE.Mesh(new THREE.BoxGeometry(w, h, 0.015), cel([0x2e2a3a, 0xe0a640, 0xfff1d6][Math.floor(r() * 3)], { rim: 0.5 })); fm.castShadow = true; f.add(fm);
    const pic = new THREE.Mesh(new THREE.PlaneGeometry(w * 0.72, h * 0.72), cel(col(), { flat: 1 })); pic.position.z = 0.008; f.add(pic);
    const sun = new THREE.Mesh(new THREE.CircleGeometry(w * 0.12, 16), cel(0xfff1d6, { flat: 1 })); sun.position.set(w * 0.12, h * 0.12, 0.009); f.add(sun);
    f.position.set(0, h / 2, -0.02); f.rotation.x = -0.12;
    return { group: g, w: w + 0.02 };
  }
  if (k === 3) { // candle in a jar
    mesh(new THREE.CylinderGeometry(0.04, 0.04, 0.08, 18), cel(col(), { rim: 0.6 }), 0, 0.04);
    mesh(new THREE.CylinderGeometry(0.002, 0.002, 0.015, 4), cel(0x2e2a3a), 0, 0.087);
    return { group: g, w: 0.09 };
  }
  if (k === 4) { // a little globe
    mesh(new THREE.CylinderGeometry(0.03, 0.04, 0.015, 14), cel(0xe0a640, { rim: 0.6 }), 0, 0.008);
    mesh(new THREE.CylinderGeometry(0.004, 0.004, 0.05, 6), cel(0xe0a640), 0, 0.035);
    mesh(new THREE.IcosahedronGeometry(0.055, 2), cel(0x8fd1f2, { rim: 0.5 }), 0, 0.105);
    return { group: g, w: 0.12 };
  }
  // a small clock
  const c = mesh(new THREE.CylinderGeometry(0.055, 0.055, 0.03, 24), cel(col(), { rim: 0.6 }), 0, 0.06);
  c.rotation.x = Math.PI / 2;
  const face = mesh(new THREE.CircleGeometry(0.045, 24), cel(0xfff8e6, { flat: 1 }), 0, 0.06, 0.016);
  mesh(new THREE.BoxGeometry(0.004, 0.032, 0.002), cel(0x1b1622), 0, 0.072, 0.018);
  const hand = mesh(new THREE.BoxGeometry(0.004, 0.024, 0.002), cel(0x1b1622), 0.008, 0.058, 0.018); hand.rotation.z = -2.1;
  for (const s of [-1, 1]) mesh(new THREE.SphereGeometry(0.015, 8, 6), cel(0x2e2a3a), s * 0.035, 0.11);
  return { group: g, w: 0.12 };
}

/** An open book to hold: covers in the book's colour, pages with its title and one of your highlights. */
export function openBook(b) {
  const g = new THREE.Group();
  const W = 0.15, H = 0.21;
  const c = document.createElement('canvas'); c.width = 512; c.height = 360;
  const x = c.getContext('2d');
  x.fillStyle = '#fff8e8'; x.fillRect(0, 0, 512, 360);
  x.fillStyle = 'rgba(120,90,60,0.18)'; x.fillRect(250, 0, 12, 360);
  x.fillStyle = '#1b1622'; x.textAlign = 'center';
  x.font = '700 22px YoungSerif, Georgia, serif'; wrap(x, (b.title || '').toUpperCase(), 128, 70, 200, 26, 3);
  x.font = 'italic 17px Garamond, Georgia, serif'; x.fillText(b.author || '', 128, 170, 210);
  x.fillStyle = '#f0645a'; x.fillRect(108, 190, 40, 3);
  x.fillStyle = '#1b1622'; x.font = 'italic 19px Garamond, Georgia, serif'; x.textAlign = 'left';
  if (b.quote) wrap(x, '“' + b.quote + '”', 282, 50, 205, 24, 11, 'left');
  else { x.fillStyle = 'rgba(27,22,34,0.25)'; for (let i = 0; i < 12; i++) x.fillRect(282, 46 + i * 24, 150 + ((i * 37) % 60), 3); }
  x.fillStyle = 'rgba(27,22,34,0.35)'; x.font = '13px Inter, sans-serif'; x.textAlign = 'center';
  if (b.page) x.fillText(String(b.page), 384, 344);
  const t = makeTexture(c);
  const pagesL = new THREE.Mesh(new THREE.PlaneGeometry(W, H), cel(0xffffff, { map: t, flat: 1, unique: true, side: THREE.DoubleSide }));
  const pagesR = pagesL.clone();
  // Each page shows its half of the spread.
  const half = (m, u0) => { const uv = m.geometry.attributes.uv; for (let i = 0; i < uv.count; i++) uv.setX(i, u0 + uv.getX(i) * 0.5); uv.needsUpdate = true; };
  pagesL.geometry = pagesL.geometry.clone(); half(pagesL, 0); pagesR.geometry = pagesR.geometry.clone(); half(pagesR, 0.5);
  const col = new THREE.Color(b._base || '#f0645a').getHex();
  const cover = cel(col, { rim: 0.4, hatch: 0.5 });
  for (const [m, s] of [[pagesL, -1], [pagesR, 1]]) {
    const leaf = new THREE.Group();
    m.position.set(s * W / 2, 0, 0.004); leaf.add(m);
    const back = new THREE.Mesh(new THREE.BoxGeometry(W + 0.006, H + 0.008, 0.004), cover); back.position.set(s * W / 2, 0, -0.002); leaf.add(back);
    const block = new THREE.Mesh(new THREE.BoxGeometry(W, H, 0.006), cel(0xfbeed2, { hatch: 0.3 })); block.position.set(s * W / 2, 0, 0.0005); leaf.add(block);
    leaf.rotation.y = -s * 0.32;
    g.add(leaf);
  }
  g.traverse((o) => { if (o.isMesh) { o.castShadow = true; o.userData.heldBook = true; } });
  return g;
}

function wrap(x, text, cx, y, maxW, lh, maxLines, align = 'center') {
  const words = String(text).split(/\s+/); let line = '', n = 0;
  for (const w of words) {
    const t = line ? line + ' ' + w : w;
    if (x.measureText(t).width > maxW && line) { x.fillText(line, cx, y); y += lh; line = w; if (++n >= maxLines - 1) { line += '…'; break; } }
    else line = t;
  }
  if (line) x.fillText(line, cx, y);
}
