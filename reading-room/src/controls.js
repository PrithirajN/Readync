// Moving round the room by touch: drag to look (it keeps turning a little after you let go),
// put a thumb low on the left to walk with a joystick that appears under it (and look with the
// other thumb at the same time), pinch to step forward or back, tap the floor to walk there, tap a bookcase to go up to it, tap
// a book within reach to take it down. A guided tour walks the sections by itself.
import * as THREE from 'three';
import { A, CASE } from './room.js';
import { Bridge } from './bridge.js';
import { Interact } from './interact.js';
import { LECTERN_POS, NEXT_POS } from './furniture.js';

const EYE = 1.6, ROOM_R = A - CASE.depth - 0.45, TABLE_R = 1.12, REACH = 2.7;
// The joystick: how far the thumb travels (px), the dead middle, and walking pace (m/s).
const STICK_R = 54, DEAD = 0.14, PACE = 1.35;
// Things to walk round besides the table: the armchair.
const OBSTACLES = [{ x: 0.25, z: -1.45, r: 0.62 }, { x: LECTERN_POS.x, z: LECTERN_POS.z, r: 0.5 }, { x: NEXT_POS.x, z: NEXT_POS.z, r: 0.7 }];
const ease = t => (t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2);

export class Controls {
  constructor(camera, el, room, library, hand, hud) {
    Object.assign(this, { camera, el, room, library, hand, hud });
    this.yaw = 0; this.pitch = 0; this.vYaw = 0; this.vPitch = 0;
    this.pointers = new Map();
    this.glide = null; this.tour = null;
    this.ray = new THREE.Raycaster();
    this.bob = 0;
    this.keys = new Set();
    this.stick = null; this.vel = new THREE.Vector2(); this.bumpAt = 0; this.walked = 0;
    this.stickEl = document.createElement('div'); this.stickEl.id = 'stick';
    this.stickEl.innerHTML = '<i></i>';
    document.body.appendChild(this.stickEl);
    el.addEventListener('pointerdown', e => this.down(e));
    el.addEventListener('pointermove', e => this.move(e));
    el.addEventListener('pointerup', e => this.up(e));
    el.addEventListener('pointercancel', e => this.up(e, true));
    el.addEventListener('wheel', e => { this.step(-e.deltaY * 0.002); e.preventDefault(); }, { passive: false });
    window.addEventListener('keydown', e => this.keys.add(e.key.toLowerCase()));
    window.addEventListener('keyup', e => this.keys.delete(e.key.toLowerCase()));
    camera.rotation.order = 'YXZ';
  }

  lookAt(target) {
    const d = target.clone().sub(this.camera.position);
    this.yaw = Math.atan2(-d.x, -d.z);
    this.pitch = Math.atan2(d.y, Math.hypot(d.x, d.z));
    this.apply();
  }
  apply() {
    this.pitch = Math.max(-1.1, Math.min(1.25, this.pitch));
    this.camera.rotation.set(this.pitch, this.yaw, 0);
  }

