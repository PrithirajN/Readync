// Your books on the shelves: sections laid out case by case, each book a box at its true size
// (pages make its thickness), its spine painted from its cover, merged per atlas so hundreds of
// books draw in a handful of calls. The books you're reading lie open on the table at your place.
import * as THREE from 'three';
import { SpineAtlases, paintSpine, paintSpinePhoto, coverColours, ATLAS, SLOT_H, TOP_BAND } from './spines.js';
import { CASE, ROWS } from './room.js';
import { hash, rng, INKS, plaque } from './textures.js';
import { buildDecor } from './decor.js';
import { fillBay, fillerMesh } from './filler.js';

const ROW_PRIORITY = [3, 2, 4, 1, 5, 6, 7];

export class Library {
  constructor(scene, renderer, room, data, hud) {
    this.scene = scene; this.renderer = renderer; this.room = room; this.hud = hud;
    this.data = data;
    this.books = [];
    this.atlases = new SpineAtlases(renderer);
    this.meshes = [];          // one per atlas
    this.tableBooks = [];
    this.sections = [];
    this.flushIn = 0;
    this.coverQueue = [];
    this.loading = 0;
    this.glow = null;
    this.group = new THREE.Group();
    scene.add(this.group);
  }

  // ---- sections ----
  sectionsOf(books) {
    const by = (k) => books.filter(k);
    const manga = b => b.manga;
    const sortAuthor = (a, b) => (lastName(a.author).localeCompare(lastName(b.author))) || (a.series || '').localeCompare(b.series || '') || (a.volume || 0) - (b.volume || 0) || (a.title || '').localeCompare(b.title || '');
    const out = [];
    const reading = by(b => b.status === 'READING' && !manga(b)).sort((a, b) => (b.updated || 0) - (a.updated || 0));
    this.readingNow = reading.slice(0, 3);
    const restReading = reading.slice(3);
    if (restReading.length) out.push({ key: 'reading', title: 'Reading now', books: restReading.sort(sortAuthor) });
    const want = by(b => b.status === 'TO_READ' && !manga(b)).sort(sortAuthor);
    if (want.length) out.push({ key: 'want', title: 'Want to read', books: want });
    const finished = by(b => b.status === 'FINISHED' && !manga(b));
    const years = new Map();
    for (const b of finished) {
      const y = b.finished ? new Date(b.finished * 1000).getFullYear() : 0;
      if (!years.has(y)) years.set(y, []);
      years.get(y).push(b);
    }
    [...years.keys()].sort((a, b) => b - a).forEach(y => out.push({ key: 'read' + y, title: y ? `Read in ${y}` : 'Read', books: years.get(y).sort(sortAuthor), year: y }));
    // Manga and comics live up the ladder, in the loft, where each series stands together.
    const mangaAll = by(manga).sort((a, b) => (a.series || a.title).localeCompare(b.series || b.title) || (a.volume || 0) - (b.volume || 0));
    if (mangaAll.length) out.push({ key: 'manga', title: 'Manga & comics', books: mangaAll, loft: true });
    const dnf = by(b => b.status === 'DNF' && !manga(b)).sort(sortAuthor);
    if (dnf.length) out.push({ key: 'dnf', title: 'Set aside', books: dnf, flat: true });
    const rest = by(b => !b.status && !manga(b)).sort(sortAuthor);
    if (rest.length) out.push({ key: 'shelf', title: 'On the shelf', books: rest });
    return out;
  }

  // ---- a book's size: pages make its thickness ----
  measure(b) {
    const R = rng(hash(b.id));
    const kind = b.manga ? 'manga' : (R() < 0.55 ? 'paper' : R() < 0.75 ? 'hard' : 'trade');
    const h = b.manga ? 0.182 : kind === 'paper' ? 0.198 : kind === 'hard' ? 0.236 : 0.214;
    const pages = b.pages || 320;
    let t = b.manga ? 0.0165 : 0.0055 + pages * 0.000068 + (kind === 'hard' ? 0.005 : 0);
    t = Math.min(Math.max(t, 0.011), 0.072);
    const hh = h + (R() - 0.5) * 0.008;
    // Your own copy photographed: its spine's real thickness over height.
    if (b.spineAspect > 0) t = Math.min(Math.max(hh * b.spineAspect, 0.008), 0.09);
    return { h: hh, t, d: (b.manga ? 0.128 : kind === 'paper' ? 0.13 : 0.158) + (R() - 0.5) * 0.006, kind };
  }

