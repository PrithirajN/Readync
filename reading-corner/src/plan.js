// The floor plan, drawn like a sketch on paper: walls in thick ink, the door's swing, windows as
// double lines, furniture as its footprint. Drag furniture, slide the door and windows along the
// walls (or onto another wall), drag the corner to resize the room. Tap a window to change its style.
import * as THREE from 'three';
import { BILLY, catalogEntry } from './catalog.js';
import { wallFrame, onWall, WINDOW_STYLES, newId } from './layout.js';

const INK = '#1b1622';

export class Plan {
  constructor(app, canvas, ui) {
    this.app = app; this.c = canvas; this.ui = ui; this.g = canvas.getContext('2d');
    this.drag = null;
    canvas.addEventListener('pointerdown', (e) => this.down(e));
    canvas.addEventListener('pointermove', (e) => this.move(e));
    canvas.addEventListener('pointerup', (e) => this.up(e));
    canvas.addEventListener('pointercancel', (e) => this.up(e));
  }

  open() { this.on = true; this.resize(); this.draw(); this.ui.hint('Drag furniture, the door or a window · drag the corner to resize · tap a window to change it', 6000); }
  close() { this.on = false; }

  resize() {
    const dpr = Math.min(2, window.devicePixelRatio || 1);
    this.c.width = innerWidth * dpr; this.c.height = innerHeight * dpr; this.dpr = dpr;
    const L = this.app.layout.room;
    const top = 90, bottom = innerHeight * 0.36, side = 46;
    const avW = innerWidth - side * 2, avH = innerHeight - top - bottom;
    this.s = Math.min(avW / L.w, avH / L.d);
    this.ox = innerWidth / 2; this.oy = top + avH / 2;
  }
  // Room metres <-> screen px.
  P(x, z) { return [this.ox + x * this.s, this.oy + z * this.s]; }
  M(px, py) { return [(px - this.ox) / this.s, (py - this.oy) / this.s]; }

