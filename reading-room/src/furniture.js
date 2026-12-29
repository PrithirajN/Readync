// What makes the room useful beyond its shelves: a lectern with the commonplace book (every passage
// you've marked), today's passage framed by the door, a next-up table of what to read next, and a
// candle on the windowsill for each day of your reading streak.
import * as THREE from 'three';
import { RoundedBoxGeometry } from 'three/examples/jsm/geometries/RoundedBoxGeometry.js';
import { canvas, tex, INKS, plaque, rng, hash } from './textures.js';
import { A, wallDir } from './room.js';
import { Interact } from './interact.js';

export const LECTERN_POS = new THREE.Vector3(-2.55, 0, 1.15);
export const NEXT_POS = new THREE.Vector3(2.55, 0, 1.15);

function facingCentre(g, pos) {
  g.position.copy(pos);
  g.rotation.y = Math.atan2(-pos.x, -pos.z);
}

/** Lines of text on a page, set small (never meant to be read in 3D: the book opens over the room). */
function pageTexture(seed, title) {
  const c = canvas(512, 700), g = c.getContext('2d');
  const R = rng(seed);
  g.fillStyle = '#f3e8d2'; g.fillRect(0, 0, 512, 700);
  const grd = g.createLinearGradient(0, 0, 512, 0);
  grd.addColorStop(0, 'rgba(90,60,30,0.18)'); grd.addColorStop(0.12, 'rgba(90,60,30,0)'); grd.addColorStop(1, 'rgba(90,60,30,0.05)');
  g.fillStyle = grd; g.fillRect(0, 0, 512, 700);
  g.fillStyle = '#5a1f1c'; g.font = 'italic 34px Bodoni'; g.textAlign = 'center';
  if (title) g.fillText(title, 256, 80);
  g.fillStyle = 'rgba(40,28,20,0.55)';
  for (let y = title ? 130 : 70; y < 650; y += 21) {
    if (R() < 0.12) { y += 14; continue; }
    const w = 330 + R() * 60;
    g.fillRect(90 + (R() < 0.1 ? 26 : 0), y, w, 4);
  }
  g.fillStyle = INKS.amber; g.globalAlpha = 0.35;
  for (let k = 0; k < 3; k++) g.fillRect(88, 180 + R() * 400, 340, 14);
  g.globalAlpha = 1;
  return tex(c);
}

export function buildLectern(scene, M, onOpen) {
  const g = new THREE.Group();
  const wood = M.varnish;
  const base = new THREE.Mesh(new THREE.CylinderGeometry(0.26, 0.3, 0.06, 32), wood); base.position.y = 0.03; g.add(base);
  const col = new THREE.Mesh(new THREE.LatheGeometry([[0.0, 0.06], [0.07, 0.06], [0.05, 0.2], [0.045, 0.85], [0.06, 0.95], [0.0, 0.95]].map(([x, y]) => new THREE.Vector2(x, y)), 24), wood);
  col.castShadow = true; g.add(col);
  const top = new THREE.Group(); top.position.set(0, 1.0, 0); top.rotation.x = 0.42; g.add(top);
  const board = new THREE.Mesh(new RoundedBoxGeometry(0.62, 0.04, 0.46, 3, 0.012), wood); board.castShadow = true; top.add(board);
  const lip = new THREE.Mesh(new THREE.BoxGeometry(0.6, 0.04, 0.02), wood); lip.position.set(0, 0.035, 0.225); top.add(lip);
  // The commonplace book lying open on it.
  const book = new THREE.Group(); book.position.y = 0.04; top.add(book);
  const cover = new THREE.Mesh(new THREE.BoxGeometry(0.58, 0.012, 0.42), M.leather); book.add(cover);
  for (const s of [-1, 1]) {
    const leaf = new THREE.Mesh(new THREE.BoxGeometry(0.275, 0.03, 0.4), new THREE.MeshStandardMaterial({ color: '#efe3cb', roughness: 0.9 }));
    leaf.position.set(s * 0.141, 0.02, 0); leaf.rotation.z = s * -0.05; book.add(leaf);
    const page = new THREE.Mesh(new THREE.PlaneGeometry(0.265, 0.38), new THREE.MeshStandardMaterial({ map: pageTexture(17 + s, s < 0 ? 'Commonplace' : null), roughness: 0.9 }));
    page.rotation.x = -Math.PI / 2; page.rotation.y = s * -0.05; page.position.set(s * 0.141, 0.0355 + Math.abs(s) * 0.001, 0); book.add(page);
  }
  const ribbon = new THREE.Mesh(new THREE.PlaneGeometry(0.012, 0.22), new THREE.MeshStandardMaterial({ color: INKS.red, side: THREE.DoubleSide }));
  ribbon.position.set(0.01, 0.03, 0.29); ribbon.rotation.x = -Math.PI / 2 + 0.6; book.add(ribbon);
  // A brass label on the column.
  const sign = new THREE.Mesh(new THREE.PlaneGeometry(0.26, 0.05), new THREE.MeshStandardMaterial({ map: plaque('Commonplace book', { w: 420, h: 80 }), metalness: 0.85, roughness: 0.3 }));
  sign.position.set(0, 0.78, 0.075); g.add(sign);
  g.userData.parts = [base, col, board, lip];
  facingCentre(g, LECTERN_POS);
  scene.add(g);
  return g;
}

