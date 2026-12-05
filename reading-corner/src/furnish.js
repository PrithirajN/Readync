// Puts the layout's items in the room: on the floor, on top of another piece (a vase on a table, a
// BILLY extension on its bookcase), on a wall, or at a window. Keeps what each piece offers: book
// levels, a seat, a bed, a surface to put things on, a lamp, and a box to walk round.
import * as THREE from 'three';
import { buildItem, BILLY } from './catalog.js';
import { wallFrame, onWall, openings } from './layout.js';

export class Furniture {
  constructor(scene) {
    this.scene = scene;
    this.group = new THREE.Group(); scene.add(this.group);
    this.built = new Map(); // id -> { item, group, info }
    this.lampLights = [];
  }

  clear() {
    this.group.traverse((o) => { if (o.geometry) o.geometry.dispose(); });
    this.group.clear();
    this.built.clear();
    for (const l of this.lampLights) l.removeFromParent();
    this.lampLights = [];
  }

  build(layout, tod) {
    this.clear();
    this.layout = layout;
    // Floor and wall pieces first, then what stands on them.
    const order = [...layout.items].sort((a, b) => (a.on ? 1 : 0) - (b.on ? 1 : 0));
    for (const item of order) this.add(item, tod);
    this.lightsFor(tod);
  }

  add(item, tod) {
    const L = this.layout;
    let ctx = {};
    if (item.type === 'curtains') {
      const w = L.windows.find((x) => x.id === item.window) || L.windows[0];
      if (!w) return null;
      const op = openings(L, w.wall).find((o) => o.ref === w);
      ctx.window = { width: w.width, top: op.y1 + 0.12, sill: op.y0, long: item.variant === 'long' ? true : item.variant === 'short' ? false : undefined };
    }
    const b = buildItem(item, ctx);
    if (!b) return null;
    this.group.add(b.group);
    const rec = { item, group: b.group, info: b };
    this.built.set(item.id, rec);
    this.place(rec);
    return rec;
  }

  /** Puts a built item where its layout entry says. */
  place(rec) {
    const L = this.layout, { item, group, info } = rec;
    if (item.type === 'curtains') {
      const w = L.windows.find((x) => x.id === item.window) || L.windows[0];
      const p = onWall(L.room, w.wall, w.at, 0.0);
      group.position.set(p.x, 0, p.z); group.rotation.y = p.yaw;
      return;
    }
    if (info.wall) {
      const p = onWall(L.room, item.wall || 'N', item.at ?? L.room.w / 2, 0.0);
      group.position.set(p.x, item.y ?? 1.5, p.z); group.rotation.y = p.yaw;
      return;
    }
    if (item.on) {
      const parent = this.built.get(item.on);
      if (parent) {
        const pi = parent.info;
        const top = pi.surface ? pi.surface.y : pi.h;
        const g = parent.group;
        const local = new THREE.Vector3(item.ox ?? 0, top, (pi.surface?.z ?? 0) + (item.oz ?? 0));
        g.updateMatrixWorld(true);
        group.position.copy(local.applyMatrix4(g.matrixWorld));
        group.rotation.y = g.rotation.y + (item.rot ?? 0);
        // A BILLY extension: exactly on top, same footprint.
        if (item.type === 'billy') { group.position.copy(new THREE.Vector3(0, parent.info.h, 0).applyMatrix4(g.matrixWorld)); group.rotation.y = g.rotation.y; }
        return;
      }
    }
    group.position.set(item.x ?? 0, 0, item.z ?? 0);
    group.rotation.y = item.rot ?? 0;
  }

  /** Re-place an item and everything standing on it. */
  replace(id) {
    const rec = this.built.get(id); if (!rec) return;
    this.place(rec);
    for (const r of this.built.values()) if (r.item.on === id) this.replace(r.item.id);
  }

  rebuild(id, tod) {
    const rec = this.built.get(id); if (!rec) return;
    rec.group.removeFromParent();
    rec.group.traverse((o) => { if (o.geometry) o.geometry.dispose(); });
    this.built.delete(id);
    const r = this.add(rec.item, tod);
    for (const c of [...this.built.values()]) if (c.item.on === id) this.replace(c.item.id);
    this.lightsFor(tod);
    return r;
  }

  remove(id) {
    const rec = this.built.get(id); if (!rec) return;
    for (const c of [...this.built.values()]) if (c.item.on === id) this.remove(c.item.id);
    rec.group.removeFromParent();
    this.built.delete(id);
    this.layout.items = this.layout.items.filter((i) => i.id !== id);
  }

  /** Warm lamp light: on in the evening and at night, or when you switch a lamp on. */
  lightsFor(tod) {
    for (const l of this.lampLights) l.removeFromParent();
    this.lampLights = [];
    for (const rec of this.built.values()) {
      const li = rec.info.light; if (!li) continue;
      const on = rec.item.on_ ?? (tod > 0);
      rec.group.traverse((o) => {
        if (o.userData.lampShade) { o.material.emissive.setHex(on ? 0xffcf80 : 0x000000); o.material.emissiveIntensity = on ? 0.55 : 0; }
        if (o.userData.bulb) o.visible = on;
      });
      if (!on) continue;
      const pl = new THREE.PointLight(li.color, li.small ? 2.0 : 4.2, li.small ? 3.5 : 6.5, 1.4);
      pl.position.set(0, li.y, 0);
      rec.group.add(pl); this.lampLights.push(pl);
    }
  }

  /** Boxes on the floor plan you can't walk through: [minX, minZ, maxX, maxZ]. */
  colliders() {
    const out = [];
    for (const rec of this.built.values()) {
      if (!rec.info.collide || rec.item.on) continue;
      out.push(this.footprint(rec));
    }
    return out;
  }

