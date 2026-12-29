// The shell: floor, four walls with the door and windows cut into them, skirting, ceiling, the
// window frames in their style, the view outside, and the light (sun through the window, lamps).
import * as THREE from 'three';
import { RoundedBoxGeometry } from 'three/examples/jsm/geometries/RoundedBoxGeometry.js';
import { cel, flat, PAL } from './toon.js';
import { floorTexture, viewTexture } from './textures.js';
import { moulding } from './shapes.js';
import { WALLS, wallFrame, openings, onWall } from './layout.js';

const T = 0.14; // wall thickness

function box(w, h, d, mat, x = 0, y = 0, z = 0, round = 0) {
  const g = round > 0 ? new RoundedBoxGeometry(w, h, d, 2, Math.min(round, w / 2 - 1e-4, h / 2 - 1e-4, d / 2 - 1e-4)) : new THREE.BoxGeometry(w, h, d);
  const m = new THREE.Mesh(g, mat); m.position.set(x, y, z); m.castShadow = true; m.receiveShadow = true; return m;
}

export class Room {
  constructor(scene) {
    this.scene = scene;
    this.group = new THREE.Group(); scene.add(this.group);
    this.walls = {}; // wall -> group (hidden in the dollhouse view when facing the camera)
    this.lights = new THREE.Group(); scene.add(this.lights);
    this.colliders = [];
  }

  dispose() {
    this.group.traverse((o) => { if (o.geometry) o.geometry.dispose(); });
    this.group.clear();
  }

  build(layout, tod) {
    this.dispose();
    this.tod = tod;
    this.layout = layout;
    const { w, d, h } = layout.room;
    this.colliders = [];
    // Floor.
    const ft = floorTexture(layout.room.floor || 'oak'); ft.repeat.set(w, d); ft.wrapS = ft.wrapT = THREE.RepeatWrapping;
    const floor = new THREE.Mesh(new THREE.PlaneGeometry(w, d), cel(0xffffff, { map: ft, hatch: 0.35 }));
    floor.rotation.x = -Math.PI / 2; floor.receiveShadow = true; floor.userData.kind = 'floor'; floor.userData.inkId = 0.011;
    this.group.add(floor); this.floor = floor;
    // Ceiling, with a cove.
    const ceil = new THREE.Mesh(new THREE.PlaneGeometry(w, d), cel(PAL.ceiling, { hatch: 0.2 }));
    ceil.rotation.x = Math.PI / 2; ceil.position.y = h; ceil.userData.kind = 'ceiling'; ceil.userData.inkId = 0.013;
    this.group.add(ceil); this.ceiling = ceil;
    for (const wall of WALLS) this.buildWall(layout, wall);
    this.buildView(layout, tod);
    this.buildLights(layout, tod);
  }