/** Today's passage, framed on the wall beside the door. */
export function buildQuoteFrame(scene, M, quote, onTap) {
  if (!quote) return null;
  const c = canvas(700, 900), g = c.getContext('2d');
  g.fillStyle = '#f4ead6'; g.fillRect(0, 0, 700, 900);
  // Riso-style: a band of ink behind the words, a little out of register.
  g.fillStyle = INKS.pink; g.globalAlpha = 0.22; g.fillRect(40, 70, 620, 18); g.globalAlpha = 1;
  g.fillStyle = '#23131a'; g.textAlign = 'left';
  const size = quote.text.length > 220 ? 30 : quote.text.length > 140 ? 34 : 40;
  g.font = `italic ${size}px Bodoni`;
  const lines = wrap(g, '“' + quote.text + '”', 590);
  let y = 150;
  for (const l of lines.slice(0, 15)) { g.fillText(l, 55, y); y += size * 1.3; }
  g.font = '24px Literata'; g.fillStyle = '#7a4a3a';
  g.fillText(quote.title.slice(0, 40), 55, Math.min(y + 40, 820));
  if (quote.author) { g.font = 'italic 22px Literata'; g.fillText(quote.author.slice(0, 44), 55, Math.min(y + 74, 852)); }
  const art = tex(c);
  const frame = new THREE.Group();
  const outer = new THREE.Mesh(new RoundedBoxGeometry(0.62, 0.78, 0.035, 2, 0.008), M.walnutDark); frame.add(outer);
  const mat = new THREE.Mesh(new THREE.PlaneGeometry(0.54, 0.7), new THREE.MeshStandardMaterial({ map: art, roughness: 0.85 }));
  mat.position.z = 0.019; frame.add(mat);
  // On the door wall, left of the door (as you face it).
  frame.position.set(1.38, 1.75, A - 0.05);
  frame.rotation.y = Math.PI;
  scene.add(frame);
  Interact.add(frame, () => onTap(quote));
  return frame;
}

function wrap(g, text, width) {
  const words = text.split(/\s+/), out = []; let line = '';
  for (const w of words) {
    const t = line ? line + ' ' + w : w;
    if (g.measureText(t).width > width && line) { out.push(line); line = w; } else line = t;
  }
  if (line) out.push(line);
  return out;
}

