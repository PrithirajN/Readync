// Your reading corner. Four ways in: Room (look round it like a dollhouse and furnish it in 3D),
// Plan (the floor plan, 2D), Walk (as yourself, eyes at 5.5 ft) and Me (the avatar maker).
// Frames are drawn only when something changes, so the phone stays cool.
import * as THREE from 'three';
import { Bridge } from './bridge.js';
import { Ink } from './ink.js';
import { PX } from './toon.js';
import { Room } from './room.js';
import { Furniture } from './furnish.js';
import { Books, openBook } from './books.js';
import { buildAvatar, pose, defaultAvatar } from './avatar.js';
import { loadLayout, saveLayout } from './layout.js';
import { UI } from './ui.js';

const EYE = 1.676; // 5.5 ft

class App {
  constructor() {
    this.canvas = document.getElementById('scene');
    const low = Bridge.quality() === 'low';
    this.renderer = new THREE.WebGLRenderer({ canvas: this.canvas, antialias: false, powerPreference: 'default' });
    this.dpr = Math.min(window.devicePixelRatio || 1, low ? 1.1 : 1.5);
    this.renderer.setPixelRatio(this.dpr);
    PX.value = this.dpr;
    this.renderer.shadowMap.enabled = true;
    this.renderer.shadowMap.type = THREE.PCFSoftShadowMap;
    this.renderer.shadowMap.autoUpdate = false;
    this.renderer.outputColorSpace = THREE.SRGBColorSpace;
    this.renderer.toneMapping = THREE.NoToneMapping;
    this.ink = new Ink(this.renderer);
    this.scene = new THREE.Scene();
    this.scene.background = new THREE.Color(0xf6e3c4);
    this.camera = new THREE.PerspectiveCamera(56, 1, 0.05, 60);
    this.room = new Room(this.scene);
    this.furniture = new Furniture(this.scene);
    this.books = new Books(this.scene);
    this.books.onChange = () => this.wake();
    this.ray = new THREE.Raycaster();
    this.mode = 'room';
    this.orbit = { yaw: -0.65, pitch: 0.78, dist: 7.2, tx: 0, tz: 0, ty: 0.9, vyaw: 0, vpitch: 0 };
    this.walk = { x: 0, z: 1, yaw: Math.PI, pitch: -0.05, vx: 0, vz: 0, stick: null, state: 'stand', seat: null, third: false };
    this.clock = new THREE.Clock();
    this.awakeUntil = 0;
    this.frameWanted = true;
    this.t = 0;
    window.addEventListener('resize', () => this.resize());
  }

  async start(onProgress) {
    onProgress?.(0.1, 'Fonts');
    await Bridge.fonts();
    onProgress?.(0.3, 'Your books');
    const data = await Bridge.data();
    this.data = data;
    this.layout = loadLayout();
    if (!this.layout.avatar) this.layout.avatar = defaultAvatar();
    this.tod = this.timeOfDay();
    onProgress?.(0.5, 'Building the room');
    this.books.setBooks(data.books || []);
    this.rebuild();
    this.ui = new UI(this);
    this.resize();
    onProgress?.(0.9, 'Lighting');
    // Compile shaders before the first frame, so the GPU doesn't get them all at once later.
    try { await this.renderer.compileAsync(this.scene, this.camera); } catch (e) { }
    this.bindInput();
    this.wake(2000);
    this.loop();
    onProgress?.(1, '');
  }

  timeOfDay() {
    const q = new URLSearchParams(location.search).get('tod');
    const pick = q || this.layout?.light;
    if (pick === 'day') return 0; if (pick === 'dusk') return 1; if (pick === 'night') return 2;
    const h = new Date(Bridge.now()).getHours();
    return h >= 7 && h < 17 ? 0 : h >= 17 && h < 20 ? 1 : 2;
  }

  /** Builds everything from the layout (after the plan changes). */
  rebuild() {
    this.room.build(this.layout, this.tod);
    this.furniture.build(this.layout, this.tod);
    this.books.build(this.layout, this.furniture);
    this.buildAvatar();
    this.renderer.shadowMap.needsUpdate = true;
    this.room.refreshShadows();
    this.scene.background.setHex([0xf6e3c4, 0xf0c9a8, 0x2a2440][this.tod]);
    this.wake();
  }

