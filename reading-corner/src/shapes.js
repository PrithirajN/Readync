// Shapes that read as real objects rather than boxes: puffed cushions with piped seams, turned and
// tapered legs, rolled arms, draped cloth, bevelled and moulded edges. All smooth-shaded, so the
// cel bands follow the form and the ink lines only fall on real edges.
import * as THREE from 'three';
import { RoundedBoxGeometry } from 'three/examples/jsm/geometries/RoundedBoxGeometry.js';
import { mergeVertices } from 'three/examples/jsm/utils/BufferGeometryUtils.js';

export function mesh(geo, mat, x = 0, y = 0, z = 0) {
  const m = new THREE.Mesh(geo, mat); m.position.set(x, y, z); m.castShadow = true; m.receiveShadow = true; return m;
}

/** A box with soft, round edges (r = radius). */
export function soft(w, h, d, r = 0.02, seg = 5) {
  r = Math.max(0.0005, Math.min(r, w / 2 - 1e-4, h / 2 - 1e-4, d / 2 - 1e-4));
  return new RoundedBoxGeometry(w, h, d, seg, r);
}

/**
 * A cushion: a soft block whose top (and a little the sides) swell in the middle and pull in at
 * the seams, like a stuffed cushion. puff = how much the middle rises (metres).
 */
export function cushion(w, h, d, puff = 0.025, r = 0.03) {
  const g = soft(w, h, d, Math.min(r, h * 0.45), 6);
  const p = g.attributes.position;
  const v = new THREE.Vector3();
  for (let i = 0; i < p.count; i++) {
    v.fromBufferAttribute(p, i);
    const nx = v.x / (w / 2), nz = v.z / (d / 2), ny = v.y / (h / 2);
    const fx = Math.cos(Math.min(1, Math.abs(nx)) * Math.PI / 2), fz = Math.cos(Math.min(1, Math.abs(nz)) * Math.PI / 2);
    const swell = Math.pow(fx * fz, 0.7);
    // Faces swell outwards along their own axis.
    v.y += Math.sign(v.y) * puff * swell * Math.min(1, Math.abs(ny) * 1.2);
    v.x += Math.sign(v.x) * puff * 0.35 * Math.pow(Math.cos(Math.min(1, Math.abs(ny)) * Math.PI / 2) * fz, 0.8) * Math.min(1, Math.abs(nx));
    v.z += Math.sign(v.z) * puff * 0.35 * Math.pow(Math.cos(Math.min(1, Math.abs(ny)) * Math.PI / 2) * fx, 0.8) * Math.min(1, Math.abs(nz));
    p.setXYZ(i, v.x, v.y, v.z);
  }
  g.computeVertexNormals();
  return g;
}

/** A pillow: plump in the middle, thin at the corners. */
export function pillow(w, h, d) {
  const g = new THREE.SphereGeometry(0.5, 32, 20);
  const p = g.attributes.position; const v = new THREE.Vector3();
  for (let i = 0; i < p.count; i++) {
    v.fromBufferAttribute(p, i);
    // Squash a sphere toward a rounded square, then flatten its edges.
    const ax = Math.abs(v.x) * 2, az = Math.abs(v.z) * 2;
    const sq = 1 / Math.max(0.0001, Math.pow(Math.pow(ax, 4) + Math.pow(az, 4), 0.25)) * Math.hypot(ax, az);
    const k = Math.min(1.35, sq);
    v.x *= w * k; v.z *= d * k;
    const edge = Math.max(Math.abs(v.x) / (w / 2), Math.abs(v.z) / (d / 2));
    v.y *= h * (1 - Math.pow(Math.min(1, edge), 3) * 0.8);
    p.setXYZ(i, v.x, v.y, v.z);
  }
  g.computeVertexNormals();
  return g;
}

/** Piping: a thin cord following a rounded rectangle (a cushion's seam). */
export function piping(w, d, r, cord = 0.005, y = 0) {
  const pts = [];
  const hw = w / 2 - r, hd = d / 2 - r;
  const corners = [[hw, hd, 0], [-hw, hd, Math.PI / 2], [-hw, -hd, Math.PI], [hw, -hd, Math.PI * 1.5]];
  for (const [cx, cz, a0] of corners) for (let k = 0; k <= 6; k++) { const a = a0 + k / 6 * Math.PI / 2; pts.push(new THREE.Vector3(cx + Math.cos(a) * r, y, cz + Math.sin(a) * r)); }
  const curve = new THREE.CatmullRomCurve3(pts, true);
  return new THREE.TubeGeometry(curve, 96, cord, 6, true);
}

/** A turned leg (lathe): bun foot, spool, taper. style 0 tapered, 1 turned, 2 bun, 3 square-ish. */
export function leg(h, r = 0.02, style = 0) {
  let prof;
  if (style === 1) prof = [[0, 0], [r * 0.8, 0], [r * 0.95, h * 0.04], [r * 0.7, h * 0.1], [r * 1.1, h * 0.2], [r * 0.6, h * 0.32], [r * 0.85, h * 0.6], [r * 1.05, h * 0.8], [r * 0.8, h * 0.88], [r * 1.15, h * 0.94], [r * 1.15, h], [0, h]];
  else if (style === 2) prof = [[0, 0], [r * 0.9, 0], [r * 1.5, h * 0.22], [r * 1.4, h * 0.45], [r * 0.9, h * 0.62], [r * 1.0, h * 0.8], [r * 1.2, h], [0, h]];
  else prof = [[0, 0], [r * 0.55, 0], [r * 0.6, h * 0.02], [r, h * 0.97], [r * 1.05, h], [0, h]];
  const g = new THREE.LatheGeometry(prof.map(([a, b]) => new THREE.Vector2(a, b)), style === 3 ? 4 : 20);
  if (style === 3) g.rotateY(Math.PI / 4);
  g.computeVertexNormals();
  return g;
}