/** A small table by the door with what to read next lying face-up on it. */
export function buildNextTable(scene, M, items, onTap) {
  const g = new THREE.Group();
  const top = new THREE.Mesh(new RoundedBoxGeometry(1.0, 0.04, 0.56, 3, 0.012), M.varnish); top.position.y = 0.78; top.castShadow = top.receiveShadow = true; g.add(top);
  for (const sx of [-1, 1]) for (const sz of [-1, 1]) {
    const leg = new THREE.Mesh(new THREE.CylinderGeometry(0.018, 0.012, 0.76, 10), M.varnish); leg.position.set(sx * 0.44, 0.38, sz * 0.23); g.add(leg);
  }
  const sign = new THREE.Mesh(new THREE.PlaneGeometry(0.34, 0.06), new THREE.MeshStandardMaterial({ map: plaque('Next up', { w: 420, h: 74 }), metalness: 0.85, roughness: 0.3 }));
  sign.position.set(0, 0.74, 0.282); g.add(sign);
  const R = rng(91);
  const slots = [[-0.32, -0.1], [0, -0.12], [0.32, -0.09], [-0.32, 0.13], [0, 0.12], [0.32, 0.14]];
  items.slice(0, 6).forEach((it, i) => {
    const [x, z] = slots[i];
    const b = new THREE.Group();
    const w = 0.15, d = 0.22, t = 0.022 + R() * 0.012;
    const coverMat = new THREE.MeshStandardMaterial({ color: '#d8c7a6', roughness: 0.7 });
    const sideMat = new THREE.MeshStandardMaterial({ color: '#efe3c8', roughness: 0.9 });
    const box = new THREE.Mesh(new THREE.BoxGeometry(w, t, d), [sideMat, sideMat, coverMat, sideMat, sideMat, sideMat]);
    box.position.y = t / 2; box.castShadow = true; b.add(box);
    if (it.cover) {
      const img = new Image(); img.crossOrigin = 'anonymous';
      img.onload = () => { const tx = new THREE.Texture(img); tx.colorSpace = THREE.SRGBColorSpace; tx.needsUpdate = true; coverMat.map = tx; coverMat.color.set('#ffffff'); coverMat.needsUpdate = true; window.__wake?.(); };
      img.src = it.cover;
    }
    // A small card tucked under it: what kind of pick it is.
    const card = canvas(256, 64), cg = card.getContext('2d');
    cg.fillStyle = '#f4ead6'; cg.fillRect(0, 0, 256, 64);
    cg.fillStyle = it.kind === 'deal' ? '#9a1d2a' : it.kind === 'release' ? '#1d5a52' : '#3a2a20';
    cg.font = 'italic 28px Literata'; cg.textAlign = 'center'; cg.fillText(it.tag || '', 128, 42);
    const tag = new THREE.Mesh(new THREE.PlaneGeometry(0.11, 0.028), new THREE.MeshStandardMaterial({ map: tex(card), roughness: 0.9 }));
    tag.rotation.x = -Math.PI / 2; tag.position.set(0, 0.001, d / 2 + 0.02); b.add(tag);
    b.position.set(x, 0.80, z); b.rotation.y = (R() - 0.5) * 0.3;
    g.add(b);
    Interact.add(b, () => onTap(it));
  });
  facingCentre(g, NEXT_POS);
  scene.add(g);
  return g;
}

/** A candle on the windowsill for each day of your streak (up to 14; a brass plaque says the rest). */
export function buildStreakCandles(scene, M, streak) {
  const g = new THREE.Group();
  g.position.copy(wallDir(0).multiplyScalar(A));
  const n = Math.min(streak, 14);
  const wax = new THREE.MeshStandardMaterial({ color: '#f2e6cf', roughness: 0.6 });
  const flames = [];
  for (let i = 0; i < n; i++) {
    const x = -0.9 + (n === 1 ? 0.9 : i * 1.8 / (n - 1));
    const h = 0.07 + (i % 3) * 0.02;
    const c = new THREE.Mesh(new THREE.CylinderGeometry(0.012, 0.013, h, 10), wax); c.position.set(x, 0.62 + h / 2, -0.33); g.add(c);
    const holder = new THREE.Mesh(new THREE.CylinderGeometry(0.022, 0.026, 0.01, 12), M.brass); holder.position.set(x, 0.625, -0.33); g.add(holder);
    const f = new THREE.Mesh(new THREE.SphereGeometry(0.009, 8, 6), M.flame); f.scale.set(1, 1.8, 1); f.position.set(x, 0.62 + h + 0.014, -0.33); f.userData.noEnv = true; g.add(f);
    flames.push(f);
  }
  if (streak > 0) {
    const sign = new THREE.Mesh(new THREE.PlaneGeometry(0.4, 0.07), new THREE.MeshStandardMaterial({ map: plaque(`${streak}-day streak`, { w: 440, h: 78 }), metalness: 0.85, roughness: 0.3 }));
    sign.position.set(0, 0.56, 0.395); g.add(sign);
  }
  const light = n ? new THREE.PointLight(0xffb060, 0.6 + n * 0.08, 2.2, 2) : null;
  if (light) { light.position.set(0, 0.8, -0.2); g.add(light); }
  scene.add(g);
  return { group: g, flames, light };
}