  // ---- gestures ----
  down(e) {
    try { this.el.setPointerCapture(e.pointerId); } catch (err) { }
    const p = { x: e.clientX, y: e.clientY, sx: e.clientX, sy: e.clientY, t: performance.now(), moved: 0 };
    this.pointers.set(e.pointerId, p);
    if (this.tour) this.stopTour();
    if (this.hand.holding) { this.hand.grab(e); return; }
    // Low on the left (on a phone): the walking stick, under the thumb.
    if (!this.stick && e.pointerType !== 'mouse' && e.clientX < innerWidth * 0.5 && e.clientY > innerHeight * 0.52) {
      this.stick = { id: e.pointerId, cx: e.clientX, cy: e.clientY, dx: 0, dy: 0 };
      p.stick = true;
      this.stickEl.style.left = e.clientX + 'px'; this.stickEl.style.top = e.clientY + 'px';
      this.stickEl.firstChild.style.transform = 'translate(-50%, -50%)';
      return;
    }
    this.vYaw = this.vPitch = 0;
    if (this.lookers().length === 2) this.pinch = this.spread();
  }
  /** The fingers that look (or pinch): all but the one on the stick. */
  lookers() { return [...this.pointers.entries()].filter(([, p]) => !p.stick); }
  move(e) {
    const p = this.pointers.get(e.pointerId);
    if (!p) return;
    const dx = e.clientX - p.x, dy = e.clientY - p.y;
    p.x = e.clientX; p.y = e.clientY; p.moved += Math.abs(dx) + Math.abs(dy);
    if (this.hand.holding) { this.hand.drag(dx, dy); return; }
    if (p.stick) {
      const st = this.stick;
      let ox = e.clientX - st.cx, oy = e.clientY - st.cy;
      const len = Math.hypot(ox, oy);
      // Past the rim, the stick follows the thumb (so it never runs out of travel).
      if (len > STICK_R) { st.cx += ox * (1 - STICK_R / len); st.cy += oy * (1 - STICK_R / len); ox = e.clientX - st.cx; oy = e.clientY - st.cy; this.stickEl.style.left = st.cx + 'px'; this.stickEl.style.top = st.cy + 'px'; }
      st.dx = ox / STICK_R; st.dy = oy / STICK_R;
      if (p.moved > 10 && !this.stickEl.classList.contains('on')) { this.stickEl.classList.add('on'); this.glide = null; }
      this.stickEl.firstChild.style.transform = `translate(calc(-50% + ${ox}px), calc(-50% + ${oy}px))`;
      return;
    }
    const n = this.lookers().length;
    if (n === 1) {
      const k = 0.0042 * (62 / this.camera.fov);
      this.yaw += dx * k; this.pitch += dy * k;
      this.vYaw = dx * k * 60; this.vPitch = dy * k * 60;
      this.glide = this.glide?.look ? null : this.glide;
      this.apply();
    } else if (n === 2) {
      const s = this.spread();
      if (this.pinch) this.step((s - this.pinch) * 0.006);
      this.pinch = s;
    }
  }
  up(e, cancel) {
    const p = this.pointers.get(e.pointerId);
    this.pointers.delete(e.pointerId);
    if (p?.stick) { this.stick = null; this.stickEl.classList.remove('on'); }
    if (this.lookers().length < 2) this.pinch = null;
    if (this.hand.holding) { this.hand.release(); if (p && p.moved < 10 && performance.now() - p.t < 350 && !cancel) this.hand.tap(e); return; }
    if (!p || cancel) return;
    if (p.moved < 10 && performance.now() - p.t < 350) this.tap(e.clientX, e.clientY);
  }
  spread() { const [[, a], [, b]] = this.lookers(); return Math.hypot(a.x - b.x, a.y - b.y); }

  step(amount) {
    const f = new THREE.Vector3(-Math.sin(this.yaw), 0, -Math.cos(this.yaw));
    const to = this.camera.position.clone().addScaledVector(f, amount);
    this.camera.position.copy(this.clamp(to));
  }

  clamp(p) {
    // In another room (the archive, the loft, the bookshop): its own walls.
    if (this.bounds) return this.bounds(p);
    const q = p.clone(); q.y = EYE;
    // Inside the octagon (as a circle, close enough), outside the table.
    const r = Math.hypot(q.x, q.z);
    if (r > ROOM_R) { q.x *= ROOM_R / r; q.z *= ROOM_R / r; }
    const r2 = Math.hypot(q.x, q.z);
    if (r2 < TABLE_R) { const k = TABLE_R / Math.max(r2, 0.001); q.x *= k; q.z *= k; }
    for (const o of OBSTACLES) {
      const dx = q.x - o.x, dz = q.z - o.z, d = Math.hypot(dx, dz);
      if (d < o.r) { const k = o.r / Math.max(d, 0.001); q.x = o.x + dx * k; q.z = o.z + dz * k; }
    }
    return q;
  }

  tap(x, y) {
    const ndc = new THREE.Vector2((x / innerWidth) * 2 - 1, -(y / innerHeight) * 2 + 1);
    this.ray.setFromCamera(ndc, this.camera);
    const inMain = !this.rooms || this.rooms.current === 'main';
    const hit = inMain ? this.library.pick(this.ray) : null;
    const solids = inMain ? this.room.room.children : [this.rooms.built[this.rooms.current].group];
    const solid = this.ray.intersectObjects(solids, true)[0];
    // Something to use (the armchair, the lectern, a door, a gap in a series, a book in another room).
    const act = Interact.pick(this.ray);
    if (act && (!hit || act.distance < hit.distance) && (!solid || act.distance <= solid.distance + 0.05)) {
      this.library.setGlow(null);
      act.onTap();
      return;
    }
    if (hit && (!solid || hit.distance <= solid.distance + 0.05)) {
      this.library.setGlow(null);
      if (hit.distance <= REACH) { this.hand.take(hit.book); return; }
      const v = this.library.viewOf(hit.book);
      this.glideTo(v.stand, v.look, () => this.hand.take(hit.book));
      return;
    }
    if (!solid) return;
    if (this.seated) return;
    if (this.climbing) { if (solid.object.name === 'floor') this.onClimbDown?.(); return; }
    if (solid.object.name === 'floor') {
      this.glideTo(solid.point, null);
      return;
    }
    // A wall or bookcase: walk up to it, a step back, looking where you tapped.
    const n = solid.point.clone().setY(0);
    const stand = solid.point.clone().sub(n.clone().normalize().multiplyScalar(1.2));
    this.glideTo(stand, solid.point.clone());
  }