  buildWall(layout, wall) {
    const { h } = layout.room;
    const f = wallFrame(layout.room, wall);
    const g = new THREE.Group(); g.userData.wall = wall;
    const color = layout.room.accentWall === wall ? (layout.room.accentColor ?? layout.room.wallColor) : layout.room.wallColor;
    const wm = cel(color, { hatch: 0.3 });
    const ops = openings(layout, wall);
    // Wall pieces between and around openings: [a, b, y0, y1] along the wall.
    const pieces = [];
    let cur = 0;
    for (const o of ops) {
      const a = Math.max(0, o.a), b = Math.min(f.len, o.b);
      if (a > cur) pieces.push([cur, a, 0, h]);
      if (o.y0 > 0) pieces.push([a, b, 0, o.y0]);
      if (o.y1 < h) pieces.push([a, b, o.y1, h]);
      cur = Math.max(cur, b);
    }
    if (cur < f.len) pieces.push([cur, f.len, 0, h]);
    const yaw = Math.atan2(f.nx, f.nz);
    for (const [a, b, y0, y1] of pieces) {
      if (b - a < 0.002 || y1 - y0 < 0.002) continue;
      // Extend the wall's ends by the thickness so corners close.
      const ea = a === 0 ? -T : a, eb = b === f.len ? f.len + T : b;
      const mid = (ea + eb) / 2;
      const m = box(eb - ea, y1 - y0, T, wm);
      m.position.set(f.ax + f.dx * mid - f.nx * T / 2, (y0 + y1) / 2, f.az + f.dz * mid - f.nz * T / 2);
      m.rotation.y = yaw; m.userData.kind = 'wall'; m.userData.wall = wall; m.userData.inkId = 0.02 + WALLS.indexOf(wall) * 0.01;
      g.add(m);
    }
    // Skirting board (not across the door).
    const sk = cel(PAL.skirting, { hatch: 0.2 });
    let s0 = 0;
    const doorOp = ops.find((o) => o.kind === 'door' || (o.kind === 'window' && o.y0 === 0));
    const runs = doorOp ? [[0, doorOp.a], [doorOp.b, f.len]] : [[0, f.len]];
    for (const [a, b] of runs) {
      if (b - a < 0.01) continue;
      // Skirting with a rounded top edge (an ogee-ish profile).
      const m = new THREE.Mesh(moulding(b - a, [[0, 0], [0.016, 0], [0.016, 0.07], [0.012, 0.085], [0.006, 0.095], [0, 0.1]]), sk); m.castShadow = true; m.receiveShadow = true;
      const mid = (a + b) / 2;
      m.position.set(f.ax + f.dx * mid, 0, f.az + f.dz * mid); m.rotation.y = yaw;
      g.add(m);
    }
    // Cornice.
    // Cornice: a cove with two steps, where wall meets ceiling.
    const prof = [[0, h], [0, h - 0.09], [0.012, h - 0.085], [0.016, h - 0.07], [0.03, h - 0.045], [0.05, h - 0.02], [0.062, h - 0.012], [0.066, h]];
    const cor = new THREE.Mesh(moulding(f.len + T * 0.0, prof), sk); const mid = f.len / 2;
    cor.position.set(f.ax + f.dx * mid, 0, f.az + f.dz * mid); cor.rotation.y = yaw; cor.receiveShadow = true;
    g.add(cor);
    // Openings: jambs, frames.
    for (const o of ops) {
      if (o.kind === 'door') this.buildDoor(g, layout, f, o, yaw);
      else this.buildWindow(g, layout, f, o, yaw);
    }
    this.group.add(g);
    this.walls[wall] = g;
  }

  /** A reveal (the wall's thickness inside an opening). */
  reveal(g, f, o, yaw, mat) {
    const len = o.b - o.a, hgt = o.y1 - o.y0, mid = (o.a + o.b) / 2;
    const put = (m, along, y, depth = -T / 2) => { m.position.set(f.ax + f.dx * along + f.nx * depth, y, f.az + f.dz * along + f.nz * depth); m.rotation.y = yaw; g.add(m); };
    put(box(0.02, hgt, T, mat), o.a + 0.01, (o.y0 + o.y1) / 2);
    put(box(0.02, hgt, T, mat), o.b - 0.01, (o.y0 + o.y1) / 2);
    put(box(len, 0.02, T, mat), mid, o.y1 - 0.01);
    if (o.y0 > 0) put(box(len, 0.02, T, mat), mid, o.y0 + 0.01);
    return put;
  }