  /** The item's footprint as an axis-aligned box (rotated corners' extent). */
  footprint(rec) {
    const { w, d } = rec.info; const a = rec.group.rotation.y, c = Math.abs(Math.cos(a)), s = Math.abs(Math.sin(a));
    const hx = (w * c + d * s) / 2, hz = (w * s + d * c) / 2, p = rec.group.position;
    return [p.x - hx, p.z - hz, p.x + hx, p.z + hz, rec.item.id];
  }

  /**
   * Snaps a floor item being moved: against walls (its back to the wall, turned to face in) and
   * against other BILLYs' sides, so units line up side by side.
   */
  snap(rec, x, z) {
    const L = this.layout, { w, d } = rec.info;
    const hw = L.room.w / 2, hd = L.room.d / 2;
    let rot = rec.item.rot ?? 0;
    const SN = 0.12;
    const isShelf = rec.item.type === 'billy';
    // Wall snap: the nearest wall within reach turns the piece to face into the room.
    const near = [
      { wall: 'N', dist: z - (-hd), rot: 0 }, { wall: 'S', dist: hd - z, rot: Math.PI },
      { wall: 'W', dist: x - (-hw), rot: Math.PI / 2 }, { wall: 'E', dist: hw - x, rot: -Math.PI / 2 },
    ].sort((p, q) => p.dist - q.dist)[0];
    if ((isShelf || rec.item.type === 'bed' || rec.item.type === 'desk' || rec.item.type === 'sofa') && near.dist < d / 2 + SN) {
      rot = near.rot;
      if (near.wall === 'N') z = -hd + d / 2 + 0.005; if (near.wall === 'S') z = hd - d / 2 - 0.005;
      if (near.wall === 'W') x = -hw + d / 2 + 0.005; if (near.wall === 'E') x = hw - d / 2 - 0.005;
    }
    // Side by side with other shelves on the same wall.
    if (isShelf) {
      for (const o of this.built.values()) {
        if (o === rec || o.item.type !== 'billy' || o.item.on) continue;
        if (Math.abs(((o.item.rot ?? 0) - rot) % (Math.PI * 2)) > 0.01) continue;
        const along = Math.abs(Math.cos(rot)) > 0.5 ? 'x' : 'z';
        const op = o.group.position, ow = o.info.w;
        if (along === 'x' && Math.abs(op.z - z) < 0.05) {
          for (const tx of [op.x + ow / 2 + w / 2, op.x - ow / 2 - w / 2]) if (Math.abs(x - tx) < SN) x = tx;
        }
        if (along === 'z' && Math.abs(op.x - x) < 0.05) {
          for (const tz of [op.z + ow / 2 + w / 2, op.z - ow / 2 - w / 2]) if (Math.abs(z - tz) < SN) z = tz;
        }
      }
    }
    // Keep inside the room.
    const a = rot, c = Math.abs(Math.cos(a)), s = Math.abs(Math.sin(a));
    const ex = (w * c + d * s) / 2, ez = (w * s + d * c) / 2;
    x = Math.max(-hw + ex, Math.min(hw - ex, x)); z = Math.max(-hd + ez, Math.min(hd - ez, z));
    return { x, z, rot };
  }

  /**
   * A free place on the floor for a new piece: against a wall first for things that live there
   * (shelves, beds, desks, sofas), else anywhere open; never in the door's swing.
   */
  freeSpot(rec) {
    const L = this.layout, R = L.room;
    const others = this.colliders().filter((c) => c[4] !== rec.item.id);
    const door = (() => { const d = L.door, f = { N: [d.at - R.w / 2, -R.d / 2], S: [d.at - R.w / 2, R.d / 2], W: [-R.w / 2, d.at - R.d / 2], E: [R.w / 2, d.at - R.d / 2] }[d.wall]; return [f[0] - d.width, f[1] - d.width, f[0] + d.width, f[1] + d.width]; })();
    const blocks = [...others, door];
    const wallish = ['billy', 'bed', 'desk', 'sofa'].includes(rec.item.type);
    const cands = [];
    for (let x = -R.w / 2; x <= R.w / 2; x += 0.1) for (let z = -R.d / 2; z <= R.d / 2; z += 0.1) cands.push([x, z]);
    const fits = (x, z) => {
      const s = this.snap(rec, x, z);
      const a = s.rot, c = Math.abs(Math.cos(a)), sn = Math.abs(Math.sin(a));
      const hx = (rec.info.w * c + rec.info.d * sn) / 2, hz = (rec.info.w * sn + rec.info.d * c) / 2;
      const box = [s.x - hx, s.z - hz, s.x + hx, s.z + hz];
      const ok = !blocks.some((b) => box[0] < b[2] - 0.02 && box[2] > b[0] + 0.02 && box[1] < b[3] - 0.02 && box[3] > b[1] + 0.02);
      const onWall = Math.min(s.x - hx + R.w / 2, R.w / 2 - s.x - hx, s.z - hz + R.d / 2, R.d / 2 - s.z - hz) < 0.03;
      return ok ? { ...s, onWall, center: Math.hypot(s.x, s.z) } : null;
    };
    const good = cands.map(([x, z]) => fits(x, z)).filter(Boolean);
    if (!good.length) return this.snap(rec, 0, 0);
    good.sort((p, q) => (wallish ? (q.onWall - p.onWall) : 0) || p.center - q.center);
    return good[0];
  }

  /** BILLY 202s you can stack an extension on (same width, nothing on it yet). */
  stackFree(id) {
    const rec = this.built.get(id);
    if (!rec || !rec.info.stackable) return false;
    return ![...this.built.values()].some((r) => r.item.on === id && r.item.type === 'billy');
  }
}

export function extFor(variant) { return BILLY[variant]?.w >= 0.8 ? 'ext80' : 'ext40'; }