  async build(progress) {
    const books = this.data.books || [];
    this.sections = this.sectionsOf(books);
    // Measure every shelved book and give it a spine slot.
    for (const s of this.sections) for (const b of s.books) this.addBook(b, s);
    for (const b of this.readingNow) this.addBook(b, null);
    progress(0.15, 'Painting the spines');
    // First paint: colours from the titles (covers come in after).
    let k = 0;
    for (const bk of this.books) {
      paintSpine(this.atlases, bk.slot, bk.paint, null, null);
      if (++k % 40 === 0) { progress(0.15 + 0.35 * k / this.books.length, 'Painting the spines'); await frame(); }
    }
    this.atlases.flush();
    progress(0.55, 'Shelving');
    this.layout();
    this.buildMeshes();
    this.buildTable();
    this.books.filter(bk => bk.data.lent).forEach(bk => this.setLent(bk));
    progress(0.85, 'Lighting the lamps');
    // Your photographed spines first, then covers, nearest the door first.
    const order = [...this.books].sort((a, b) => (b.onTable - a.onTable) || a.order - b.order);
    this.coverQueue = [...order.filter(bk => bk.data.spine).map(bk => ({ bk, spine: true })), ...order.map(bk => ({ bk }))];
    this.pumpCovers();
  }

  addBook(b, section) {
    const m = this.measure(b);
    const spinePx = SLOT_H - TOP_BAND;
    const w = Math.max(18, Math.round(spinePx * m.t / m.h));
    const bk = {
      data: b, section, ...m, index: this.books.length, order: this.books.length,
      slot: this.atlases.alloc(w),
      paint: {
        title: b.title, author: b.author, rating: b.rating, volume: b.volume, manga: b.manga,
        family: b.series || (b.manga ? b.title.replace(/,?\s*vol\.?\s*\d+.*$/i, '') : b.author), spinePx,
        spineTitle: b.manga ? b.title.replace(/,?\s*vol\.?\s*\d+.*$/i, '') : b.title,
      },
      onTable: section === null,
      colours: null, cover: null,
    };
    this.books.push(bk);
    return bk;
  }

  // ---- shelving ----
  layout() {
    const cases = this.room.cases;
    const bayW = cases[0].compartments[0].x1 - cases[0].compartments[0].x0;
    const usable = bayW - 0.04;
    // How many bays each section needs.
    const plans = this.sections.filter(s => !s.loft).map(s => {
      const bays = []; let cur = [], used = 0;
      if (s.flat) {
        // Piles of up to six, two piles to a bay.
        for (let i = 0; i < s.books.length; i += 6) { cur.push(s.books.slice(i, i + 6)); if (cur.length === 2) { bays.push(cur); cur = []; } }
        if (cur.length) bays.push(cur);
        return { s, bays, flat: true };
      }
      for (const b of s.books) {
        const bk = this.books.find(x => x.data === b);
        const need = bk.t + 0.002;
        if (used + need > usable && cur.length) { bays.push(cur); cur = []; used = 0; }
        cur.push(bk); used += need;
      }
      if (cur.length) bays.push(cur);
      return { s, bays, flat: false };
    });
    // Sections flow on from one to the next (each from a fresh bay), filling the rows nearest
    // eye level case by case, starting left of the window and going round. A small library
    // fills one or two cases properly instead of leaving a few books on every case.
    const ORDER = [5, 4, 3, 2, 1, 0]; // indexes into cases (walls 7, 6, 5, 3, 2, 1)
    const items = [];
    // What you've set aside lies in the cupboards below the shelves (open a door to see it).
    plans.filter(p => !p.flat).forEach(p => p.bays.forEach((bay, bi) => items.push({ plan: p, bay, first: bi === 0 })));
    const asideBays = [];
    plans.filter(p => p.flat).forEach(p => p.bays.forEach((bay, bi) => asideBays.push({ plan: p, bay, first: false })));
    const cupboards = ORDER.flatMap(ci => (cases[ci].cupboards || []).map(comp => ({ cs: cases[ci], comp })));
    asideBays.forEach((item, i) => {
      const spot = cupboards[i]; if (!spot) return;
      this.placeBay(spot.cs, spot.comp, item);
      for (const pile of item.bay) for (const b of pile) { const bk = this.books.find(q => q.data === b); if (bk) bk.cupboard = spot.comp.doors; }
      if (i === 0) { const s = plans.find(p => p.flat)?.s; if (s) s.anchor = { cs: spot.cs, comp: spot.comp, cupboard: true }; }
    });
    const rowsAvail = [...new Set(cases[0].compartments.map(q => q.row))];
    const priority = ROW_PRIORITY.filter(r => rowsAvail.includes(r));
    const perCase = rowsAvail.length * 3;
    const occupied = cases.map(() => new Set());
    let k = 0;
    for (const ci of ORDER) {
      if (k >= items.length) break;
      const take = items.slice(k, k + perCase);
      k += take.length;
      const rowsNeeded = Math.ceil(take.length / 3);
      const rows = priority.slice(0, rowsNeeded).sort((a, b) => b - a);
      take.forEach((item, j) => {
        const row = rows[Math.floor(j / 3)], col = j % 3;
        const comp = cases[ci].compartments.find(q => q.row === row && q.col === col);
        occupied[ci].add(row * 3 + col);
        this.placeBay(cases[ci], comp, item);
      });
    }
    this.placed = [];
    // The bays your books don't fill: mostly the room's own old sets in leather and cloth, and here
    // and there a plant, a globe, candlesticks, a print. (Empty shelves everywhere looked like a
    // library being moved out of.)
    const filler = [];
    cases.forEach((cs, c) => {
      const R = rng(hash('house' + c));
      const free = cs.compartments.filter(q => !occupied[c].has(q.row * 3 + q.col));
      const decor = [];
      for (const q of free) {
        const eye = q.row >= 2 && q.row <= 4;
        if (R() < (eye ? 0.3 : 0.16)) decor.push(q); else fillBay(filler, cs, q, R);
      }
      buildDecor(cs, decor, this.room.M, hash('decor' + c));
    });
    if (filler.length) { this.collection = fillerMesh(filler, this.renderer); this.group.add(this.collection); }
  }

