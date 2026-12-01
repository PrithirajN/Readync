// A book in your hand: it slides off the shelf and comes to you, turns as you drag, and opens on
// its hinge when tapped, to a bookplate printed in two riso inks: where you are with it, when,
// your stars, and a passage you marked.
import * as THREE from 'three';
import { INKS, hash, rng } from './textures.js';
import { ATLAS, TOP_BAND } from './spines.js';
import { Bridge } from './bridge.js';

const ease = t => (t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2);
const easeOut = t => 1 - Math.pow(1 - t, 3);

export class Hand {
  constructor(scene, camera, library, hud) {
    Object.assign(this, { scene, camera, library, hud });
    this.holding = null;
    this.anim = null;
    this.spin = new THREE.Quaternion();
    this.vx = 0; this.vy = 0;
    this.openAmt = 0; this.openTo = 0;
    this.dragging = false;
    // A soft light that comes with you while you hold a book, so it reads at night.
    this.light = new THREE.PointLight(0xfff0dc, 0, 1.6, 2);
    this.light.position.set(0.12, 0.1, 0.05);
    scene.add(this.light);
  }

  take(bk) {
    if (this.holding || this.anim) return;
    const from = this.library.take(bk);
    const g = this.makeBook(bk);
    g.matrixAutoUpdate = true;
    from.decompose(g.position, g.quaternion, g.scale);
    g.scale.set(1, 1, 1);
    this.scene.add(g);
    this.holding = { bk, g, fromMatrix: from };
    this.spin.identity();
    this.openAmt = 0; this.openTo = 0;
    Bridge.haptic('lift');
    // Out along its own spine direction first (off the shelf), then to you.
    const outPos = g.position.clone().add(new THREE.Vector3(0, 0, bk.onTable ? 0 : bk.d * 0.75).applyQuaternion(g.quaternion)).add(new THREE.Vector3(0, bk.onTable ? 0.08 : 0.01, 0));
    this.anim = { kind: 'in', t: 0, p0: g.position.clone(), q0: g.quaternion.clone(), out: outPos };
    this.cardActions = {
      open: () => { Bridge.openBook(bk.data.id); },
      back: () => this.putBack(),
      leaf: () => this.toggleOpen(),
    };
    this.hud.showBook(bk, this.cardActions);
    this.library.setGlow(null);
  }

  /** Where the book sits in front of you, cover towards you (its +x face to the camera). */
  holdPose() {
    const cam = this.camera;
    const fwd = new THREE.Vector3(0, 0, -1).applyQuaternion(cam.quaternion);
    const up = new THREE.Vector3(0, 1, 0).applyQuaternion(cam.quaternion);
    const right = new THREE.Vector3(1, 0, 0).applyQuaternion(cam.quaternion);
    const bk = this.holding.bk;
    const open = ease(Math.min(Math.max(this.openAmt, 0), 1));
    // Far enough that the book (or its open spread) fits above the card, in the screen's shape.
    const vHalf = THREE.MathUtils.degToRad(cam.fov / 2);
    const hHalf = Math.atan(Math.tan(vHalf) * cam.aspect);
    const wide = (bk.d + bk.t) * (1 + open) * 1.22;
    const tall = bk.h * 1.55;
    const dist = Math.max(wide / 2 / Math.tan(hHalf), tall / 2 / Math.tan(vHalf), 0.3);
    // Its middle a little above the screen's middle (the card takes the bottom), the spread centred.
    const lift = dist * Math.tan(vHalf) * 0.26;
    const pos = cam.position.clone().addScaledVector(fwd, dist).addScaledVector(up, lift - bk.h / 2).addScaledVector(right, open * bk.d * 0.5);
    // Book axes: x (thickness) towards the camera, y up, z (spine) to the left.
    const m = new THREE.Matrix4();
    const bx = fwd.clone().negate(), by = up.clone(), bz = new THREE.Vector3().crossVectors(bx, by);
    m.makeBasis(bx, by, bz);
    const q = new THREE.Quaternion().setFromRotationMatrix(m);
    q.multiply(this.spin);
    // Centre on the book's middle, not its foot.
    const centre = new THREE.Vector3(0, bk.h / 2, 0).applyQuaternion(q);
    return { pos: pos.sub(centre).addScaledVector(up, bk.h / 2), q };
  }