  glideTo(pos, look, done, { free = false } = {}) {
    const from = this.camera.position.clone();
    // [free]: exactly there (sitting down in the armchair), not kept to where you can walk.
    const to = free ? pos.clone() : this.clamp(pos);
    const d = from.distanceTo(to);
    const fromYaw = this.yaw, fromPitch = this.pitch;
    let toYaw = this.yaw, toPitch = this.pitch;
    if (look) {
      const dl = look.clone().sub(to);
      toYaw = Math.atan2(-dl.x, -dl.z); toPitch = Math.atan2(dl.y, Math.hypot(dl.x, dl.z));
      while (toYaw - fromYaw > Math.PI) toYaw -= Math.PI * 2;
      while (toYaw - fromYaw < -Math.PI) toYaw += Math.PI * 2;
    }
    // Around the table rather than through it.
    let via = null;
    const mid = from.clone().lerp(to, 0.5);
    if (!free && !this.bounds && Math.hypot(mid.x, mid.z) < TABLE_R + 0.2) {
      const side = new THREE.Vector3(-(to.z - from.z), 0, to.x - from.x).normalize();
      via = mid.clone().setY(0).add(side.multiplyScalar(TABLE_R + 0.5 - Math.hypot(mid.x, mid.z)));
      via.y = EYE;
    }
    this.glide = { from, to, via, t: 0, dur: Math.max(0.6, Math.min(2.4, d / 1.6)), fromYaw, toYaw, fromPitch, toPitch, look: !!look, done, free };
    Bridge.haptic('tick');
  }

  // ---- the tour ----
  startTour() {
    const stops = [];
    const L = this.library;
    stops.push({ stand: new THREE.Vector3(0, EYE, A - 1.3), look: new THREE.Vector3(0, 1.2, -A), title: 'The reading room', text: `${L.books.length} books, by the hour's own light` });
    if (L.readingNow.length) {
      const b = L.books.find(q => q.data === L.readingNow[0]);
      stops.push({ stand: new THREE.Vector3(0.0, EYE, 1.55), look: new THREE.Vector3(0, 0.78, 0.15), title: 'On the table', text: L.readingNow.map(x => x.title).slice(0, 3).join(' · ') + (b ? ` — open at ${b.data.percent || 0}%` : '') });
    }
    for (const s of L.sections) {
      if (!s.anchor) continue;
      const { cs, comp } = s.anchor;
      const c = new THREE.Vector3((comp.x0 + comp.x1) / 2, (comp.y0 + comp.y1) / 2, CASE.depth).applyMatrix4(cs.group.matrixWorld);
      const n = new THREE.Vector3(0, 0, 1).transformDirection(cs.group.matrixWorld);
      const stand = c.clone().addScaledVector(n, 1.6); stand.y = EYE;
      const rated = s.books.filter(b => b.rating);
      const avg = rated.length ? (rated.reduce((a, b) => a + b.rating, 0) / rated.length).toFixed(1) : null;
      const pages = s.books.reduce((a, b) => a + (b.pages || 0), 0);
      let text = `${s.books.length} book${s.books.length === 1 ? '' : 's'}`;
      if (s.year) text += ` · ${pages.toLocaleString()} pages` + (avg ? ` · ${avg}★ on average` : '');
      else if (s.key === 'want') text += ' waiting their turn';
      else if (s.key === 'dnf') text += ', lying where you left them';
      stops.push({ stand, look: c, title: s.title, text });
    }
    stops.push({ stand: new THREE.Vector3(0, EYE, -1.9), look: new THREE.Vector3(0, 2.6, -A), title: 'The window', text: 'The light here follows the time of day' });
    this.tour = { stops, i: -1, wait: 0 };
    this.nextStop();
  }
  nextStop() {
    const tr = this.tour; if (!tr) return;
    tr.i++;
    if (tr.i >= tr.stops.length) { this.stopTour(); return; }
    const s = tr.stops[tr.i];
    this.hud.caption(s.title, s.text, tr.i + 1, tr.stops.length);
    this.glideTo(s.stand, s.look, () => { if (this.tour) this.tour.wait = 4.2; });
  }
  stopTour() { this.tour = null; this.hud.caption(null); this.hud.tourStopped(); }

  goTo(bk) {
    const v = this.library.viewOf(bk);
    this.library.setGlow(bk);
    this.glideTo(v.stand, v.look);
  }