  placeBay(cs, comp, item) {
    const { plan, bay, first } = item;
    const R = rng(hash(plan.s.key + comp.row + comp.col));
    const D = CASE.depth;
    const local = new THREE.Matrix4();
    let x = comp.x0 + 0.012;
    if (plan.flat) {
      for (const pile of bay) {
        let y = comp.y0;
        const maxH = Math.max(...pile.map(b => this.books.find(q => q.data === b).h));
        const cx = x + maxH / 2 + 0.01;
        for (const b of pile) {
          const bk = this.books.find(q => q.data === b);
          const rot = new THREE.Matrix4().makeRotationZ(-Math.PI / 2);
          const yaw = new THREE.Matrix4().makeRotationY((R() - 0.5) * 0.12);
          // Lying on its back cover, spine to the room.
          local.makeTranslation(cx - 0 , y + bk.t / 2 , D - bk.d / 2 - 0.02 - R() * 0.01).multiply(yaw).multiply(rot).multiply(new THREE.Matrix4().makeTranslation(0, -bk.h / 2, 0));
          this.setBook(bk, cs, local, comp.y1 - (y + bk.t));
          y += bk.t + 0.0008;
        }
        x += maxH + 0.04;
      }
    } else {
      const total = bay.reduce((a, bk) => a + bk.t + 0.002, 0);
      const spare = (comp.x1 - comp.x0 - 0.024) - total;
      // A leaning book at the end when there's room for one to lean.
      for (let i = 0; i < bay.length; i++) {
        const bk = bay[i];
        let lean = 0;
        const isLast = i === bay.length - 1;
        if (isLast && spare > 0.09 && bay.length > 3) lean = -0.16 - R() * 0.06;
        const z = D - bk.d / 2 - 0.012 - R() * 0.012;
        local.identity();
        if (lean) {
          // Pivot on its bottom right corner (leaning on the book before it).
          const px = x + bk.t;
          local.makeTranslation(px, comp.y0, z).multiply(new THREE.Matrix4().makeRotationZ(lean)).multiply(new THREE.Matrix4().makeTranslation(-bk.t / 2, 0, 0));
          local.premultiply(new THREE.Matrix4().makeTranslation(Math.sin(-lean) * bk.h * 0.0, 0, 0));
        } else {
          local.makeTranslation(x + bk.t / 2, comp.y0, z).multiply(new THREE.Matrix4().makeRotationY((R() - 0.5) * 0.02));
        }
        this.setBook(bk, cs, local, comp.y1 - comp.y0 - bk.h);
        x += bk.t + 0.0012 + R() * 0.0016;
      }
      // A brass bookend after the last book when the bay isn't full.
      if (spare > 0.05) {
        const be = bookend(this.room.M);
        be.position.set(x + 0.004, comp.y0, D - 0.09);
        cs.group.add(be);
      }
    }
    if (first) {
      // The section's brass label on the shelf edge below; this year's shelf counts towards your goal.
      const goal = this.data.goal || 0, year = this.data.year || new Date().getFullYear();
      const label = plan.s.year === year && goal > 0 ? `${plan.s.title} · ${plan.s.books.length} of ${goal}` : plan.s.title;
      const p = new THREE.Mesh(new THREE.PlaneGeometry(label.length > 22 ? 0.36 : 0.26, 0.036), new THREE.MeshStandardMaterial({ map: plaque(label, { w: label.length > 22 ? 532 : 384, h: 54 }), metalness: 0.85, roughness: 0.3 }));
      p.position.set(comp.x0 + (label.length > 22 ? 0.21 : 0.16), comp.y0 - CASE.board / 2, D + 0.0115);
      cs.group.add(p);
      this.sections.find(s => s === plan.s).anchor = { cs, comp };
    }
  }