  /** After moving furniture: books follow their shelves, shadows redrawn. */
  refreshBooks() {
    this.books.build(this.layout, this.furniture);
    this.renderer.shadowMap.needsUpdate = true; this.room.refreshShadows();
    this.wake();
  }

  buildAvatar() {
    if (this.avatar) { this.avatar.removeFromParent(); this.avatar.traverse((o) => o.geometry?.dispose()); }
    this.avatar = buildAvatar(this.layout.avatar);
    this.scene.add(this.avatar);
    this.heldFor = null;
    const you = this.layout.you || { x: 0, z: 1, yaw: Math.PI };
    Object.assign(this.walk, { x: you.x, z: you.z, yaw: you.yaw });
    this.placeAvatar();
  }

  save() { saveLayout(this.layout); }

  resize() {
    const w = window.innerWidth, h = window.innerHeight;
    this.renderer.setSize(w, h, false);
    this.ink.setSize(w, h, this.dpr);
    this.camera.aspect = w / h; this.camera.updateProjectionMatrix();
    if (!this._fitted && this.layout) { this._fitted = true; this.orbit.dist = this.fitDist(); }
    this.wake();
  }

  /** Keep drawing for a while (ms). */
  wake(ms = 700) { this.awakeUntil = Math.max(this.awakeUntil, performance.now() + ms); this.frameWanted = true; }

  /** How far back the room view stands so the whole room fits the screen. */
  fitDist() {
    const { w, d } = this.layout.room;
    const r = Math.hypot(w, d) / 2 + 0.25;
    const vf = THREE.MathUtils.degToRad(this.camera.fov) / 2;
    const hf = Math.atan(Math.tan(vf) * this.camera.aspect);
    return Math.max(4, Math.min(r / Math.tan(Math.min(vf, hf)) * 0.92, 18));
  }

  setMode(m) {
    this.mode = m;
    if (m === 'walk') { this.walk.third = false; this.camera.fov = this.camera.aspect < 0.8 ? 76 : 62; }
    else { this.camera.fov = 56; this.standUp(true); }
    this.camera.updateProjectionMatrix();
    this.ui?.onMode(m);
    this.wake(1200);
  }

