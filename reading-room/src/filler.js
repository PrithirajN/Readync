// The room's own collection: old sets in leather and cloth that fill the shelves your books don't
// (yet), so a library of 140 books still stands in a room that looks lived in. They're only
// scenery: untitled, not in Find, not on the tour, and they can't be taken down.
import * as THREE from 'three';
import { rng } from './textures.js';
import { CASE } from './room.js';

const TW = 1024, TH = 512, COL = 64, PAGES_X = TW - 48;
// Leather, then cloth: deep and faded library colours, each with its gilt (or blind) tooling.
const BINDINGS = [
  ['#5a1f1c', 'gilt'], ['#1f3b2c', 'gilt'], ['#1c2740', 'gilt'], ['#7a4a26', 'gilt'], ['#221d1a', 'gilt'],
  ['#4a1a2a', 'gilt'], ['#3e4224', 'gilt'], ['#b3a079', 'ink'], ['#6e331c', 'gilt'], ['#3b4a5a', 'blind'],
  ['#8b3a32', 'blind'], ['#86692f', 'gilt'], ['#56624f', 'blind'], ['#2d3550', 'gilt'], ['#5b4636', 'blind'],
];

let shared = null;
function texture(renderer) {
  if (shared) return shared;
  const c = document.createElement('canvas'); c.width = TW; c.height = TH;
  const g = c.getContext('2d');
  const R = rng(77);
  BINDINGS.forEach(([base, tool], i) => {
    const x = i * COL;
    g.fillStyle = base; g.fillRect(x, 0, COL, TH);
    // Grain and wear: darker at the edges where hands hold them, rubbed at head and tail.
    for (let k = 0; k < 260; k++) {
      g.fillStyle = `rgba(${R() < 0.5 ? '0,0,0' : '255,240,220'},${0.03 + R() * 0.05})`;
      g.fillRect(x + R() * COL, R() * TH, 1 + R() * 2, 1 + R() * 3);
    }
    const sh = g.createLinearGradient(x, 0, x + COL, 0);
    sh.addColorStop(0, 'rgba(0,0,0,0.35)'); sh.addColorStop(0.25, 'rgba(0,0,0,0)'); sh.addColorStop(0.75, 'rgba(0,0,0,0)'); sh.addColorStop(1, 'rgba(0,0,0,0.35)');
    g.fillStyle = sh; g.fillRect(x, 0, COL, TH);
    const ink = tool === 'gilt' ? '#d8b25a' : tool === 'ink' ? '#2a1d14' : 'rgba(0,0,0,0.28)';
    g.fillStyle = ink; g.strokeStyle = ink;
    // Raised bands across the spine, with a double rule each side.
    const bands = [0.13, 0.3, 0.47, 0.64, 0.81];
    for (const b of bands) {
      const y = b * TH;
      g.fillStyle = 'rgba(0,0,0,0.35)'; g.fillRect(x, y + 5, COL, 4);
      g.fillStyle = 'rgba(255,235,200,0.16)'; g.fillRect(x, y - 3, COL, 3);
      g.fillStyle = ink; g.fillRect(x + 3, y - 8, COL - 6, 2); g.fillRect(x + 3, y + 11, COL - 6, 2);
    }
    // A title label between the first two bands (a darker panel), lettered too small to read.
    const ly = bands[0] * TH + 16, lh = (bands[1] - bands[0]) * TH - 30;
    g.fillStyle = tool === 'ink' ? '#5b2a1e' : 'rgba(0,0,0,0.38)'; g.fillRect(x + 5, ly, COL - 10, lh);
    g.fillStyle = tool === 'ink' ? '#e2c88a' : ink;
    for (let r = 0; r < 3; r++) g.fillRect(x + 12 + R() * 6, ly + 14 + r * 16, COL - 30 - R() * 10, 3);
    // Small tooled ornaments in the other panels, and a volume number low down.
    g.fillStyle = ink;
    for (let p = 1; p < bands.length - 1; p++) {
      const cy = (bands[p] + bands[p + 1]) / 2 * TH;
      g.beginPath(); g.moveTo(x + COL / 2, cy - 9); g.lineTo(x + COL / 2 + 7, cy); g.lineTo(x + COL / 2, cy + 9); g.lineTo(x + COL / 2 - 7, cy); g.fill();
    }
    g.fillRect(x + 6, TH * 0.93, COL - 12, 2); g.fillRect(x + 6, TH * 0.04, COL - 12, 2);
  });
  // Page edges, a little foxed.
  g.fillStyle = '#e6d8b8'; g.fillRect(PAGES_X, 0, 48, TH);
  for (let i = 0; i < 48; i++) { g.fillStyle = `rgba(110,85,50,${0.06 + R() * 0.16})`; g.fillRect(PAGES_X + i, 0, 1, TH); }
  const t = new THREE.CanvasTexture(c);
  t.colorSpace = THREE.SRGBColorSpace;
  t.anisotropy = Math.min(8, renderer.capabilities.getMaxAnisotropy());
  shared = t;
  return t;
}