  setBook(bk, cs, local, headroom) {
    cs.group.updateMatrixWorld(true);
    bk.matrix = cs.group.matrixWorld.clone().multiply(local);
    bk.headroom = headroom;
    bk.case = cs;
  }

  // ---- geometry: one mesh per atlas ----
  buildMeshes() {
    const perAtlas = new Map();
    for (const bk of this.books) {
      if (bk.onTable || !bk.matrix) continue;
      if (!perAtlas.has(bk.slot.atlas)) perAtlas.set(bk.slot.atlas, []);
      perAtlas.get(bk.slot.atlas).push(bk);
    }
    const tabs = [];
    for (const [ai, list] of perAtlas) {
      const n = list.length;
      const pos = new Float32Array(n * 24 * 3), nor = new Float32Array(n * 24 * 3), uv = new Float32Array(n * 24 * 2), col = new Float32Array(n * 24 * 3);
      const idx = [];
      const pages = this.atlases.atlases[ai].pages;
      list.forEach((bk, k) => {
        bk.mesh = ai; bk.vStart = k * 24; bk.listIndex = k;
        writeBook(bk, k, pos, nor, uv, col, idx, pages);
        // Sticky flags for highlights.
        const nFlags = Math.min(bk.data.highlights || 0, 6);
        const R = rng(hash(bk.data.id) ^ 991);
        for (let f = 0; f < nFlags; f++) tabs.push({ bk, z: -bk.d / 2 + 0.015 + R() * (bk.d - 0.05), tilt: (R() - 0.5) * 0.7, ink: Object.values(INKS)[(f + hash(bk.data.id)) % 5], up: 0.008 + R() * 0.012 });
      });
      const geo = new THREE.BufferGeometry();
      geo.setAttribute('position', new THREE.BufferAttribute(pos, 3));
      geo.setAttribute('normal', new THREE.BufferAttribute(nor, 3));
      geo.setAttribute('uv', new THREE.BufferAttribute(uv, 2));
      geo.setAttribute('color', new THREE.BufferAttribute(col, 3));
      geo.setIndex(idx);
      geo.computeBoundingSphere(); geo.computeBoundingBox();
      const mat = new THREE.MeshStandardMaterial({ map: this.atlases.atlases[ai].texture, vertexColors: true, roughness: 0.66, metalness: 0, envMapIntensity: 0.7 });
      const mesh = new THREE.Mesh(geo, mat);
      mesh.castShadow = true; mesh.receiveShadow = true;
      mesh.userData.atlas = ai; mesh.userData.list = list;
      this.group.add(mesh);
      this.meshes.push(mesh);
      list.forEach(bk => (bk.meshObj = mesh));
    }
    // Flags, one instanced mesh.
    if (tabs.length) {
      const geo = new THREE.PlaneGeometry(0.013, 0.03); geo.translate(0, 0.015, 0);
      const mat = new THREE.MeshStandardMaterial({ roughness: 0.5, side: THREE.DoubleSide });
      const inst = new THREE.InstancedMesh(geo, mat, tabs.length);
      const m = new THREE.Matrix4(), q = new THREE.Quaternion(), e = new THREE.Euler();
      tabs.forEach((tb, i) => {
        e.set(0, Math.PI / 2, tb.tilt);
        q.setFromEuler(e);
        m.compose(new THREE.Vector3(0, tb.bk.h - 0.03 + tb.up + 0.012, tb.z), q, new THREE.Vector3(1, 1, 1));
        m.premultiply(tb.bk.matrix);
        inst.setMatrixAt(i, m);
        inst.setColorAt(i, new THREE.Color(tb.ink));
        tb.bk.flags = (tb.bk.flags || []).concat(i);
      });
      inst.castShadow = true;
      this.flags = inst; this.flagTabs = tabs;
      this.group.add(inst);
    }
  }

  // ---- the table: what you're reading, open at your place ----
  buildTable() {
    const spots = [
      { x: 0.05, z: 0.28, r: -0.25 },
      { x: -0.38, z: 0.18, r: 0.55 },
      { x: 0.42, z: 0.16, r: -0.75 },
    ];
    this.readingNow.forEach((b, i) => {
      const bk = this.books.find(q => q.data === b);
      const s = spots[i];
      const g = openBook(bk, this.room.M);
      g.position.set(s.x, 0.775, s.z); g.rotation.y = s.r;
      g.traverse(o => { o.userData.book = bk; });
      this.room.table.add(g);
      bk.tableObj = g;
      this.tableBooks.push(g);
    });
  }

