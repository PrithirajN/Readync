// Things on the empty shelves, so a library that's still growing looks lived in: trailing plants,
// a small globe, candlesticks, a framed riso print, a vase, a carriage clock.
import * as THREE from 'three';
import { RoundedBoxGeometry } from 'three/examples/jsm/geometries/RoundedBoxGeometry.js';
import { rng, INKS, canvas, tex } from './textures.js';
import { CASE } from './room.js';

let leafTex = null;
function leaf() {
  if (leafTex) return leafTex;
  const c = canvas(128, 128), g = c.getContext('2d');
  g.translate(64, 120);
  const grd = g.createLinearGradient(0, 0, 0, -110);
  grd.addColorStop(0, '#1d4a22'); grd.addColorStop(1, '#3f8a3a');
  g.fillStyle = grd;
  g.beginPath(); g.moveTo(0, 0); g.bezierCurveTo(46, -30, 40, -90, 0, -112); g.bezierCurveTo(-40, -90, -46, -30, 0, 0); g.fill();
  g.strokeStyle = 'rgba(200,240,170,0.35)'; g.lineWidth = 2; g.beginPath(); g.moveTo(0, 0); g.lineTo(0, -108); g.stroke();
  leafTex = tex(c, { repeat: [1, 1] });
  leafTex.wrapS = leafTex.wrapT = THREE.ClampToEdgeWrapping;
  return leafTex;
}

function plant(M, R, trailing) {
  const g = new THREE.Group();
  const pot = new THREE.Mesh(new THREE.CylinderGeometry(0.065, 0.05, 0.11, 24), new THREE.MeshStandardMaterial({ color: R() < 0.5 ? '#b8603a' : '#e8e0d0', roughness: 0.8 }));
  pot.position.y = 0.055; pot.castShadow = true; g.add(pot);
  const soil = new THREE.Mesh(new THREE.CircleGeometry(0.06, 20), new THREE.MeshStandardMaterial({ color: '#2a1a10', roughness: 1 }));
  soil.rotation.x = -Math.PI / 2; soil.position.y = 0.105; g.add(soil);
  const mat = new THREE.MeshStandardMaterial({ map: leaf(), alphaTest: 0.5, side: THREE.DoubleSide, roughness: 0.6 });
  const geo = new THREE.PlaneGeometry(0.05, 0.05); geo.translate(0, 0.025, 0);
  const n = trailing ? 70 : 40;
  const inst = new THREE.InstancedMesh(geo, mat, n);
  const m = new THREE.Matrix4(), q = new THREE.Quaternion(), e = new THREE.Euler(), p = new THREE.Vector3();
  for (let i = 0; i < n; i++) {
    const a = R() * Math.PI * 2;
    if (trailing && i > 25) {
      // Strands hanging over the shelf's edge.
      const strand = i % 4, k = (i - 25) / (n - 25);
      const ang = strand * 1.4 + 0.3;
      p.set(Math.cos(ang) * 0.07 + (R() - 0.5) * 0.02, 0.1 - k * 0.42, Math.abs(Math.sin(ang)) * 0.06 + 0.06 + k * 0.03);
      e.set(-0.4 + R() * 0.8, R() * Math.PI * 2, Math.PI + (R() - 0.5) * 0.8);
    } else {
      const r = 0.02 + R() * 0.06;
      p.set(Math.cos(a) * r, 0.1 + R() * 0.07, Math.sin(a) * r);
      e.set(-0.3 - R() * 0.9, a + Math.PI / 2, (R() - 0.5) * 0.5);
    }
    q.setFromEuler(e);
    const s = 0.7 + R() * 0.7;
    m.compose(p, q, new THREE.Vector3(s, s, s));
    inst.setMatrixAt(i, m);
  }
  inst.castShadow = true;
  g.add(inst);
  return g;
}