  update(dt, t) {
    this.light.position.copy(this.camera.position).add(new THREE.Vector3(0.12, 0.1, 0.05).applyQuaternion(this.camera.quaternion));
    const h = this.holding;
    this.light.intensity += ((h && !(this.anim && this.anim.kind === 'out') ? 0.55 : 0) - this.light.intensity) * Math.min(1, dt * 4);
    if (!h) return false;
    const g = h.g;
    // The cover on its hinge.
    const k = 1 - Math.pow(0.0005, dt);
    this.openAmt += (this.openTo - this.openAmt) * k;
    g.userData.cover.rotation.y = -ease(Math.min(Math.max(this.openAmt, 0), 1)) * Math.PI * 0.94;
    if (this.anim) {
      const a = this.anim;
      if (a.kind === 'in') {
        a.t += dt / 0.95;
        const pose = this.holdPose();
        if (a.t < 0.3) {
          const s = easeOut(a.t / 0.3);
          g.position.lerpVectors(a.p0, a.out, s);
        } else {
          const s = ease(Math.min((a.t - 0.3) / 0.7, 1));
          // An arc: up a little on the way.
          g.position.lerpVectors(a.out, pose.pos, s).y += Math.sin(s * Math.PI) * 0.08;
          g.quaternion.slerpQuaternions(a.q0, pose.q, s);
        }
        if (a.t >= 1) { this.anim = null; Bridge.haptic('tick'); }
      } else if (a.kind === 'out') {
        a.t += dt / 0.85;
        const s = ease(Math.min(a.t, 1));
        if (a.t < 0.72) {
          const u = ease(Math.min(a.t / 0.72, 1));
          g.position.lerpVectors(a.p0, a.out, u).y += Math.sin(u * Math.PI) * 0.06;
          g.quaternion.slerpQuaternions(a.q0, a.qShelf, u);
        } else {
          const u = easeOut((a.t - 0.72) / 0.28);
          g.position.lerpVectors(a.out, a.pShelf, Math.min(u, 1));
          g.quaternion.copy(a.qShelf);
        }
        if (a.t >= 1) {
          this.scene.remove(g);
          g.traverse(o => { o.geometry?.dispose(); if (o.material) [].concat(o.material).forEach(m => { m.map?.dispose(); m.dispose(); }); });
          this.library.putBack(h.bk);
          this.holding = null; this.anim = null;
          Bridge.haptic('thud');
        }
      }
      return true;
    }
    // Turning by drag, with a little momentum.
    if (!this.dragging && (Math.abs(this.vx) > 1e-4 || Math.abs(this.vy) > 1e-4)) {
      this.turn(this.vx * dt, this.vy * dt);
      const f = Math.pow(0.03, dt); this.vx *= f; this.vy *= f;
    }
    const pose = this.holdPose();
    g.position.lerp(pose.pos, 1 - Math.pow(0.0001, dt));
    g.quaternion.slerp(pose.q, 1 - Math.pow(0.0001, dt));
    // Breathing: the faintest float.
    g.position.y += Math.sin(t * 1.6) * 0.0006;
    return true;
  }

  turn(ax, ay) {
    const qy = new THREE.Quaternion().setFromAxisAngle(new THREE.Vector3(0, 1, 0), ax);
    const qx = new THREE.Quaternion().setFromAxisAngle(new THREE.Vector3(0, 0, 1), -ay);
    this.spin.premultiply(qy).premultiply(qx);
  }
  grab() { this.dragging = true; this.vx = this.vy = 0; }
  drag(dx, dy) {
    if (this.anim) return;
    const ax = dx * 0.012, ay = dy * 0.008;
    this.turn(ax, ay);
    this.vx = ax * 50; this.vy = ay * 50;
  }
  release() { this.dragging = false; }

  tap(e) {
    if (this.anim) return;
    // On the book: open or close it. Off it: put it back.
    const ndc = new THREE.Vector2((e.clientX / innerWidth) * 2 - 1, -(e.clientY / innerHeight) * 2 + 1);
    const ray = new THREE.Raycaster(); ray.setFromCamera(ndc, this.camera);
    const hit = ray.intersectObject(this.holding.g, true)[0];
    if (hit) this.toggleOpen(); else this.putBack();
  }

