// The reading room: an octagon 8.8 m across, six walls of walnut bookcases, a tall arched
// window, double doors, a coffered dome open to the sky, a round table under a banker's lamp, and
// a rug printed like a riso zine.
import * as THREE from 'three';
import { RoundedBoxGeometry } from 'three/examples/jsm/geometries/RoundedBoxGeometry.js';
import { mergeGeometries } from 'three/examples/jsm/utils/BufferGeometryUtils.js';
import * as T from './textures.js';

export const A = 4.4;                         // centre to wall
export const SIDE = 2 * A * Math.tan(Math.PI / 8);
export const WALL_H = 5.0;
export const CASE = { width: 3.2, depth: 0.4, height: 3.3, base: 0.12, board: 0.026, side: 0.04, upright: 0.03 };
export const ROWS = [0.62, 0.34, 0.33, 0.32, 0.32, 0.31, 0.31, 0.31]; // the cupboard, then shelf openings, bottom to top
export const CASE_WALLS = [1, 2, 3, 5, 6, 7];
export const WINDOW_WALL = 0, DOOR_WALL = 4;

export function wallDir(i) { const t = i * Math.PI / 4; return new THREE.Vector3(Math.sin(t), 0, -Math.cos(t)); }

/** A group at wall [i], local +z pointing into the room, +x along the wall (to the right seen from the middle). */
function wallGroup(i, inset = 0) {
  const g = new THREE.Group();
  const d = wallDir(i);
  g.position.copy(d.multiplyScalar(A - inset));
  g.rotation.y = -i * Math.PI / 4;
  return g;
}