  // ---- covers ----
  pumpCovers() {
    while (this.loading < 6 && this.coverQueue.length) {
      const { bk, spine } = this.coverQueue.shift();
      const url = spine ? bk.data.spine : bk.data.cover;
      if (!url) continue;
      this.loading++;
      const img = new Image();
      img.crossOrigin = 'anonymous';
      img.onload = () => {
        this.loading--;
        if (spine) {
          bk.spineImg = img;
          paintSpinePhoto(this.atlases, bk.slot, bk.paint.spinePx, img);
        } else {
          bk.cover = img;
          try { bk.colours = coverColours(img); } catch (e) { bk.colours = null; }
          // A photographed spine stays: the cover is only for the book in your hand.
          if (!bk.spineImg) paintSpine(this.atlases, bk.slot, bk.paint, bk.colours, img);
          if (bk.tableObj) bk.tableObj.userData.setCover?.(img, bk.colours);
        }
        this.pumpCovers();
      };
      img.onerror = () => { this.loading--; this.pumpCovers(); };
      img.src = url;
    }
  }

  update(dt, t) {
    this.flushIn -= dt;
    let changed = false;
    if (this.flushIn <= 0 && this.atlases.dirty.size) { this.atlases.flush(); this.flushIn = 0.35; changed = true; }
    if (this.glow) {
      this.glow.material.opacity = 0.35 + 0.25 * Math.sin(t * 4);
    }
    // Spines still to paint (covers arriving) keep the room drawing until they're on the shelves.
    return changed || this.atlases.dirty.size > 0 || this.loading > 0;
  }

  // ---- picking and taking ----
  pick(raycaster) {
    const hits = raycaster.intersectObjects([...this.meshes, ...this.tableBooks], true);
    for (const h of hits) {
      if (h.object.userData.book) return { book: h.object.userData.book, point: h.point, distance: h.distance };
      const list = h.object.userData.list;
      if (list) {
        const bk = list[Math.floor(h.faceIndex / 12)];
        if (bk && !bk.taken) return { book: bk, point: h.point, distance: h.distance };
      }
    }
    return null;
  }

  /** Takes a book off the shelf (or the table): hides it there, returns its world matrix. */
  take(bk) {
    bk.taken = true;
    if (bk.tableObj) { bk.tableObj.visible = false; return bk.tableObj.matrixWorld.clone(); }
    this.setCollapsed(bk, true);
    return bk.matrix.clone();
  }
  putBack(bk) {
    bk.taken = false;
    if (bk.tableObj) { bk.tableObj.visible = true; return; }
    this.setCollapsed(bk, false);
  }
  setCollapsed(bk, collapsed) {
    const mesh = bk.meshObj; if (!mesh) return;
    const p = mesh.geometry.attributes.position;
    if (collapsed) {
      bk.saved = p.array.slice(bk.vStart * 3, (bk.vStart + 24) * 3);
      for (let i = bk.vStart * 3; i < (bk.vStart + 24) * 3; i++) p.array[i] = 0;
    } else if (bk.saved) p.array.set(bk.saved, bk.vStart * 3);
    p.needsUpdate = true;
    if (this.flags && bk.flags) {
      const m = new THREE.Matrix4();
      for (const i of bk.flags) {
        if (collapsed) { this.flags.getMatrixAt(i, m); bk.flagSaved = bk.flagSaved || {}; bk.flagSaved[i] = m.clone(); this.flags.setMatrixAt(i, new THREE.Matrix4().makeScale(0, 0, 0)); }
        else if (bk.flagSaved?.[i]) this.flags.setMatrixAt(i, bk.flagSaved[i]);
      }
      this.flags.instanceMatrix.needsUpdate = true;
    }
  }

  /** Where to stand to see a book, and the point to look at. */
  viewOf(bk) {
    const c = new THREE.Vector3(0, bk.h / 2, 0).applyMatrix4(bk.matrix);
    if (bk.tableObj) { const p = bk.tableObj.getWorldPosition(new THREE.Vector3()); return { stand: p.clone().add(new THREE.Vector3(0, 0, 1).applyAxisAngle(new THREE.Vector3(0, 1, 0), bk.tableObj.rotation.y).multiplyScalar(0.9)).setY(1.6), look: p }; }
    const n = new THREE.Vector3(0, 0, 1).transformDirection(bk.case.group.matrixWorld);
    const stand = c.clone().add(n.multiplyScalar(1.15)); stand.y = 1.6;
    return { stand, look: c };
  }

  find(q) {
    q = q.trim().toLowerCase();
    if (!q) return [];
    return this.books.filter(b => (b.data.title || '').toLowerCase().includes(q) || (b.data.author || '').toLowerCase().includes(q)).slice(0, 8);
  }