  toggleOpen() {
    if (!this.holding) return;
    this.openTo = this.openTo > 0.5 ? 0 : 1;
    // Facing you again, so the open spread reads.
    if (this.openTo) this.spin.identity();
    Bridge.haptic('page');
    this.hud.bookOpened(this.openTo > 0.5);
  }

  putBack() {
    const h = this.holding;
    if (!h || this.anim) return;
    this.openTo = 0;
    const g = h.g, bk = h.bk;
    const pShelf = new THREE.Vector3(), qShelf = new THREE.Quaternion(), s = new THREE.Vector3();
    h.fromMatrix.decompose(pShelf, qShelf, s);
    const out = pShelf.clone().add(new THREE.Vector3(0, 0, bk.onTable ? 0 : bk.d * 0.75).applyQuaternion(qShelf)).add(new THREE.Vector3(0, bk.onTable ? 0.06 : 0.01, 0));
    this.anim = { kind: 'out', t: 0, p0: g.position.clone(), q0: g.quaternion.clone(), out, pShelf, qShelf };
    this.hud.hideBook();
  }

  // ---- the book itself ----
  makeBook(bk) {
    const { t, h, d } = bk;
    const g = new THREE.Group();
    const board = Math.min(0.0028, t * 0.12);
    const avg = bk.colours ? bk.colours.avg : [90, 40, 40];
    const clothCol = new THREE.Color(`rgb(${avg.map(v => Math.round(v * 0.75)).join(',')})`);
    const cloth = new THREE.MeshStandardMaterial({ color: clothCol, roughness: 0.75 });
    const edges = pageEdgeMat();
    const coverTex = coverTexture(bk);
    const spineTex = spineTexture(this.library, bk);
    const plateTex = bookplate(bk);
    const endTex = endpaper(bk);
    const plain = new THREE.MeshStandardMaterial({ color: '#f3e9d4', roughness: 0.9 });
    // Page block.
    const pb = new THREE.Mesh(new THREE.BoxGeometry(t - board * 2, h - 0.006, d - 0.005), [
      new THREE.MeshStandardMaterial({ map: plateTex, roughness: 0.92 }), plain, edges, edges, plain, edges,
    ]);
    pb.position.set(0, h / 2, -0.0025);
    // The fore-edge (-z) and top/bottom show page edges; +z is under the spine.
    pb.castShadow = true;
    g.add(pb);
    // Back board.
    const back = new THREE.Mesh(new THREE.BoxGeometry(board, h, d), [cloth, new THREE.MeshStandardMaterial({ map: backTexture(bk), roughness: 0.55 }), cloth, cloth, cloth, cloth]);
    back.position.set(-t / 2 + board / 2, h / 2, 0); back.castShadow = true; g.add(back);
    // Spine.
    const sp = new THREE.Mesh(new THREE.BoxGeometry(t, h, board), [cloth, cloth, cloth, cloth, new THREE.MeshStandardMaterial({ map: spineTex, roughness: 0.6 }), cloth]);
    sp.position.set(0, h / 2, d / 2 - board / 2); g.add(sp);
    // Front cover on its hinge (at the spine edge of the +x face).
    const hinge = new THREE.Group();
    hinge.position.set(t / 2 - board / 2, 0, d / 2);
    const cv = new THREE.Mesh(new THREE.BoxGeometry(board, h, d), [
      new THREE.MeshPhysicalMaterial({ map: coverTex, roughness: 0.45, clearcoat: 0.35, clearcoatRoughness: 0.4 }),
      new THREE.MeshStandardMaterial({ map: endTex, roughness: 0.85 }), cloth, cloth, cloth, cloth,
    ]);
    cv.position.set(0, h / 2, -d / 2);
    cv.castShadow = true;
    hinge.add(cv);
    g.add(hinge);
    g.userData.cover = hinge;
    return g;
  }
}

// ---- textures for the held book ----

let edgeMat = null;
function pageEdgeMat() {
  if (edgeMat) return edgeMat;
  const c = document.createElement('canvas'); c.width = 64; c.height = 256;
  const g = c.getContext('2d');
  g.fillStyle = '#f0e5cc'; g.fillRect(0, 0, 64, 256);
  const R = rng(3);
  for (let i = 0; i < 256; i++) { g.fillStyle = `rgba(110,85,50,${0.04 + R() * 0.14})`; g.fillRect(0, i, 64, 1); }
  const t = new THREE.CanvasTexture(c); t.colorSpace = THREE.SRGBColorSpace;
  edgeMat = new THREE.MeshStandardMaterial({ map: t, roughness: 0.95 });
  return edgeMat;
}