  // ————— Cameras —————
  updateCamera(dt) {
    const c = this.camera;
    if (this.mode === 'walk') {
      const w = this.walk;
      let eye = EYE, ex = w.x, ez = w.z;
      if (w.state === 'sit' || w.state === 'sitread') eye = (w.seatY ?? 0.45) + 0.72;
      if (w.state === 'lie' || w.state === 'lieread') eye = (w.seatY ?? 0.6) + 0.32;
      if (w.third) {
        const fx = Math.sin(w.yaw), fz = Math.cos(w.yaw), rx = fz, rz = -fx;
        if (w.state.startsWith('lie')) {
          // From above the foot of the bed, looking at you.
          const H = (this.layout.avatar?.height ?? 1.76);
          c.position.set(ex + fx * (H + 0.5) + rx * 0.5, (w.seatY ?? 0.6) + 1.5, ez + fz * (H + 0.5) + rz * 0.5);
          c.lookAt(ex + fx * 0.6, (w.seatY ?? 0.6) + 0.1, ez + fz * 0.6);
        } else if (w.state.startsWith('sit')) {
          // In front, a little to one side, as if someone across the room saw you reading.
          c.position.set(ex + fx * 2.0 + rx * 0.7, eye + 0.25, ez + fz * 2.0 + rz * 0.7);
          c.lookAt(ex, eye - 0.35, ez);
        } else {
          const back = 1.6;
          c.position.set(ex - fx * back, eye + 0.35, ez - fz * back);
          c.lookAt(ex + fx * 1.2, eye - 0.25, ez + fz * 1.2);
        }
      } else {
        c.position.set(ex, eye, ez);
        const look = new THREE.Vector3(Math.sin(w.yaw) * Math.cos(w.pitch), Math.sin(w.pitch), Math.cos(w.yaw) * Math.cos(w.pitch));
        c.lookAt(c.position.clone().add(look));
      }
      this.room.cutaway(c, false);
      this.avatar.visible = w.third;
      for (const rec of this.furniture.built.values()) rec.group.visible = true;
    } else {
      const o = this.orbit;
      if (!this.dragging) { o.yaw += o.vyaw * dt; o.pitch += o.vpitch * dt; o.vyaw *= Math.pow(0.04, dt); o.vpitch *= Math.pow(0.04, dt); }
      o.pitch = Math.max(this.mode === 'me' ? 0.02 : 0.25, Math.min(1.35, o.pitch));
      o.dist = Math.max(2.2, Math.min(this.fitDist() * 1.5, o.dist));
      const ty = o.ty ?? 0.9;
      c.position.set(o.tx + Math.sin(o.yaw) * Math.cos(o.pitch) * o.dist, ty + Math.sin(o.pitch) * o.dist, o.tz + Math.cos(o.yaw) * Math.cos(o.pitch) * o.dist);
      c.lookAt(o.tx, ty, o.tz);
      this.room.cutaway(c, true);
      this.avatar.visible = true;
      for (const rec of this.furniture.built.values()) {
        const wall = rec.info.wall ? rec.item.wall : rec.item.type === 'curtains' ? this.layout.windows.find((x) => x.id === rec.item.window)?.wall : null;
        if (wall) rec.group.visible = this.room.walls[wall]?.visible !== false;
      }
      if (Math.abs(o.vyaw) > 0.01 || Math.abs(o.vpitch) > 0.01) this.wake(100);
    }
  }

  placeAvatar() {
    const w = this.walk, av = this.avatar;
    if (!av) return;
    av.position.set(w.x, 0, w.z); av.rotation.set(0, w.yaw, 0);
    const st = w.state;
    if ((st === 'sit' || st === 'sitread') && w.seat) {
      pose(av, st, this.t);
      av.userData.joints.hips.position.y = w.seatY + 0.06;
      av.userData.joints.hips.position.z = -0.08;
    } else if ((st === 'lie' || st === 'lieread') && w.seat) {
      pose(av, st, this.t);
      av.rotation.set(-Math.PI / 2, w.yaw, 0, 'YXZ');
      // The figure's feet are its origin: put them down the bed so the head is on the pillow.
      const H = (this.layout.avatar?.height ?? 1.76) * 0.97;
      av.position.set(w.x + Math.sin(w.yaw) * H, w.seatY + 0.12, w.z + Math.cos(w.yaw) * H);
    } else pose(av, w.moving ? 'walk' : (w.holding ? 'read' : 'idle'), this.t, Math.min(1, w.speed * 1.4));
  }

  /** The open book in your hands while reading: on your lap in third person, in front of you in first. */
  updateHeld() {
    const w = this.walk;
    const reading = w.holding && (w.state.endsWith('read') || w.state === 'stand');
    const id = reading ? w.holding : null;
    if (this.heldFor !== id) {
      this.held?.removeFromParent(); this.held = null; this.heldFor = id;
      const b = id && this.books.byId.get(id);
      if (b) { this.held = openBook(b); }
    }
    if (!this.held) return;
    const first = this.mode === 'walk' && !w.third;
    if (first) {
      if (this.held.parent !== this.camera) { this.camera.add(this.held); if (!this.camera.parent) this.scene.add(this.camera); }
      this.held.position.set(0, -0.11, -0.36); this.held.rotation.set(-0.55, 0, 0); this.held.scale.setScalar(0.85);
    } else {
      const sp = this.avatar.userData.joints.spine;
      if (this.held.parent !== sp) sp.add(this.held);
      const lying = w.state.startsWith('lie');
      this.held.position.set(0, lying ? 0.62 : 0.34, lying ? 0.32 : 0.3);
      this.held.rotation.set(lying ? 1.2 : -0.85, Math.PI, 0); this.held.rotation.y = 0; this.held.scale.setScalar(1.1);
    }
  }