/** Fills one bay with sets, sometimes leaving room for a pile lying flat. */
export function fillBay(out, cs, comp, R) {
  const D = CASE.depth;
  const clear = comp.y1 - comp.y0 - 0.025;
  const w = comp.x1 - comp.x0 - 0.024;
  const fill = R() < 0.25 ? 0.62 + R() * 0.2 : 0.9 + R() * 0.08;
  let x = comp.x0 + 0.012, end = comp.x0 + 0.012 + w * fill;
  cs.group.updateMatrixWorld(true);
  const place = (t, h, d, v, local, headroom) => out.push({ t, h, d, v, headroom, matrix: cs.group.matrixWorld.clone().multiply(local) });
  while (x < end - 0.03) {
    // One set: same binding, height and depth, volumes of a similar thickness.
    const v = Math.floor(R() * BINDINGS.length);
    const h = Math.min(clear, 0.2 + R() * (R() < 0.3 ? 0.14 : 0.06));
    const d = Math.min(D - 0.05, 0.14 + h * 0.25 + R() * 0.02);
    const t0 = 0.022 + R() * 0.024;
    let n = 4 + Math.floor(R() * 16);
    while (n-- > 0 && x < end) {
      const t = t0 * (0.9 + R() * 0.2);
      if (R() < 0.04) { x += t; continue; } // a volume out on loan
      const local = new THREE.Matrix4().makeTranslation(x + t / 2, comp.y0, D - d / 2 - 0.015 - R() * 0.01)
        .multiply(new THREE.Matrix4().makeRotationY((R() - 0.5) * 0.025));
      place(t, h, d, v, local, clear - h);
      x += t + 0.0008 + R() * 0.0012;
    }
    x += 0.003;
  }
  // The rest of the bay: a short pile lying flat, or nothing.
  const left = comp.x1 - 0.012 - x;
  if (left > 0.3 && R() < 0.7) {
    let y = comp.y0;
    const v = Math.floor(R() * BINDINGS.length), h = 0.22 + R() * 0.06, d = Math.min(D - 0.06, 0.16 + R() * 0.03);
    const cx = x + 0.04 + h / 2 + R() * (left - h - 0.1);
    for (let k = 0, n = 2 + Math.floor(R() * 4); k < n && y < comp.y1 - 0.08; k++) {
      const t = 0.025 + R() * 0.02;
      const local = new THREE.Matrix4().makeTranslation(cx, y + t / 2, D - d / 2 - 0.02)
        .multiply(new THREE.Matrix4().makeRotationY((R() - 0.5) * 0.15))
        .multiply(new THREE.Matrix4().makeRotationZ(-Math.PI / 2))
        .multiply(new THREE.Matrix4().makeTranslation(0, -h / 2, 0));
      place(t, h, d, (v + k) % BINDINGS.length, local, comp.y1 - y - t);
      y += t + 0.0006;
    }
  }
}