export function buildRoom(scene, renderer) {
  const M = {};
  const aniso = Math.min(8, renderer.capabilities.getMaxAnisotropy());
  const walnut = T.wood({ base: '#3d2216', seed: 3, stretch: 9 });
  const walnutDark = T.wood({ base: '#2a160e', seed: 9, stretch: 12 });
  for (const t of [walnut.map, walnut.roughnessMap, walnutDark.map, walnutDark.roughnessMap]) t.anisotropy = aniso;
  M.walnut = new THREE.MeshStandardMaterial({ map: walnut.map, roughnessMap: walnut.roughnessMap, roughness: 0.62, metalness: 0, envMapIntensity: 0.8 });
  M.walnutDark = new THREE.MeshStandardMaterial({ map: walnutDark.map, roughnessMap: walnutDark.roughnessMap, roughness: 0.75, envMapIntensity: 0.5 });
  M.varnish = new THREE.MeshPhysicalMaterial({ map: walnut.map, roughness: 0.38, clearcoat: 0.6, clearcoatRoughness: 0.28, envMapIntensity: 1.0 });
  M.brass = new THREE.MeshStandardMaterial({ color: '#c99a45', metalness: 1, roughness: 0.32 });
  M.brassDark = new THREE.MeshStandardMaterial({ color: '#8a6526', metalness: 1, roughness: 0.45 });
  const pl = T.plaster({ base: '#4a2233' });
  M.plaster = new THREE.MeshStandardMaterial({ map: pl, roughness: 0.92 });
  M.ceiling = coffers();
  const pq = T.parquet();
  pq.map.anisotropy = aniso;
  M.floor = new THREE.MeshPhysicalMaterial({ map: pq.map, roughnessMap: pq.roughnessMap, roughness: 0.55, clearcoat: 0.35, clearcoatRoughness: 0.35, envMapIntensity: 0.9 });
  M.leather = new THREE.MeshStandardMaterial({ map: T.leather({ base: '#1d4636' }), roughness: 0.55 });
  M.velvet = new THREE.MeshPhysicalMaterial({ color: '#6e1a2a', roughness: 0.85, sheen: 1, sheenColor: new THREE.Color('#ff7d8a'), sheenRoughness: 0.45 });
  M.velvetTeal = new THREE.MeshPhysicalMaterial({ color: '#0f4f4a', roughness: 0.85, sheen: 1, sheenColor: new THREE.Color('#6ff2e2'), sheenRoughness: 0.5 });
  M.glassShade = new THREE.MeshPhysicalMaterial({ color: '#0f5a3a', roughness: 0.15, metalness: 0, clearcoat: 1, transmission: 0, emissive: '#1d6b45', emissiveIntensity: 0.25 });
  M.bulb = new THREE.MeshBasicMaterial({ color: new THREE.Color(1.0, 0.82, 0.55).multiplyScalar(6) });
  M.flame = new THREE.MeshBasicMaterial({ color: new THREE.Color(1.0, 0.66, 0.3).multiplyScalar(8) });
  M.porcelain = new THREE.MeshPhysicalMaterial({ color: '#f4efe6', roughness: 0.18, clearcoat: 1 });

  const room = new THREE.Group();
  scene.add(room);
  const pickables = { floor: [] };

  // ---- floor and rug ----
  const R = A / Math.cos(Math.PI / 8);
  const floorGeo = new THREE.CircleGeometry(R, 8, Math.PI / 8);
  floorGeo.rotateX(-Math.PI / 2);
  // UVs in metres / 3 so the parquet keeps its size.
  const uv = floorGeo.attributes.uv, pos = floorGeo.attributes.position;
  for (let i = 0; i < uv.count; i++) uv.setXY(i, pos.getX(i) / 1.7, pos.getZ(i) / 1.7);
  M.floor.map.repeat.set(1, 1); M.floor.roughnessMap.repeat.set(1, 1);
  const floor = new THREE.Mesh(floorGeo, M.floor);
  floor.receiveShadow = true;
  floor.name = 'floor';
  room.add(floor); pickables.floor.push(floor);

  const rugMat = new THREE.MeshStandardMaterial({ map: T.rug(), color: 0xcfc6bc, roughness: 1, transparent: true, alphaTest: 0.02 });
  rugMat.map.anisotropy = aniso;
  const rug = new THREE.Mesh(new THREE.CircleGeometry(2.35, 96), rugMat);
  rug.rotation.x = -Math.PI / 2; rug.position.y = 0.006; rug.receiveShadow = true; rug.name = 'floor';
  room.add(rug); pickables.floor.push(rug);

  let doorObj = null, windowHit = null;
  // ---- walls, pilasters, cornice ----
  for (let i = 0; i < 8; i++) {
    const g = wallGroup(i);
    room.add(g);
    if (i === WINDOW_WALL) { g.add(windowWall(M)); windowHit = new THREE.Mesh(new THREE.PlaneGeometry(2.1, 3.3), new THREE.MeshBasicMaterial({ transparent: true, opacity: 0, depthWrite: false })); windowHit.position.set(0, 0.62 + 1.75, -0.05); g.add(windowHit); }
    else {
      const wall = new THREE.Mesh(new THREE.PlaneGeometry(SIDE + 0.02, WALL_H), M.plaster);
      wall.position.y = WALL_H / 2; wall.receiveShadow = true;
      g.add(wall);
    }
    // Picture rail and cornice.
    const cor = new THREE.Mesh(new THREE.BoxGeometry(SIDE + 0.3, 0.22, 0.14), M.walnutDark);
    cor.position.set(0, WALL_H - 0.11, 0.07); g.add(cor);
    const cor2 = new THREE.Mesh(new THREE.BoxGeometry(SIDE + 0.32, 0.05, 0.2), M.brassDark);
    cor2.position.set(0, WALL_H - 0.24, 0.1); g.add(cor2);
    // Skirting.
    const sk = new THREE.Mesh(new THREE.BoxGeometry(SIDE, 0.16, 0.03), M.walnutDark);
    sk.position.set(0, 0.08, 0.015); g.add(sk);
    if (i === DOOR_WALL) { doorObj = doorWall(M); g.add(doorObj); }
    // Pilaster at this wall's right-hand corner.
    const corner = new THREE.Group();
    const a = i * Math.PI / 4 + Math.PI / 8;
    corner.position.set(Math.sin(a) * (R - 0.12), 0, -Math.cos(a) * (R - 0.12));
    corner.rotation.y = -a;
    const shaft = new THREE.Mesh(new THREE.BoxGeometry(0.34, WALL_H - 0.5, 0.3), M.walnut);
    shaft.position.y = (WALL_H - 0.5) / 2 + 0.02; shaft.castShadow = shaft.receiveShadow = true;
    corner.add(shaft);
    for (let k = 0; k < 6; k++) { // fluting
      const f = new THREE.Mesh(new THREE.BoxGeometry(0.022, WALL_H - 1.4, 0.012), M.walnutDark);
      f.position.set(-0.125 + k * 0.05, (WALL_H - 0.5) / 2 + 0.1, 0.152); corner.add(f);
    }
    const cap = new THREE.Mesh(new THREE.BoxGeometry(0.44, 0.16, 0.38), M.walnutDark);
    cap.position.y = WALL_H - 0.42; corner.add(cap);
    const capB = new THREE.Mesh(new THREE.BoxGeometry(0.4, 0.05, 0.34), M.brass);
    capB.position.y = WALL_H - 0.52; corner.add(capB);
    const foot = new THREE.Mesh(new THREE.BoxGeometry(0.42, 0.24, 0.36), M.walnutDark);
    foot.position.y = 0.12; corner.add(foot);
    room.add(corner);
  }

  // ---- dome with coffers, open to the sky at the top ----
  const domeR = R;
  const dome = new THREE.Mesh(new THREE.SphereGeometry(domeR, 8, 14, Math.PI / 8 + Math.PI / 2, Math.PI * 2, 0.2, Math.PI / 2 - 0.2), M.ceiling);
  dome.scale.set(1, 0.5, 1);
  dome.position.y = WALL_H;
  dome.material.side = THREE.BackSide;
  room.add(dome);
  // Oculus ring.
  const ringR = Math.sin(0.2) * domeR;
  const oc = new THREE.Mesh(new THREE.TorusGeometry(ringR, 0.07, 10, 48), M.brass);
  oc.rotation.x = Math.PI / 2; oc.position.y = WALL_H + Math.cos(0.2) * domeR * 0.5; room.add(oc);

  // ---- chandelier: a brass ring of candles on chains from the oculus ring ----
  const ch = new THREE.Group();
  ch.position.y = 3.55;
  const ringT = new THREE.Mesh(new THREE.TorusGeometry(0.62, 0.025, 10, 64), M.brass); ringT.rotation.x = Math.PI / 2; ch.add(ringT);
  const ringI = new THREE.Mesh(new THREE.TorusGeometry(0.3, 0.018, 8, 48), M.brass); ringI.rotation.x = Math.PI / 2; ringI.position.y = -0.18; ch.add(ringI);
  const hub = new THREE.Mesh(new THREE.SphereGeometry(0.07, 16, 12), M.brass); hub.position.y = -0.22; ch.add(hub);
  const finial = new THREE.Mesh(new THREE.ConeGeometry(0.05, 0.18, 12), M.brass); finial.rotation.x = Math.PI; finial.position.y = -0.36; ch.add(finial);
  const chainTop = oc.position.y - ch.position.y;
  for (let k = 0; k < 12; k++) {
    const a = k / 12 * Math.PI * 2;
    const x = Math.cos(a) * 0.62, z = Math.sin(a) * 0.62;
    const cup = new THREE.Mesh(new THREE.CylinderGeometry(0.03, 0.022, 0.03, 12), M.brass); cup.position.set(x, 0.03, z); ch.add(cup);
    const candle = new THREE.Mesh(new THREE.CylinderGeometry(0.014, 0.014, 0.11, 10), M.porcelain); candle.position.set(x, 0.1, z); ch.add(candle);
    const fl = new THREE.Mesh(new THREE.SphereGeometry(0.012, 8, 8), M.flame); fl.scale.y = 1.9; fl.position.set(x, 0.175, z); ch.add(fl);
    if (k % 3 === 0) {
      const len = Math.hypot(chainTop, 0.62 - ringR * 0.9);
      const chain = new THREE.Mesh(new THREE.CylinderGeometry(0.005, 0.005, len, 4), M.brassDark);
      chain.position.set(x * 0.8, chainTop / 2, z * 0.8);
      chain.lookAt(new THREE.Vector3(x * (ringR / 0.62) * 0.9, chainTop, z * (ringR / 0.62) * 0.9).add(ch.position).sub(new THREE.Vector3(0, ch.position.y, 0)));
      chain.rotateX(Math.PI / 2);
      ch.add(chain);
    }
  }
  room.add(ch);

  // ---- bookcases ----
  const cases = CASE_WALLS.map((w, idx) => {
    const g = wallGroup(w, 0.0);
    room.add(g);
    const parts = bookcase(M);
    g.add(parts.group);
    return { wall: w, index: idx, group: g, compartments: parts.compartments, cupboards: parts.cupboards, doors: parts.doors, light: parts.lightAnchor };
  });

  // A library ladder on the left-hand side case, hooked on a brass rail.
  const ladderCase = cases[1].group;
  const rail = new THREE.Mesh(new THREE.CylinderGeometry(0.014, 0.014, CASE.width - 0.1, 12), M.brass);
  rail.rotation.z = Math.PI / 2; rail.position.set(0, 2.95, CASE.depth + 0.07); ladderCase.add(rail);
  for (const x of [-1.5, 0, 1.5]) {
    const br = new THREE.Mesh(new THREE.CylinderGeometry(0.01, 0.01, 0.08, 8), M.brass);
    br.rotation.x = Math.PI / 2; br.position.set(x, 2.95, CASE.depth + 0.035); ladderCase.add(br);
  }
  const ladderObj = ladder(M, 0.55); ladderCase.add(ladderObj);

  // ---- the table, the lamp, the armchair ----
  const table = new THREE.Group(); room.add(table);
  const top = new THREE.Mesh(new THREE.CylinderGeometry(0.78, 0.78, 0.05, 72), M.varnish);
  top.position.y = 0.745; top.castShadow = top.receiveShadow = true; table.add(top);
  const inlay = new THREE.Mesh(new THREE.CylinderGeometry(0.66, 0.66, 0.004, 72), M.leather);
  inlay.position.y = 0.771; inlay.receiveShadow = true; table.add(inlay);
  const inlayEdge = new THREE.Mesh(new THREE.TorusGeometry(0.665, 0.004, 6, 96), M.brass);
  inlayEdge.rotation.x = Math.PI / 2; inlayEdge.position.y = 0.772; table.add(inlayEdge);
  const apron = new THREE.Mesh(new THREE.CylinderGeometry(0.74, 0.72, 0.09, 72, 1, true), M.walnutDark);
  apron.position.y = 0.675; table.add(apron);
  const ped = new THREE.Mesh(new THREE.LatheGeometry([[0.06, 0.63], [0.09, 0.6], [0.07, 0.45], [0.11, 0.32], [0.085, 0.24], [0.12, 0.17], [0.1, 0.12], [0.0, 0.12]].map(([x, y]) => new THREE.Vector2(x, y)), 40), M.varnish);
  ped.castShadow = true; table.add(ped);
  // Four carved feet sweeping down and out from the pedestal, each ending in a scrolled toe
  // with a small brass cap.
  const foot = new THREE.Shape();
  foot.moveTo(0.06, 0.2);
  foot.bezierCurveTo(0.12, 0.17, 0.14, 0.1, 0.3, 0.07);
  foot.bezierCurveTo(0.4, 0.055, 0.46, 0.05, 0.5, 0.03);
  foot.bezierCurveTo(0.53, 0.015, 0.53, 0.0, 0.5, 0.0);
  foot.lineTo(0.43, 0.0);
  foot.bezierCurveTo(0.36, 0.012, 0.25, 0.02, 0.16, 0.035);
  foot.bezierCurveTo(0.1, 0.045, 0.06, 0.06, 0.04, 0.1);
  foot.lineTo(0.04, 0.2);
  const footGeo = new THREE.ExtrudeGeometry(foot, { depth: 0.07, bevelEnabled: true, bevelThickness: 0.012, bevelSize: 0.01, bevelSegments: 3, curveSegments: 18 });
  footGeo.translate(0, 0, -0.035);
  // A turned collar where the feet join the pedestal.
  const collar = new THREE.Mesh(new THREE.CylinderGeometry(0.085, 0.125, 0.22, 40, 1, true), M.varnish);
  collar.position.y = 0.21; collar.castShadow = true; table.add(collar);
  const collarRing = new THREE.Mesh(new THREE.TorusGeometry(0.122, 0.012, 10, 40), M.varnish);
  collarRing.rotation.x = Math.PI / 2; collarRing.position.y = 0.13; table.add(collarRing);
  for (let k = 0; k < 4; k++) {
    const a = k * Math.PI / 2 + Math.PI / 4;
    const leg = new THREE.Mesh(footGeo, M.varnish);
    leg.rotation.y = -a; leg.castShadow = true; table.add(leg);
    const cap = new THREE.Mesh(new THREE.CylinderGeometry(0.03, 0.034, 0.022, 16), M.brass);
    cap.position.set(Math.cos(a) * 0.475, 0.011, Math.sin(a) * 0.475); table.add(cap);
  }
  const tableParts = table.children.slice();
  const lamp = bankersLamp(M);
  lamp.group.position.set(-0.32, 0.772, -0.22); lamp.group.rotation.y = 0.5;
  table.add(lamp.group);
  const cup = teacup(M); cup.position.set(0.42, 0.772, -0.18); table.add(cup);

  const chair = armchair(M);
  chair.position.set(0.25, 0, -1.45); chair.rotation.y = -0.18; room.add(chair);

  return { room, M, cases, pickables, lamp, chandelier: ch, table, tableParts, R, chair, door: doorObj, ladder: ladderObj, windowHit };
}