  // ————— Walking —————
  stepWalk(dt) {
    const w = this.walk;
    if (w.state !== 'stand') { w.moving = false; return false; }
    let mx = 0, mz = 0;
    if (w.stick) { mx = w.stick.x; mz = w.stick.y; }
    if (w.target) {
      const dx = w.target.x - w.x, dz = w.target.z - w.z, d = Math.hypot(dx, dz);
      if (d < 0.08) { w.target = null; }
      else {
        const want = Math.atan2(dx, dz);
        let dy = want - w.yaw; while (dy > Math.PI) dy -= Math.PI * 2; while (dy < -Math.PI) dy += Math.PI * 2;
        w.yaw += dy * Math.min(1, dt * 6);
        mz = -Math.min(1, d * 2);
      }
    }
    const speed = 1.3;
    const fx = Math.sin(w.yaw), fz = Math.cos(w.yaw);
    const rx = -fz, rz = fx;
    let vx = (fx * -mz + rx * -mx) * speed, vz = (fz * -mz + rz * -mx) * speed;
    if (w.stick && Math.abs(mx) > 0.2 && Math.abs(mz) < 0.4) { w.yaw -= mx * dt * 1.6; vx = fx * -mz * speed; vz = fz * -mz * speed; }
    w.speed = Math.hypot(vx, vz) / speed;
    w.moving = w.speed > 0.05;
    if (!w.moving) return false;
    let nx = w.x + vx * dt, nz = w.z + vz * dt;
    // Walls and furniture: slide along them.
    const R = 0.22, { w: RW, d: RD } = this.layout.room;
    nx = Math.max(-RW / 2 + R, Math.min(RW / 2 - R, nx)); nz = Math.max(-RD / 2 + R, Math.min(RD / 2 - R, nz));
    for (const [x0, z0, x1, z1] of this.colliders || []) {
      if (nx > x0 - R && nx < x1 + R && nz > z0 - R && nz < z1 + R) {
        const inX = w.x > x0 - R && w.x < x1 + R, inZ = w.z > z0 - R && w.z < z1 + R;
        if (!inX) nx = w.x; else if (!inZ) nz = w.z; else { nx = w.x; nz = w.z; }
      }
    }
    w.x = nx; w.z = nz;
    return true;
  }

  sitOn(rec) {
    const w = this.walk, info = rec.info, g = rec.group;
    const bed = !!info.bed && w.wantLie;
    w.prev = { x: w.x, z: w.z, yaw: w.yaw };
    g.updateMatrixWorld(true);
    if (bed) {
      const head = new THREE.Vector3(0, 0, info.bed.headZ + 0.05).applyMatrix4(g.matrixWorld);
      w.x = head.x; w.z = head.z; w.yaw = g.rotation.y; w.seatY = info.bed.y; w.state = 'lie'; w.pitch = 0.1;
    } else {
      const spot = new THREE.Vector3(info.seat.side ? 0 : 0, 0, info.seat.z ?? 0).applyMatrix4(g.matrixWorld);
      w.x = spot.x; w.z = spot.z; w.yaw = g.rotation.y; w.seatY = info.seat.y; w.state = 'sit'; w.pitch = -0.12;
    }
    w.seat = rec.item.id;
    this.placeAvatar(); this.wake(1200);
  }

  standUp(quiet) {
    const w = this.walk;
    if (w.state === 'stand') return;
    if (w.prev) Object.assign(w, w.prev);
    w.state = 'stand'; w.seat = null; w.pitch = -0.05;
    this.ui?.closeReader();
    this.placeAvatar(); if (!quiet) this.wake(800);
  }

