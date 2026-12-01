// More rooms off the reading room: the archive (a hall of finished years, a bay for each month with
// its books and a plaque), the manga loft (up the ladder, each series together, a pale space for each
// volume you haven't got) and the bookshop (your wishlist, deals on books you're tracking, and new
// and coming releases). Each is built the first time you go in.
import * as THREE from 'three';
import { RoundedBoxGeometry } from 'three/examples/jsm/geometries/RoundedBoxGeometry.js';
import { plaque, canvas, tex, INKS, rng, hash } from './textures.js';
import { bookMeshes } from './library.js';
import { Interact } from './interact.js';
import { Bridge } from './bridge.js';

const EYE = 1.6;
const MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];

/** A simple shelf unit: [w] wide, [rows] shelves of [rowH], [d] deep. Returns {group, shelves: [{y, x0, x1}]}. */
function shelfUnit(M, w, rows, rowH, d = 0.34, base = 0.1) {
  const g = new THREE.Group();
  const H = base + rows * rowH + 0.04;
  const box = (bw, bh, bd, x, y, z, m = M.walnut) => { const b = new THREE.Mesh(new THREE.BoxGeometry(bw, bh, bd), m); b.position.set(x, y, z); b.castShadow = false; b.receiveShadow = true; g.add(b); };
  box(w, H, 0.02, 0, H / 2, 0.01, M.walnutDark);                 // back
  box(0.03, H, d, -w / 2 + 0.015, H / 2, d / 2); box(0.03, H, d, w / 2 - 0.015, H / 2, d / 2);
  box(w, base, d, 0, base / 2, d / 2, M.walnutDark);
  const shelves = [];
  for (let r = 0; r <= rows; r++) {
    const y = base + r * rowH;
    box(w - 0.04, 0.022, d, 0, y, d / 2);
    if (r < rows) shelves.push({ y: y + 0.011, x0: -w / 2 + 0.035, x1: w / 2 - 0.035, h: rowH - 0.03 });
  }
  box(w + 0.04, 0.04, d + 0.03, 0, H, d / 2 + 0.01, M.varnish);  // cornice
  return { group: g, shelves, height: H, depth: d };
}

/** Lays books standing along shelves, left to right, top shelf first; returns entries and what didn't fit. */
function standBooks(unit, books, d) {
  const entries = [];
  let i = 0;
  for (const sh of unit.shelves.slice().reverse()) {
    let x = sh.x0 + 0.01;
    while (i < books.length) {
      const bk = books[i];
      if (x + bk.t > sh.x1) break;
      const m = new THREE.Matrix4().makeTranslation(x + bk.t / 2, sh.y, d - bk.d / 2 - 0.01);
      entries.push({ bk, matrix: m, headroom: sh.h - bk.h, x: x + bk.t / 2, y: sh.y, shelf: sh });
      x += bk.t + 0.002; i++;
    }
  }
  return { entries, rest: books.slice(i) };
}

/** A label plaque as a mesh. */
function sign(text, w = 0.6, h = 0.08, opts = {}) {
  const px = Math.round(512 * (w / 0.6));
  return new THREE.Mesh(new THREE.PlaneGeometry(w, h), new THREE.MeshStandardMaterial({ map: plaque(text, { w: Math.min(1024, px), h: Math.round(px * h / w), ...opts }), metalness: 0.85, roughness: 0.3 }));
}

/** Text panel (a printed card) as a mesh. */
function card(lines, w, h, { bg = '#f4ead6', ink = '#23131a', title } = {}) {
  const W = 512, H = Math.round(512 * h / w);
  const c = canvas(W, H), g = c.getContext('2d');
  g.fillStyle = bg; g.fillRect(0, 0, W, H);
  let y = 50;
  if (title) { g.fillStyle = '#5a1f1c'; g.font = 'italic 42px Bodoni'; g.fillText(title, 30, y); y += 56; }
  g.fillStyle = ink; g.font = '26px Literata';
  for (const l of lines) { g.fillText(l, 30, y); y += 36; if (y > H - 10) break; }
  return new THREE.Mesh(new THREE.PlaneGeometry(w, h), new THREE.MeshStandardMaterial({ map: tex(c), roughness: 0.85 }));
}