  buildDoor(g, layout, f, o, yaw) {
    const d = layout.door;
    const frame = cel(PAL.skirting, { hatch: 0.25 });
    const put = this.reveal(g, f, o, yaw, frame);
    const mid = (o.a + o.b) / 2;
    // Architrave round the door.
    put(box(0.07, o.y1, 0.025, frame), o.a - 0.035, o.y1 / 2, 0.012);
    put(box(0.07, o.y1, 0.025, frame), o.b + 0.035, o.y1 / 2, 0.012);
    put(box(o.b - o.a + 0.14, 0.07, 0.025, frame), mid, o.y1 + 0.035, 0.012);
    // The door, shut, with two panels and a brass knob.
    const leaf = new THREE.Group();
    const dm = cel(d.color ?? 0xf7f1e4, { hatch: 0.3 });
    const W = o.b - o.a - 0.02, H = o.y1 - 0.01;
    leaf.add(box(W, H, 0.04, dm, 0, H / 2, 0));
    const pm = cel(new THREE.Color(d.color ?? 0xf7f1e4).multiplyScalar(0.93), { hatch: 0.3 });
    for (const [cy, ph] of [[H * 0.72, H * 0.38], [H * 0.27, H * 0.38]]) {
      leaf.add(box(W * 0.68, ph, 0.01, pm, 0, cy, 0.022, 0.004));
      // A bead round each panel.
      const pw = W * 0.68 + 0.02, pr = 0.006;
      for (const [x, y, len, rot] of [[0, cy + ph / 2 + 0.01, pw, 0], [0, cy - ph / 2 - 0.01, pw, 0], [-pw / 2, cy, ph + 0.02, Math.PI / 2], [pw / 2, cy, ph + 0.02, Math.PI / 2]]) {
        const bead = new THREE.Mesh(new THREE.CylinderGeometry(pr, pr, len, 10), dm); bead.rotation.z = Math.PI / 2 + rot; bead.position.set(x, y, 0.024); leaf.add(bead);
      }
    }
    const knob = new THREE.Mesh(new THREE.SphereGeometry(0.028, 24, 16), cel(PAL.ochre, { rim: 0.8 }));
    const rose = new THREE.Mesh(new THREE.CylinderGeometry(0.03, 0.032, 0.008, 24), cel(PAL.ochre, { rim: 0.8 })); rose.rotation.x = Math.PI / 2;
    rose.position.set((d.hinge === 'left' ? 1 : -1) * (W / 2 - 0.08), 1.0, 0.024); leaf.add(rose);
    knob.position.set((d.hinge === 'left' ? 1 : -1) * (W / 2 - 0.08), 1.0, 0.05); leaf.add(knob);
    leaf.position.set(f.ax + f.dx * mid - f.nx * 0.05, 0, f.az + f.dz * mid - f.nz * 0.05); leaf.rotation.y = yaw;
    leaf.traverse((m) => { if (m.isMesh) { m.userData.kind = 'door'; } });
    g.add(leaf);
  }