function coverTexture(bk) {
  const c = document.createElement('canvas');
  const W = 512, H = Math.round(512 * bk.h / bk.d);
  c.width = W; c.height = H;
  const g = c.getContext('2d');
  if (bk.cover) {
    // Fill, cropped to the board's shape.
    const iw = bk.cover.naturalWidth, ih = bk.cover.naturalHeight;
    const s = Math.max(W / iw, H / ih);
    g.drawImage(bk.cover, (W - iw * s) / 2, (H - ih * s) / 2, iw * s, ih * s);
  } else {
    const R = rng(hash(bk.data.id));
    g.fillStyle = `hsl(${R() * 360},35%,26%)`; g.fillRect(0, 0, W, H);
    g.fillStyle = '#f2e6cf'; g.textAlign = 'center';
    g.font = 'italic 44px Bodoni';
    wrap(g, bk.data.title || '', W / 2, H * 0.32, W - 80, 52);
    g.font = '24px Literata'; g.fillText(bk.data.author || '', W / 2, H * 0.82);
  }
  // Board edge wear and a soft sheen.
  const sh = g.createLinearGradient(0, 0, W, 0);
  sh.addColorStop(0, 'rgba(0,0,0,0.35)'); sh.addColorStop(0.05, 'rgba(0,0,0,0)'); sh.addColorStop(0.97, 'rgba(0,0,0,0)'); sh.addColorStop(1, 'rgba(0,0,0,0.25)');
  g.fillStyle = sh; g.fillRect(0, 0, W, H);
  const t = new THREE.CanvasTexture(c); t.colorSpace = THREE.SRGBColorSpace; t.anisotropy = 8;
  // The +x face of a box shows its texture mirrored front-to-back; flip so the cover reads.
  t.wrapS = THREE.RepeatWrapping; t.repeat.x = 1;
  return t;
}

function spineTexture(library, bk) {
  const s = bk.slot, A = library.atlases.atlases[s.atlas];
  // Your photographed spine at its full resolution, rather than the shelf's small copy.
  if (bk.spineImg) {
    const t = new THREE.Texture(bk.spineImg); t.colorSpace = THREE.SRGBColorSpace; t.anisotropy = 8; t.needsUpdate = true;
    return t;
  }
  const c = document.createElement('canvas'); c.width = s.w; c.height = bk.paint.spinePx;
  c.getContext('2d').drawImage(A.canvas, s.x, s.y + TOP_BAND, s.w, bk.paint.spinePx, 0, 0, s.w, bk.paint.spinePx);
  const t = new THREE.CanvasTexture(c); t.colorSpace = THREE.SRGBColorSpace; t.anisotropy = 8;
  return t;
}

function wrap(g, text, x, y, maxW, lh) {
  const words = text.split(' '); let line = '', yy = y;
  for (const w of words) { const test = line ? line + ' ' + w : w; if (g.measureText(test).width > maxW && line) { g.fillText(line, x, yy); line = w; yy += lh; } else line = test; }
  if (line) g.fillText(line, x, yy);
  return yy;
}

function fmtDate(sec) {
  if (!sec) return null;
  return new Date(sec * 1000).toLocaleDateString(undefined, { day: 'numeric', month: 'long', year: 'numeric' });
}

/**
 * The back cover: the front's art, blurred and darkened (wrapped round, as on a real jacket), with
 * the title, author, your stars and a passage you marked, like a blurb, and a little barcode.
 */
