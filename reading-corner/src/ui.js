// The panels over the room: modes, the furnishing sheet, a picked piece's card, walking controls,
// what you can do with a seat, a lamp or a book, the reader, and the avatar maker.
import * as THREE from 'three';
import { Bridge } from './bridge.js';
import { CATALOG, BILLY, BILLY_COLORS, catalogEntry, PASTELS, WOODS } from './catalog.js';
import { extFor } from './furnish.js';
import { newId, WINDOW_STYLES } from './layout.js';
import { FLOORS } from './textures.js';
import { AVATAR_OPTIONS, NAMES, buildAvatar, pose } from './avatar.js';
import { Plan } from './plan.js';
import { genreOf } from './books.js';

const $ = (s, r = document) => r.querySelector(s);
const hexCss = (c) => '#' + new THREE.Color(c).getHexString();
const esc = (s) => String(s ?? '').replace(/[&<>"]/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
const ICON = {
  x: '<path d="M6 6l12 12M18 6L6 18"/>',
  plus: '<path d="M12 5v14M5 12h14"/>',
  rotate: '<path d="M4 12a8 8 0 1 0 3-6.2"/><path d="M4 4v4h4"/>',
  trash: '<path d="M5 7h14M10 7V5h4v2M7 7l1 12h8l1-12"/>',
  dice: '<rect x="4" y="4" width="16" height="16" rx="3"/><circle cx="9" cy="9" r="1.2" fill="currentColor"/><circle cx="15" cy="15" r="1.2" fill="currentColor"/><circle cx="15" cy="9" r="1.2" fill="currentColor"/><circle cx="9" cy="15" r="1.2" fill="currentColor"/>',
  sun: '<circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M2 12h2M20 12h2M5 5l1.5 1.5M17.5 17.5L19 19M5 19l1.5-1.5M17.5 6.5L19 5"/>',
  eye: '<path d="M2 12s4-7 10-7 10 7 10 7-4 7-10 7S2 12 2 12z"/><circle cx="12" cy="12" r="3"/>',
  up: '<path d="M12 19V5M6 11l6-6 6 6"/>',
};
const svg = (n) => `<svg viewBox="0 0 24 24">${ICON[n]}</svg>`;

export class UI {
  constructor(app) {
    this.app = app;
    this.hud = $('#hud');
    this.selected = null;
    this.placingBook = null;
    this.hud.innerHTML = `
      <div class="top">
        <button class="stamp round" data-a="close">${svg('x')}</button>
        <div class="tabs">
          <button data-m="room" class="on">Room</button><button data-m="plan">Plan</button><button data-m="walk">Walk</button><button data-m="me">Me</button>
        </div>
        <span class="grow"></span>
        <button class="stamp round" data-a="light">${svg('sun')}</button>
      </div>
      <div class="hint" id="hint"></div>
      <button class="stamp big add" data-a="add">${svg('plus')} Add</button>
      <div class="sheet hidden" id="sheet"></div>
      <div class="card hidden" id="card"></div>
      <div class="stick hidden" id="stick"><i></i></div>
      <button class="stamp seeme hidden" data-a="seeme">${svg('eye')} See me</button>
      <div class="reader hidden" id="reader"></div>
      <div class="toast" id="toast"></div>
      <canvas id="plan" class="hidden"></canvas>
      <div class="maker hidden" id="maker"></div>`;
    this.hud.addEventListener('click', (e) => this.click(e));
    this.plan = new Plan(app, $('#plan'), this);
    this.bindStick();
    this.onMode('room');
    this.hint('Drag to look round · tap a piece to change it · Add to furnish', 5000);
  }

  // ————— General —————
  click(e) {
    const b = e.target.closest('[data-a],[data-m],[data-c],[data-v],[data-add],[data-o]');
    if (!b) return;
    Bridge.haptic('tick');
    if (b.dataset.m) { this.app.setMode(b.dataset.m); return; }
    const a = b.dataset.a;
    if (a === 'close') { if (!this.back()) Bridge.close(); return; }
    if (a === 'light') return this.lightMenu();
    if (a === 'add') return this.openSheet();
    if (a === 'seeme') { this.app.walk.third = !this.app.walk.third; b.classList.toggle('on', this.app.walk.third); this.app.wake(); return; }
    if (b.dataset.add) return this.addItem(b.dataset.add, b.dataset.variant);
    this.actions?.[a]?.(b);
    if (this.app.mode === 'plan') this.plan.draw();
  }

  toast(t, ms = 2400) { const el = $('#toast'); el.textContent = t; el.classList.add('show'); clearTimeout(this._tt); this._tt = setTimeout(() => el.classList.remove('show'), ms); }
  hint(t, ms = 3500) { const el = $('#hint'); el.textContent = t; el.classList.toggle('show', !!t); clearTimeout(this._ht); if (t) this._ht = setTimeout(() => el.classList.remove('show'), ms); }

  /** Back: close what's open first. True if something was closed. */
  back() {
    if (!$('#reader').classList.contains('hidden')) { this.closeReader(); return true; }
    if (this.placingBook) { this.cancelPlacing(); return true; }
    if (!$('#sheet').classList.contains('hidden')) { this.closeSheet(); return true; }
    if (!$('#card').classList.contains('hidden')) { this.select(null); this.hideCard(); return true; }
    if (this.app.walk.state !== 'stand') { this.app.standUp(); return true; }
    if (this.app.mode !== 'room') { this.app.setMode('room'); return true; }
    return false;
  }

  onMode(m) {
    this.hud.querySelectorAll('.tabs button').forEach((b) => b.classList.toggle('on', b.dataset.m === m));
    $('.add').classList.toggle('hidden', m !== 'room' && m !== 'plan');
    $('#stick').classList.toggle('hidden', m !== 'walk');
    $('.seeme').classList.toggle('hidden', m !== 'walk');
    $('#plan').classList.toggle('hidden', m !== 'plan');
    $('#maker').classList.toggle('hidden', m !== 'me');
    this.closeSheet(); this.hideCard(); this.select(null); this.hint('');
    if (m === 'plan') this.plan.open(); else this.plan.close();
    if (m === 'me') this.openMaker(); else this.closeMaker();
    if (m === 'walk') this.hint('Left: walk · drag to look · tap a seat, lamp, shelf or book', 5000);
  }

  frame(dt) { if (this.maker) this.makerFrame(dt); }

  // ————— Light —————
  lightMenu() {
    const L = this.app.layout;
    const cur = L.light || 'now';
    this.showCard(`<h3>Light</h3><div class="pills">${[['now', 'As outside'], ['day', 'Day'], ['dusk', 'Evening'], ['night', 'Night']].map(([k, n]) => `<button data-a="tod" data-k="${k}" class="${cur === k ? 'on' : ''}">${n}</button>`).join('')}</div>`, {
      tod: (b) => { L.light = b.dataset.k === 'now' ? null : b.dataset.k; this.app.tod = this.app.timeOfDay(); this.app.rebuild(); this.app.save(); this.lightMenu(); },
    });
  }

  // ————— Furnishing —————
  openSheet() {
    const groups = {};
    for (const c of CATALOG) (groups[c.group] ||= []).push(c);
    let h = `<div class="sheet-h"><h3>Add to the room</h3><button class="stamp round" data-a="sheetclose">${svg('x')}</button></div><div class="sheet-body">`;
    for (const [g, list] of Object.entries(groups)) {
      h += `<h4>${g}</h4><div class="grid">`;
      for (const c of list) {
        if (c.type === 'billy') {
          for (const v of Object.keys(BILLY)) h += `<button class="tile" data-add="billy" data-variant="${v}"><b>${BILLY[v].ext ? 'Extension' : 'BILLY'}</b><span>${BILLY[v].name.replace('BILLY ', '').replace('Height extension ', '')} cm</span></button>`;
        } else h += `<button class="tile" data-add="${c.type}"><b>${c.name}</b><span>${c.size ? c.size.slice(0, 2).map((x) => Math.round(x * 100)).join('×') + ' cm' : 'at a window'}</span></button>`;
      }
      h += '</div>';
    }
    h += '</div>';
    const s = $('#sheet'); s.innerHTML = h; s.classList.remove('hidden');
    this.actions = { sheetclose: () => this.closeSheet() };
  }
  closeSheet() { $('#sheet').classList.add('hidden'); }

  addItem(type, variant) {
    const app = this.app, L = app.layout;
    const c = catalogEntry(type);
    const item = { id: newId(), type, seed: Math.floor(Math.random() * 9999) };
    if (variant) item.variant = variant; else if (c.variants) item.variant = c.variants[0];
    if (c.colors) item.color = c.colors[Math.floor(Math.random() * c.colors.length)];
    if (type === 'billy') item.color = 'white';
    if (type === 'billy' && BILLY[variant]?.ext) {
      // An extension goes on a free BILLY 202 of the same width.
      const base = [...app.furniture.built.values()].find((r) => r.item.type === 'billy' && app.furniture.stackFree(r.item.id) && BILLY[r.item.variant].w === BILLY[variant].w);
      if (!base) { this.toast(`Needs a free BILLY ${Math.round(BILLY[variant].w * 100)}×28×202 to sit on`); return; }
      item.on = base.item.id; item.color = base.item.color;
    } else if (c.place === 'wall') { item.wall = 'S'; item.at = L.room.w / 2; item.y = 1.5; }
    else if (c.place === 'window') {
      const free = L.windows.find((w) => !L.items.some((i) => i.type === 'curtains' && i.window === w.id));
      if (!free) { this.toast('Every window has curtains already'); return; }
      item.window = free.id;
    } else if (c.place === 'on') {
      const host = this.selected?.info.surface ? this.selected : [...app.furniture.built.values()].find((r) => r.info.surface && !r.info.surface.soft && !L.items.some((i) => i.on === r.item.id));
      if (!host) { this.toast('Put a table in first: this goes on one'); return; }
      item.on = host.item.id;
    } else {
      // In the open middle of the room, nudged off anything already there.
      const s = app.furniture;
      item.x = 0; item.z = 0; item.rot = 0;
    }
    L.items.push(item);
    const rec = app.furniture.add(item, app.tod);
    if (!item.on && !c.place?.match(/wall|window/)) { const p = c.type === 'rug' ? app.furniture.snap(rec, 0, 0) : app.furniture.freeSpot(rec); Object.assign(item, { x: p.x, z: p.z, rot: p.rot }); app.furniture.replace(item.id); }
    app.furniture.lightsFor(app.tod);
    app.colliders = app.furniture.colliders();
    app.refreshBooks(); app.save();
    this.closeSheet();
    this.select(rec);
    this.toast(`${c.name === 'BILLY bookcase' ? BILLY[variant].name : c.name} added · drag it into place`);
  }

  select(rec) {
    this.selected = rec;
    this.ring(rec);
    if (!rec) { this.hideCard(); this.app.wake(); return; }
    this.itemCard(rec);
    this.app.wake();
  }

  /** A dashed red ring on the floor round the picked piece. */
  ring(rec) {
    const app = this.app;
    if (!this._ring) {
      const c = document.createElement('canvas'); c.width = 256; c.height = 256; const g = c.getContext('2d');
      g.strokeStyle = '#f0645a'; g.lineWidth = 14; g.setLineDash([26, 16]); g.beginPath(); g.arc(128, 128, 110, 0, Math.PI * 2); g.stroke();
      const t = new THREE.CanvasTexture(c); t.colorSpace = THREE.SRGBColorSpace;
      this._ring = new THREE.Mesh(new THREE.PlaneGeometry(1, 1), new THREE.MeshBasicMaterial({ map: t, transparent: true, depthWrite: false }));
      this._ring.rotation.x = -Math.PI / 2; this._ring.renderOrder = 2; this._ring.userData.noLines = true;
      app.scene.add(this._ring);
    }
    const r = this._ring;
    if (!rec || rec.info.wall || rec.item.type === 'curtains') { r.visible = false; return; }
    rec.group.updateMatrixWorld(true);
    const p = new THREE.Vector3().setFromMatrixPosition(rec.group.matrixWorld);
    const size = Math.hypot(rec.info.w, rec.info.d) + 0.25;
    r.position.set(p.x, rec.item.on ? p.y + 0.01 : 0.012, p.z); r.scale.set(size, size, 1); r.visible = true;
  }

  itemCard(rec) {
    const app = this.app, it = rec.item, c = catalogEntry(it.type);
    const title = it.type === 'billy' ? BILLY[it.variant].name : c?.name;
    let h = `<h3>${esc(title)}</h3>`;
    if (it.type === 'billy') {
      h += `<div class="swatches">${Object.entries(BILLY_COLORS).map(([k, v]) => `<button data-a="bcolor" data-k="${k}" title="${v.name}" style="--c:${hexCss(v.c)}" class="${it.color === k ? 'on' : ''}"></button>`).join('')}</div><p class="small">${esc(BILLY_COLORS[it.color]?.name || '')}</p>`;
      if (!BILLY[it.variant].ext) h += `<div class="pills">${['80x202', '40x202', '80x106', '40x106'].map((v) => `<button data-a="variant" data-k="${v}" class="${it.variant === v ? 'on' : ''}">${v.replace('x', '×')}</button>`).join('')}</div>`;
    } else if (c?.colors) {
      h += `<div class="swatches">${c.colors.map((col) => `<button data-a="color" data-k="${col}" style="--c:${hexCss(col)}" class="${it.color === col ? 'on' : ''}"></button>`).join('')}</div>`;
      if (c.variants) h += `<div class="pills">${c.variants.map((v) => `<button data-a="variant" data-k="${v}" class="${it.variant === v ? 'on' : ''}">${v[0].toUpperCase() + v.slice(1)}</button>`).join('')}</div>`;
    }
    const row = [];
    if (c && it.type !== 'billy') row.push(`<button class="stamp" data-a="shuffle">${svg('dice')} New design</button>`);
    if (!it.on && !rec.info.wall && it.type !== 'curtains') row.push(`<button class="stamp" data-a="rotate">${svg('rotate')} Turn</button>`);
    if (rec.info.wall) row.push(`<button class="stamp" data-a="wallnext">Next wall</button>`, `<button class="stamp" data-a="wallslide">Slide along</button>`);
    if (it.type === 'billy' && app.furniture.stackFree(it.id)) row.push(`<button class="stamp" data-a="stack">${svg('up')} Add extension</button>`);
    if (rec.info.light) row.push(`<button class="stamp" data-a="lamp">${(it.on_ ?? app.tod > 0) ? 'Switch off' : 'Switch on'}</button>`);
    row.push(`<button class="stamp" data-a="remove">${svg('trash')}</button>`);
    h += `<div class="row">${row.join('')}</div>`;
    if (!it.on && !rec.info.wall && it.type !== 'curtains') h += `<p class="small">Drag it to move · it lines up with walls and other shelves</p>`;
    const redo = () => { app.furniture.rebuild(it.id, app.tod); app.colliders = app.furniture.colliders(); app.refreshBooks(); app.save(); this.selected = app.furniture.built.get(it.id); this.ring(this.selected); this.itemCard(this.selected); };
    this.showCard(h, {
      bcolor: (b) => { it.color = b.dataset.k; for (const r of app.furniture.built.values()) if (r.item.on === it.id && r.item.type === 'billy') { r.item.color = it.color; app.furniture.rebuild(r.item.id, app.tod); } redo(); },
      color: (b) => { it.color = Number(b.dataset.k); redo(); },
      variant: (b) => { it.variant = b.dataset.k; if (it.type === 'billy') { const top = [...app.furniture.built.values()].find((r) => r.item.on === it.id && r.item.type === 'billy'); if (top) { if (!BILLY[it.variant].ext && BILLY[it.variant].h > 2) { top.item.variant = extFor(it.variant); app.furniture.rebuild(top.item.id, app.tod); } else app.furniture.remove(top.item.id); } } redo(); },
      shuffle: () => { it.seed = (it.seed ?? 1) + 1 + Math.floor(Math.random() * 50); redo(); },
      rotate: () => { it.rot = ((it.rot ?? 0) + Math.PI / 2) % (Math.PI * 2); const p = app.furniture.snap(rec, it.x, it.z); it.x = p.x; it.z = p.z; it.rot = p.rot === it.rot ? it.rot : it.rot; app.furniture.replace(it.id); app.colliders = app.furniture.colliders(); app.refreshBooks(); app.save(); this.ring(rec); },
      wallnext: () => { const W = ['N', 'E', 'S', 'W']; it.wall = W[(W.indexOf(it.wall) + 1) % 4]; it.at = (it.wall === 'N' || it.wall === 'S' ? app.layout.room.w : app.layout.room.d) / 2; app.furniture.replace(it.id); app.save(); app.wake(); },
      wallslide: () => { const len = it.wall === 'N' || it.wall === 'S' ? app.layout.room.w : app.layout.room.d; it.at = ((it.at ?? len / 2) + 0.4) % len; if (it.at < 0.4) it.at = 0.4; app.furniture.replace(it.id); app.save(); app.wake(); },
      stack: () => { this.selected = rec; this.addItem('billy', extFor(it.variant)); },
      lamp: () => { it.on_ = !(it.on_ ?? app.tod > 0); app.furniture.lightsFor(app.tod); app.save(); app.wake(); this.itemCard(rec); },
      remove: () => { app.furniture.remove(it.id); app.colliders = app.furniture.colliders(); app.refreshBooks(); app.save(); this.select(null); this.toast('Removed'); },
    });
  }

  showCard(html, actions) {
    const c = $('#card'); c.innerHTML = `<div class="scroll">${html}</div>`; c.classList.remove('hidden');
    this.actions = { ...actions, cardclose: () => this.hideCard() };
  }
  hideCard() { $('#card').classList.add('hidden'); }

  // ————— Walking —————
  bindStick() {
    const s = $('#stick'), knob = s.querySelector('i');
    let id = null, cx = 0, cy = 0;
    s.addEventListener('pointerdown', (e) => { id = e.pointerId; s.setPointerCapture(id); const r = s.getBoundingClientRect(); cx = r.left + r.width / 2; cy = r.top + r.height / 2; move(e); e.stopPropagation(); });
    const move = (e) => {
      if (e.pointerId !== id) return;
      let dx = (e.clientX - cx) / 46, dy = (e.clientY - cy) / 46; const m = Math.hypot(dx, dy); if (m > 1) { dx /= m; dy /= m; }
      knob.style.transform = `translate(${dx * 34}px, ${dy * 34}px)`;
      this.app.walk.stick = { x: dx, y: dy }; this.app.walk.target = null;
      if (this.app.walk.state !== 'stand' && Math.hypot(dx, dy) > 0.5) this.app.standUp();
      this.app.wake();
    };
    s.addEventListener('pointermove', move);
    const up = (e) => { if (e.pointerId !== id) return; id = null; knob.style.transform = ''; this.app.walk.stick = null; this.app.wake(); };
    s.addEventListener('pointerup', up); s.addEventListener('pointercancel', up);
  }

  useCard(rec, hit) {
    const app = this.app, w = app.walk, info = rec.info, it = rec.item;
    const c = catalogEntry(it.type);
    const btn = [];
    if (info.seat && w.state === 'stand') btn.push(`<button class="stamp filled" data-a="sit">Sit down</button>`);
    if (info.bed && w.state === 'stand') btn.push(`<button class="stamp filled" data-a="lie">Lie down</button>`);
    if (w.state !== 'stand' && w.seat === it.id) btn.push(`<button class="stamp filled" data-a="read">Read</button>`, `<button class="stamp" data-a="stand">Get up</button>`);
    if (info.light) btn.push(`<button class="stamp" data-a="lamp">${(it.on_ ?? app.tod > 0) ? 'Switch off' : 'Switch on'}</button>`);
    if (info.levels) {
      const n = app.books.levels.filter((L) => L.unit === rec || L.unit.item.on === it.id).reduce((s, L) => s + L.books.length, 0);
      btn.push(`<button class="stamp" data-a="browse">Browse (${n})</button>`);
    }
    if (!btn.length) return;
    this.showCard(`<h3>${esc(it.type === 'billy' ? BILLY[it.variant].name : c?.name)}</h3><div class="row">${btn.join('')}</div>`, {
      sit: () => { w.wantLie = false; app.sitOn(rec); this.hideCard(); this.seatCard(rec); },
      lie: () => { w.wantLie = true; app.sitOn(rec); this.hideCard(); this.seatCard(rec); },
      read: () => this.pickToRead(),
      stand: () => { app.standUp(); this.hideCard(); },
      lamp: () => { it.on_ = !(it.on_ ?? app.tod > 0); app.furniture.lightsFor(app.tod); app.save(); app.wake(); this.useCard(rec); },
      browse: () => this.browse(rec),
    });
  }

  seatCard(rec) {
    this.showCard(`<h3>${this.app.walk.state.startsWith('lie') ? 'Comfy' : 'Settled in'}</h3><div class="row"><button class="stamp filled" data-a="read">Read something</button><button class="stamp" data-a="stand">Get up</button></div>`, {
      read: () => this.pickToRead(), stand: () => { this.app.standUp(); this.hideCard(); },
    });
  }

  /** Which book to read: the one in your hand, the ones you're reading, then the rest. */
  pickToRead() {
    const app = this.app;
    const all = app.books.books;
    const reading = all.filter((b) => b.status === 'READING');
    const held = this.holding ? [app.books.byId.get(this.holding)] : [];
    const list = [...held, ...reading.filter((b) => b.id !== this.holding)];
    const h = `<h3>Read…</h3><div class="list">${list.map((b) => `<button class="bookrow" data-a="readbook" data-id="${esc(b.id)}"><b>${esc(b.title)}</b><span>${esc(b.author || '')}${b.percent ? ' · ' + Math.round(b.percent) + '%' : ''}</span></button>`).join('') || '<p class="small">Take a book from a shelf first, or start one in Readync.</p>'}</div>`;
    this.showCard(h, { readbook: (b) => this.openReader(app.books.byId.get(b.dataset.id)) });
  }

  browse(rec) {
    const app = this.app;
    const lv = app.books.levels.filter((L) => L.unit === rec || L.unit.item.on === rec.item.id);
    const books = lv.flatMap((L) => L.books);
    const h = `<h3>On this shelf</h3><div class="list">${books.map((b) => `<button class="bookrow" data-a="pick" data-id="${esc(b.id)}"><b>${esc(b.title)}</b><span>${esc(b.author || '')} · ${esc(genreOf(b))}</span></button>`).join('')}</div>`;
    this.showCard(h, { pick: (b) => this.bookCard(b.dataset.id) });
  }

  bookCard(id) {
    const app = this.app, b = app.books.byId.get(id); if (!b) return;
    const placed = app.layout.books[id];
    const status = { READING: 'Reading', FINISHED: 'Read', TO_READ: 'Want to read' }[b.status] || '';
    const h = `<div class="bookhead">${b.cover ? `<img src="${esc(b.cover)}" alt="">` : ''}<div><h3>${esc(b.title)}</h3><p>${esc(b.author || '')}</p><p class="small">${esc(genreOf(b))}${status ? ' · ' + status : ''}${b.percent ? ' · ' + Math.round(b.percent) + '%' : ''}</p></div></div>
      ${b.quote ? `<blockquote>${esc(b.quote)}</blockquote>` : ''}
      <div class="row"><button class="stamp filled" data-a="take">Move it</button><button class="stamp" data-a="read">Read it</button><button class="stamp" data-a="open">In Readync</button>${placed ? '<button class="stamp" data-a="reset">Back to its genre</button>' : ''}</div>`;
    this.showCard(h, {
      take: () => this.startPlacing(id),
      read: () => { this.holding = id; this.pickToRead(); this.openReader(b); },
      open: () => Bridge.openBook(id),
      reset: () => { delete app.layout.books[id]; app.refreshBooks(); app.save(); this.hideCard(); this.toast('Back on its genre shelf'); },
    });
    Bridge.haptic('lift');
  }

  startPlacing(id) {
    this.placingBook = id; this.holding = id;
    this.hideCard();
    const b = this.app.books.byId.get(id);
    this.hint(`Tap a shelf, table, sofa or bed to put “${b.title}” there`, 60000);
    this.toast('Holding it');
  }
  cancelPlacing() { this.placingBook = null; this.hint(''); }

  /** Drops the held book where you tapped: a shelf level (between books), or on a surface. */
  dropBook(hit, itemId) {
    const app = this.app, id = this.placingBook;
    const rec = itemId ? app.furniture.built.get(itemId) : null;
    let ok = false;
    if (rec?.info.levels || hit.object.userData.kind === 'books') {
      const unit = rec?.info.levels ? rec.item.id : null;
      const slot = app.books.slotAt(hit.point, unit);
      if (slot) {
        // Room on that shelf? Then put it at that spot; the others keep their order.
        const L = app.books.levelByKey.get(slot.level);
        const already = L.books.some((b) => b.id === id);
        if (slot.full && !already) { this.toast('That shelf is full'); return; }
        L.books.forEach((b, i) => { app.layout.books[b.id] = { level: slot.level, idx: i < slot.idx ? i : i + 1 }; });
        app.layout.books[id] = { level: slot.level, idx: slot.idx };
        ok = true;
      }
    } else if (rec?.info.surface) {
      rec.group.updateMatrixWorld(true);
      const local = rec.group.worldToLocal(hit.point.clone());
      const sf = rec.info.surface;
      const x = Math.max(-sf.w / 2 + 0.08, Math.min(sf.w / 2 - 0.08, local.x)), z = Math.max(-sf.d / 2 + 0.08, Math.min(sf.d / 2 - 0.08, local.z - (sf.z ?? 0))) + (sf.z ?? 0);
      // Stack on books already there.
      const here = Object.entries(app.layout.books).filter(([k, p]) => p.on === itemId && k !== id && Math.hypot(p.x - x, p.z - z) < 0.12);
      const y = here.reduce((s, [k]) => s + (app.books.byId.get(k)?._size.t ?? 0.03) + 0.001, 0);
      app.layout.books[id] = { on: itemId, x, z, y, rot: (Math.random() - 0.5) * 0.6 };
      ok = true;
    }
    if (!ok) { this.toast('Not there: a shelf, a table, a sofa or a bed'); return; }
    this.placingBook = null; this.hint('');
    app.refreshBooks(); app.save();
    Bridge.haptic('thud');
    this.toast('Put down');
  }

  // ————— Reading —————
  openReader(b) {
    if (!b) return;
    const app = this.app;
    if (app.walk.state === 'sit') app.walk.state = 'sitread';
    if (app.walk.state === 'lie') app.walk.state = 'lieread';
    app.walk.holding = b.id;
    this.hideCard();
    this.reading = { id: b.id, start: Date.now() };
    const r = $('#reader');
    r.innerHTML = `<div class="page slim">
        <div class="rhead"><div><h3>${esc(b.title)}</h3><p class="small">${esc(b.author || '')}${b.percent ? ' · ' + Math.round(b.percent) + '%' : ''}</p></div><p class="timer" id="timer">0:00</p></div>
        ${b.percent ? `<div class="prog"><i style="width:${Math.round(b.percent)}%"></i></div>` : ''}
        <div class="row"><button class="stamp filled" data-a="openbook">Open in Readync</button><button class="stamp" data-a="logit">Save this sitting</button><button class="stamp" data-a="closeread">Put it down</button></div>
      </div>`;
    r.classList.remove('hidden');
    this.actions = {
      openbook: () => Bridge.openBook(b.id),
      logit: () => {
        const min = Math.max(1, Math.round((Date.now() - this.reading.start) / 60000));
        const p = b.page || 0;
        this.toast(Bridge.logSession(b.id, min, p, p));
      },
      closeread: () => this.closeReader(),
    };
    clearInterval(this._tick);
    this._tick = setInterval(() => { const s = Math.floor((Date.now() - this.reading.start) / 1000); const el = $('#timer'); if (el) el.textContent = `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`; }, 1000);
    app.wake(1000);
  }
  closeReader() {
    clearInterval(this._tick);
    $('#reader').classList.add('hidden');
    const w = this.app.walk;
    if (w.state === 'sitread') w.state = 'sit'; if (w.state === 'lieread') w.state = 'lie';
    w.holding = null; this.app.wake(600);
  }

  // ————— Me: the avatar maker —————
  openMaker() {
    const app = this.app;
    this.maker = { yaw: 0.4, group: 'Face' };
    this.renderMaker();
    // Camera on you, in the middle of the room.
    this.makerSaved = { ...app.orbit };
    this.animating = true;
  }
  closeMaker() {
    if (!this.maker) return;
    this.maker = null; this.animating = false;
    if (this.makerSaved) Object.assign(this.app.orbit, this.makerSaved, { ty: 0.9 });
  }
  makerFrame(dt) {
    const app = this.app, a = app.avatar; if (!a) return;
    this.maker.yaw += dt * 0.25;
    const o = app.orbit; const p = a.position;
    o.tx = p.x; o.tz = p.z; o.ty = 0.5; o.pitch = 0.1; o.dist = 3.6; o.yaw = a.rotation.y + Math.sin(this.maker.yaw) * 0.6; o.vyaw = 0; o.vpitch = 0;
  }
  renderMaker() {
    const A = this.app.layout.avatar;
    const groups = {
      Face: [['skin', 'Skin'], ['eyes', 'Eyes'], ['brows', 'Brows'], ['mouth', 'Mouth'], ['glasses', 'Glasses'], ['beard', 'Beard']],
      Hair: [['hair', 'Style'], ['hairColor', 'Colour']],
      Clothes: [['top', 'Top'], ['topColor', 'Top colour'], ['bottom', 'Bottom'], ['bottomColor', 'Bottom colour'], ['shoes', 'Shoes']],
      Body: [['build', 'Build'], ['height', 'Height']],
    };
    let h = `<div class="tabs small">${Object.keys(groups).map((g) => `<button data-a="mg" data-k="${g}" class="${this.maker.group === g ? 'on' : ''}">${g}</button>`).join('')}</div><div class="maker-body">`;
    for (const [k, label] of groups[this.maker.group]) {
      const opts = AVATAR_OPTIONS[k];
      h += `<h4>${label}</h4>`;
      if (typeof opts[0] === 'number' && k !== 'height') h += `<div class="swatches">${opts.map((v) => `<button data-a="av" data-k="${k}" data-v="${v}" style="--c:${hexCss(v)}" class="${A[k] === v ? 'on' : ''}"></button>`).join('')}</div>`;
      else h += `<div class="pills">${opts.map((v) => `<button data-a="av" data-k="${k}" data-v="${v}" class="${A[k] === v ? 'on' : ''}">${k === 'height' ? Math.round(v * 100) + ' cm' : (NAMES[k]?.[v] ?? v)}</button>`).join('')}</div>`;
    }
    h += `</div>`;
    const m = $('#maker'); m.innerHTML = h;
    this.actions = {
      mg: (b) => { this.maker.group = b.dataset.k; this.renderMaker(); },
      av: (b) => {
        const k = b.dataset.k, v = b.dataset.v;
        A[k] = typeof AVATAR_OPTIONS[k][0] === 'number' ? Number(v) : v;
        this.app.buildAvatar(); this.app.save(); this.renderMaker(); this.app.wake();
      },
    };
  }
}
