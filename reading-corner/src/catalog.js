// Everything you can put in the room, close to real sizes. Shapes are built from code, and each
// piece's details (legs, arms, cushions, patterns) come from its seed, so "Shuffle" gives a new
// design. Colours are yours to change.
import * as THREE from 'three';
import { RoundedBoxGeometry } from 'three/examples/jsm/geometries/RoundedBoxGeometry.js';
import { cel, flat, PAL } from './toon.js';
import { rng, rugTexture, paintingTexture, fabricTexture, grain, weave } from './textures.js';
import { mesh, soft, cushion, pillow, piping, leg, lathe, rolledArm, slab, ellipseShape, roundRectShape, drape, tuft, moulding } from './shapes.js';

// IKEA BILLY sizes (cm): bookcase 80×28×202 and 40×28×202, low 80×28×106 and 40×28×106, height
// extension 80×28×35 and 40×28×35 that sits on a 202 of the same width.
export const BILLY = {
  '80x202': { w: 0.8, d: 0.28, h: 2.02, shelves: 6, name: 'BILLY 80×28×202' },
  '40x202': { w: 0.4, d: 0.28, h: 2.02, shelves: 6, name: 'BILLY 40×28×202' },
  '80x106': { w: 0.8, d: 0.28, h: 1.06, shelves: 3, name: 'BILLY 80×28×106' },
  '40x106': { w: 0.4, d: 0.28, h: 1.06, shelves: 3, name: 'BILLY 40×28×106' },
  'ext80': { w: 0.8, d: 0.28, h: 0.35, shelves: 1, ext: true, name: 'Height extension 80×28×35' },
  'ext40': { w: 0.4, d: 0.28, h: 0.35, shelves: 1, ext: true, name: 'Height extension 40×28×35' },
};
// Finishes BILLY is sold in (drawn a touch brighter, as everything here is).
export const BILLY_COLORS = {
  white: { name: 'White', c: 0xf6f1e8 },
  'black-oak': { name: 'Black oak effect', c: 0x3a302e },
  oak: { name: 'Oak effect', c: 0xdcb47e },
  walnut: { name: 'Brown walnut effect', c: 0x86593c },
  blue: { name: 'Blue', c: 0x5c7fae },
};

export const PASTELS = [0xf0645a, 0xff8f73, 0xffbf8f, 0xffe08a, 0x9fe0bf, 0x5cc4bd, 0x8fd1f2, 0x8aa6ff, 0xc8a8f0, 0xf7a8c4, 0x8a4f7d, 0x5a9a6e, 0xd9b07a, 0x8a5a3c, 0xfff1d6, 0x3d4a6b];
export const WOODS = [0xd9b07a, 0xe8c48e, 0xb8875a, 0x8a5a3c, 0x5e3e2c, 0xf3e6cf, 0x3a302e];

/** The catalogue as the furnishing sheet lists it. size: [w, d, h] metres. place: floor/on/wall/window. */
export const CATALOG = [
  { type: 'billy', name: 'BILLY bookcase', group: 'Shelves', variants: Object.keys(BILLY), place: 'floor' },
  { type: 'sofa', name: 'Sofa', group: 'Sit & lie', size: [1.9, 0.9, 0.84], place: 'floor', colors: PASTELS, variants: ['2-seat', '3-seat'] },
  { type: 'armchair', name: 'Armchair', group: 'Sit & lie', size: [0.82, 0.86, 1.02], place: 'floor', colors: PASTELS },
  { type: 'chair', name: 'Chair', group: 'Sit & lie', size: [0.46, 0.5, 0.88], place: 'floor', colors: WOODS.concat(PASTELS) },
  { type: 'bed', name: 'Bed', group: 'Sit & lie', size: [1.6, 2.08, 0.95], place: 'floor', colors: PASTELS, variants: ['double', 'single'] },
  { type: 'beanbag', name: 'Beanbag', group: 'Sit & lie', size: [0.8, 0.8, 0.62], place: 'floor', colors: PASTELS },
  { type: 'coffeetable', name: 'Coffee table', group: 'Tables', size: [1.0, 0.55, 0.42], place: 'floor', colors: WOODS, variants: ['oval', 'rect', 'round'] },
  { type: 'desk', name: 'Desk', group: 'Tables', size: [1.2, 0.6, 0.75], place: 'floor', colors: WOODS },
  { type: 'sidetable', name: 'Side table', group: 'Tables', size: [0.45, 0.45, 0.56], place: 'floor', colors: WOODS.concat(PASTELS) },
  { type: 'floorlamp', name: 'Floor lamp', group: 'Light', size: [0.4, 0.4, 1.58], place: 'floor', colors: PASTELS },
  { type: 'tablelamp', name: 'Table lamp', group: 'Light', size: [0.26, 0.26, 0.48], place: 'on', colors: PASTELS },
  { type: 'curtains', name: 'Curtains', group: 'Soft', place: 'window', colors: PASTELS },
  { type: 'rug', name: 'Rug', group: 'Soft', size: [1.6, 1.6, 0.01], place: 'floor', colors: PASTELS, variants: ['round', 'rect', 'runner'] },
  { type: 'vase', name: 'Flower vase', group: 'Little things', size: [0.18, 0.18, 0.45], place: 'on', colors: PASTELS },
  { type: 'plant', name: 'Plant', group: 'Little things', size: [0.5, 0.5, 1.1], place: 'floor', colors: [0x5a9a6e, 0x7fbf6a, 0x3f7d5a] },
  { type: 'painting', name: 'Painting', group: 'Walls', size: [0.7, 0.04, 0.52], place: 'wall', colors: PASTELS, variants: ['landscape', 'abstract', 'stilllife'] },
];

export const catalogEntry = (type) => CATALOG.find((c) => c.type === type);