/** A face-out book (a cover on a board), for things not on your shelves. */
function faceOut(cover, w = 0.15, h = 0.22, t = 0.02) {
  const mat = new THREE.MeshStandardMaterial({ color: '#cbb894', roughness: 0.7 });
  const side = new THREE.MeshStandardMaterial({ color: '#efe3c8', roughness: 0.9 });
  const m = new THREE.Mesh(new THREE.BoxGeometry(w, h, t), [side, side, side, side, mat, side]);
  if (cover) {
    const img = new Image(); img.crossOrigin = 'anonymous';
    img.onload = () => { const tx = new THREE.Texture(img); tx.colorSpace = THREE.SRGBColorSpace; tx.needsUpdate = true; mat.map = tx; mat.color.set('#fff'); mat.needsUpdate = true; window.__wake?.(); };
    img.src = cover;
  }
  return m;
}

function roomShell(M, w, l, h, { ceiling = true } = {}) {
  const g = new THREE.Group();
  const floor = new THREE.Mesh(new THREE.PlaneGeometry(w, l), M.floor); floor.rotation.x = -Math.PI / 2; floor.position.z = -l / 2; floor.name = 'floor'; floor.receiveShadow = true; g.add(floor);
  const wall = (ww, x, z, ry) => { const m = new THREE.Mesh(new THREE.PlaneGeometry(ww, h), M.plaster); m.position.set(x, h / 2, z); m.rotation.y = ry; g.add(m); return m; };
  wall(l, -w / 2, -l / 2, Math.PI / 2); wall(l, w / 2, -l / 2, -Math.PI / 2); wall(w, 0, -l, 0); wall(w, 0, 0, Math.PI);
  if (ceiling) { const c = new THREE.Mesh(new THREE.PlaneGeometry(w, l), new THREE.MeshStandardMaterial({ color: '#2a1418', roughness: 0.95 })); c.rotation.x = Math.PI / 2; c.position.set(0, h, -l / 2); g.add(c); }
  return { group: g, floor };
}

/** A door back to the reading room, on the wall behind where you come in. */
function backDoor(M, onTap) {
  const g = new THREE.Group();
  const surround = new THREE.Mesh(new THREE.BoxGeometry(1.3, 2.4, 0.06), M.walnutDark); surround.position.y = 1.2; g.add(surround);
  const leaf = new THREE.Mesh(new RoundedBoxGeometry(1.1, 2.25, 0.05, 2, 0.01), M.walnut); leaf.position.set(0, 1.14, 0.04); g.add(leaf);
  const knob = new THREE.Mesh(new THREE.SphereGeometry(0.03, 12, 10), M.brass); knob.position.set(0.42, 1.05, 0.09); g.add(knob);
  const s = sign('To the reading room', 0.7, 0.09); s.position.set(0, 2.55, 0.05); g.add(s);
  Interact.add(g, onTap);
  return g;
}

function lights(group, spots) {
  group.add(new THREE.HemisphereLight(0xffe7cc, 0x3a2028, 0.55));
  for (const [x, y, z, i] of spots) { const l = new THREE.PointLight(0xffcf96, i ?? 7, 7, 1.6); l.position.set(x, y, z); group.add(l); }
}

// ---------------------------------------------------------------------------------------------

export class Rooms {
  constructor(ctx) {
    Object.assign(this, ctx); // scene, camera, controls, library, room, mainHide (objects to hide), panels, hud
    this.current = 'main';
    this.built = {};
    this.mainCam = null;
  }