// ---- pieces ----

function coffers() {
  const c = T.canvas(1024, 512), g = c.getContext('2d');
  g.fillStyle = '#2b1420'; g.fillRect(0, 0, 1024, 512);
  const cols = 32, rows = 7;
  const cw = 1024 / cols, rh = 512 / rows;
  for (let y = 0; y < rows; y++) for (let x = 0; x < cols; x++) {
    const px = x * cw, py = y * rh, m = 5;
    g.fillStyle = '#1f0d17'; g.fillRect(px + m, py + m, cw - 2 * m, rh - 2 * m);
    const grd = g.createLinearGradient(px, py, px, py + rh);
    grd.addColorStop(0, 'rgba(0,0,0,0.45)'); grd.addColorStop(0.5, 'rgba(0,0,0,0)'); grd.addColorStop(1, 'rgba(255,220,180,0.06)');
    g.fillStyle = grd; g.fillRect(px + m, py + m, cw - 2 * m, rh - 2 * m);
    g.strokeStyle = '#b58a3e'; g.lineWidth = 1.5; g.strokeRect(px + m + 3, py + m + 3, cw - 2 * m - 6, rh - 2 * m - 6);
    // A small gilt rosette in each coffer.
    g.fillStyle = '#c49a4a'; g.beginPath(); g.arc(px + cw / 2, py + rh / 2, Math.min(cw, rh) * 0.12, 0, Math.PI * 2); g.fill();
  }
  const t = T.tex(c);
  t.wrapS = THREE.RepeatWrapping; t.wrapT = THREE.ClampToEdgeWrapping;
  return new THREE.MeshStandardMaterial({ map: t, roughness: 0.75, metalness: 0.1, envMapIntensity: 0.6 });
}