  /** A paper tag hanging from the top of a lent book (who has it, on the tag), or none. */
  setLent(bk) {
    if (bk.lentTag) { bk.lentTag.parent?.remove(bk.lentTag); bk.lentTag = null; }
    if (!bk.data.lent || !bk.matrix) return;
    const c = document.createElement('canvas'); c.width = 128; c.height = 200;
    const g = c.getContext('2d');
    g.fillStyle = '#f4ead6'; g.fillRect(0, 0, 128, 200);
    g.fillStyle = '#5a1f1c'; g.font = 'italic 26px Literata'; g.textAlign = 'center';
    g.fillText('lent to', 64, 70);
    g.font = '30px Bodoni'; g.fillText(bk.data.lent.to.slice(0, 9), 64, 116);
    const t = new THREE.CanvasTexture(c); t.colorSpace = THREE.SRGBColorSpace;
    const tag = new THREE.Mesh(new THREE.PlaneGeometry(0.045, 0.07), new THREE.MeshStandardMaterial({ map: t, side: THREE.DoubleSide, roughness: 0.9 }));
    tag.matrixAutoUpdate = false;
    tag.matrix.copy(bk.matrix).multiply(new THREE.Matrix4().makeTranslation(0, bk.h - 0.02, bk.d / 2 + 0.004)).multiply(new THREE.Matrix4().makeRotationZ(0.12)).multiply(new THREE.Matrix4().makeTranslation(0, -0.035, 0));
    this.group.add(tag);
    bk.lentTag = tag;
  }

  /** A soft glow round one book (found by search), until something else is picked. */
  setGlow(bk) {
    if (this.glow) { this.glow.parent?.remove(this.glow); this.glow = null; }
    if (!bk || bk.onTable) return;
    const g = new THREE.Mesh(new THREE.BoxGeometry(bk.t + 0.012, bk.h + 0.012, bk.d + 0.012), new THREE.MeshBasicMaterial({ color: new THREE.Color(1.0, 0.75, 0.4).multiplyScalar(2.2), transparent: true, opacity: 0.4, blending: THREE.AdditiveBlending, depthWrite: false }));
    g.matrixAutoUpdate = false;
    g.matrix.copy(bk.matrix).multiply(new THREE.Matrix4().makeTranslation(0, bk.h / 2, 0));
    this.group.add(g);
    this.glow = g;
  }
}

// ---- helpers ----

function frame() { return new Promise(r => requestAnimationFrame(() => r())); }

function lastName(a) {
  const first = (a || '').split(/,|&| and /)[0].trim();
  const parts = first.split(/\s+/);
  return parts.length > 1 ? parts[parts.length - 1] : first;
}

/** Writes one book's 24 vertices (6 faces) into the merged arrays. */
export function writeBook(bk, k, pos, nor, uv, col, idx, pages) {
  const { t, h, d, slot, matrix } = bk;
  const x0 = -t / 2, x1 = t / 2, y0 = 0, y1 = h, z0 = -d / 2, z1 = d / 2;
  const U = x => x / ATLAS, V = y => 1 - y / ATLAS;
  const sx0 = U(slot.x), sx1 = U(slot.x + slot.w), sy0 = V(slot.y + TOP_BAND), sy1 = V(slot.y + TOP_BAND + bk.paint.spinePx);
  const bx0 = U(slot.x + 2), bx1 = U(slot.x + slot.w - 2), by0 = V(slot.y + 2), by1 = V(slot.y + 6);
  const px0 = U(pages.x + 2), px1 = U(pages.x + pages.w - 2), py0 = V(pages.y + 4), py1 = V(pages.y + pages.h - 4);
  // Shade: darker towards the back and under the shelf above.
  const top = Math.max(0.55, Math.min(1, 0.55 + (bk.headroom ?? 0.1) * 3.2));
  const shade = (y, z) => (y > h * 0.5 ? top : 0.92) * (z < 0 ? 0.55 : 1.0);
  const faces = [
    // normal, 4 corners (CCW from outside), uv rect
    [[0, 0, 1], [[x0, y0, z1], [x1, y0, z1], [x1, y1, z1], [x0, y1, z1]], [[sx0, sy1], [sx1, sy1], [sx1, sy0], [sx0, sy0]]],
    [[0, 0, -1], [[x1, y0, z0], [x0, y0, z0], [x0, y1, z0], [x1, y1, z0]], [[px1, py1], [px0, py1], [px0, py0], [px1, py0]]],
    [[0, 1, 0], [[x0, y1, z1], [x1, y1, z1], [x1, y1, z0], [x0, y1, z0]], [[px0, py1], [px1, py1], [px1, py0], [px0, py0]]],
    [[0, -1, 0], [[x0, y0, z0], [x1, y0, z0], [x1, y0, z1], [x0, y0, z1]], [[px0, py1], [px1, py1], [px1, py0], [px0, py0]]],
    [[1, 0, 0], [[x1, y0, z1], [x1, y0, z0], [x1, y1, z0], [x1, y1, z1]], [[bx0, by1], [bx1, by1], [bx1, by0], [bx0, by0]]],
    [[-1, 0, 0], [[x0, y0, z0], [x0, y0, z1], [x0, y1, z1], [x0, y1, z0]], [[bx0, by1], [bx1, by1], [bx1, by0], [bx0, by0]]],
  ];
  const v = new THREE.Vector3(), nm = new THREE.Vector3();
  const normalMatrix = new THREE.Matrix3().getNormalMatrix(matrix);
  let vi = k * 24;
  for (const [n, corners, uvs] of faces) {
    nm.fromArray(n).applyMatrix3(normalMatrix).normalize();
    const base = vi;
    corners.forEach((c, j) => {
      v.fromArray(c).applyMatrix4(matrix);
      pos.set([v.x, v.y, v.z], vi * 3);
      nor.set([nm.x, nm.y, nm.z], vi * 3);
      uv.set(uvs[j], vi * 2);
      const s = shade(c[1], c[2]) * (n[2] === 1 ? 1 : n[1] === 1 ? 0.95 : 0.8);
      col.set([s, s, s], vi * 3);
      vi++;
    });
    idx.push(base, base + 1, base + 2, base, base + 2, base + 3);
  }
}