function globe(M) {
  const g = new THREE.Group();
  const c = canvas(512, 256), x = c.getContext('2d');
  x.fillStyle = '#d9c9a0'; x.fillRect(0, 0, 512, 256);
  const R = rng(55);
  x.fillStyle = '#8a6a3a';
  for (let i = 0; i < 9; i++) { x.beginPath(); const cx = R() * 512, cy = 40 + R() * 170; for (let k = 0; k < 12; k++) { const a = k / 12 * Math.PI * 2; const r = 20 + R() * 40; x.lineTo(cx + Math.cos(a) * r * 1.4, cy + Math.sin(a) * r); } x.fill(); }
  x.strokeStyle = 'rgba(90,60,30,0.4)'; for (let i = 0; i < 512; i += 32) { x.beginPath(); x.moveTo(i, 0); x.lineTo(i, 256); x.stroke(); } for (let j = 0; j < 256; j += 32) { x.beginPath(); x.moveTo(0, j); x.lineTo(512, j); x.stroke(); }
  const ball = new THREE.Mesh(new THREE.SphereGeometry(0.085, 32, 20), new THREE.MeshPhysicalMaterial({ map: tex(c, { repeat: [1, 1] }), roughness: 0.4, clearcoat: 0.7 }));
  ball.position.y = 0.16; ball.rotation.z = 0.41; ball.castShadow = true; g.add(ball);
  const ring = new THREE.Mesh(new THREE.TorusGeometry(0.095, 0.004, 8, 48, Math.PI * 1.2), M.brass);
  ring.position.y = 0.16; ring.rotation.set(0, Math.PI / 2, 0.41 + Math.PI * 0.4); g.add(ring);
  const stem = new THREE.Mesh(new THREE.CylinderGeometry(0.008, 0.01, 0.07, 10), M.brass); stem.position.y = 0.045; g.add(stem);
  const base = new THREE.Mesh(new THREE.CylinderGeometry(0.05, 0.06, 0.015, 24), M.walnutDark); base.position.y = 0.008; g.add(base);
  return g;
}

function candlesticks(M) {
  const g = new THREE.Group();
  [[-0.05, 0.22], [0.05, 0.17]].forEach(([x, h]) => {
    const prof = [[0, 0], [0.04, 0], [0.04, 0.01], [0.014, 0.03], [0.01, h * 0.6], [0.02, h * 0.62], [0.009, h * 0.66], [0.016, h], [0, h]];
    const s = new THREE.Mesh(new THREE.LatheGeometry(prof.map(([a, b]) => new THREE.Vector2(a, b)), 24), M.brass);
    s.position.x = x; s.castShadow = true; g.add(s);
    const candle = new THREE.Mesh(new THREE.CylinderGeometry(0.011, 0.011, 0.09, 12), new THREE.MeshStandardMaterial({ color: '#f1e8d6', roughness: 0.6 }));
    candle.position.set(x, h + 0.045, 0); g.add(candle);
  });
  return g;
}

function print(M, R) {
  const g = new THREE.Group();
  const c = canvas(256, 320), x = c.getContext('2d');
  x.fillStyle = '#f2e6cf'; x.fillRect(0, 0, 256, 320);
  x.globalCompositeOperation = 'multiply';
  const inks = Object.values(INKS);
  const a = inks[Math.floor(R() * 5)], b = inks[Math.floor(R() * 5)];
  // Two inks out of register: a sun over hills, or stacked books.
  if (R() < 0.5) {
    x.fillStyle = a; x.beginPath(); x.arc(128 + 6, 130, 64, 0, Math.PI * 2); x.fill();
    x.fillStyle = b; x.beginPath(); x.moveTo(0, 320); x.lineTo(0, 210); x.quadraticCurveTo(90, 150, 170, 220); x.quadraticCurveTo(220, 190, 256, 200); x.lineTo(256, 320); x.fill();
  } else {
    for (let i = 0; i < 6; i++) { x.fillStyle = i % 2 ? a : b; x.fillRect(48 + (R() - 0.5) * 30, 250 - i * 34, 160 - R() * 50, 28); }
  }
  x.globalCompositeOperation = 'source-over';
  for (let i = 0; i < 3000; i++) { x.fillStyle = `rgba(255,255,255,${R() * 0.25})`; x.fillRect(R() * 256, R() * 320, 1, 1); }
  const frame = new THREE.Mesh(new RoundedBoxGeometry(0.2, 0.25, 0.02, 2, 0.004), M.walnutDark);
  frame.position.set(0, 0.125, 0); frame.castShadow = true; g.add(frame);
  const art = new THREE.Mesh(new THREE.PlaneGeometry(0.16, 0.21), new THREE.MeshStandardMaterial({ map: tex(c, { repeat: [1, 1] }), roughness: 0.85 }));
  art.position.set(0, 0.125, 0.011); g.add(art);
  g.rotation.x = -0.12;
  return g;
}