/** The window wall: plaster with an arched opening, a deep reveal, mullions, a window seat. */
function windowWall(M) {
  const g = new THREE.Group();
  const w = 2.1, sill = 0.62, spring = 3.2, top = spring + w / 2;
  const shape = new THREE.Shape();
  shape.moveTo(-SIDE / 2 - 0.01, 0); shape.lineTo(SIDE / 2 + 0.01, 0); shape.lineTo(SIDE / 2 + 0.01, WALL_H); shape.lineTo(-SIDE / 2 - 0.01, WALL_H); shape.lineTo(-SIDE / 2 - 0.01, 0);
  const hole = new THREE.Path();
  hole.moveTo(-w / 2, sill); hole.lineTo(w / 2, sill); hole.lineTo(w / 2, spring); hole.absarc(0, spring, w / 2, 0, Math.PI, false); hole.lineTo(-w / 2, sill);
  shape.holes.push(hole);
  const geo = new THREE.ShapeGeometry(shape, 24);
  const uv = geo.attributes.uv; for (let i = 0; i < uv.count; i++) uv.setXY(i, uv.getX(i) / 3, uv.getY(i) / 3);
  const wall = new THREE.Mesh(geo, M.plaster); wall.receiveShadow = true; g.add(wall);
  // Reveal: the wall's thickness round the opening.
  const depth = 0.45;
  const revealPts = [];
  for (let k = 0; k <= 24; k++) { const a = Math.PI * k / 24; revealPts.push([Math.cos(a) * w / 2, spring + Math.sin(a) * w / 2]); }
  const outline = [[w / 2, sill], ...revealPts, [-w / 2, sill]];
  for (let k = 0; k < outline.length - 1; k++) {
    const [x0, y0] = outline[k], [x1, y1] = outline[k + 1];
    const len = Math.hypot(x1 - x0, y1 - y0);
    const seg = new THREE.Mesh(new THREE.PlaneGeometry(len, depth), M.plaster);
    seg.position.set((x0 + x1) / 2, (y0 + y1) / 2, -depth / 2);
    seg.rotation.z = Math.atan2(y1 - y0, x1 - x0);
    seg.rotateX(-Math.PI / 2);
    seg.receiveShadow = true;
    g.add(seg);
  }
  // Frame and mullions (they cast the window's shadow pattern on the floor).
  const frameMat = M.walnutDark;
  const bar = (x, y, bw, bh, z = -depth + 0.02) => { const m = new THREE.Mesh(new THREE.BoxGeometry(bw, bh, 0.06), frameMat); m.position.set(x, y, z); m.castShadow = true; g.add(m); return m; };
  bar(0, (sill + top) / 2, 0.06, top - sill - 0.05);
  for (const y of [1.45, 2.3, spring]) bar(0, y, w, 0.05);
  for (const x of [-w / 4, w / 4]) bar(x, (sill + spring) / 2, 0.04, spring - sill);
  // Arched head's radiating bars.
  for (let k = 1; k < 6; k++) {
    const a = Math.PI * k / 6;
    const m = new THREE.Mesh(new THREE.BoxGeometry(0.035, w / 2, 0.05), frameMat);
    m.position.set(Math.cos(a) * w / 4, spring + Math.sin(a) * w / 4, -depth + 0.02); m.rotation.z = a - Math.PI / 2; m.castShadow = true; g.add(m);
  }
  const arcBar = new THREE.Mesh(new THREE.TorusGeometry(w / 2 - 0.03, 0.03, 8, 48, Math.PI), frameMat);
  arcBar.position.set(0, spring, -depth + 0.02); g.add(arcBar);
  const glass = new THREE.Mesh(new THREE.PlaneGeometry(w, top - sill), new THREE.MeshPhysicalMaterial({ color: '#cfe3ff', roughness: 0.05, transparent: true, opacity: 0.08, metalness: 0, envMapIntensity: 1.5 }));
  glass.position.set(0, (sill + top) / 2, -depth + 0.015); g.add(glass);
  // Window seat with cushions.
  const seat = new THREE.Mesh(new THREE.BoxGeometry(w + 0.5, sill, 0.62), M.walnut);
  seat.position.set(0, sill / 2, 0.08); seat.castShadow = seat.receiveShadow = true; g.add(seat);
  const cushion = new THREE.Mesh(new RoundedBoxGeometry(w + 0.36, 0.12, 0.56, 4, 0.05), M.velvetTeal);
  cushion.position.set(0, sill + 0.06, 0.06); cushion.castShadow = cushion.receiveShadow = true; g.add(cushion);
  const inks = [T.INKS.pink, T.INKS.amber, T.INKS.blue];
  inks.forEach((ink, k) => {
    const pil = new THREE.Mesh(new RoundedBoxGeometry(0.42, 0.36, 0.13, 5, 0.06), new THREE.MeshPhysicalMaterial({ color: ink, roughness: 0.8, sheen: 0.7, sheenColor: new THREE.Color('#ffffff') }));
    pil.position.set(-0.8 + k * 0.62 + (k === 1 ? 0.05 : 0), sill + 0.3, -0.12 + (k === 1 ? 0.04 : 0)); pil.rotation.set(-0.25, (k - 1) * 0.3, (k - 1) * 0.12);
    pil.castShadow = true; g.add(pil);
  });
  return g;
}