  draw() {
    if (!this.on) return;
    const g = this.g, L = this.app.layout, R = L.room;
    g.setTransform(this.dpr, 0, 0, this.dpr, 0, 0);
    g.fillStyle = '#fff6e4'; g.fillRect(0, 0, innerWidth, innerHeight);
    // Grid paper, 50 cm squares.
    g.strokeStyle = 'rgba(92,196,189,0.25)'; g.lineWidth = 1;
    for (let x = -20; x <= 20; x++) { const [px] = this.P(x * 0.5, 0); if (px < 0 || px > innerWidth) continue; g.beginPath(); g.moveTo(px, 0); g.lineTo(px, innerHeight); g.stroke(); }
    for (let z = -20; z <= 20; z++) { const [, py] = this.P(0, z * 0.5); if (py < 0 || py > innerHeight) continue; g.beginPath(); g.moveTo(0, py); g.lineTo(innerWidth, py); g.stroke(); }
    // Floor.
    const [x0, z0] = this.P(-R.w / 2, -R.d / 2), [x1, z1] = this.P(R.w / 2, R.d / 2);
    g.fillStyle = '#f3d2a6'; g.fillRect(x0, z0, x1 - x0, z1 - z0);
    // Furniture footprints (rugs first, then the rest).
    const recs = [...this.app.furniture.built.values()].sort((a, b) => (a.info.flat ? -1 : 0) - (b.info.flat ? -1 : 0));
    for (const rec of recs) {
      const it = rec.item;
      if (it.on || it.type === 'curtains') continue;
      if (rec.info.wall) { this.wallThing(rec); continue; }
      const p = rec.group.position, a = rec.group.rotation.y, { w, d } = rec.info;
      g.save(); const [px, py] = this.P(p.x, p.z); g.translate(px, py); g.rotate(-a);
      const col = it.type === 'billy' ? '#fffaf0' : '#' + new THREE.Color(it.color ?? 0xdddddd).getHexString();
      g.fillStyle = col; g.globalAlpha = rec.info.flat ? 0.55 : 1;
      g.beginPath();
      if (it.type === 'rug' && it.variant === 'round') g.arc(0, 0, w / 2 * this.s, 0, Math.PI * 2); else g.rect(-w / 2 * this.s, -d / 2 * this.s, w * this.s, d * this.s);
      g.fill(); g.globalAlpha = 1;
      g.strokeStyle = INK; g.lineWidth = this.ui.selected === rec ? 3.5 : 2; g.stroke();
      // Front edge marked.
      if (!rec.info.flat) { g.lineWidth = 4; g.beginPath(); g.moveTo(-w / 2 * this.s + 3, d / 2 * this.s - 3); g.lineTo(w / 2 * this.s - 3, d / 2 * this.s - 3); g.stroke(); }
      if (it.type === 'billy') { // shelves as lines
        g.lineWidth = 1; g.beginPath(); g.moveTo(-w / 2 * this.s, 0); g.lineTo(w / 2 * this.s, 0); g.stroke();
        const ext = [...this.app.furniture.built.values()].some((r) => r.item.on === it.id);
        if (ext) { g.fillStyle = INK; g.beginPath(); g.arc(w / 2 * this.s - 7, -d / 2 * this.s + 7, 3, 0, Math.PI * 2); g.fill(); }
      }
      g.restore();
      g.fillStyle = INK; g.textAlign = 'center';
      const name = it.type === 'billy' ? BILLY[it.variant].name.match(/(\d+)×28×(\d+)/)?.slice(1).join('×') : catalogEntry(it.type)?.name;
      // Name inside the piece if it fits, else only when it's picked.
      g.font = `600 ${it.type === 'billy' ? 10 : 11}px Inter, sans-serif`;
      const fits = g.measureText(name || '').width < Math.max(w, d) * this.s - 6;
      if ((fits && !rec.info.flat && it.type !== 'billy') || this.ui.selected === rec) g.fillText(name || '', px, py + 4);
    }
    // You.
    const w = this.app.walk; const [yx, yz] = this.P(w.x, w.z);
    g.fillStyle = '#f0645a'; g.beginPath(); g.arc(yx, yz, 8, 0, Math.PI * 2); g.fill(); g.strokeStyle = INK; g.lineWidth = 2; g.stroke();
    g.beginPath(); g.moveTo(yx + Math.sin(w.yaw) * 8, yz + Math.cos(w.yaw) * 8); g.lineTo(yx + Math.sin(w.yaw) * 16, yz + Math.cos(w.yaw) * 16); g.stroke();
    // Walls, then openings over them.
    g.strokeStyle = INK; g.lineWidth = 9; g.lineJoin = 'miter';
    g.strokeRect(x0 - 4.5, z0 - 4.5, x1 - x0 + 9, z1 - z0 + 9);
    this.opening(L.door, true);
    for (const win of L.windows) this.opening(win, false);
    // Size labels and the resize corner.
    g.fillStyle = INK; g.font = '700 14px YoungSerif, Georgia, serif'; g.textAlign = 'center';
    g.fillText(`${R.w.toFixed(2)} m`, (x0 + x1) / 2, z0 - 16);
    g.save(); g.translate(x0 - 18, (z0 + z1) / 2); g.rotate(-Math.PI / 2); g.fillText(`${R.d.toFixed(2)} m`, 0, 0); g.restore();
    g.fillStyle = '#ffe08a'; g.beginPath(); g.arc(x1 + 4, z1 + 4, 13, 0, Math.PI * 2); g.fill(); g.lineWidth = 2.5; g.stroke();
    g.beginPath(); g.moveTo(x1 - 2, z1 + 10); g.lineTo(x1 + 10, z1 - 2); g.moveTo(x1 + 4, z1 + 10); g.lineTo(x1 + 10, z1 + 4); g.stroke();
    g.font = '600 11px Inter'; g.fillText('N', this.ox, z0 - 34);
  }