  go(name) {
    if (name === this.current) return;
    const { controls, camera } = this;
    if (this.current === 'main') this.mainCam = { pos: camera.position.clone(), yaw: controls.yaw, pitch: controls.pitch };
    if (controls.tour) controls.stopTour();
    if (this.hand.holding) this.hand.putBack();
    this.panels.closeAll();
    // The main room off (or on).
    for (const o of this.mainHide) o.visible = name === 'main';
    for (const r of Object.values(this.built)) r.group.visible = false;
    this.yearsEl?.classList.add('hidden');
    if (name === 'main') {
      controls.bounds = null;
      if (this.mainCam) { camera.position.copy(this.mainCam.pos); controls.yaw = this.mainCam.yaw; controls.pitch = this.mainCam.pitch; controls.apply(); }
    } else {
      const r = this.built[name] || (this.built[name] = this['build_' + name]());
      r.group.visible = true;
      controls.bounds = r.bounds;
      camera.position.copy(r.spawn);
      controls.lookAt(r.look);
      r.enter?.();
    }
    this.current = name;
    this.renderer.shadowMap.needsUpdate = true;
    this.onChange?.(name);
    Bridge.haptic('thud');
    window.__wake?.();
  }

  /** What a tap on a book in these rooms does: its card (it stays on the shelf here). */
  bookTap(hit) {
    const list = hit.object.userData.list; if (!list) return;
    const bk = list[Math.floor(hit.faceIndex / 12)]; if (!bk) return;
    const b = bk.data;
    const st = { READING: 'Reading', FINISHED: 'Read', TO_READ: 'Want to read', DNF: 'Set aside' }[b.status] || 'On the shelf';
    const bits = [st];
    if (b.status === 'FINISHED' && b.finished) bits[0] = `Read ${new Date(b.finished * 1000).toLocaleDateString(undefined, { month: 'short', year: 'numeric' })}`;
    if (b.rating) bits.push('★'.repeat(Math.floor(b.rating)) + (b.rating % 1 ? '½' : ''));
    if (b.pages) bits.push(`${b.pages} pages`);
    this.panels.showInfo({ title: b.title, author: b.author, lines: [bits.join(' · ')], ink: bk.colours ? `rgb(${bk.colours.vivid.map(v => v | 0).join(',')})` : undefined,
      buttons: [{ label: 'Book page', filled: true, go: () => Bridge.openBook(b.id) }] });
  }