/** All the room's own books as one mesh. */
export function fillerMesh(list, renderer) {
  const n = list.length;
  const pos = new Float32Array(n * 72), nor = new Float32Array(n * 72), uv = new Float32Array(n * 48), col = new Float32Array(n * 72);
  const idx = new Uint32Array(n * 36);
  const U = x => x / TW, V = y => 1 - y / TH;
  const px0 = U(PAGES_X + 2), px1 = U(TW - 2), py0 = V(4), py1 = V(TH - 4);
  const v = new THREE.Vector3(), nm = new THREE.Vector3(), nmat = new THREE.Matrix3();
  list.forEach((b, k) => {
    const { t, h, d, matrix } = b;
    const x0 = -t / 2, x1 = t / 2, z0 = -d / 2, z1 = d / 2;
    const sx0 = U(b.v * COL + 1), sx1 = U(b.v * COL + COL - 1), sy0 = V(0), sy1 = V(TH);
    const bx0 = U(b.v * COL + 4), bx1 = U(b.v * COL + 8);
    const top = Math.max(0.5, Math.min(1, 0.5 + b.headroom * 3.2));
    const faces = [
      [[0, 0, 1], [[x0, 0, z1], [x1, 0, z1], [x1, h, z1], [x0, h, z1]], [[sx0, sy1], [sx1, sy1], [sx1, sy0], [sx0, sy0]]],
      [[0, 0, -1], [[x1, 0, z0], [x0, 0, z0], [x0, h, z0], [x1, h, z0]], [[px1, py1], [px0, py1], [px0, py0], [px1, py0]]],
      [[0, 1, 0], [[x0, h, z1], [x1, h, z1], [x1, h, z0], [x0, h, z0]], [[px0, py1], [px1, py1], [px1, py0], [px0, py0]]],
      [[0, -1, 0], [[x0, 0, z0], [x1, 0, z0], [x1, 0, z1], [x0, 0, z1]], [[px0, py1], [px1, py1], [px1, py0], [px0, py0]]],
      [[1, 0, 0], [[x1, 0, z1], [x1, 0, z0], [x1, h, z0], [x1, h, z1]], [[bx0, sy1], [bx1, sy1], [bx1, sy0], [bx0, sy0]]],
      [[-1, 0, 0], [[x0, 0, z0], [x0, 0, z1], [x0, h, z1], [x0, h, z0]], [[bx0, sy1], [bx1, sy1], [bx1, sy0], [bx0, sy0]]],
    ];
    nmat.getNormalMatrix(matrix);
    let vi = k * 24, ii = k * 36;
    for (const [nn, corners, uvs] of faces) {
      nm.fromArray(nn).applyMatrix3(nmat).normalize();
      const base = vi;
      corners.forEach((c, j) => {
        v.fromArray(c).applyMatrix4(matrix);
        pos.set([v.x, v.y, v.z], vi * 3); nor.set([nm.x, nm.y, nm.z], vi * 3); uv.set(uvs[j], vi * 2);
        const s = (c[1] > h * 0.5 ? top : 0.9) * (c[2] < 0 ? 0.5 : 1) * (nn[2] === 1 ? 1 : nn[1] === 1 ? 0.9 : 0.75);
        col.set([s, s, s], vi * 3);
        vi++;
      });
      idx.set([base, base + 1, base + 2, base, base + 2, base + 3], ii); ii += 6;
    }
  });
  const geo = new THREE.BufferGeometry();
  geo.setAttribute('position', new THREE.BufferAttribute(pos, 3));
  geo.setAttribute('normal', new THREE.BufferAttribute(nor, 3));
  geo.setAttribute('uv', new THREE.BufferAttribute(uv, 2));
  geo.setAttribute('color', new THREE.BufferAttribute(col, 3));
  geo.setIndex(new THREE.BufferAttribute(idx, 1));
  geo.computeBoundingSphere();
  const mat = new THREE.MeshStandardMaterial({ map: texture(renderer), vertexColors: true, roughness: 0.7, metalness: 0.05, envMapIntensity: 0.6 });
  const mesh = new THREE.Mesh(geo, mat);
  mesh.castShadow = true; mesh.receiveShadow = true;
  mesh.name = 'collection';
  return mesh;
}