function doorWall(M) {
  const g = new THREE.Group();
  const w = 1.7, h = 2.7;
  const surround = new THREE.Mesh(new THREE.BoxGeometry(w + 0.36, h + 0.3, 0.06), M.walnutDark);
  surround.position.set(0, (h + 0.3) / 2, 0.03); g.add(surround);
  for (const s of [-1, 1]) {
    const leaf = new THREE.Group(); leaf.position.set(s * w / 4, h / 2, 0.065);
    const panel = new THREE.Mesh(new THREE.BoxGeometry(w / 2 - 0.02, h, 0.05), M.walnut); leaf.add(panel);
    for (const [y, ph] of [[0.62, 0.9], [-0.52, 1.1]]) {
      const raised = new THREE.Mesh(new RoundedBoxGeometry(w / 2 - 0.22, ph, 0.03, 2, 0.01), M.varnish);
      raised.position.set(0, y - 0.05, 0.03); leaf.add(raised);
    }
    const handle = new THREE.Mesh(new THREE.SphereGeometry(0.035, 16, 12), M.brass);
    handle.position.set(-s * (w / 4 - 0.1), -0.1, 0.07); leaf.add(handle);
    g.add(leaf);
  }
  const transom = new THREE.Mesh(new THREE.CylinderGeometry(w / 2, w / 2, 0.06, 48, 1, false, -Math.PI / 2, Math.PI), M.walnutDark);
  transom.rotation.x = Math.PI / 2; transom.position.set(0, h + 0.3, 0.03); g.add(transom);
  const sign = new THREE.Mesh(new THREE.PlaneGeometry(1.1, 0.2), new THREE.MeshStandardMaterial({ map: T.plaque('Reading room', { w: 640, h: 116 }), metalness: 0.8, roughness: 0.35 }));
  sign.position.set(0, h + 0.75, 0.07); g.add(sign);
  return g;
}