  buildWindow(g, layout, f, o, yaw) {
    const w = o.ref;
    const fm = cel(w.color ?? 0xfff8ea, { hatch: 0.2 });
    const glass = flat(0xd8f2ff, { transparent: true, opacity: this.tod === 2 ? 0.06 : 0.16, depthWrite: false });
    const len = o.b - o.a, hgt = o.y1 - o.y0, mid = (o.a + o.b) / 2, cy = (o.y0 + o.y1) / 2;
    const put = this.reveal(g, f, o, yaw, fm);
    const pane = (pw, ph, along, y, depth = -T * 0.55) => {
      const m = new THREE.Mesh(new THREE.PlaneGeometry(pw, ph), glass);
      m.position.set(f.ax + f.dx * along + f.nx * depth, y, f.az + f.dz * along + f.nz * depth); m.rotation.y = yaw; m.userData.kind = 'glass'; g.add(m);
    };
    const bar = (bw, bh, along, y, depth = -T * 0.55) => put(box(bw, bh, 0.045, fm), along, y, depth);
    // Sill inside.
    if (o.y0 > 0) put(box(len + 0.12, 0.035, 0.2, fm), mid, o.y0 - 0.0175, 0.03);
    const style = w.style;
    if (style === 'round' || style === 'arched') {
      // Shape the hole's top: a mask of wall-coloured pieces above an arc.
      const r = style === 'round' ? Math.min(len, hgt) / 2 : len / 2;
      const cyArc = style === 'round' ? cy : o.y1 - r;
      const wm = cel(layout.room.accentWall === f.wall ? layout.room.accentColor : layout.room.wallColor, { hatch: 0.3 });
      const shape = new THREE.Shape();
      shape.moveTo(-len / 2, o.y1 - cyArc); shape.lineTo(len / 2, o.y1 - cyArc);
      if (style === 'round') { shape.lineTo(len / 2, o.y0 - cyArc); shape.lineTo(-len / 2, o.y0 - cyArc); shape.closePath(); }
      else { shape.lineTo(len / 2, 0); shape.lineTo(-len / 2, 0); shape.closePath(); }
      const hole = new THREE.Path(); hole.absarc(0, 0, r, 0, Math.PI * 2, false);
      if (style === 'round') shape.holes.push(hole);
      else { // arch: the corners above the half circle
        const s2 = new THREE.Shape(); s2.moveTo(-len / 2, 0); s2.lineTo(-len / 2, r); s2.lineTo(len / 2, r); s2.lineTo(len / 2, 0); s2.absarc(0, 0, r, 0, Math.PI, false); s2.closePath();
        const m = new THREE.Mesh(new THREE.ExtrudeGeometry(s2, { depth: T, bevelEnabled: false, curveSegments: 24 }), wm);
        m.position.set(f.ax + f.dx * mid - f.nx * T, cyArc, f.az + f.dz * mid - f.nz * T); m.rotation.y = yaw; g.add(m);
        const ring = new THREE.Mesh(new THREE.TorusGeometry(r - 0.025, 0.025, 6, 32, Math.PI), fm);
        ring.position.set(f.ax + f.dx * mid - f.nx * T * 0.55, cyArc, f.az + f.dz * mid - f.nz * T * 0.55); ring.rotation.y = yaw; g.add(ring);
        bar(0.045, hgt - r, mid, o.y0 + (hgt - r) / 2); bar(len, 0.045, mid, cyArc);
        pane(len, hgt, mid, cy);
        return;
      }
      const m = new THREE.Mesh(new THREE.ExtrudeGeometry(shape, { depth: T, bevelEnabled: false, curveSegments: 32 }), wm);
      m.position.set(f.ax + f.dx * mid - f.nx * T, cyArc, f.az + f.dz * mid - f.nz * T); m.rotation.y = yaw; g.add(m);
      const ring = new THREE.Mesh(new THREE.TorusGeometry(r - 0.02, 0.03, 6, 40), fm);
      ring.position.set(f.ax + f.dx * mid - f.nx * T * 0.55, cyArc, f.az + f.dz * mid - f.nz * T * 0.55); ring.rotation.y = yaw; g.add(ring);
      bar(0.04, r * 2, mid, cyArc); bar(r * 2, 0.04, mid, cyArc);
      pane(r * 2, r * 2, mid, cyArc);
      return;
    }
    // Rectangular styles: outer frame plus bars.
    bar(len, 0.06, mid, o.y1 - 0.03); bar(len, 0.06, mid, o.y0 + 0.03);
    bar(0.06, hgt, o.a + 0.03, cy); bar(0.06, hgt, o.b - 0.03, cy);
    if (style === 'casement' || style === 'french') {
      bar(0.07, hgt, mid, cy);
      if (style === 'casement') bar(len, 0.05, mid, o.y1 - hgt * 0.28);
      else { for (let k = 1; k < 4; k++) bar(len, 0.03, mid, o.y0 + hgt * k / 4); }
    } else if (style === 'sash') {
      bar(len, 0.07, mid, cy);
      for (const yy of [o.y0 + hgt * 0.25, o.y0 + hgt * 0.75]) bar(len, 0.025, mid, yy);
      for (const k of [1 / 3, 2 / 3]) bar(0.025, hgt, o.a + len * k, cy);
    }
    pane(len, hgt, mid, cy);
  }

  /** The valley outside, on big boards beyond each window's wall. */
  buildView(layout, tod) {
    const { w, d } = layout.room;
    const t = viewTexture(tod);
    for (const win of layout.windows) {
      const f = wallFrame(layout.room, win.wall);
      const m = new THREE.Mesh(new THREE.PlaneGeometry(12, 6), flat(0xffffff, { map: t }));
      const p = onWall(layout.room, win.wall, win.at, -4.5);
      m.position.set(p.x, 1.6, p.z); m.rotation.y = Math.atan2(f.nx, f.nz);
      m.userData.kind = 'view'; m.userData.noLines = true;
      this.group.add(m);
    }
    this.viewTex = t;
  }