  update(dt) {
    let moving = false;
    if (this.glide) {
      const g = this.glide;
      g.t += dt / g.dur;
      const k = ease(Math.min(g.t, 1));
      if (g.via) {
        const a = g.from.clone().lerp(g.via, k), b = g.via.clone().lerp(g.to, k);
        this.camera.position.copy(a.lerp(b, k));
      } else this.camera.position.lerpVectors(g.from, g.to, k);
      if (!g.free) this.camera.position.y = (this.bounds ? g.to.y : EYE) + Math.sin(k * Math.PI * Math.max(1, Math.round(g.from.distanceTo(g.to) / 0.7))) * 0.012;
      if (g.look) { this.yaw = g.fromYaw + (g.toYaw - g.fromYaw) * k; this.pitch = g.fromPitch + (g.toPitch - g.fromPitch) * k; }
      this.apply();
      moving = true;
      if (g.t >= 1) { this.glide = null; if (!g.free) this.camera.position.y = this.bounds ? g.to.y : EYE; g.done?.(); }
    } else if (this.pointers.size === 0 && !this.hand.holding && (Math.abs(this.vYaw) > 0.001 || Math.abs(this.vPitch) > 0.001)) {
      this.yaw += this.vYaw * dt; this.pitch += this.vPitch * dt;
      const f = Math.pow(0.02, dt);
      this.vYaw *= f; this.vPitch *= f;
      this.apply();
      moving = true;
    }
    // Walking on the stick: eases in and out, slides along walls and round furniture.
    const want = new THREE.Vector2();
    if (this.stick && this.stickEl.classList.contains('on') && this.climbing && !this.glide) {
      // On the ladder: the stick slides it (and you) along the rail.
      const c = this.climbing, dx = Math.abs(this.stick.dx) > DEAD ? this.stick.dx : 0;
      if (dx) {
        const nx = Math.max(c.min, Math.min(c.max, c.ladder.position.x + dx * dt * 0.9));
        const move = nx - c.ladder.position.x;
        c.ladder.position.x = nx;
        const along = new THREE.Vector3(1, 0, 0).transformDirection(c.cs.matrixWorld);
        this.camera.position.addScaledVector(along, move);
        moving = true;
      }
    } else if (this.stick && this.stickEl.classList.contains('on') && !this.seated && !this.climbing) {
      const m = Math.min(1, Math.hypot(this.stick.dx, this.stick.dy));
      if (m > DEAD) {
        const k = PACE * Math.pow((m - DEAD) / (1 - DEAD), 1.4) / m;
        want.set(this.stick.dx * k, this.stick.dy * k);
      }
    }
    this.vel.lerp(want, 1 - Math.pow(0.0008, dt));
    if (this.vel.lengthSq() > 1e-5) {
      const fwd = new THREE.Vector3(-Math.sin(this.yaw), 0, -Math.cos(this.yaw));
      const right = new THREE.Vector3(Math.cos(this.yaw), 0, -Math.sin(this.yaw));
      const to = this.camera.position.clone().addScaledVector(right, this.vel.x * dt).addScaledVector(fwd, -this.vel.y * dt);
      const got = this.clamp(to);
      // Bumped into something: a small knock, at most every so often.
      if (got.distanceTo(to) > 0.002 && want.lengthSq() > 0.2 && performance.now() - this.bumpAt > 900) { Bridge.haptic('tick'); this.bumpAt = performance.now(); }
      const speed = this.vel.length();
      this.walked += speed * dt;
      got.y = (this.bounds ? got.y : EYE) + Math.sin(this.walked * 7.5) * 0.01 * Math.min(1, speed / PACE);
      this.camera.position.copy(got);
      moving = true;
    } else if (!this.glide && !this.seated && !this.climbing && !this.bounds && Math.abs(this.camera.position.y - EYE) > 1e-4) this.camera.position.y = EYE;
    if (this.tour && !this.glide && this.tour.wait > 0) {
      this.tour.wait -= dt;
      // A slow look round while stopped.
      this.yaw += Math.sin(performance.now() / 2400) * 0.0006;
      this.apply();
      if (this.tour.wait <= 0) this.nextStop();
      moving = true;
    }
    // Keys, for working on it at a desk.
    const k = this.keys;
    if (k.size) {
      if (k.has('w')) this.step(dt * 1.6);
      if (k.has('s')) this.step(-dt * 1.6);
      if (k.has('a')) this.yaw += dt * 1.4;
      if (k.has('d')) this.yaw -= dt * 1.4;
      this.apply(); moving = true;
    }
    return moving;
  }
}