function bookend(M) {
  const g = new THREE.Group();
  const a = new THREE.Mesh(new THREE.BoxGeometry(0.006, 0.15, 0.11), M.brass); a.position.y = 0.075; a.castShadow = true; g.add(a);
  const b = new THREE.Mesh(new THREE.BoxGeometry(0.07, 0.004, 0.11), M.brass); b.position.set(0.034, 0.002, 0); g.add(b);
  const ball = new THREE.Mesh(new THREE.SphereGeometry(0.014, 16, 12), M.brass); ball.position.set(0, 0.16, 0); g.add(ball);
  return g;
}

// ---- an open book on the table ----

function pageCanvas(bk, side) {
  const W = 512, H = Math.round(512 * bk.h / bk.d);
  const c = document.createElement('canvas'); c.width = W; c.height = H;
  const g = c.getContext('2d');
  g.fillStyle = '#f4ead6'; g.fillRect(0, 0, W, H);
  // Gutter shadow.
  const gut = g.createLinearGradient(side === 'left' ? W : 0, 0, side === 'left' ? W - 90 : 90, 0);
  gut.addColorStop(0, 'rgba(70,45,20,0.35)'); gut.addColorStop(1, 'rgba(70,45,20,0)');
  const R = rng(hash(bk.data.id + side));
  const m = 52, lh = 22;
  g.fillStyle = 'rgba(60,45,30,0.75)';
  g.font = 'italic 15px Bodoni';
  g.textAlign = 'center';
  g.fillText(side === 'left' ? (bk.data.title || '') : (bk.data.author || ''), W / 2, 40);
  const pageNo = Math.max(1, Math.round((bk.data.percent || 0) / 100 * (bk.data.pages || 300))) + (side === 'right' ? 1 : 0);
  g.font = '15px Literata'; g.fillText(String(pageNo), W / 2, H - 28);
  // Text as word-shapes, with your highlight set in real words on the right-hand page.
  const quote = side === 'right' ? bk.data.quote : null;
  let y = 82;
  const wordLine = (yy, indent = 0, stop = 1) => {
    let x = m + indent;
    while (x < W - m - 20 && x < m + (W - 2 * m) * stop) {
      const ww = 14 + R() * 46;
      if (x + ww > W - m) break;
      g.fillStyle = 'rgba(55,42,30,0.55)';
      g.fillRect(x, yy - 9, ww, 9);
      x += ww + 8;
    }
  };
  const qStart = quote ? 6 + Math.floor(R() * 4) : -1;
  let line = 0;
  while (y < H - 70) {
    if (line === qStart) {
      g.font = '19px Literata';
      g.textAlign = 'left';
      const words = quote.split(' ');
      let cur = '', lines = [];
      for (const w of words) { if (g.measureText(cur + ' ' + w).width > W - 2 * m) { lines.push(cur); cur = w; } else cur = (cur + ' ' + w).trim(); }
      lines.push(cur);
      for (const l of lines) {
        const lw = g.measureText(l).width;
        g.fillStyle = 'rgba(255,214,64,0.55)';
        g.fillRect(m - 4 + (R() - 0.5) * 2, y - 17, lw + 8, 23);
        g.fillStyle = '#2a1e14'; g.fillText(l, m, y);
        y += lh + 4;
      }
      line++;
      continue;
    }
    wordLine(y, line % 9 === 0 ? 26 : 0, (line + 1) % 9 === 0 ? 0.5 : 1);
    y += lh; line++;
  }
  g.fillStyle = gut; g.fillRect(0, 0, W, H);
  const t = new THREE.CanvasTexture(c); t.colorSpace = THREE.SRGBColorSpace; t.anisotropy = 8;
  return t;
}