function vase(M, R) {
  const prof = [[0, 0], [0.045, 0], [0.06, 0.04], [0.062, 0.1], [0.035, 0.17], [0.025, 0.2], [0.032, 0.22], [0, 0.22]];
  const v = new THREE.Mesh(new THREE.LatheGeometry(prof.map(([a, b]) => new THREE.Vector2(a, b)), 32), new THREE.MeshPhysicalMaterial({ color: [INKS.teal, INKS.blue, '#2b2b33', '#d9cbb3'][Math.floor(R() * 4)], roughness: 0.2, clearcoat: 1 }));
  v.castShadow = true;
  return v;
}

function clock(M) {
  const g = new THREE.Group();
  const body = new THREE.Mesh(new RoundedBoxGeometry(0.1, 0.13, 0.06, 3, 0.008), M.brass); body.position.y = 0.065; body.castShadow = true; g.add(body);
  const face = new THREE.Mesh(new THREE.CircleGeometry(0.032, 32), new THREE.MeshStandardMaterial({ color: '#f4ecdc', roughness: 0.4 })); face.position.set(0, 0.07, 0.031); g.add(face);
  const hand = new THREE.Mesh(new THREE.PlaneGeometry(0.003, 0.025), new THREE.MeshBasicMaterial({ color: '#111' })); hand.position.set(0, 0.078, 0.032); hand.rotation.z = -0.7; g.add(hand);
  const hand2 = new THREE.Mesh(new THREE.PlaneGeometry(0.003, 0.018), new THREE.MeshBasicMaterial({ color: '#111' })); hand2.position.set(0.004, 0.07, 0.0322); hand2.rotation.z = 1.9; g.add(hand2);
  const handle = new THREE.Mesh(new THREE.TorusGeometry(0.02, 0.003, 6, 20, Math.PI), M.brass); handle.position.y = 0.135; g.add(handle);
  return g;
}

/** Fills some of a case's empty bays with a thing or two, leaving others bare so it breathes. */
export function buildDecor(cs, free, M, seed) {
  const R = rng(seed);
  free.forEach(comp => {
    const r = R();
    if (r < 0.08) return; // left bare
    const tag = (o, kind) => { o.userData.kind = kind; return o; };
    const kinds = [
      () => tag(plant(M, R, comp.row >= 4 && R() < 0.7), 'plant'),
      () => tag(globe(M), 'globe'), () => candlesticks(M), () => print(M, R), () => vase(M, R), () => tag(clock(M), 'clock'), () => tag(plant(M, R, false), 'plant'),
    ];
    const items = R() < 0.35 ? 2 : 1;
    const w = comp.x1 - comp.x0;
    for (let i = 0; i < items; i++) {
      const obj = kinds[Math.floor(R() * kinds.length)]();
      const x = comp.x0 + w * (items === 1 ? 0.35 + R() * 0.3 : (i === 0 ? 0.25 : 0.72));
      obj.position.set(x, comp.y0, CASE.depth - 0.16 - R() * 0.06);
      obj.rotation.y += (R() - 0.5) * 0.6;
      // Too tall for the bay: shrink to fit.
      const box = new THREE.Box3().setFromObject(obj);
      const hgt = box.max.y - box.min.y, room = comp.y1 - comp.y0 - 0.03;
      if (hgt > room) obj.scale.setScalar(room / hgt);
      cs.group.add(obj);
      if (obj.userData.kind) (cs.decor = cs.decor || []).push(obj);
    }
  });
}