  opening(o, isDoor) {
    const g = this.g, R = this.app.layout.room;
    const f = wallFrame(R, o.wall);
    const a = o.at - o.width / 2, b = o.at + o.width / 2;
    const [ax, az] = this.P(f.ax + f.dx * a, f.az + f.dz * a), [bx, bz] = this.P(f.ax + f.dx * b, f.az + f.dz * b);
    // Clear the wall there.
    g.strokeStyle = '#fff6e4'; g.lineWidth = 11; g.beginPath(); g.moveTo(ax, az); g.lineTo(bx, bz); g.stroke();
    const nx = f.nx, nz = f.nz;
    if (isDoor) {
      const hinge = o.hinge === 'left' ? [ax, az] : [bx, bz], free = o.hinge === 'left' ? [bx, bz] : [ax, az];
      const r = o.width * this.s;
      const ang0 = Math.atan2(free[1] - hinge[1], free[0] - hinge[0]);
      const open = Math.atan2(nz, nx);
      g.strokeStyle = INK; g.lineWidth = 1.5; g.setLineDash([4, 4]);
      g.beginPath(); g.arc(hinge[0], hinge[1], r, Math.min(ang0, open), Math.max(ang0, open) - (Math.max(ang0, open) - Math.min(ang0, open) > Math.PI ? 2 * Math.PI : 0)); g.stroke();
      g.setLineDash([]); g.lineWidth = 3; g.beginPath(); g.moveTo(hinge[0], hinge[1]); g.lineTo(hinge[0] + nx * r, hinge[1] + nz * r); g.stroke();
      g.fillStyle = INK; g.font = '600 11px Inter'; g.textAlign = 'center';
      g.save(); g.translate((ax + bx) / 2 - nx * 18, (az + bz) / 2 - nz * 18); if (nx) g.rotate(-Math.PI / 2 * nx); g.fillText('door', 0, 4); g.restore();
    } else {
      g.strokeStyle = INK; g.lineWidth = 2;
      for (const k of [-3.5, 3.5]) { g.beginPath(); g.moveTo(ax - nx * k, az - nz * k); g.lineTo(bx - nx * k, bz - nz * k); g.stroke(); }
      g.lineWidth = 2; g.beginPath(); g.moveTo(ax, az); g.lineTo(ax - nx * 0.01, az - nz * 0.01); g.stroke();
      g.strokeStyle = '#5cc4bd'; g.lineWidth = 3; g.beginPath(); g.moveTo(ax, az); g.lineTo(bx, bz); g.stroke();
      const st = WINDOW_STYLES.find((s) => s.id === o.style)?.name || 'window';
      g.fillStyle = INK; g.font = '600 11px Inter'; g.textAlign = 'center';
      g.save(); g.translate((ax + bx) / 2 - nx * 20, (az + bz) / 2 - nz * 20); if (nx) g.rotate(-Math.PI / 2 * nx);
      g.fillText(st.toLowerCase() + ' window', 0, 4); g.restore();
    }
  }

  wallThing(rec) {
    const it = rec.item, R = this.app.layout.room, f = wallFrame(R, it.wall);
    const a = it.at - rec.info.w / 2, b = it.at + rec.info.w / 2;
    const [ax, az] = this.P(f.ax + f.dx * a + f.nx * 0.08, f.az + f.dz * a + f.nz * 0.08), [bx, bz] = this.P(f.ax + f.dx * b + f.nx * 0.08, f.az + f.dz * b + f.nz * 0.08);
    const g = this.g; g.strokeStyle = '#f0645a'; g.lineWidth = 4; g.beginPath(); g.moveTo(ax, az); g.lineTo(bx, bz); g.stroke();
  }

  // ————— Touch —————
  hit(px, py) {
    const L = this.app.layout, R = L.room;
    const [x1, z1] = this.P(R.w / 2, R.d / 2);
    if (Math.hypot(px - x1 - 4, py - z1 - 4) < 24) return { kind: 'corner' };
    const [mx, mz] = this.M(px, py);
    const nearOpening = (o) => { const p = onWall(R, o.wall, o.at, 0); return Math.hypot(mx - p.x, mz - p.z) < Math.max(o.width / 2, 0.25) && distToWall(R, o.wall, mx, mz) < 0.35; };
    if (nearOpening(L.door)) return { kind: 'door', ref: L.door };
    for (const w of L.windows) if (nearOpening(w)) return { kind: 'window', ref: w };
    // Furniture, smallest first (so a lamp beside a sofa can be picked).
    const recs = [...this.app.furniture.built.values()].filter((r) => !r.item.on && r.item.type !== 'curtains').sort((a, b) => a.info.w * a.info.d - b.info.w * b.info.d);
    for (const rec of recs) {
      if (rec.info.wall) { const p = onWall(R, rec.item.wall, rec.item.at, 0.08); if (distToWall(R, rec.item.wall, mx, mz) < 0.16 && Math.hypot(mx - p.x, mz - p.z) < rec.info.w / 2 + 0.05) return { kind: 'wallitem', rec }; continue; }
      const p = rec.group.position, a = -rec.group.rotation.y;
      const lx = (mx - p.x) * Math.cos(a) - (mz - p.z) * Math.sin(a), lz = (mx - p.x) * Math.sin(a) + (mz - p.z) * Math.cos(a);
      if (Math.abs(lx) < rec.info.w / 2 + 0.04 && Math.abs(lz) < rec.info.d / 2 + 0.04) return { kind: 'item', rec, off: [p.x - mx, p.z - mz] };
    }
    return null;
  }