  // ---- the archive: a hall of finished years ----
  build_archive() {
    const M = this.room.M, L = this.library;
    const W = 4.2, LEN = 11.5, H = 3.6;
    const shell = roomShell(M, W, LEN, H);
    const group = shell.group; this.scene.add(group);
    lights(group, [[0, 3.2, -1.8], [0, 3.2, -5.2], [0, 3.2, -8.6], [0, 2.8, -11]]);
    const door = backDoor(M, () => this.go('main')); door.position.set(0, 0, -0.01); door.rotation.y = Math.PI; group.add(door);
    const dyn = new THREE.Group(); group.add(dyn);
    const finished = L.books.filter(bk => bk.data.status === 'FINISHED' && bk.data.finished);
    const years = [...new Set(finished.map(bk => new Date(bk.data.finished * 1000).getFullYear()))].sort((a, b) => b - a);
    let year = years[0] || new Date().getFullYear();
    const fill = () => {
      dyn.clear();
      const ofYear = finished.filter(bk => new Date(bk.data.finished * 1000).getFullYear() === year);
      // Six bays a side: January to June on the left, July to December on the right.
      for (let m = 0; m < 12; m++) {
        const left = m < 6, k = m % 6;
        const unit = shelfUnit(M, 1.5, 4, 0.36);
        const z = -1.2 - k * 1.75;
        unit.group.position.set(left ? -W / 2 : W / 2, 0, z);
        unit.group.rotation.y = left ? Math.PI / 2 : -Math.PI / 2;
        dyn.add(unit.group);
        const books = ofYear.filter(bk => new Date(bk.data.finished * 1000).getMonth() === m).sort((a, b) => a.data.finished - b.data.finished);
        const { entries } = standBooks(unit, books, unit.depth);
        unit.group.updateMatrixWorld(true);
        const world = entries.map(e => ({ ...e, matrix: unit.group.matrixWorld.clone().multiply(e.matrix) }));
        for (const mesh of bookMeshes(L, world)) { dyn.add(mesh); Interact.add(mesh, hit => this.bookTap(hit)); }
        const pages = books.reduce((a, bk) => a + (bk.data.pages || 0), 0);
        const rated = books.filter(bk => bk.data.rating);
        const avg = rated.length ? (rated.reduce((a, bk) => a + bk.data.rating, 0) / rated.length).toFixed(1) : null;
        const label = sign(MONTHS[m], 0.62, 0.085); label.position.set(0, unit.height + 0.12, 0.05); unit.group.add(label);
        const stat = books.length ? `${books.length} book${books.length === 1 ? '' : 's'} · ${pages.toLocaleString()} pages${avg ? ` · ${avg}★` : ''}` : 'Nothing finished';
        const st = sign(stat, 0.9, 0.06, { italic: false, font: 'Literata' }); st.position.set(0, unit.height + 0.03, 0.05); unit.group.add(st);
      }
      // The year itself, at the far end: totals and milestones.
      const pages = ofYear.reduce((a, bk) => a + (bk.data.pages || 0), 0);
      const rated = ofYear.filter(bk => bk.data.rating);
      const best = rated.slice().sort((a, b) => b.data.rating - a.data.rating)[0];
      const longest = ofYear.slice().sort((a, b) => (b.data.pages || 0) - (a.data.pages || 0))[0];
      const total = finished.filter(bk => new Date(bk.data.finished * 1000).getFullYear() <= year).length;
      const lines = [
        `${ofYear.length} books · ${pages.toLocaleString()} pages`,
        rated.length ? `${(rated.reduce((a, bk) => a + bk.data.rating, 0) / rated.length).toFixed(1)}★ on average` : '',
        longest ? `Longest: ${longest.data.title.slice(0, 34)} (${longest.data.pages || '?'} p)` : '',
        best ? `Highest rated: ${best.data.title.slice(0, 30)}` : '',
        ...milestones(total, ofYear.length),
      ].filter(Boolean);
      const board = card(lines, 2.2, 1.4, { title: String(year) });
      board.position.set(0, 1.75, -LEN + 0.05); dyn.add(board);
      const frame = new THREE.Mesh(new THREE.BoxGeometry(2.32, 1.52, 0.04), M.walnutDark); frame.position.set(0, 1.75, -LEN + 0.0); dyn.add(frame);
      this.renderer.shadowMap.needsUpdate = true;
      window.__wake?.();
    };
    fill();
    // The year to look at: a row of chips over the room while you're here.
    const el = document.createElement('div'); el.id = 'years'; el.className = 'hidden';
    el.innerHTML = years.map(y => `<button class="chip ${y === year ? 'on' : ''}" data-y="${y}">${y}</button>`).join('');
    document.getElementById('hud').appendChild(el);
    el.querySelectorAll('button').forEach(b => b.onclick = () => { year = +b.dataset.y; el.querySelectorAll('button').forEach(x => x.classList.toggle('on', x === b)); fill(); });
    this.yearsEl = el;
    const bounds = p => { const q = p.clone(); q.y = EYE; q.x = Math.max(-W / 2 + 0.75, Math.min(W / 2 - 0.75, q.x)); q.z = Math.max(-LEN + 0.6, Math.min(-0.5, q.z)); return q; };
    return { group, bounds, spawn: new THREE.Vector3(0, EYE, -0.7), look: new THREE.Vector3(0, 1.5, -LEN), enter: () => { if (years.length > 1) el.classList.remove('hidden'); } };
  }