function openBook(bk, M) {
  const g = new THREE.Group();
  const p = Math.min(Math.max((bk.data.percent || 0) / 100, 0.04), 0.96);
  const pageW = bk.d, len = bk.h, t = bk.t;
  const tl = Math.max(0.003, t * p), tr = Math.max(0.003, t * (1 - p));
  const clothColour = new THREE.Color().setHSL((hash(bk.data.id) % 360) / 360, 0.35, 0.28);
  const cloth = new THREE.MeshStandardMaterial({ color: clothColour, roughness: 0.8 });
  const board = new THREE.Mesh(new THREE.BoxGeometry(pageW * 2 + 0.03, 0.004, len + 0.01), cloth);
  board.position.y = 0.002; board.castShadow = true; board.receiveShadow = true; g.add(board);
  const edge = new THREE.MeshStandardMaterial({ color: '#efe3c8', roughness: 0.9 });
  const mk = (side, thick) => {
    const tex = pageCanvas(bk, side);
    const mats = [edge, edge, new THREE.MeshStandardMaterial({ map: tex, roughness: 0.92 }), edge, edge, edge];
    const block = new THREE.Mesh(new THREE.BoxGeometry(pageW, thick, len), mats);
    block.castShadow = true; block.receiveShadow = true;
    const s = side === 'left' ? -1 : 1;
    block.position.set(s * (pageW / 2 + 0.002), 0.004 + thick / 2, 0);
    block.rotation.z = -s * 0.045;
    // Turned so the text reads from the table's edge: page canvas top = far end.
    tex.center.set(0.5, 0.5); tex.rotation = -Math.PI / 2;
    g.add(block);
    return block;
  };
  const L = mk('left', tl), Rb = mk('right', tr);
  // The ribbon at your place.
  const ribbon = new THREE.Mesh(new THREE.PlaneGeometry(0.008, len * 0.7), new THREE.MeshStandardMaterial({ color: INKS.pink, roughness: 0.6, side: THREE.DoubleSide }));
  ribbon.rotation.x = -Math.PI / 2; ribbon.position.set(0.004, Math.max(tl, tr) + 0.006, len * 0.15); g.add(ribbon);
  const tail = new THREE.Mesh(new THREE.PlaneGeometry(0.008, 0.07), ribbon.material);
  tail.position.set(0.004, 0.0, len / 2 + 0.035 + 0.0); tail.rotation.x = -0.25; g.add(tail);
  g.userData.setCover = (img, colours) => {
    if (colours) cloth.color.setRGB(colours.avg[0] / 255, colours.avg[1] / 255, colours.avg[2] / 255).convertSRGBToLinear();
  };
  return g;
}


/**
 * Books placed somewhere else (the archive, the loft, the bookshop): [entries] are {bk, matrix,
 * headroom}; one mesh per spine atlas, as on the main shelves. Picking: mesh.userData.list.
 */
export function bookMeshes(library, entries) {
  const per = new Map();
  for (const e of entries) {
    if (!e.bk.slot) continue;
    const ai = e.bk.slot.atlas;
    if (!per.has(ai)) per.set(ai, []);
    per.get(ai).push(e);
  }
  const out = [];
  for (const [ai, list] of per) {
    const n = list.length;
    const pos = new Float32Array(n * 72), nor = new Float32Array(n * 72), uv = new Float32Array(n * 48), col = new Float32Array(n * 72), idx = [];
    const pages = library.atlases.atlases[ai].pages;
    list.forEach((e, k) => writeBook({ ...e.bk, matrix: e.matrix, headroom: e.headroom ?? 0.1 }, k, pos, nor, uv, col, idx, pages));
    const geo = new THREE.BufferGeometry();
    geo.setAttribute('position', new THREE.BufferAttribute(pos, 3));
    geo.setAttribute('normal', new THREE.BufferAttribute(nor, 3));
    geo.setAttribute('uv', new THREE.BufferAttribute(uv, 2));
    geo.setAttribute('color', new THREE.BufferAttribute(col, 3));
    geo.setIndex(idx); geo.computeBoundingSphere();
    const mesh = new THREE.Mesh(geo, new THREE.MeshStandardMaterial({ map: library.atlases.atlases[ai].texture, vertexColors: true, roughness: 0.66, envMapIntensity: 0.7 }));
    mesh.userData.list = list.map(e => e.bk);
    out.push(mesh);
  }
  return out;
}