  down(e) {
    this.c.setPointerCapture(e.pointerId);
    const h = this.hit(e.clientX, e.clientY);
    this.drag = h ? { ...h, x: e.clientX, y: e.clientY, moved: false } : null;
  }
  move(e) {
    const d = this.drag; if (!d) return;
    if (Math.hypot(e.clientX - d.x, e.clientY - d.y) > 6) d.moved = true;
    if (!d.moved) return;
    const L = this.app.layout, R = L.room;
    const [mx, mz] = this.M(e.clientX, e.clientY);
    if (d.kind === 'item') {
      const s = this.app.furniture.snap(d.rec, mx + d.off[0], mz + d.off[1]);
      Object.assign(d.rec.item, { x: s.x, z: s.z, rot: s.rot }); this.app.furniture.replace(d.rec.item.id);
    } else if (d.kind === 'door' || d.kind === 'window' || d.kind === 'wallitem') {
      const o = d.ref || d.rec.item;
      const wall = nearestWall(R, mx, mz);
      const f = wallFrame(R, wall);
      const width = o.width ?? d.rec.info.w;
      let at = (mx - f.ax) * f.dx + (mz - f.az) * f.dz;
      at = Math.round(Math.max(width / 2 + 0.1, Math.min(f.len - width / 2 - 0.1, at)) * 20) / 20;
      // Openings can't overlap each other.
      if (d.kind !== 'wallitem') {
        const others = [L.door, ...L.windows].filter((x) => x !== o && x.wall === wall);
        if (others.some((x) => Math.abs(x.at - at) < (x.width + width) / 2 + 0.08)) return;
      }
      o.wall = wall; o.at = at;
      if (d.kind === 'wallitem') this.app.furniture.replace(d.rec.item.id);
      d.dirtyRoom = d.kind !== 'wallitem';
    } else if (d.kind === 'corner') {
      const w = Math.round(Math.max(2.4, Math.min(8, Math.abs(mx) * 2)) * 20) / 20, dd = Math.round(Math.max(2.4, Math.min(8, Math.abs(mz) * 2)) * 20) / 20;
      const kx = w / R.w, kz = dd / R.d;
      // Keep furniture and openings where they are relative to the walls.
      for (const it of L.items) if (!it.on && it.x != null) { it.x *= kx; it.z *= kz; }
      for (const o of [L.door, ...L.windows]) { const len = o.wall === 'N' || o.wall === 'S' ? R.w : R.d; o.at = o.at / len * ((o.wall === 'N' || o.wall === 'S') ? w : dd); }
      R.w = w; R.d = dd;
      d.dirtyRoom = true;
    }
    this.draw();
  }
  up(e) {
    const d = this.drag; this.drag = null;
    if (!d) { this.ui.select(null); this.draw(); return; }
    if (!d.moved) {
      if (d.kind === 'item' || d.kind === 'wallitem') { this.ui.select(d.rec); this.draw(); }
      if (d.kind === 'window') this.windowCard(d.ref);
      if (d.kind === 'door') this.doorCard();
      return;
    }
    if (d.dirtyRoom) { this.settle(); } else { this.app.colliders = this.app.furniture.colliders(); this.app.refreshBooks(); this.app.save(); }
    this.draw();
  }