function backTexture(bk) {
  const b = bk.data;
  const W = 512, H = Math.round(512 * bk.h / bk.d);
  const c = document.createElement('canvas'); c.width = W; c.height = H;
  const g = c.getContext('2d');
  if (bk.cover) {
    const iw = bk.cover.naturalWidth, ih = bk.cover.naturalHeight, s = Math.max(W / iw, H / ih) * 1.15;
    g.filter = 'blur(10px) saturate(1.1)';
    // Mirrored, so its left edge (the spine's art) meets the spine as on a real jacket.
    g.translate(W, 0); g.scale(-1, 1);
    g.drawImage(bk.cover, (W - iw * s) / 2, (H - ih * s) / 2, iw * s, ih * s);
    g.setTransform(1, 0, 0, 1, 0, 0); g.filter = 'none';
  } else {
    const R = rng(hash(b.id)); g.fillStyle = `hsl(${R() * 360},30%,24%)`; g.fillRect(0, 0, W, H);
  }
  g.fillStyle = 'rgba(12,6,8,0.55)'; g.fillRect(0, 0, W, H);
  g.fillStyle = '#f4ead6'; g.textAlign = 'center';
  g.font = 'italic 34px Bodoni';
  let y = wrap(g, b.title || '', W / 2, 90, W - 100, 40);
  g.font = '20px Literata'; g.fillStyle = 'rgba(244,234,214,0.8)';
  y += 34; g.fillText(b.author || '', W / 2, y);
  if (b.quote) {
    g.font = 'italic 22px Literata'; g.fillStyle = '#f4ead6';
    y += 60;
    y = wrap(g, `“${b.quote}”`, W / 2, y, W - 110, 31);
  }
  if (b.rating) {
    g.fillStyle = '#e8bd52'; g.font = '26px Literata';
    g.fillText('★'.repeat(Math.floor(b.rating)) + (b.rating % 1 ? '½' : ''), W / 2, Math.min(H - 150, y + 60));
  }
  // A barcode in a white box at the foot.
  const bx = W - 170, by = H - 110;
  g.fillStyle = '#f7f2e8'; g.fillRect(bx, by, 130, 72);
  g.fillStyle = '#111';
  const R2 = rng(hash(b.id) ^ 5);
  for (let x = bx + 10; x < bx + 120;) { const w2 = 1 + Math.floor(R2() * 3); if (R2() < 0.6) g.fillRect(x, by + 8, w2, 46); x += w2 + 1; }
  g.font = '11px Plex'; g.fillText((b.pages ? b.pages + ' pages' : '') , bx + 65, by + 66);
  const t = new THREE.CanvasTexture(c); t.colorSpace = THREE.SRGBColorSpace; t.anisotropy = 8;
  return t;
}