const shade = (c, k) => new THREE.Color(c).multiplyScalar(k).getHex();
const lighten = (c, k) => new THREE.Color(c).lerp(new THREE.Color(0xffffff), k).getHex();
/** Wood with its grain; upholstery with a fine weave. Same colours as before, just with texture. */
const wood = (c, o = {}) => cel(c, { map: grain(), mapKey: 'grain', hatch: 0.4, ...o });
const fabric = (c, o = {}) => cel(c, { map: weave(), mapKey: 'weave', hatch: 0.5, rim: 0.35, ...o });
const metal = (c) => cel(c, { rim: 0.7, hatch: 0.3 });

/** Four legs at the corners of w × d, inset; style from the seed. Tapered legs splay a little. */
function legs(g, w, d, hgt, style, mat, inset = 0.05, r = 0.02) {
  const pts = [[-1, -1], [1, -1], [-1, 1], [1, 1]];
  for (const [sx, sz] of pts) {
    const x = sx * (w / 2 - inset), z = sz * (d / 2 - inset);
    if (style === 4) { // hairpin: two thin rods
      for (const k of [-1, 1]) { const rod = mesh(new THREE.CylinderGeometry(0.004, 0.004, hgt, 8), mat, x + k * 0.025 * sx, hgt / 2, z); rod.rotation.z = -k * sx * 0.05; g.add(rod); }
      continue;
    }
    const l = mesh(leg(hgt, r, style % 4), mat, x, 0, z);
    if (style === 0) { l.rotation.z = -sx * 0.08; l.rotation.x = sz * 0.08; l.position.x -= sx * hgt * 0.04; l.position.z -= sz * hgt * 0.04; }
    g.add(l);
  }
}

export function buildItem(item, ctx = {}) {
  const fn = BUILDERS[item.type];
  if (!fn) return null;
  const r = rng((item.seed ?? 1) * 97 + item.type.length);
  const out = fn(item, r, ctx);
  out.group.userData.itemId = item.id;
  out.group.traverse((o) => { if (o.isMesh) { o.userData.itemId = item.id; } });
  return out;
}