  /** The room changed shape: rebuild it, keep pieces inside and against their walls. */
  settle() {
    const app = this.app;
    app.rebuild();
    for (const rec of app.furniture.built.values()) {
      if (rec.item.on || rec.info.wall || rec.item.type === 'curtains' || rec.item.x == null) continue;
      const s = app.furniture.snap(rec, rec.item.x, rec.item.z); Object.assign(rec.item, { x: s.x, z: s.z, rot: s.rot }); app.furniture.replace(rec.item.id);
    }
    app.colliders = app.furniture.colliders(); app.refreshBooks(); app.save(); this.resize(); this.draw();
  }

  windowCard(w) {
    const L = this.app.layout;
    const h = `<h3>Window</h3><div class="pills">${WINDOW_STYLES.map((s) => `<button data-a="wstyle" data-k="${s.id}" class="${w.style === s.id ? 'on' : ''}">${s.name}</button>`).join('')}</div>
      <div class="steps"><span>Width ${Math.round(w.width * 100)} cm</span><button class="stamp round" data-a="wnar">−</button><button class="stamp round" data-a="wwid">+</button></div>
      <div class="steps"><span>Height ${Math.round(w.height * 100)} cm</span><button class="stamp round" data-a="wlow">−</button><button class="stamp round" data-a="whi">+</button></div>
      <div class="row">${L.windows.length < 3 ? '<button class="stamp" data-a="wadd">Another window</button>' : ''}${L.windows.length > 1 ? '<button class="stamp" data-a="wdel">Remove this one</button>' : ''}</div>`;
    const redo = () => { this.settle(); this.windowCard(w); };
    this.ui.showCard(h, {
      wstyle: (b) => { w.style = b.dataset.k; if (w.style === 'round') { w.width = Math.min(w.width, 1.0); w.height = w.width; } redo(); },
      wnar: () => { w.width = Math.max(0.5, w.width - 0.1); redo(); }, wwid: () => { w.width = Math.min(2.6, w.width + 0.1); redo(); },
      wlow: () => { w.height = Math.max(0.5, w.height - 0.1); redo(); }, whi: () => { w.height = Math.min(L.room.h - w.sill - 0.2, w.height + 0.1); redo(); },
      wadd: () => { const wall = ['N', 'S', 'E', 'W'].find((x) => x !== L.door.wall && !L.windows.some((y) => y.wall === x)) || 'S'; L.windows.push({ id: newId('w'), wall, at: (wall === 'N' || wall === 'S' ? L.room.w : L.room.d) / 2, width: 1.0, height: 1.2, sill: 0.85, style: 'sash', color: 0xfff8ea }); this.settle(); },
      wdel: () => { L.windows = L.windows.filter((x) => x !== w); L.items = L.items.filter((i) => !(i.type === 'curtains' && i.window === w.id)); this.ui.hideCard(); this.settle(); },
    });
  }

  doorCard() {
    const d = this.app.layout.door;
    const h = `<h3>Door</h3><div class="pills">${[0.76, 0.86, 0.96].map((x) => `<button data-a="dw" data-k="${x}" class="${d.width === x ? 'on' : ''}">${Math.round(x * 100)} cm</button>`).join('')}</div>
      <div class="pills"><button data-a="dh" data-k="left" class="${d.hinge === 'left' ? 'on' : ''}">Hinged left</button><button data-a="dh" data-k="right" class="${d.hinge !== 'left' ? 'on' : ''}">Hinged right</button></div>`;
    this.ui.showCard(h, {
      dw: (b) => { d.width = Number(b.dataset.k); this.settle(); this.doorCard(); },
      dh: (b) => { d.hinge = b.dataset.k; this.settle(); this.doorCard(); },
    });
  }
}

function distToWall(R, wall, x, z) {
  if (wall === 'N') return Math.abs(z + R.d / 2); if (wall === 'S') return Math.abs(z - R.d / 2);
  if (wall === 'W') return Math.abs(x + R.w / 2); return Math.abs(x - R.w / 2);
}
function nearestWall(R, x, z) { return ['N', 'E', 'S', 'W'].map((w) => [w, distToWall(R, w, x, z)]).sort((a, b) => a[1] - b[1])[0][0]; }