/** A walnut bookcase: back, sides, two uprights (three bays), shelves, plinth and cornice. */
function bookcase(M) {
  const g = new THREE.Group();
  const { width: W, depth: D, base, board, side, upright } = CASE;
  const geos = { walnut: [], dark: [] };
  const box = (w, h, d, x, y, z, mat = 'walnut') => { const b = new THREE.BoxGeometry(w, h, d); b.translate(x, y, z); geos[mat].push(b); };
  let y = base;
  box(W, base, D + 0.03, 0, base / 2, D / 2 + 0.015, 'dark');          // plinth
  const heights = [];
  for (const h of ROWS) heights.push(h);
  const total = base + ROWS.reduce((a, b) => a + b, 0) + board * (ROWS.length + 1);
  box(W, total - base, 0.018, 0, base + (total - base) / 2, 0.012, 'dark'); // back
  box(side, total + 0.08, D, -W / 2 + side / 2, (total + 0.08) / 2, D / 2);
  box(side, total + 0.08, D, W / 2 - side / 2, (total + 0.08) / 2, D / 2);
  const inner = W - 2 * side;
  const bayW = (inner - 2 * upright) / 3;
  const compartments = [];
  for (let r = 0; r <= ROWS.length; r++) {
    box(inner, board, D - 0.02, 0, y + board / 2, D / 2);
    // Board front lip, a touch proud.
    box(inner, board + 0.012, 0.02, 0, y + board / 2, D - 0.0);
    y += board;
    if (r < ROWS.length) {
      for (let c = 0; c < 3; c++) {
        const x0 = -inner / 2 + c * (bayW + upright);
        compartments.push({ row: r, col: c, x0, x1: x0 + bayW, y0: y, y1: y + ROWS[r], depth: D - 0.03 });
      }
      y += ROWS[r];
    }
  }
  // The bottom row is cupboards, as in a real library: panelled doors with brass knobs, each on
  // its hinge so it can be opened (what you've set aside is kept in them).
  const doors = [];
  const doorMat = M.walnut, panelMat = M.walnutDark;
  for (const q of compartments.filter(q => q.row === 0)) {
    const dw = (q.x1 - q.x0) / 2, dh = q.y1 - q.y0 - 0.006;
    q.doors = [];
    for (let k = 0; k < 2; k++) {
      // Hinged at its outer edge: the left door on the left, the right one on the right.
      const hinge = new THREE.Group();
      const hx = k === 0 ? q.x0 + 0.003 : q.x1 - 0.003;
      hinge.position.set(hx, (q.y0 + q.y1) / 2, D - 0.006);
      const dir = k === 0 ? 1 : -1;
      const leaf = new THREE.Mesh(new THREE.BoxGeometry(dw - 0.006, dh, 0.018), doorMat); leaf.position.x = dir * (dw / 2 - 0.003);
      const panel = new THREE.Mesh(new THREE.BoxGeometry(dw - 0.08, dh - 0.084, 0.008), panelMat); panel.position.set(dir * (dw / 2 - 0.003), 0, 0.012);
      const knob = new THREE.Mesh(new THREE.SphereGeometry(0.012, 12, 10), M.brass); knob.position.set(dir * (dw - 0.04), 0.03, 0.022);
      for (const m of [leaf, panel]) { m.castShadow = true; m.receiveShadow = true; }
      hinge.add(leaf, panel, knob);
      hinge.userData.door = { dir, open: 0, to: 0 };
      g.add(hinge);
      doors.push(hinge); q.doors.push(hinge);
    }
    q.cupboard = true;
  }
  for (let c = 1; c < 3; c++) box(upright, total - base, D - 0.01, -inner / 2 + c * bayW + (c - 0.5) * upright, base + (total - base) / 2, D / 2 + 0.005);
  // Cornice.
  box(W + 0.12, 0.09, D + 0.08, 0, total + 0.045, D / 2 + 0.02, 'dark');
  box(W + 0.18, 0.05, D + 0.12, 0, total + 0.115, D / 2 + 0.03);
  const walnut = new THREE.Mesh(mergeGeometries(geos.walnut), M.walnut);
  const dark = new THREE.Mesh(mergeGeometries(geos.dark), M.walnutDark);
  for (const m of [walnut, dark]) { m.castShadow = true; m.receiveShadow = true; g.add(m); }
  // Picture light: brass bar under the cornice, a warm emissive slit.
  const lightBar = new THREE.Mesh(new THREE.CylinderGeometry(0.035, 0.035, W * 0.8, 16, 1, false, 0, Math.PI), M.brass);
  lightBar.rotation.z = Math.PI / 2; lightBar.rotation.x = -0.9; lightBar.position.set(0, total + 0.05, D + 0.2);
  g.add(lightBar);
  const slit = new THREE.Mesh(new THREE.BoxGeometry(W * 0.78, 0.004, 0.012), new THREE.MeshBasicMaterial({ color: new THREE.Color(1, 0.8, 0.55).multiplyScalar(1.15) }));
  slit.position.set(0, total + 0.025, D + 0.22); g.add(slit);
  for (const x of [-W * 0.3, W * 0.3]) {
    const arm = new THREE.Mesh(new THREE.CylinderGeometry(0.008, 0.008, 0.24, 8), M.brass);
    arm.rotation.x = Math.PI / 2 - 0.35; arm.position.set(x, total + 0.09, D + 0.1); g.add(arm);
  }
  return { group: g, compartments: compartments.filter(q => !q.cupboard), cupboards: compartments.filter(q => q.cupboard), doors, lightAnchor: new THREE.Vector3(0, total + 0.02, D + 0.24) };
}