  // ---- the manga loft: each series together, a pale space for each volume you haven't got ----
  build_loft() {
    const M = this.room.M, L = this.library;
    const W = 5.6, LEN = 6.4, H = 2.6;
    const shell = roomShell(M, W, LEN, H);
    const group = shell.group; this.scene.add(group);
    // Exposed beams and a skylight in the low ceiling.
    for (let z = -0.8; z > -LEN; z -= 1.2) { const beam = new THREE.Mesh(new THREE.BoxGeometry(W, 0.14, 0.12), M.walnutDark); beam.position.set(0, H - 0.07, z); group.add(beam); }
    const sky = new THREE.Mesh(new THREE.PlaneGeometry(1.0, 1.3), new THREE.MeshBasicMaterial({ color: new THREE.Color(0.55, 0.66, 0.88).multiplyScalar(1.5) }));
    sky.rotation.x = Math.PI / 2; sky.position.set(-1.2, H - 0.01, -3.2); group.add(sky);
    lights(group, [[0, 2.4, -2], [0, 2.4, -4.6], [-1.4, 2.9, -3.2, 5]]);
    const door = backDoor(M, () => this.go('main')); door.position.set(0, 0, -0.01); door.rotation.y = Math.PI; group.add(door);
    // Series, each together; a gap for each missing volume.
    const manga = L.books.filter(bk => bk.section?.loft);
    const bySeries = new Map();
    const seriesName = bk => (bk.data.title || '').replace(/,?\s*(vol(ume)?\.?|#)\s*\d+.*$/i, '').trim() || bk.data.series || 'Series';
    for (const bk of manga) { const k = seriesName(bk); if (!bySeries.has(k)) bySeries.set(k, []); bySeries.get(k).push(bk); }
    const runs = [];
    for (const [series, list] of [...bySeries.entries()].sort((a, b) => a[0].localeCompare(b[0]))) {
      list.sort((a, b) => (a.data.volume || 0) - (b.data.volume || 0));
      const vols = list.map(bk => bk.data.volume).filter(v => v != null);
      const items = [];
      if (vols.length) {
        const max = Math.max(...vols), min = Math.min(...vols);
        const from = max <= 60 ? Math.min(1, min) : min;
        const have = new Map(list.filter(bk => bk.data.volume != null).map(bk => [bk.data.volume, bk]));
        for (let v = from; v <= max; v++) items.push(have.get(v) || { ghost: true, volume: v, series, like: list[0] });
        list.filter(bk => bk.data.volume == null).forEach(bk => items.push(bk));
      } else list.forEach(bk => items.push(bk));
      runs.push({ series, items });
    }
    // Low shelves round three walls.
    const units = [];
    const mk = (x, z, ry, w) => { const u = shelfUnit(M, w, 3, 0.27, 0.22); u.group.position.set(x, 0, z); u.group.rotation.y = ry; group.add(u.group); u.group.updateMatrixWorld(true); units.push(u); };
    mk(0, -LEN, 0, W - 0.6); mk(-W / 2, -LEN / 2, Math.PI / 2, LEN - 1.6); mk(W / 2, -LEN / 2, -Math.PI / 2, LEN - 1.6);
    const entries = [], ghosts = [];
    let u = 0, shelfI = 0, x = null;
    const nextShelf = () => { shelfI++; if (shelfI >= units[u].shelves.length) { u++; shelfI = 0; } x = null; return u < units.length; };
    outer: for (const run of runs) {
      let first = true;
      for (const it of run.items) {
        if (u >= units.length) break outer;
        const unit = units[u], sh = unit.shelves[unit.shelves.length - 1 - shelfI];
        if (x == null) x = sh.x0 + 0.01;
        const like = it.ghost ? it.like : it;
        if (x + like.t > sh.x1) { if (!nextShelf()) break outer; const u2 = units[u], s2 = u2.shelves[u2.shelves.length - 1 - shelfI]; x = s2.x0 + 0.01; }
        const unitNow = units[u], shNow = unitNow.shelves[unitNow.shelves.length - 1 - shelfI];
        const local = new THREE.Matrix4().makeTranslation(x + like.t / 2, shNow.y, unitNow.depth - like.d / 2 - 0.01);
        const world = unitNow.group.matrixWorld.clone().multiply(local);
        if (first) {
          const lab = sign(run.series.slice(0, 26), 0.32, 0.032); lab.position.set(x + 0.15, shNow.y - 0.026, unitNow.depth + 0.003); unitNow.group.add(lab); first = false;
        }
        if (it.ghost) ghosts.push({ it, world, like }); else entries.push({ bk: it, matrix: world, headroom: shNow.h - it.h });
        x += like.t + 0.002;
      }
      x += 0.05; // a little space between series
    }
    for (const mesh of bookMeshes(L, entries)) { group.add(mesh); Interact.add(mesh, hit => this.bookTap(hit)); }
    const ghostMat = new THREE.MeshStandardMaterial({ color: '#f4ead6', transparent: true, opacity: 0.28, roughness: 0.9, depthWrite: false });
    for (const g of ghosts) {
      const m = new THREE.Mesh(new THREE.BoxGeometry(g.like.t, g.like.h, g.like.d), ghostMat);
      m.matrixAutoUpdate = false; m.matrix.copy(g.world).multiply(new THREE.Matrix4().makeTranslation(0, g.like.h / 2, 0));
      group.add(m);
      Interact.add(m, () => this.panels.showInfo({
        title: `${g.it.series}, vol. ${g.it.volume}`, author: g.like.data.author, lines: ["You haven't got this one."],
        buttons: [{ label: 'Add it', filled: true, go: () => Bridge.addBook(`${g.it.series} vol ${g.it.volume}`) }],
      }));
    }
    if (!manga.length) { const c = card(['No manga or comics yet.', 'They stand here, each series together.'], 1.6, 0.5, { title: 'The loft' }); c.position.set(0, 1.4, -LEN + 0.3); group.add(c); }
    const bounds = p => { const q = p.clone(); q.y = EYE - 0.1; q.x = Math.max(-W / 2 + 0.8, Math.min(W / 2 - 0.8, q.x)); q.z = Math.max(-LEN + 0.8, Math.min(-0.5, q.z)); return q; };
    return { group, bounds, spawn: new THREE.Vector3(0, EYE - 0.1, -0.8), look: new THREE.Vector3(0, 0.9, -LEN) };
  }

  // ---- the bookshop: your wishlist, deals, and what's new and coming ----
  build_shop() {
    const M = this.room.M, L = this.library, D = this.library.data;
    const W = 5.0, LEN = 7.0, H = 3.2;
    const shell = roomShell(M, W, LEN, H);
    const group = shell.group; this.scene.add(group);
    lights(group, [[0, 2.9, -1.8], [0, 2.9, -4.8], [-1.6, 2.6, -3.4, 5], [1.6, 2.6, -3.4, 5]]);
    const door = backDoor(M, () => this.go('main')); door.position.set(0, 0, -0.01); door.rotation.y = Math.PI; group.add(door);
    // Wishlist on the left wall's shelves.
    const want = L.books.filter(bk => bk.data.status === 'TO_READ');
    const wl = shelfUnit(M, LEN - 1.6, 5, 0.34); wl.group.position.set(-W / 2, 0, -LEN / 2); wl.group.rotation.y = Math.PI / 2; group.add(wl.group);
    const ws = sign('Your wishlist', 0.7, 0.09); ws.position.set(0, wl.height + 0.12, 0.05); wl.group.add(ws);
    const placed = standBooks(wl, want, wl.depth); wl.group.updateMatrixWorld(true);
    for (const mesh of bookMeshes(L, placed.entries.map(e => ({ ...e, matrix: wl.group.matrixWorld.clone().multiply(e.matrix) })))) { group.add(mesh); Interact.add(mesh, hit => this.bookTap(hit)); }
    // Deals face-out on the right wall, each with its price card.
    const deals = D.deals || [];
    const dw = shelfUnit(M, LEN - 1.6, 4, 0.42); dw.group.position.set(W / 2, 0, -LEN / 2); dw.group.rotation.y = -Math.PI / 2; group.add(dw.group);
    const dsn = sign('Deals on books you track', 0.9, 0.09); dsn.position.set(0, dw.height + 0.12, 0.05); dw.group.add(dsn);
    let di = 0;
    for (const sh of dw.shelves.slice().reverse()) {
      for (let x = sh.x0 + 0.12; x < sh.x1 - 0.12 && di < deals.length; x += 0.36, di++) {
        const d = deals[di];
        const b = faceOut(d.cover); b.position.set(x, sh.y + 0.13, dw.depth - 0.08); b.rotation.x = -0.12; dw.group.add(b);
        const pc = card([d.price + (d.mrp ? `  (was ${d.mrp})` : ''), d.store || ''], 0.2, 0.07, { bg: d.lowest ? '#ffe7a0' : '#f4ead6' });
        pc.position.set(x, sh.y + 0.03, dw.depth + 0.002); dw.group.add(pc);
        Interact.add(b, () => this.panels.showInfo({
          title: d.title, author: d.author, ink: INKS.red,
          lines: [`${d.price}${d.mrp ? ` · was ${d.mrp}` : ''}${d.format ? ` · ${d.format}` : ''}`, `At ${d.store}${d.lowest ? ' · the lowest it has been' : ''}`],
          buttons: [d.url ? { label: 'Open the deal', filled: true, go: () => Bridge.openLink(d.url) } : null, d.id ? { label: 'Book page', go: () => Bridge.openBook(d.id) } : null].filter(Boolean),
        }));
      }
    }
    if (!deals.length) { const c = card(['Track a price from a book’s page', 'and its deals show here.'], 1.2, 0.36, { title: 'No deals yet' }); c.position.set(0, 1.2, dw.depth + 0.01); dw.group.add(c); }
    // New and coming, on a table in the middle.
    const rel = D.releases || [];
    const table = new THREE.Group(); table.position.set(0, 0, -3.6); group.add(table);
    const top = new THREE.Mesh(new RoundedBoxGeometry(1.6, 0.05, 0.9, 3, 0.015), M.varnish); top.position.y = 0.8; table.add(top);
    for (const sx of [-1, 1]) for (const sz of [-1, 1]) { const leg = new THREE.Mesh(new THREE.BoxGeometry(0.05, 0.78, 0.05), M.walnutDark); leg.position.set(sx * 0.72, 0.39, sz * 0.38); table.add(leg); }
    const tsn = sign('New & coming', 0.5, 0.07); tsn.position.set(0, 0.76, 0.455); table.add(tsn);
    rel.slice(0, 8).forEach((r, i) => {
      const b = faceOut(r.cover, 0.15, 0.22, 0.02);
      b.position.set(-0.6 + (i % 4) * 0.4, 0.84, -0.18 + Math.floor(i / 4) * 0.36); b.rotation.x = -Math.PI / 2; b.rotation.z = (rng(i + 3)() - 0.5) * 0.2; table.add(b);
      const when = r.date ? new Date(r.date * 1000) : null;
      const label = when ? (when.getTime() > Date.now() ? `Out ${when.toLocaleDateString(undefined, { day: 'numeric', month: 'short' })}` : 'Out now') : 'Coming';
      const tag = card([label], 0.14, 0.035); tag.rotation.x = -Math.PI / 2; tag.position.set(b.position.x, 0.826, b.position.z + 0.14); table.add(tag);
      Interact.add(b, () => this.panels.showInfo({
        title: r.title, author: r.author || r.series, ink: INKS.teal,
        lines: [label + (r.number ? ` · no. ${r.number}` : '')],
        buttons: [{ label: 'Add it', filled: true, go: () => Bridge.addBook(`${r.title} ${r.author || ''}`.trim()) }, r.url ? { label: 'Open', go: () => Bridge.openLink(r.url) } : null].filter(Boolean),
      }));
    });
    const bounds = p => { const q = p.clone(); q.y = EYE; q.x = Math.max(-W / 2 + 0.8, Math.min(W / 2 - 0.8, q.x)); q.z = Math.max(-LEN + 0.6, Math.min(-0.5, q.z));
      if (Math.abs(q.x) < 1.25 && Math.abs(q.z + 3.6) < 0.85) { if (Math.abs(q.x) / 1.25 > Math.abs(q.z + 3.6) / 0.85) q.x = Math.sign(q.x || 1) * 1.25; else q.z = -3.6 + Math.sign(q.z + 3.6 || 1) * 0.85; }
      return q; };
    return { group, bounds, spawn: new THREE.Vector3(-0.6, EYE, -0.9), look: new THREE.Vector3(1.6, 1.1, -3.8) };
  }
}

function milestones(total, thisYear) {
  const out = [];
  for (const n of [1000, 500, 250, 100, 50, 25, 10]) if (total >= n) { out.push(`${n} books read in all, by this year`); break; }
  if (thisYear >= 52) out.push('A book a week, all year');
  else if (thisYear >= 12) out.push('A book a month, all year');
  return out;
}