  // ————— Input —————
  bindInput() {
    const el = this.canvas;
    const pts = new Map();
    let start = null, moved = false, pinch0 = 0;
    el.addEventListener('pointerdown', (e) => {
      el.setPointerCapture(e.pointerId);
      pts.set(e.pointerId, { x: e.clientX, y: e.clientY });
      if (pts.size === 1) { start = { x: e.clientX, y: e.clientY, t: performance.now() }; moved = false; this.dragging = true; this.beginDrag(e); }
      if (pts.size === 2) { const [a, b] = [...pts.values()]; pinch0 = Math.hypot(a.x - b.x, a.y - b.y); this.cancelItemDrag(); }
      this.wake();
    });
    el.addEventListener('pointermove', (e) => {
      if (!pts.has(e.pointerId)) return;
      const p = pts.get(e.pointerId), dx = e.clientX - p.x, dy = e.clientY - p.y;
      p.x = e.clientX; p.y = e.clientY;
      if (start && Math.hypot(e.clientX - start.x, e.clientY - start.y) > 8) moved = true;
      if (pts.size === 2) {
        const [a, b] = [...pts.values()]; const d = Math.hypot(a.x - b.x, a.y - b.y);
        if (pinch0 > 0 && this.mode === 'room') { this.orbit.dist *= pinch0 / d; }
        if (pinch0 > 0 && this.mode === 'walk') { this.camera.fov = Math.max(35, Math.min(75, this.camera.fov * pinch0 / d)); this.camera.updateProjectionMatrix(); }
        pinch0 = d; this.wake(); return;
      }
      if (this.itemDrag) { this.moveItemDrag(e); this.wake(); return; }
      if (!moved) return;
      const k = 0.0055;
      if (this.mode === 'room') { this.orbit.yaw -= dx * k; this.orbit.pitch += dy * k; this.orbit.vyaw = -dx * k * 50; this.orbit.vpitch = dy * k * 50; }
      if (this.mode === 'walk') { this.walk.yaw -= dx * k * 0.9; this.walk.pitch = Math.max(-1.1, Math.min(1.1, this.walk.pitch - dy * k * 0.9)); }
      this.wake();
    });
    const up = (e) => {
      if (!pts.has(e.pointerId)) return;
      pts.delete(e.pointerId);
      if (pts.size === 0) {
        this.dragging = false;
        if (this.itemDrag) { this.endItemDrag(); }
        else if (start && !moved && performance.now() - start.t < 450) this.tap(e);
        start = null;
      }
      this.wake();
    };
    el.addEventListener('pointerup', up); el.addEventListener('pointercancel', up);
    el.addEventListener('wheel', (e) => { if (this.mode === 'room') { this.orbit.dist *= Math.exp(e.deltaY * 0.001); this.wake(); } }, { passive: true });
    window.__back = () => this.ui.back();
  }

  hitAt(e, filter) {
    const r = this.canvas.getBoundingClientRect();
    const v = new THREE.Vector2(((e.clientX - r.left) / r.width) * 2 - 1, -((e.clientY - r.top) / r.height) * 2 + 1);
    this.ray.setFromCamera(v, this.camera);
    const objs = [this.room.group, this.furniture.group, this.books.group];
    const hits = this.ray.intersectObjects(objs, true).filter((h) => h.object.visible && isShown(h.object) && h.object.userData.kind !== 'glass' && h.object.userData.kind !== 'view');
    return filter ? hits.filter(filter) : hits;
  }

  tap(e) {
    const hits = this.hitAt(e);
    const h = hits[0];
    if (!h) { this.ui.select(null); return; }
    const book = this.books.pick(h);
    const itemId = findItemId(h.object);
    if (this.mode === 'room') {
      if (this.ui.placingBook && (itemId || book)) { this.ui.dropBook(h, itemId); return; }
      this.ui.select(itemId ? this.furniture.built.get(itemId) : null, h);
      return;
    }
    if (this.mode === 'walk') {
      const near = (p) => Math.hypot(p.x - this.walk.x, p.z - this.walk.z) < 2.4 || this.walk.state !== 'stand';
      if (this.ui.placingBook && near(h.point)) { this.ui.dropBook(h, itemId); return; }
      if (book && near(h.point)) { this.ui.bookCard(book, h); return; }
      if (itemId) {
        const rec = this.furniture.built.get(itemId);
        if (rec && (rec.info.seat || rec.info.bed || rec.info.light || rec.info.levels)) { this.ui.useCard(rec, h); return; }
      }
      if (h.object.userData.kind === 'floor' && this.walk.state === 'stand') { this.walk.target = { x: h.point.x, z: h.point.z }; this.wake(4000); }
    }
  }