  buildLights(layout, tod) {
    this.lights.clear();
    const { w, d, h } = layout.room;
    // Soft fill from everywhere (cool at night), a key from above so shapes read in three bands,
    // and the sun through the first window, casting shadows, for the bright patch.
    const hemi = new THREE.HemisphereLight([0xfff3df, 0xffe2c8, 0xb0a0e0][tod], [0xd9a26a, 0xb07a5a, 0x6a4a50][tod], [0.36, 0.34, 0.34][tod]);
    this.lights.add(hemi); this.hemi = hemi;
    const key = new THREE.DirectionalLight([0xfff6e8, 0xffe6cc, 0xffd9b0][tod], [0.62, 0.52, 0.36][tod]);
    key.position.set(-1.0, 3.6, 1.6); key.target.position.set(0.2, 0, -0.3);
    // Its shadows ground the furniture: soft dark patches under tables, sofas and shelves.
    key.castShadow = true; key.shadow.mapSize.set(2048, 2048);
    { const s = Math.max(w, d) * 0.8; Object.assign(key.shadow.camera, { left: -s, right: s, top: s, bottom: -s, near: 0.5, far: 12 }); }
    key.shadow.bias = -0.0006; key.shadow.normalBias = 0.03; key.shadow.radius = 4;
    key.shadow.autoUpdate = false; key.shadow.needsUpdate = true;
    this.lights.add(key); this.lights.add(key.target); this.key = key;
    const win = layout.windows[0];
    if (win && tod < 2) {
      const f = wallFrame(layout.room, win.wall);
      const p = onWall(layout.room, win.wall, win.at, 0);
      const sun = new THREE.DirectionalLight(tod === 1 ? 0xffb27a : 0xfff0c8, tod === 1 ? 1.7 : 1.45);
      const out = 6, up = tod === 1 ? 2.6 : 4.8;
      // Slanted along the wall a little so the patch falls across the floor diagonally.
      sun.position.set(p.x - f.nx * out + f.dx * 1.6, up, p.z - f.nz * out + f.dz * 1.6);
      sun.target.position.set(p.x + f.nx * 1.4, 0, p.z + f.nz * 1.4);
      sun.castShadow = true;
      sun.shadow.mapSize.set(2048, 2048);
      const s = Math.max(w, d) * 0.72;
      Object.assign(sun.shadow.camera, { left: -s, right: s, top: s, bottom: -s, near: 0.5, far: 20 });
      sun.shadow.bias = -0.0005; sun.shadow.normalBias = 0.035;
      sun.shadow.autoUpdate = false; sun.shadow.needsUpdate = true;
      this.lights.add(sun); this.lights.add(sun.target); this.sun = sun;
    } else this.sun = null;
  }

  refreshShadows() { if (this.sun) this.sun.shadow.needsUpdate = true; if (this.key) this.key.shadow.needsUpdate = true; }

  /** Dollhouse view: hide the walls between the camera and the room's centre. */
  cutaway(camera, on) {
    const c = camera.position;
    for (const [wall, g] of Object.entries(this.walls)) {
      if (!on) { g.visible = true; continue; }
      const f = wallFrame(this.layout.room, wall);
      // The camera is outside this wall if it's beyond it along the inward normal's opposite.
      const px = f.ax + f.dx * f.len / 2, pz = f.az + f.dz * f.len / 2;
      const side = (c.x - px) * f.nx + (c.z - pz) * f.nz;
      g.visible = side > -0.05;
    }
    if (this.ceiling) this.ceiling.visible = !on;
    // The valley outside only through the windows, not floating over the dollhouse.
    this.group.children.forEach((m) => { if (m.userData.kind === 'view') m.visible = !on; });
  }
}