const BUILDERS = {
  billy(item) {
    const v = BILLY[item.variant] || BILLY['80x202'];
    const fin = item.color || 'white';
    const col = (BILLY_COLORS[fin] || BILLY_COLORS.white).c;
    const grained = fin !== 'white' && fin !== 'blue';
    const m = grained ? wood(col, { hatch: 0.35 }) : cel(col, { hatch: 0.35 });
    const inner = grained ? wood(shade(col, 0.9), { hatch: 0.5 }) : cel(shade(col, 0.93), { hatch: 0.5 });
    const edge = cel(shade(col, fin === 'white' ? 0.96 : 0.86), { hatch: 0.3 }); // edge banding
    const g = new THREE.Group();
    const t = 0.016, { w, d, h } = v;
    // Sides, with banded front edges.
    for (const s of [-1, 1]) {
      g.add(mesh(soft(t, h, d - 0.004, 0.0015, 2), m, s * (w / 2 - t / 2), h / 2, -0.002));
      g.add(mesh(soft(t + 0.0005, h, 0.002, 0.0008, 1), edge, s * (w / 2 - t / 2), h / 2, d / 2 - 0.001));
    }
    // Top overhangs a hair, as BILLY's does.
    g.add(mesh(soft(w + 0.002, t, d + 0.002, 0.002, 2), m, 0, h - t / 2, 0));
    // Back panel (hardboard), set in a little.
    g.add(mesh(new THREE.BoxGeometry(w - 2 * t + 0.006, h - (v.ext ? 0.004 : 0.06), 0.003), inner, 0, (h + (v.ext ? 0 : 0.06)) / 2, -d / 2 + 0.008));
    // Shelf-pin holes down the inside of each side.
    const holes = new THREE.InstancedMesh(new THREE.CircleGeometry(0.0028, 8), cel(shade(col, 0.45), { flat: 1 }), 2 * 2 * Math.floor(h / 0.032));
    let hi = 0; const M = new THREE.Matrix4(), Q = new THREE.Quaternion();
    for (const s of [-1, 1]) for (const zz of [-d / 2 + 0.05, d / 2 - 0.05]) for (let y = 0.12; y < h - 0.06; y += 0.032) {
      Q.setFromEuler(new THREE.Euler(0, -s * Math.PI / 2, 0));
      M.compose(new THREE.Vector3(s * (w / 2 - t - 0.0005), y, zz), Q, new THREE.Vector3(1, 1, 1)); holes.setMatrixAt(hi++, M);
    }
    holes.count = hi; holes.userData.noLines = true; holes.material.userData.noLines = true; g.add(holes);
    const levels = [];
    const shelf = (y) => { g.add(mesh(soft(w - 2 * t - 0.002, t, d - 0.022, 0.0015, 2), m, 0, y, 0.004)); g.add(mesh(new THREE.BoxGeometry(w - 2 * t - 0.002, t, 0.0015), edge, 0, y, d / 2 - 0.0075)); };
    if (!v.ext) {
      // Plinth board under the bottom shelf.
      g.add(mesh(soft(w - 2 * t, 0.06, 0.016, 0.002, 2), m, 0, 0.03, d / 2 - 0.03));
      const base = 0.06 + t;
      shelf(0.06 + t / 2);
      const span = (h - t) - base;
      for (let i = 0; i < v.shelves; i++) {
        const y = base + span * i / v.shelves;
        if (i > 0) shelf(y - t / 2 + 0.008);
        levels.push({ y: y + (i > 0 ? 0.008 + t / 2 : 0), h: span / v.shelves - t - 0.01, x0: -w / 2 + t + 0.004, x1: w / 2 - t - 0.004, z: 0.0, d: d - 0.03 });
      }
    } else {
      levels.push({ y: 0.004, h: h - t - 0.02, x0: -w / 2 + t + 0.004, x1: w / 2 - t - 0.004, z: 0, d: d - 0.03 });
    }
    return { group: g, w, d, h, levels, collide: true, stackable: !v.ext && v.h > 2 };
  },

  sofa(item, r) {
    const three = item.variant === '3-seat';
    const W = three ? 2.15 : 1.75, D = 0.92, H = 0.84;
    const c = item.color ?? PAL.teal, m = fabric(c), cush = fabric(lighten(c, 0.06));
    const pipe = cel(shade(c, 0.78), { rim: 0.3 });
    const wd = wood(WOODS[Math.floor(r() * 5)]);
    const g = new THREE.Group();
    const legH = 0.1 + r() * 0.08, armW = 0.16 + r() * 0.06, rolled = r() < 0.55;
    legs(g, W - 0.12, D - 0.14, legH, [0, 1, 2, 4][Math.floor(r() * 4)], wd, 0.05, 0.022);
    // Frame: a soft base, a curved back.
    g.add(mesh(soft(W, 0.2, D, 0.05), m, 0, legH + 0.1, 0));
    const back = mesh(cushion(W - 0.02, H - legH - 0.12, 0.2, 0.012, 0.07), m, 0, legH + 0.12 + (H - legH - 0.12) / 2, -D / 2 + 0.1); back.rotation.x = -0.06; g.add(back);
    for (const s of [-1, 1]) {
      if (rolled) { const a = rolledArm(D - 0.02, 0.64 - legH * 0.4, armW, m); a.position.set(s * (W / 2 - armW / 2), legH + 0.05, 0); a.rotation.y = s < 0 ? Math.PI : 0; g.add(a); }
      else g.add(mesh(cushion(armW, 0.62 - legH * 0.4, D, 0.01, 0.06), m, s * (W / 2 - armW / 2), legH + (0.62 - legH * 0.4) / 2 + 0.05, 0));
    }
    const n = three ? 3 : 2, cw = (W - 2 * armW) / n;
    const seatY = legH + 0.2;
    for (let i = 0; i < n; i++) {
      const x = -W / 2 + armW + cw * (i + 0.5);
      const sc = mesh(cushion(cw - 0.012, 0.13, D - 0.24, 0.022, 0.04), cush, x, seatY + 0.065, 0.1); g.add(sc);
      const pp = mesh(piping(cw - 0.02, D - 0.25, 0.035, 0.0055), pipe, x, seatY + 0.128, 0.1); g.add(pp);
      const bc = mesh(cushion(cw - 0.02, 0.42, 0.15, 0.03, 0.06), cush, x, seatY + 0.34, -D / 2 + 0.27); bc.rotation.x = -0.14; g.add(bc);
    }
    // Throw cushions.
    const cc = PASTELS[Math.floor(r() * PASTELS.length)];
    const pc = cel(cc, { hatch: 0.5, rim: 0.5, map: r() < 0.6 ? fabricTexture(cc, Math.floor(r() * 99)) : weave(), unique: true });
    for (const s of r() < 0.5 ? [-1] : [-1, 1]) { const p = mesh(pillow(0.42, 0.14, 0.42), pc, s * (W / 2 - armW - 0.24), seatY + 0.33, -D / 2 + 0.36); p.rotation.set(-1.2, s * 0.35, s * 0.12); g.add(p); }
    return { group: g, w: W, d: D, h: H, collide: true, seat: { y: seatY + 0.13, z: 0.12, spots: n }, surface: { y: seatY + 0.13, w: W - 2 * armW, d: D - 0.3, z: 0.1, soft: true } };
  },

  armchair(item, r) {
    const c = item.color ?? PAL.red, m = fabric(c), cush = fabric(lighten(c, 0.08));
    const pipe = cel(shade(c, 0.78), { rim: 0.3 });
    const wd = wood(WOODS[Math.floor(r() * 5)]);
    const g = new THREE.Group();
    const W = 0.84, D = 0.88, H = 1.02 + r() * 0.08;
    const legH = 0.12 + r() * 0.06, wing = r() < 0.65, tufted = r() < 0.5;
    legs(g, W - 0.1, D - 0.1, legH, [0, 1, 2][Math.floor(r() * 3)], wd, 0.05, 0.022);
    g.add(mesh(soft(W, 0.2, D, 0.05), m, 0, legH + 0.1, 0));
    // Back: a curved shell (a slice of a cylinder) so it hugs you.
    const bh = H - legH - 0.12;
    const shell = new THREE.CylinderGeometry(W * 0.62, W * 0.58, bh, 32, 6, false, Math.PI * 0.68, Math.PI * 0.64);
    const backM = mesh(shell, m, 0, legH + 0.12 + bh / 2, -D / 2 + 0.36 + W * 0.0); backM.scale.set(1, 1, 0.55); g.add(backM);
    const backInner = mesh(cushion(W - 0.28, bh - 0.12, 0.12, 0.03, 0.05), cush, 0, legH + 0.2 + (bh - 0.12) / 2, -D / 2 + 0.17); backInner.rotation.x = -0.1; g.add(backInner);
    if (tufted) { const tm = cel(shade(c, 0.6)); for (let i = 0; i < 3; i++) for (let j = 0; j < 2; j++) { const t = tuft(tm); t.position.set((j - 0.5) * 0.2 + (i % 2) * 0.1 - 0.05, legH + 0.42 + i * 0.16, -D / 2 + 0.235 + i * 0.016); t.rotation.x = -0.1; g.add(t); } }
    for (const s of [-1, 1]) {
      const a = rolledArm(D - 0.12, 0.42, 0.14, m); a.position.set(s * (W / 2 - 0.07), legH + 0.1, 0.04); a.rotation.y = s < 0 ? Math.PI : 0; g.add(a);
      if (wing) { const wg = mesh(cushion(0.1, 0.4, 0.34, 0.01, 0.05), m, s * (W / 2 - 0.08), H - 0.27, -D / 2 + 0.24); wg.rotation.y = s * 0.3; g.add(wg); }
    }
    const seatY = legH + 0.2;
    g.add(mesh(cushion(W - 0.3, 0.13, D - 0.3, 0.025, 0.045), cush, 0, seatY + 0.065, 0.07));
    g.add(mesh(piping(W - 0.31, D - 0.31, 0.04, 0.0055), pipe, 0, seatY + 0.128, 0.07));
    if (r() < 0.7) {
      const tc = PASTELS[Math.floor(r() * 16)];
      const throwM = mesh(drape(0.34, 0.3, 0, 0.38, 6, r() * 9), cel(tc, { map: fabricTexture(tc, Math.floor(r() * 99), 2), side: THREE.DoubleSide, unique: true, rim: 0.3 }), 0.12, H - 0.08, -D / 2 + 0.1);
      throwM.rotation.y = 0.15; g.add(throwM);
    }
    return { group: g, w: W, d: D, h: H, collide: true, seat: { y: seatY + 0.13, z: 0.08, spots: 1 }, surface: { y: seatY + 0.13, w: W - 0.3, d: D - 0.4, z: 0.08, soft: true } };
  },

  chair(item, r) {
    const c = item.color ?? WOODS[0];
    const isWood = WOODS.includes(c);
    const m = isWood ? wood(c) : cel(c, { rim: 0.4, hatch: 0.4 });
    const g = new THREE.Group();
    const W = 0.46, D = 0.5, H = 0.88, seatH = 0.46;
    legs(g, W, D, seatH, [0, 1, 3][Math.floor(r() * 3)], m, 0.035, 0.016);
    // Seat: a slab, gently dished.
    const seat = slab(roundRectShape(W, D, 0.06), 0.035, m, 0.008); seat.position.y = seatH - 0.017; g.add(seat);
    // Back posts and a bent top rail.
    for (const s of [-1, 1]) { const p = mesh(leg(H - seatH, 0.014, 0), m, s * (W / 2 - 0.035), seatH, -D / 2 + 0.035); p.rotation.x = -0.08; g.add(p); }
    const rail = new THREE.TorusGeometry(0.9, 0.022, 10, 40, W / 0.9 * 0.95);
    const railM = mesh(rail, m, 0, H - 0.05, -D / 2 + 0.035 + 0.9 - 0.03); railM.rotation.set(Math.PI / 2, 0, -Math.PI / 2 - W / 0.9 * 0.475); railM.scale.z = 1.6; g.add(railM);
    const style = Math.floor(r() * 3);
    if (style === 0) for (let i = 1; i < 5; i++) { const sp = mesh(new THREE.CylinderGeometry(0.008, 0.009, H - seatH - 0.08, 10), m, -W / 2 + 0.035 + i * (W - 0.07) / 5, seatH + (H - seatH - 0.08) / 2, -D / 2 + 0.04); sp.rotation.x = -0.08; g.add(sp); }
    else if (style === 1) { const sl = mesh(soft(W - 0.08, 0.14, 0.018, 0.008), m, 0, H - 0.2, -D / 2 + 0.032); sl.rotation.x = -0.08; g.add(sl); }
    else { const sl = mesh(soft(W - 0.06, 0.3, 0.022, 0.02), m, 0, seatH + 0.24, -D / 2 + 0.035); sl.rotation.x = -0.08; g.add(sl); }
    if (r() < 0.5) { const p = PASTELS[Math.floor(r() * 16)]; g.add(mesh(cushion(W - 0.06, 0.035, D - 0.08, 0.012, 0.03), fabric(p), 0, seatH + 0.035, 0.02)); }
    return { group: g, w: W, d: D, h: H, collide: true, seat: { y: seatH + 0.04, z: 0.02, spots: 1 } };
  },

  bed(item, r) {
    const single = item.variant === 'single';
    const W = single ? 0.98 : 1.68, D = 2.1, Hh = 0.95;
    const c = item.color ?? PAL.cornflower;
    const wd = wood(WOODS[Math.floor(r() * WOODS.length)]);
    const g = new THREE.Group();
    const frameH = 0.3;
    legs(g, W, D, 0.14, [1, 2, 3][Math.floor(r() * 3)], wd, 0.04, 0.03);
    g.add(mesh(soft(W, 0.18, D, 0.02), wd, 0, 0.14 + 0.07, 0));
    // Headboard: wooden frame, padded and buttoned, or arched.
    const hb = Math.floor(r() * 3);
    if (hb === 1) {
      const pad = fabric(lighten(c, 0.25));
      g.add(mesh(cushion(W + 0.04, Hh * 0.62, 0.1, 0.02, 0.05), pad, 0, Hh * 0.62, -D / 2 + 0.05));
      const tm = cel(shade(lighten(c, 0.25), 0.6));
      for (let i = 0; i < 3; i++) for (let j = 0; j < Math.round(W / 0.2); j++) { const t = tuft(tm); t.position.set(-W / 2 + 0.12 + j * 0.2 + (i % 2) * 0.1, Hh * 0.42 + i * 0.13, -D / 2 + 0.105); if (Math.abs(t.position.x) < W / 2 - 0.06) g.add(t); }
      for (const s of [-1, 1]) g.add(mesh(leg(Hh, 0.035, 1), wd, s * (W / 2 + 0.02), 0, -D / 2 + 0.05));
    } else if (hb === 2) {
      const sh = new THREE.Shape(); sh.moveTo(-W / 2, 0); sh.lineTo(-W / 2, Hh * 0.7); sh.quadraticCurveTo(0, Hh * 1.18, W / 2, Hh * 0.7); sh.lineTo(W / 2, 0); sh.closePath();
      const mm = mesh(new THREE.ExtrudeGeometry(sh, { depth: 0.04, bevelEnabled: true, bevelSize: 0.012, bevelThickness: 0.012, bevelSegments: 4, curveSegments: 40 }), wd, 0, 0, -D / 2 + 0.01); g.add(mm);
    } else {
      g.add(mesh(soft(W, Hh * 0.55, 0.04, 0.012), wd, 0, Hh * 0.62, -D / 2 + 0.03));
      for (const s of [-1, 1]) g.add(mesh(leg(Hh, 0.03, 0), wd, s * (W / 2 - 0.02), 0, -D / 2 + 0.03));
    }
    // Mattress with piped edges, a duvet draped over it, pillows.
    const mat = cel(0xfffaf0, { hatch: 0.3 });
    g.add(mesh(cushion(W - 0.06, 0.2, D - 0.1, 0.012, 0.05), mat, 0, frameH + 0.1, 0.02));
    for (const y of [frameH + 0.005, frameH + 0.198]) g.add(mesh(piping(W - 0.07, D - 0.11, 0.05, 0.005), cel(0xe8dcc8), 0, y, 0.02));
    const duvetMap = fabricTexture(c, Math.floor(r() * 999), 3);
    const dv = mesh(drape(W - 0.06, D * 0.68, 0, 0.24, 8, r() * 9), cel(c, { map: duvetMap, rim: 0.35, side: THREE.DoubleSide, unique: true }), 0, frameH + 0.215, D * 0.16 - 0.02);
    g.add(dv);
    // Folded-back top of the duvet.
    g.add(mesh(cushion(W - 0.02, 0.05, 0.22, 0.012, 0.025), cel(lighten(c, 0.3), { map: weave(), mapKey: 'weave', rim: 0.4 }), 0, frameH + 0.245, -D * 0.2 + 0.02));
    for (const x of single ? [0] : [-0.39, 0.39]) { const p = mesh(pillow(single ? 0.66 : 0.7, 0.13, 0.44), cel(lighten(c, 0.62), { map: weave(), mapKey: 'weave', rim: 0.5 }), x, frameH + 0.26, -D / 2 + 0.3); p.rotation.x = -0.22; g.add(p); }
    return { group: g, w: W, d: D, h: Hh, collide: true, bed: { y: frameH + 0.3, headZ: -D / 2 + 0.35 }, seat: { y: frameH + 0.3, z: 0.4, spots: 2, side: true }, surface: { y: frameH + 0.27, w: W - 0.2, d: D * 0.5, z: D * 0.18, soft: true } };
  },

  beanbag(item) {
    const c = item.color ?? PAL.butter;
    const g = new THREE.Group();
    const geo = new THREE.SphereGeometry(0.42, 48, 32);
    const p = geo.attributes.position; const v = new THREE.Vector3();
    for (let i = 0; i < p.count; i++) {
      v.fromBufferAttribute(p, i);
      let y = v.y < 0 ? v.y * 0.55 : v.y * 0.9;
      // A seat pressed into the front of the top, and soft wrinkles.
      const dent = Math.max(0, v.y / 0.42) * Math.max(0, (v.z + 0.1) / 0.5);
      y -= dent * 0.16;
      const wr = Math.sin(Math.atan2(v.z, v.x) * 9) * 0.008 * Math.max(0, 1 - Math.abs(v.y) / 0.42);
      p.setXYZ(i, v.x * (1 + wr * 6), y, v.z * (1 + wr * 6));
    }
    geo.computeVertexNormals();
    g.add(mesh(geo, fabric(c, { rim: 0.5 }), 0, 0.25, 0));
    return { group: g, w: 0.84, d: 0.84, h: 0.62, collide: true, seat: { y: 0.36, z: 0.08, spots: 1 } };
  },

  coffeetable(item, r) {
    const c = item.color ?? WOODS[0], m = wood(c);
    const g = new THREE.Group();
    const v = item.variant || 'oval', H = 0.42;
    const W = v === 'round' ? 0.8 : 1.0, D = v === 'round' ? 0.8 : 0.55;
    const shape = v === 'rect' ? roundRectShape(W, D, 0.04) : ellipseShape(W, D);
    const top = slab(shape, 0.035, m, 0.01); top.position.y = H - 0.035; g.add(top);
    // An apron under the top, then the shelf.
    const ap = v === 'rect' ? mesh(soft(W - 0.1, 0.06, D - 0.1, 0.01), m, 0, H - 0.065, 0) : mesh(new THREE.CylinderGeometry(0.5, 0.5, 0.05, 48, 1, true), m, 0, H - 0.06, 0);
    if (v !== 'rect') ap.scale.set(W * 0.86, 1, D * 0.86); g.add(ap);
    if (r() < 0.5) { const sh = slab(v === 'rect' ? roundRectShape(W - 0.1, D - 0.1, 0.03) : ellipseShape(W * 0.8, D * 0.8), 0.02, m, 0.005); sh.position.y = 0.12; g.add(sh); }
    legs(g, W * (v === 'rect' ? 1 : 0.74), D * (v === 'rect' ? 1 : 0.74), H - 0.035, [0, 1, 2, 4][Math.floor(r() * 4)], m, 0.05, 0.02);
    return { group: g, w: W, d: D, h: H, collide: true, surface: { y: H, w: W * 0.86, d: D * 0.8, z: 0 } };
  },

  desk(item, r) {
    const c = item.color ?? WOODS[0], m = wood(c);
    const g = new THREE.Group(); const W = 1.2, D = 0.6, H = 0.75;
    const top = slab(roundRectShape(W, D, 0.02), 0.032, m, 0.008); top.position.y = H - 0.032; g.add(top);
    if (r() < 0.6) {
      g.add(mesh(soft(0.42, 0.14, D - 0.06, 0.01), m, W / 2 - 0.24, H - 0.105, 0));
      g.add(mesh(soft(0.36, 0.1, 0.01, 0.004), wood(shade(c, 0.93)), W / 2 - 0.24, H - 0.105, D / 2 - 0.028));
      const knob = mesh(new THREE.SphereGeometry(0.013, 14, 10), metal(PAL.ochre), W / 2 - 0.24, H - 0.105, D / 2 - 0.015); g.add(knob);
    }
    legs(g, W, D, H - 0.032, [0, 1, 3, 4][Math.floor(r() * 4)], m, 0.04, 0.022);
    return { group: g, w: W, d: D, h: H, collide: true, surface: { y: H, w: W - 0.1, d: D - 0.1, z: 0 } };
  },

  sidetable(item, r) {
    const c = item.color ?? WOODS[0];
    const isWood = WOODS.includes(c);
    const m = isWood ? wood(c) : cel(c, { rim: 0.5, hatch: 0.4 });
    const g = new THREE.Group(); const H = 0.56;
    const round = r() < 0.6;
    if (round) {
      const top = slab(ellipseShape(0.46, 0.46), 0.03, m, 0.008); top.position.y = H - 0.03; g.add(top);
      // A turned pedestal on a round foot.
      g.add(mesh(lathe([[0.16, 0], [0.17, 0.012], [0.14, 0.03], [0.05, 0.06], [0.035, 0.12], [0.05, 0.22], [0.03, 0.36], [0.04, 0.46], [0.06, H - 0.03], [0, H - 0.03]], 32), m));
    } else {
      const top = slab(roundRectShape(0.45, 0.45, 0.03), 0.03, m, 0.008); top.position.y = H - 0.03; g.add(top);
      legs(g, 0.45, 0.45, H - 0.03, [0, 1, 3][Math.floor(r() * 3)], m, 0.035, 0.016);
      const low = slab(roundRectShape(0.38, 0.38, 0.02), 0.018, m, 0.004); low.position.y = 0.17; g.add(low);
    }
    return { group: g, w: 0.46, d: 0.46, h: H, collide: true, surface: { y: H, w: 0.34, d: 0.34, z: 0 } };
  },

  floorlamp(item, r) {
    const c = item.color ?? PAL.butter;
    const g = new THREE.Group();
    const mt = metal([0x2e2a3a, 0xe0a640, 0xfff1d6][Math.floor(r() * 3)]);
    const H = 1.58;
    g.add(mesh(lathe([[0, 0], [0.15, 0], [0.155, 0.01], [0.14, 0.026], [0.03, 0.04], [0.012, 0.06], [0, 0.06]], 40, false), mt));
    g.add(mesh(new THREE.CylinderGeometry(0.009, 0.011, H - 0.26, 12), mt, 0, 0.05 + (H - 0.31) / 2, 0));
    g.add(mesh(new THREE.TorusGeometry(0.013, 0.004, 8, 16), mt, 0, H * 0.55, 0).rotateX(Math.PI / 2));
    const shape = Math.floor(r() * 3);
    const shadeMat = cel(c, { emissive: c, emissiveIntensity: 0.0, rim: 0.5, side: THREE.DoubleSide, map: weave(), mapKey: 'weave' });
    let sh;
    if (shape === 2) sh = mesh(lathe([[0.04, 0.2], [0.12, 0.17], [0.19, 0.08], [0.215, 0.0]], 40), shadeMat, 0, H - 0.27, 0);
    else { const top = shape === 0 ? 0.13 : 0.18, bot = shape === 0 ? 0.22 : 0.18, hh = 0.3; sh = mesh(new THREE.CylinderGeometry(top, bot, hh, 40, 1, true), shadeMat, 0, H - 0.15, 0);
      for (const [y, rr] of [[H - 0.15 - hh / 2, bot], [H - 0.15 + hh / 2, top]]) g.add(mesh(new THREE.TorusGeometry(rr, 0.004, 6, 40), cel(shade(c, 0.75)), 0, y, 0).rotateX(Math.PI / 2)); }
    sh.userData.lampShade = true; g.add(sh);
    const bulb = new THREE.Mesh(new THREE.SphereGeometry(0.045, 16, 12), flat(0xfff3c0)); bulb.position.y = H - 0.2; bulb.userData.bulb = true; g.add(bulb);
    // The cord, dropping to the floor and away.
    const cord = new THREE.CatmullRomCurve3([new THREE.Vector3(0, 0.03, -0.1), new THREE.Vector3(0.02, 0.005, -0.3), new THREE.Vector3(0.15, 0.005, -0.45)]);
    g.add(mesh(new THREE.TubeGeometry(cord, 20, 0.003, 5), cel(0x2e2a3a)));
    return { group: g, w: 0.4, d: 0.4, h: H, collide: true, light: { y: H - 0.2, color: 0xffd9a0 } };
  },

  tablelamp(item, r) {
    const c = item.color ?? PAL.coral;
    const g = new THREE.Group();
    const base = cel(PASTELS[Math.floor(r() * 16)], { rim: 0.7 });
    g.add(mesh(lathe([[0, 0], [0.06, 0], [0.065, 0.01], [0.095, 0.07], [0.09, 0.14], [0.05, 0.2], [0.02, 0.22], [0.015, 0.25], [0, 0.25]], 32), base));
    g.add(mesh(new THREE.CylinderGeometry(0.006, 0.006, 0.08, 8), metal(0x2e2a3a), 0, 0.29, 0));
    const sh = mesh(new THREE.CylinderGeometry(0.08, 0.13, 0.17, 36, 1, true), cel(c, { side: THREE.DoubleSide, rim: 0.5, map: weave(), mapKey: 'weave' }), 0, 0.4, 0);
    sh.userData.lampShade = true; g.add(sh);
    for (const [y, rr] of [[0.315, 0.13], [0.485, 0.08]]) g.add(mesh(new THREE.TorusGeometry(rr, 0.003, 6, 36), cel(shade(c, 0.75)), 0, y, 0).rotateX(Math.PI / 2));
    const bulb = new THREE.Mesh(new THREE.SphereGeometry(0.03, 12, 8), flat(0xfff3c0)); bulb.position.y = 0.37; bulb.userData.bulb = true; g.add(bulb);
    return { group: g, w: 0.26, d: 0.26, h: 0.49, light: { y: 0.37, color: 0xffd9a0, small: true } };
  },

  curtains(item, r, ctx) {
    const win = ctx.window;
    const c = item.color ?? PAL.rose;
    const g = new THREE.Group();
    const W = (win?.width ?? 1.2) + 0.5, top = win?.top ?? 2.2, drop = Math.min(top - 0.02, (win?.long ?? r() < 0.6) ? top - 0.02 : top - (win?.sill ?? 0.8) + 0.25);
    const map = r() < 0.5 ? fabricTexture(c, Math.floor(r() * 999), 2) : weave();
    const m = cel(c, { map, side: THREE.DoubleSide, rim: 0.4, hatch: 0.6, unique: true });
    const tied = drop > 1.4 && r() < 0.6;
    for (const s of [-1, 1]) {
      const pw = W * 0.26, folds = 7;
      const geo = new THREE.PlaneGeometry(pw, drop, folds * 10, 40);
      const p = geo.attributes.position;
      for (let i = 0; i < p.count; i++) {
        const x = p.getX(i), y = p.getY(i); const k = (drop / 2 - y) / drop; // 0 top, 1 bottom
        // Pleats from the heading, deeper as they fall; a tie-back pulls the middle to the side.
        let dx = 0;
        if (tied) { const pull = Math.exp(-Math.pow((k - 0.62) / 0.16, 2)); dx = -s * pull * (x + pw / 2) * 0.55 * (s < 0 ? 1 : 1); }
        const z = Math.sin((x / pw + 0.5) * folds * Math.PI * 2) * (0.022 + 0.02 * k) * (tied ? 1 - 0.5 * Math.exp(-Math.pow((k - 0.62) / 0.16, 2)) : 1);
        p.setXYZ(i, x + (tied ? s * Math.exp(-Math.pow((k - 0.62) / 0.16, 2)) * (pw / 2 - (s * x + pw / 2) * 0.5) * 0.5 : 0) + dx * 0, y, z);
      }
      geo.computeVertexNormals();
      const panel = mesh(geo, m, s * (W / 2 - pw / 2), top - drop / 2, 0.07); g.add(panel);
      // Hem and heading tape.
      g.add(mesh(soft(pw, 0.05, 0.012, 0.004), cel(shade(c, 0.9), { rim: 0.3 }), s * (W / 2 - pw / 2), top - 0.025, 0.07));
      if (tied) g.add(mesh(new THREE.TorusGeometry(0.05, 0.012, 8, 20), cel(PAL.ochre, { rim: 0.5 }), s * (W / 2 - pw * 0.35), top - drop * 0.62, 0.08));
    }
    const rod = mesh(new THREE.CylinderGeometry(0.013, 0.013, W + 0.1, 16), metal(0x2e2a3a), 0, top + 0.06, 0.07); rod.rotation.z = Math.PI / 2; g.add(rod);
    for (const s of [-1, 1]) { g.add(mesh(lathe([[0, 0], [0.03, 0.01], [0.032, 0.03], [0.018, 0.05], [0, 0.055]], 20), metal(PAL.ochre), s * (W / 2 + 0.05), top + 0.06, 0.07).rotateZ(-s * Math.PI / 2)); }
    for (let i = 0; i < 14; i++) { const x = -W / 2 + 0.03 + i * (W - 0.06) / 13; if (Math.abs(x) < W / 2 - W * 0.27) continue; g.add(mesh(new THREE.TorusGeometry(0.02, 0.003, 6, 16), metal(0x2e2a3a), x, top + 0.06, 0.07)); }
    return { group: g, w: W, d: 0.12, h: drop };
  },

  rug(item, r) {
    const v = item.variant || 'round';
    const W = v === 'runner' ? 0.8 : v === 'round' ? 1.6 : 2.0, D = v === 'runner' ? 2.4 : v === 'round' ? 1.6 : 1.4;
    const map = rugTexture(item.color ?? PAL.lilac, item.seed ?? 1, v === 'round');
    const m = cel(0xffffff, { map, hatch: 0.3, unique: true });
    const g = new THREE.Group();
    // A rug has thickness and a soft edge.
    const shape = v === 'round' ? ellipseShape(W, D) : roundRectShape(W, D, 0.02);
    const geo = new THREE.ExtrudeGeometry(shape, { depth: 0.004, bevelEnabled: true, bevelThickness: 0.004, bevelSize: 0.006, bevelSegments: 2, curveSegments: 72 });
    geo.rotateX(-Math.PI / 2);
    // Planar UVs from the top so the pattern maps across.
    const p = geo.attributes.position, uv = geo.attributes.uv;
    for (let i = 0; i < p.count; i++) uv.setXY(i, p.getX(i) / W + 0.5, 1 - (p.getZ(i) / D + 0.5));
    const rugM = mesh(geo, m, 0, 0.004, 0); rugM.castShadow = false; g.add(rugM);
    if (v !== 'round') { // fringe at the ends
      const fr = cel(0xfff1d6, { hatch: 0.2 });
      const n = Math.round(W / 0.025), fg = new THREE.CylinderGeometry(0.002, 0.002, 0.05, 4); fg.rotateX(Math.PI / 2);
      const inst = new THREE.InstancedMesh(fg, fr, n * 2); const M = new THREE.Matrix4(); let k = 0;
      for (const s of [-1, 1]) for (let i = 0; i < n; i++) { M.makeTranslation(-W / 2 + (i + 0.5) * W / n, 0.004, s * (D / 2 + 0.022)); inst.setMatrixAt(k++, M); }
      inst.userData.noLines = true; g.add(inst);
    }
    return { group: g, w: W, d: D, h: 0.01, flat: true };
  },

  vase(item, r) {
    const c = item.color ?? PAL.teal;
    const g = new THREE.Group();
    const belly = 0.06 + r() * 0.03, neck = 0.025 + r() * 0.015, H = 0.18 + r() * 0.08;
    g.add(mesh(lathe([[0, 0], [belly * 0.6, 0], [belly * 0.95, H * 0.15], [belly, H * 0.4], [neck * 1.3, H * 0.78], [neck, H * 0.92], [neck * 1.25, H], [neck * 1.1, H], [0, H * 0.9]], 36), cel(c, { rim: 0.8 })));
    const stem = cel(0x5a9a6e);
    const n = 6 + Math.floor(r() * 5);
    for (let i = 0; i < n; i++) {
      const a = r() * Math.PI * 2, tilt = 0.15 + r() * 0.35, len = 0.18 + r() * 0.16;
      const sg = new THREE.Group();
      const curve = new THREE.QuadraticBezierCurve3(new THREE.Vector3(0, 0, 0), new THREE.Vector3(0.02, len * 0.5, 0), new THREE.Vector3(0.01, len, 0));
      sg.add(mesh(new THREE.TubeGeometry(curve, 10, 0.003, 5), stem));
      // A bloom: petals round a centre.
      const pc = cel(PASTELS[Math.floor(r() * 10)], { rim: 0.5, side: THREE.DoubleSide });
      const bloom = new THREE.Group(); bloom.position.set(0.01, len, 0);
      const np = 5 + Math.floor(r() * 3), ps = 0.022 + r() * 0.012;
      for (let k = 0; k < np; k++) { const pet = mesh(new THREE.SphereGeometry(ps, 10, 8), pc); pet.scale.set(1, 0.3, 0.55); pet.position.set(Math.cos(k / np * Math.PI * 2) * ps * 0.9, 0, Math.sin(k / np * Math.PI * 2) * ps * 0.9); pet.rotation.y = -k / np * Math.PI * 2; pet.rotation.z = 0.35; bloom.add(pet); }
      bloom.add(mesh(new THREE.SphereGeometry(ps * 0.45, 10, 8), cel(0xffd56b)));
      bloom.rotation.x = 0.4; sg.add(bloom);
      // A leaf on the stem.
      if (r() < 0.6) { const lf = mesh(new THREE.SphereGeometry(0.02, 10, 6), stem, 0.01, len * 0.45, 0); lf.scale.set(0.4, 1, 0.12); lf.rotation.z = -0.8; sg.add(lf); }
      sg.position.y = H - 0.02; sg.rotation.set(Math.cos(a) * tilt, a, Math.sin(a) * tilt); g.add(sg);
    }
    return { group: g, w: 0.18, d: 0.18, h: H + 0.3 };
  },

  plant(item, r) {
    const g = new THREE.Group();
    const pot = cel(PASTELS[Math.floor(r() * 16)], { rim: 0.7 });
    g.add(mesh(lathe([[0, 0], [0.12, 0], [0.13, 0.02], [0.165, 0.28], [0.185, 0.29], [0.185, 0.33], [0.165, 0.33], [0.15, 0.3], [0, 0.3]], 40, false), pot));
    g.add(mesh(new THREE.CylinderGeometry(0.155, 0.155, 0.015, 32), cel(0x6b4a33, { hatch: 0.6 }), 0, 0.305, 0));
    const leafC = item.color ?? 0x5a9a6e;
    const leaf = cel(leafC, { side: THREE.DoubleSide, rim: 0.4, hatch: 0.6 });
    const vein = cel(lighten(leafC, 0.35));
    const n = 10 + Math.floor(r() * 6);
    for (let i = 0; i < n; i++) {
      const L = 0.24 + r() * 0.2, Wd = L * (0.42 + r() * 0.25);
      // A curved leaf: a shape, bent along its length and cupped across it.
      const s = new THREE.Shape(); s.moveTo(0, 0); s.bezierCurveTo(Wd * 0.9, L * 0.15, Wd * 0.7, L * 0.75, 0, L); s.bezierCurveTo(-Wd * 0.7, L * 0.75, -Wd * 0.9, L * 0.15, 0, 0);
      const lg = new THREE.ShapeGeometry(s, 16);
      const p = lg.attributes.position;
      for (let k = 0; k < p.count; k++) { const x = p.getX(k), y = p.getY(k); p.setZ(k, -Math.pow(y / L, 2) * L * 0.35 + Math.pow(x / Wd, 2) * Wd * 0.25); }
      lg.computeVertexNormals();
      const sg = new THREE.Group(); const stemL = 0.2 + r() * 0.45;
      const sc = new THREE.QuadraticBezierCurve3(new THREE.Vector3(0, 0, 0), new THREE.Vector3(0, stemL * 0.6, 0.02), new THREE.Vector3(0, stemL, 0.06));
      sg.add(mesh(new THREE.TubeGeometry(sc, 10, 0.005, 5), cel(0x3f7d5a)));
      const lm = mesh(lg, leaf, 0, stemL, 0.06); lm.rotation.x = -0.5 - r() * 0.6; sg.add(lm);
      const rib = mesh(new THREE.CylinderGeometry(0.0015, 0.0015, L * 0.9, 4), vein, 0, L * 0.45, 0.004); lm.add(rib); rib.userData.noLines = true;
      sg.position.y = 0.3; sg.rotation.y = (i / n) * Math.PI * 2 + r() * 0.4; sg.rotation.z = 0.12 + r() * 0.45;
      g.add(sg);
    }
    return { group: g, w: 0.5, d: 0.5, h: 1.1, collide: true };
  },

  painting(item, r) {
    const v = item.variant || 'landscape';
    const W = 0.7, H = 0.52;
    const g = new THREE.Group();
    const fc = [0xe0a640, 0x2e2a3a, 0xfff1d6, 0x8a5a3c][Math.floor(r() * 4)];
    const frame = fc === 0x8a5a3c ? wood(fc) : cel(fc, { rim: 0.7 });
    // A frame: four bevelled bars with a raised inner lip.
    const fw = 0.045;
    for (const [len, x, y, vert] of [[W + fw * 2, 0, H / 2 + fw / 2, 0], [W + fw * 2, 0, -H / 2 - fw / 2, 0], [H, W / 2 + fw / 2, 0, 1], [H, -W / 2 - fw / 2, 0, 1]]) {
      const bar = mesh(soft(vert ? fw : len, vert ? len : fw, 0.026, 0.008), frame, x, y, 0.013); g.add(bar);
      const lip = mesh(soft(vert ? 0.012 : len - fw * 1.2, vert ? len - 0.01 : 0.012, 0.036, 0.004), frame, vert ? x - Math.sign(x) * (fw / 2 - 0.006) : x, vert ? y : y - Math.sign(y) * (fw / 2 - 0.006), 0.018); g.add(lip);
    }
    // A mount (passe-partout) and the picture.
    g.add(mesh(new THREE.BoxGeometry(W + 0.01, H + 0.01, 0.006), cel(0xfff8ea), 0, 0, 0.004));
    const canvasMesh = new THREE.Mesh(new THREE.PlaneGeometry(W - 0.07, H - 0.07), cel(0xffffff, { map: paintingTexture(item.color ?? PAL.sky, item.seed ?? 1, v), flat: 1, unique: true }));
    canvasMesh.position.z = 0.008; g.add(canvasMesh);
    return { group: g, w: W + 0.09, d: 0.04, h: H + 0.09, wall: true };
  },
};