function ladder(M, x) {
  const g = new THREE.Group();
  const len = 3.15, ang = 0.2, w = 0.46;
  const wood = M.varnish;
  for (const s of [-1, 1]) {
    const rail = new THREE.Mesh(new RoundedBoxGeometry(0.045, len, 0.07, 2, 0.012), wood);
    rail.position.set(x + s * w / 2, len / 2, 0); rail.castShadow = true; g.add(rail);
  }
  for (let k = 0; k < 11; k++) {
    const rung = new THREE.Mesh(new THREE.CylinderGeometry(0.016, 0.016, w, 10), wood);
    rung.rotation.z = Math.PI / 2; rung.position.set(x, 0.28 + k * 0.27, 0); rung.castShadow = true; g.add(rung);
  }
  for (const s of [-1, 1]) {
    const hook = new THREE.Mesh(new THREE.TorusGeometry(0.03, 0.007, 8, 16, Math.PI), M.brass);
    hook.position.set(x + s * w / 2, len + 0.01, -0.02); hook.rotation.y = Math.PI / 2; g.add(hook);
    const wheel = new THREE.Mesh(new THREE.CylinderGeometry(0.03, 0.03, 0.02, 16), M.brass);
    wheel.rotation.z = Math.PI / 2; wheel.position.set(x + s * w / 2, 0.03, 0); g.add(wheel);
  }
  // Leaning out from the rail: rotate about the top.
  g.position.set(0, 2.95 - len * Math.cos(ang) - 0.01, CASE.depth + 0.07 + 0.0);
  const pivot = new THREE.Group(); pivot.add(g);
  g.position.set(0, -len, 0);
  pivot.position.set(0, 2.97, CASE.depth + 0.07);
  pivot.rotation.x = -ang;
  return pivot;
}