/** The first page: an ex libris printed in two riso inks, a hair out of register. */
function bookplate(bk) {
  const b = bk.data;
  const W = 600, H = Math.round(600 * bk.h / bk.d);
  const c = document.createElement('canvas'); c.width = W; c.height = H;
  const g = c.getContext('2d');
  g.fillStyle = '#f4ead6'; g.fillRect(0, 0, W, H);
  const R = rng(hash(b.id));
  for (let i = 0; i < 9000; i++) { g.fillStyle = `rgba(120,95,60,${R() * 0.05})`; g.fillRect(R() * W, R() * H, 1, 1); }
  const inks = Object.values(INKS);
  const ink1 = inks[hash(b.id) % 5], ink2 = inks[(hash(b.id) + 2) % 5];
  g.globalCompositeOperation = 'multiply';
  // Frame in ink 1, nudged.
  g.strokeStyle = ink1; g.lineWidth = 6; g.strokeRect(46 + 2, 46 + 1, W - 92, H - 92);
  g.lineWidth = 1.5; g.strokeRect(58 + 2, 58 + 1, W - 116, H - 116);
  // Corner suns.
  g.fillStyle = ink1;
  for (const [cx, cy] of [[58, 58], [W - 58, 58], [58, H - 58], [W - 58, H - 58]]) { g.beginPath(); g.arc(cx + 2, cy + 1, 9, 0, Math.PI * 2); g.fill(); }
  // A stack-of-books mark in ink 2 at the head.
  g.fillStyle = ink2;
  for (let i = 0; i < 4; i++) g.fillRect(W / 2 - 40 + (i % 2) * 8, 108 - i * 13, 80 - (i % 2) * 16, 10);
  g.globalCompositeOperation = 'source-over';
  g.textAlign = 'center';
  g.fillStyle = '#2a1e14';
  g.font = 'italic 40px Bodoni'; g.fillText('Ex libris', W / 2, 176);
  g.font = '56px Bodoni';
  let y = wrap(g, b.title || '', W / 2, 258, W - 150, 62);
  g.font = 'italic 32px Literata'; g.fillStyle = '#5a4634';
  y += 52; g.fillText(b.author || '', W / 2, y);
  // Rule.
  y += 36; g.fillStyle = ink1; g.globalCompositeOperation = 'multiply'; g.fillRect(W / 2 - 60, y, 120, 3); g.globalCompositeOperation = 'source-over';
  // Where you are with it.
  g.fillStyle = '#2a1e14'; g.font = '29px Literata';
  const lines = [];
  if (b.status === 'READING') { lines.push(`Reading · ${b.percent || 0}%`); if (b.pages) lines.push(`page ${Math.round((b.percent || 0) / 100 * b.pages)} of ${b.pages}`); if (b.started) lines.push(`since ${fmtDate(b.started)}`); }
  else if (b.status === 'FINISHED') { lines.push(b.finished ? `Finished ${fmtDate(b.finished)}` : 'Finished'); if (b.pages) lines.push(`${b.pages} pages`); }
  else if (b.status === 'TO_READ') lines.push('Waiting its turn');
  else if (b.status === 'DNF') lines.push(`Set aside at ${b.percent || 0}%`);
  else if (b.pages) lines.push(`${b.pages} pages`);
  if (b.highlights) lines.push(`${b.highlights} passage${b.highlights === 1 ? '' : 's'} marked`);
  y += 64;
  for (const l of lines) { g.fillText(l, W / 2, y); y += 42; }
  if (b.rating) {
    y += 6;
    const n = b.rating; const s = 21;
    for (let i = 0; i < 5; i++) {
      const cx = W / 2 + (i - 2) * 50;
      g.beginPath();
      for (let k = 0; k < 10; k++) { const a = -Math.PI / 2 + k * Math.PI / 5, r = k % 2 ? s * 0.45 : s; k ? g.lineTo(cx + Math.cos(a) * r, y + Math.sin(a) * r) : g.moveTo(cx + Math.cos(a) * r, y + Math.sin(a) * r); }
      g.closePath();
      g.globalCompositeOperation = 'multiply';
      g.fillStyle = n - i >= 1 ? ink2 : n - i > 0 ? ink2 + '88' : 'rgba(0,0,0,0.08)'; g.fill();
      g.globalCompositeOperation = 'source-over';
    }
    y += 52;
  }
  // A passage you marked, with the marker under it.
  if (b.quote && y < H - 160) {
    y += 20;
    g.font = 'italic 28px Literata';
    const words = b.quote.split(' '); let line = '', ls = [];
    for (const w of words) { const t2 = line ? line + ' ' + w : w; if (g.measureText(t2).width > W - 170 && line) { ls.push(line); line = w; } else line = t2; }
    if (line) ls.push(line);
    ls = ls.slice(0, Math.max(1, Math.floor((H - 110 - y) / 38)));
    for (const l of ls) {
      const lw = g.measureText(l).width;
      g.globalCompositeOperation = 'multiply'; g.fillStyle = 'rgba(255,214,64,0.6)'; g.fillRect(W / 2 - lw / 2 - 6, y - 26, lw + 12, 34); g.globalCompositeOperation = 'source-over';
      g.fillStyle = '#2a1e14'; g.fillText(l, W / 2, y); y += 38;
    }
  }
  const t = new THREE.CanvasTexture(c); t.colorSpace = THREE.SRGBColorSpace; t.anisotropy = 8;
  return t;
}

/** The inside of the front cover: a pattern of small marks in the book's ink. */
function endpaper(bk) {
  const W = 300, H = Math.round(300 * bk.h / bk.d);
  const c = document.createElement('canvas'); c.width = W; c.height = H;
  const g = c.getContext('2d');
  const inks = Object.values(INKS);
  g.fillStyle = '#efe3cb'; g.fillRect(0, 0, W, H);
  g.globalCompositeOperation = 'multiply';
  g.fillStyle = inks[(hash(bk.data.id) + 1) % 5];
  for (let y = 10; y < H; y += 22) for (let x = (y / 22) % 2 ? 11 : 0; x < W; x += 22) {
    g.save(); g.translate(x, y); g.rotate(Math.PI / 4); g.fillRect(-3, -3, 6, 6); g.restore();
  }
  g.globalCompositeOperation = 'source-over';
  const t = new THREE.CanvasTexture(c); t.colorSpace = THREE.SRGBColorSpace;
  return t;
}