  // Dragging furniture in the room view: press on the selected piece, then slide it on the floor.
  beginDrag(e) {
    if (this.mode !== 'room' || !this.ui.selected) return;
    const hits = this.hitAt(e);
    const id = hits[0] && findItemId(hits[0].object);
    const rec = this.ui.selected;
    if (!id || id !== rec.item.id || rec.item.on || rec.info.wall || rec.item.type === 'curtains') return;
    const plane = new THREE.Plane(new THREE.Vector3(0, 1, 0), 0);
    const p = new THREE.Vector3(); this.ray.ray.intersectPlane(plane, p);
    this.itemDrag = { rec, off: { x: rec.group.position.x - p.x, z: rec.group.position.z - p.z } };
  }
  moveItemDrag(e) {
    const d = this.itemDrag; if (!d) return;
    const r = this.canvas.getBoundingClientRect();
    this.ray.setFromCamera(new THREE.Vector2(((e.clientX - r.left) / r.width) * 2 - 1, -((e.clientY - r.top) / r.height) * 2 + 1), this.camera);
    const p = new THREE.Vector3(); if (!this.ray.ray.intersectPlane(new THREE.Plane(new THREE.Vector3(0, 1, 0), 0), p)) return;
    const s = this.furniture.snap(d.rec, p.x + d.off.x, p.z + d.off.z);
    Object.assign(d.rec.item, { x: s.x, z: s.z, rot: s.rot });
    this.furniture.replace(d.rec.item.id);
    this.ui.ring(d.rec);
    d.moved = true;
  }
  endItemDrag() {
    const d = this.itemDrag; this.itemDrag = null;
    if (d?.moved) { this.colliders = this.furniture.colliders(); this.refreshBooks(); this.save(); this.ui.select(d.rec); }
  }
  cancelItemDrag() { if (this.itemDrag) this.endItemDrag(); }

  loop() {
    const tick = () => {
      requestAnimationFrame(tick);
      const now = performance.now();
      const dt = Math.min(0.05, this.clock.getDelta());
      const busy = now < this.awakeUntil || this.walk.stick || this.walk.target || this.ui?.animating;
      if (!busy && !this.frameWanted) return;
      // Busy: up to 60 fps. Settling: 12 fps for a moment. Then nothing until a touch.
      this.t += dt;
      if (this.mode === 'walk' && this.stepWalk(dt)) { this.wake(300); if (this.walk.moving) this.saveYou(); }
      this.updateCamera(dt);
      this.placeAvatar();
      this.updateHeld();
      this.ui?.frame(dt);
      this.ink.render(this.scene, this.camera);
      this.frameWanted = false;
      if (!this.readyOnce) { this.readyOnce = true; setTimeout(() => Bridge.ready(), 60); }
    };
    this.colliders = this.furniture.colliders();
    tick();
  }

  saveYou() {
    clearTimeout(this._youT);
    this._youT = setTimeout(() => { this.layout.you = { x: this.walk.x, z: this.walk.z, yaw: this.walk.yaw }; this.save(); }, 800);
  }
}

function isShown(o) { while (o) { if (!o.visible) return false; o = o.parent; } return true; }
function findItemId(o) { while (o) { if (o.userData?.itemId) return o.userData.itemId; o = o.parent; } return null; }

const app = new App();
window.__corner = app;
const bar = document.querySelector('#loading .bar i'), msg = document.querySelector('#loading p');
app.start((p, m) => { if (bar) bar.style.width = (p * 100) + '%'; if (msg) msg.textContent = m; })
  .then(() => document.getElementById('loading')?.classList.add('gone'))
  .catch((e) => { console.error(e); if (msg) msg.textContent = 'Couldn\'t build the room: ' + e.message; Bridge.ready(); });