function bankersLamp(M) {
  const g = new THREE.Group();
  const base = new THREE.Mesh(new THREE.LatheGeometry([[0, 0], [0.11, 0], [0.12, 0.012], [0.1, 0.028], [0.03, 0.04], [0, 0.04]].map(([x, y]) => new THREE.Vector2(x, y)), 40), M.brass);
  base.scale.z = 0.7; base.castShadow = true; g.add(base);
  const stem = new THREE.Mesh(new THREE.CylinderGeometry(0.011, 0.011, 0.34, 12), M.brass); stem.position.y = 0.2; g.add(stem);
  const arm = new THREE.Mesh(new THREE.CylinderGeometry(0.009, 0.009, 0.1, 10), M.brass); arm.rotation.x = Math.PI / 2; arm.position.set(0, 0.36, 0.05); g.add(arm);
  // The green glass shade: the top half of a cylinder lying along x; lit from inside.
  const shadeGeo = new THREE.CylinderGeometry(0.075, 0.075, 0.36, 40, 1, true, 0, Math.PI); shadeGeo.rotateZ(Math.PI / 2);
  const shade = new THREE.Mesh(shadeGeo, M.glassShade);
  shade.material.side = THREE.FrontSide;
  shade.position.set(0, 0.38, 0.1); shade.castShadow = true; g.add(shade);
  const innerGeo = new THREE.CylinderGeometry(0.073, 0.073, 0.355, 40, 1, true, 0, Math.PI); innerGeo.rotateZ(Math.PI / 2);
  const inside = new THREE.Mesh(innerGeo, new THREE.MeshBasicMaterial({ color: new THREE.Color(1, 0.92, 0.75).multiplyScalar(1.4), side: THREE.BackSide }));
  inside.position.copy(shade.position); g.add(inside);
  const bulb = new THREE.Mesh(new THREE.CylinderGeometry(0.011, 0.011, 0.26, 10), M.bulb); bulb.rotation.z = Math.PI / 2; bulb.position.set(0, 0.37, 0.1); g.add(bulb);
  for (const x of [-0.18, 0.18]) {
    const capGeo = new THREE.CircleGeometry(0.076, 24, 0, Math.PI); capGeo.rotateY(Math.PI / 2);
    const cap = new THREE.Mesh(capGeo, M.brass); cap.material.side = THREE.DoubleSide; cap.position.set(x, 0.38, 0.1); g.add(cap);
  }
  const rim = new THREE.Mesh(new THREE.BoxGeometry(0.37, 0.006, 0.006), M.brass);
  for (const z of [-0.075, 0.075]) { const r = rim.clone(); r.position.set(0, 0.38, 0.1 + z); g.add(r); }
  const chainPull = new THREE.Mesh(new THREE.SphereGeometry(0.008, 8, 8), M.brass); chainPull.position.set(0.05, 0.3, 0.15); g.add(chainPull);
  const lightPos = new THREE.Vector3(0, 0.34, 0.1);
  return { group: g, lightPos };
}

function teacup(M) {
  const g = new THREE.Group();
  const saucer = new THREE.Mesh(new THREE.LatheGeometry([[0, 0.002], [0.07, 0.004], [0.075, 0.012], [0.0, 0.008]].map(([x, y]) => new THREE.Vector2(x, y)), 32), M.porcelain); g.add(saucer);
  const cup = new THREE.Mesh(new THREE.LatheGeometry([[0, 0.012], [0.03, 0.013], [0.042, 0.04], [0.046, 0.072], [0.043, 0.072], [0.039, 0.042], [0.028, 0.018], [0, 0.017]].map(([x, y]) => new THREE.Vector2(x, y)), 32), M.porcelain);
  cup.castShadow = true; g.add(cup);
  const tea = new THREE.Mesh(new THREE.CircleGeometry(0.041, 24), new THREE.MeshPhysicalMaterial({ color: '#4a220c', roughness: 0.05, clearcoat: 1 }));
  tea.rotation.x = -Math.PI / 2; tea.position.y = 0.062; g.add(tea);
  const handle = new THREE.Mesh(new THREE.TorusGeometry(0.018, 0.005, 8, 16), M.porcelain); handle.position.set(0.05, 0.048, 0); g.add(handle);
  const rim = new THREE.Mesh(new THREE.TorusGeometry(0.0445, 0.0015, 6, 40), M.brass); rim.rotation.x = Math.PI / 2; rim.position.y = 0.072; g.add(rim);
  return g;
}

function armchair(M) {
  const g = new THREE.Group();
  const v = M.velvet;
  const part = (w, h, d, x, y, z, r = 0.05, rx = 0) => { const m = new THREE.Mesh(new RoundedBoxGeometry(w, h, d, 5, r), v); m.position.set(x, y, z); m.rotation.x = rx; m.castShadow = m.receiveShadow = true; g.add(m); return m; };
  part(0.82, 0.18, 0.78, 0, 0.32, 0, 0.06);          // seat base
  part(0.66, 0.12, 0.66, 0, 0.45, 0.04, 0.06);       // cushion
  part(0.82, 0.62, 0.18, 0, 0.66, -0.36, 0.08, -0.12); // back
  part(0.16, 0.34, 0.8, -0.41, 0.52, 0, 0.07);       // arms
  part(0.16, 0.34, 0.8, 0.41, 0.52, 0, 0.07);
  for (const [x, z] of [[-0.34, -0.32], [0.34, -0.32], [-0.34, 0.32], [0.34, 0.32]]) {
    const leg = new THREE.Mesh(new THREE.CylinderGeometry(0.025, 0.018, 0.24, 12), M.walnutDark);
    leg.position.set(x, 0.12, z); g.add(leg);
  }
  // Brass nail-heads along the arm fronts.
  for (const s of [-1, 1]) for (let k = 0; k < 8; k++) {
    const nail = new THREE.Mesh(new THREE.SphereGeometry(0.008, 8, 6), M.brass);
    nail.position.set(s * 0.41 + s * 0.0, 0.38 + k * 0.035, 0.405); g.add(nail);
  }
  return g;
}