/** A surface of revolution from [radius, height] pairs, smoothed with a spline. */
export function lathe(points, seg = 32, smooth = true) {
  let pts = points.map(([a, b]) => new THREE.Vector2(a, b));
  if (smooth && pts.length > 2) pts = new THREE.SplineCurve(pts).getPoints(pts.length * 6);
  const g = new THREE.LatheGeometry(pts, seg);
  g.computeVertexNormals();
  return g;
}

/** A rolled arm: a cylinder lying front to back, on a soft upright block. */
export function rolledArm(len, h, w, mat) {
  const g = new THREE.Group();
  const rr = w * 0.62;
  g.add(mesh(soft(w, h - rr, len, 0.03), mat, 0, (h - rr) / 2, 0));
  const roll = mesh(new THREE.CylinderGeometry(rr, rr, len, 28, 1), mat, w * 0.06, h - rr * 0.9, 0);
  roll.rotation.x = Math.PI / 2; g.add(roll);
  // Round the roll's ends.
  for (const s of [-1, 1]) { const cap = mesh(new THREE.SphereGeometry(rr, 24, 12), mat, w * 0.06, h - rr * 0.9, s * len / 2); cap.scale.z = 0.25; g.add(cap); }
  return g;
}

/** A table top with a rounded or ogee edge, any outline (shape in metres, extruded upward). */
export function slab(shape, thick, mat, bevel = 0.008) {
  const geo = new THREE.ExtrudeGeometry(shape, { depth: thick - bevel * 2, bevelEnabled: true, bevelThickness: bevel, bevelSize: bevel, bevelSegments: 4, curveSegments: 48 });
  geo.rotateX(-Math.PI / 2); geo.translate(0, bevel, 0);
  const m = mesh(geo, mat); return m;
}

export function ellipseShape(w, d) { const s = new THREE.Shape(); s.absellipse(0, 0, w / 2, d / 2, 0, Math.PI * 2, false); return s; }
export function roundRectShape(w, d, r) {
  const s = new THREE.Shape(), x = -w / 2, y = -d / 2;
  s.moveTo(x + r, y); s.lineTo(x + w - r, y); s.quadraticCurveTo(x + w, y, x + w, y + r); s.lineTo(x + w, y + d - r); s.quadraticCurveTo(x + w, y + d, x + w - r, y + d);
  s.lineTo(x + r, y + d); s.quadraticCurveTo(x, y + d, x, y + d - r); s.lineTo(x, y + r); s.quadraticCurveTo(x, y, x + r, y); return s;
}

/** Cloth over a block: a flat top that falls over the sides with soft folds (a duvet, a throw). */
export function drape(w, d, top, drop, folds = 7, seed = 1) {
  // A plane wide enough to cover top and sides, then bent down over the edges.
  const W = w + drop * 2, D = d + drop;
  const g = new THREE.PlaneGeometry(W, D, 80, 60);
  g.rotateX(-Math.PI / 2);
  const p = g.attributes.position; const v = new THREE.Vector3();
  for (let i = 0; i < p.count; i++) {
    v.fromBufferAttribute(p, i);
    let x = v.x, z = v.z - drop / 2, y = top;
    // Over the left/right edges and the foot (+z).
    const ox = Math.abs(x) - w / 2, oz = z - d / 2;
    if (ox > 0) { const a = Math.min(1, ox / 0.06); x = Math.sign(x) * (w / 2 + Math.sin(a * Math.PI / 2) * 0.04); y = top - (ox - 0.04 * (1 - a)) * (ox > 0.06 ? 1 : a); }
    if (oz > 0) { const a = Math.min(1, oz / 0.06); z = d / 2 + Math.sin(a * Math.PI / 2) * 0.04; y = Math.min(y, top - (oz - 0.04 * (1 - a)) * (oz > 0.06 ? 1 : a)); }
    const hang = Math.max(0, top - y);
    // Folds grow as the cloth falls.
    const f = Math.sin((v.x + v.z * 0.7) * folds * Math.PI / Math.max(w, d) + seed) * 0.018 * Math.min(1, hang / 0.12);
    if (ox > 0) x += Math.sign(x) * f; if (oz > 0) z += f;
    // A gentle lumpiness on top.
    y += Math.sin(v.x * 9 + seed) * Math.cos(v.z * 7) * 0.006 * (hang < 0.01 ? 1 : 0);
    p.setXYZ(i, x, Math.max(y, top - drop), z);
  }
  g.computeVertexNormals();
  return g;
}

/** A tuft (button) pressed into upholstery. */
export function tuft(mat) { const m = new THREE.Mesh(new THREE.SphereGeometry(0.009, 10, 8), mat); m.scale.z = 0.5; return m; }

/** A moulding run: a profile swept along x (for cornices, skirting, frames). profile: [z, y] pairs. */
export function moulding(len, profile) {
  const s = new THREE.Shape(); s.moveTo(profile[0][0], profile[0][1]);
  for (const [a, b] of profile.slice(1)) s.lineTo(a, b);
  s.closePath();
  const g = new THREE.ExtrudeGeometry(s, { depth: len, bevelEnabled: false, curveSegments: 12 });
  g.rotateY(-Math.PI / 2); g.translate(len / 2, 0, 0);
  g.computeVertexNormals();
  return g;
}

export { mergeVertices };
