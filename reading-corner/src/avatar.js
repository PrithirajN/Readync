// You, as a comic character: face, hair, glasses, clothes, all picked in the avatar maker
// (a Bitmoji-style set of choices). Poses for standing, walking, sitting, lying and reading.
import * as THREE from 'three';
import { RoundedBoxGeometry } from 'three/examples/jsm/geometries/RoundedBoxGeometry.js';
import { cel, flat } from './toon.js';

export const AVATAR_OPTIONS = {
  skin: [0xffe0c7, 0xf6c9a4, 0xe4a979, 0xc98a5c, 0x9c6440, 0x6e4430],
  hair: ['short', 'bob', 'long', 'bun', 'curly', 'buzz', 'ponytail', 'none'],
  hairColor: [0x2a1d1a, 0x5a3a26, 0x9a6232, 0xe0b46a, 0xd8643a, 0xbfc3cc, 0xf7a8c4, 0x5cc4bd],
  eyes: ['dots', 'happy', 'sleepy', 'wide'],
  brows: ['soft', 'bold', 'none'],
  mouth: ['smile', 'grin', 'flat', 'o'],
  glasses: ['none', 'round', 'square', 'cat'],
  beard: ['none', 'stubble', 'full', 'moustache'],
  top: ['tee', 'sweater', 'hoodie', 'cardigan', 'shirt'],
  topColor: [0xf0645a, 0xff8f73, 0xffe08a, 0x9fe0bf, 0x5cc4bd, 0x8fd1f2, 0x8aa6ff, 0xc8a8f0, 0xf7a8c4, 0xfff1d6, 0x2e2a3a, 0x5a9a6e],
  bottom: ['trousers', 'shorts', 'skirt', 'joggers'],
  bottomColor: [0x3d4a6b, 0x2e2a3a, 0xd9b07a, 0x8a5a3c, 0x5c7fae, 0xa9c79a, 0xf7a8c4, 0xfff1d6],
  shoes: [0xfff1d6, 0x2e2a3a, 0xf0645a, 0x8a5a3c, 0x5cc4bd],
  build: ['slim', 'average', 'broad'],
  height: [1.6, 1.68, 1.76, 1.84],
};

export const NAMES = {
  hair: { short: 'Short', bob: 'Bob', long: 'Long', bun: 'Bun', curly: 'Curly', buzz: 'Buzz', ponytail: 'Ponytail', none: 'None' },
  eyes: { dots: 'Dots', happy: 'Happy', sleepy: 'Sleepy', wide: 'Wide' },
  brows: { soft: 'Soft', bold: 'Bold', none: 'None' },
  mouth: { smile: 'Smile', grin: 'Grin', flat: 'Calm', o: 'Oh' },
  glasses: { none: 'None', round: 'Round', square: 'Square', cat: 'Cat-eye' },
  beard: { none: 'None', stubble: 'Stubble', full: 'Beard', moustache: 'Moustache' },
  top: { tee: 'T-shirt', sweater: 'Sweater', hoodie: 'Hoodie', cardigan: 'Cardigan', shirt: 'Shirt' },
  bottom: { trousers: 'Trousers', shorts: 'Shorts', skirt: 'Skirt', joggers: 'Joggers' },
  build: { slim: 'Slim', average: 'Average', broad: 'Broad' },
};

export function defaultAvatar() {
  return { skin: 0xe4a979, hair: 'short', hairColor: 0x2a1d1a, eyes: 'dots', brows: 'soft', mouth: 'smile', glasses: 'round', beard: 'none',
    top: 'sweater', topColor: 0xffe08a, bottom: 'trousers', bottomColor: 0x3d4a6b, shoes: 0xfff1d6, build: 'average', height: 1.76 };
}

function rb(w, h, d, mat, r = 0.03) { const m = new THREE.Mesh(new RoundedBoxGeometry(w, h, d, 3, Math.min(r, w / 2 - 1e-3, h / 2 - 1e-3, d / 2 - 1e-3)), mat); m.castShadow = true; return m; }
function cap(r, len, mat) { const m = new THREE.Mesh(new THREE.CapsuleGeometry(r, len, 4, 12), mat); m.castShadow = true; return m; }
/** A limb: a capsule thicker at the top than the bottom, smooth all round. */
function limb(rTop, rBot, len, mat) {
  const g = new THREE.CapsuleGeometry(rTop, len, 8, 20);
  const p = g.attributes.position, half = len / 2 + rTop;
  for (let i = 0; i < p.count; i++) { const y = p.getY(i); const t = (half - y) / (2 * half); const k = 1 + (rBot / rTop - 1) * Math.min(1, Math.max(0, t)); p.setX(i, p.getX(i) * k); p.setZ(i, p.getZ(i) * k); if (y < -len / 2) p.setY(i, -len / 2 + (y + len / 2) * (rBot / rTop)); }
  g.computeVertexNormals();
  const m = new THREE.Mesh(g, mat); m.castShadow = true; return m;
}
function sph(r, mat, seg = 20) { const m = new THREE.Mesh(new THREE.SphereGeometry(r, seg, Math.round(seg * 0.7)), mat); m.castShadow = true; return m; }

/** Builds the character. Joints: hips (root), spine, head, shoulders L/R, elbows, hips L/R, knees. */
export function buildAvatar(a) {
  a = { ...defaultAvatar(), ...(a || {}) };
  const H = a.height;
  const k = H / 1.76; // everything scales with height; the head stays a little big (comic)
  const wide = a.build === 'slim' ? 0.88 : a.build === 'broad' ? 1.14 : 1;
  const skin = cel(a.skin, { rim: 0.5, hatch: 0.4 });
  const top = cel(a.topColor, { rim: 0.4, hatch: 0.55 });
  const bot = cel(a.bottomColor, { rim: 0.3, hatch: 0.55 });
  const shoe = cel(a.shoes, { rim: 0.5 });
  const hair = cel(a.hairColor, { rim: 0.6, hatch: 0.5 });
  const ink = flat(0x1b1622, { noLines: true });
  const root = new THREE.Group();
  const J = {};
  const joint = (name, parent, x, y, z) => { const g = new THREE.Group(); g.position.set(x, y, z); parent.add(g); J[name] = g; return g; };
  const hipY = 0.9 * k;
  const hips = joint('hips', root, 0, hipY, 0);
  // Legs.
  for (const s of [-1, 1]) {
    const n = s < 0 ? 'L' : 'R';
    const hip = joint('leg' + n, hips, s * 0.095 * wide, 0, 0);
    const thighLen = 0.42 * k, shinLen = 0.42 * k;
    const legMat = a.bottom === 'shorts' || a.bottom === 'skirt' ? skin : bot;
    const thigh = limb(0.078 * wide, 0.055 * wide, thighLen - 0.1, a.bottom === 'skirt' ? skin : bot); thigh.position.y = -thighLen / 2; hip.add(thigh);
    const knee = joint('knee' + n, hip, 0, -thighLen, 0);
    const shin = limb(0.058 * wide, 0.04 * wide, shinLen - 0.08, legMat); shin.position.y = -shinLen / 2; knee.add(shin);
    if (a.bottom === 'shorts') { const sh = cap(0.075 * wide, 0.12, bot); sh.position.y = -0.12; hip.add(sh); }
    if (a.bottom === 'joggers') { const cuff = new THREE.Mesh(new THREE.CylinderGeometry(0.06 * wide, 0.06 * wide, 0.05, 12), bot); cuff.position.y = -shinLen + 0.06; knee.add(cuff); }
    const foot = new THREE.Mesh(new THREE.SphereGeometry(0.06, 20, 14), shoe); foot.scale.set(0.9, 0.62, 2.0); foot.position.set(0, -shinLen + 0.005, 0.05); foot.castShadow = true; knee.add(foot);
    const sole = new THREE.Mesh(new THREE.CylinderGeometry(0.052, 0.052, 0.018, 20), cel(0xfff8ee, { rim: 0.3 })); sole.scale.set(1, 1, 2.25); sole.position.set(0, -shinLen - 0.03, 0.05); sole.castShadow = true; knee.add(sole);
  }
  if (a.bottom === 'skirt') { const sk = new THREE.Mesh(new THREE.CylinderGeometry(0.15 * wide, 0.25 * wide, 0.42 * k, 18), bot); sk.position.y = -0.16 * k; sk.castShadow = true; hips.add(sk); }
  else { const pelvis = rb(0.3 * wide, 0.16, 0.2, bot, 0.06); pelvis.position.y = 0.0; hips.add(pelvis); }
  // Torso.
  const spine = joint('spine', hips, 0, 0.05, 0);
  const torsoH = 0.5 * k;
  const tprof = [[0.15, 0], [0.155, 0.04], [0.142, 0.14], [0.135, 0.22], [0.15, 0.32], [0.17, 0.4], [0.165, 0.45], [0.12, 0.49], [0.055, 0.5], [0, 0.5]]
    .map(([r, y]) => new THREE.Vector2(r * wide, y * torsoH / 0.5));
  const torsoGeo = new THREE.LatheGeometry(new THREE.SplineCurve(tprof).getPoints(40), 32); torsoGeo.scale(1, 1, 0.66); torsoGeo.computeVertexNormals();
  const torso = new THREE.Mesh(torsoGeo, top); torso.castShadow = true; spine.add(torso);
  if (a.top === 'hoodie') { const hood = new THREE.Mesh(new THREE.TorusGeometry(0.11, 0.045, 8, 18), top); hood.rotation.x = Math.PI / 2.3; hood.position.set(0, torsoH + 0.01, -0.05); spine.add(hood);
    const pocket = rb(0.22 * wide, 0.1, 0.02, cel(new THREE.Color(a.topColor).multiplyScalar(0.9).getHex()), 0.02); pocket.position.set(0, torsoH * 0.28, 0.11 * wide); spine.add(pocket); }
  if (a.top === 'cardigan') { const shirt = rb(0.12, torsoH * 0.95, 0.02, cel(0xfff1d6), 0.01); shirt.position.set(0, torsoH / 2, 0.11 * wide); spine.add(shirt);
    for (let i = 0; i < 4; i++) { const b = sph(0.012, cel(0x2e2a3a)); b.position.set(0.075, torsoH * (0.2 + i * 0.2), 0.115 * wide); spine.add(b); } }
  if (a.top === 'shirt') { const col = rb(0.2, 0.05, 0.12, cel(0xfff1d6), 0.02); col.position.set(0, torsoH - 0.01, 0.04); spine.add(col); }
  if (a.top === 'sweater') { const band = new THREE.Mesh(new THREE.TorusGeometry(0.152 * wide, 0.022, 10, 32), cel(new THREE.Color(a.topColor).multiplyScalar(0.88).getHex(), { rim: 0.3 })); band.rotation.x = Math.PI / 2; band.scale.set(1, 0.66, 1); band.position.y = 0.025; spine.add(band); }
  // Arms.
  for (const s of [-1, 1]) {
    const n = s < 0 ? 'L' : 'R';
    const sh = joint('arm' + n, spine, s * (0.18 * wide + 0.05), torsoH - 0.07, 0);
    const upper = limb(0.058, 0.046, 0.2 * k, top); upper.position.y = -0.13 * k; sh.add(upper);
    const el = joint('elbow' + n, sh, 0, -0.27 * k, 0);
    const fore = limb(0.046, 0.036, 0.16 * k, a.top === 'tee' ? skin : top); fore.position.y = -0.11 * k; el.add(fore);
    const hand = sph(0.045, skin, 18); hand.scale.set(0.75, 1.15, 0.5); hand.position.y = -0.25 * k; el.add(hand);
    const thumb = limb(0.014, 0.012, 0.025, skin); thumb.position.set(-s * 0.02, -0.235 * k, 0.018); thumb.rotation.z = s * 0.6; el.add(thumb);
    if (a.top !== 'tee') { const cuff = new THREE.Mesh(new THREE.TorusGeometry(0.038, 0.009, 8, 20), top); cuff.rotation.x = Math.PI / 2; cuff.position.y = -0.2 * k; el.add(cuff); }
    J['hand' + n] = hand;
  }
  // Neck and head (comic: head 1.25× life size).
  const neck = limb(0.048, 0.05, 0.05, skin); neck.position.y = torsoH + 0.03; spine.add(neck);
  const head = joint('head', spine, 0, torsoH + 0.165, 0);
  const hs = 0.15;
  const skullGeo = new THREE.SphereGeometry(hs, 36, 26);
  { const p = skullGeo.attributes.position; for (let i = 0; i < p.count; i++) { const y = p.getY(i); if (y < 0) { const t = -y / hs; p.setX(i, p.getX(i) * (1 - 0.14 * t)); p.setZ(i, p.getZ(i) * (1 - 0.06 * t)); } } skullGeo.computeVertexNormals(); }
  const skull = new THREE.Mesh(skullGeo, skin); skull.castShadow = true; skull.scale.set(1, 1.08, 1); head.add(skull);
  for (const s of [-1, 1]) { const ear = sph(0.03, skin, 10); ear.scale.set(0.5, 1, 0.8); ear.position.set(s * hs * 0.98, 0, 0); head.add(ear); }
  const nose = sph(0.026, skin, 10); nose.position.set(0, -0.012, hs * 0.97); head.add(nose);
  // Face: drawn in ink.
  const face = new THREE.Group(); face.position.set(0, 0, 0); head.add(face);
  const fz = (x, y) => Math.sqrt(Math.max(0, hs * hs * 1.0 - x * x - (y * 0.93) ** 2)) + 0.002;
  for (const s of [-1, 1]) {
    let eye;
    if (a.eyes === 'happy') { eye = new THREE.Mesh(new THREE.TorusGeometry(0.018, 0.005, 4, 10, Math.PI), ink); }
    else if (a.eyes === 'sleepy') { eye = new THREE.Mesh(new THREE.BoxGeometry(0.035, 0.007, 0.004), ink); }
    else { eye = sph(a.eyes === 'wide' ? 0.02 : 0.015, ink, 10); eye.scale.z = 0.4; if (a.eyes === 'wide') { const w = sph(0.007, flat(0xffffff), 6); w.position.set(0.006, 0.006, 0.007); eye.add(w); } }
    const ex = s * 0.055, ey = 0.025;
    eye.position.set(ex, ey, fz(ex, ey)); face.add(eye);
    if (a.brows !== 'none') { const br = new THREE.Mesh(new THREE.BoxGeometry(0.04, a.brows === 'bold' ? 0.012 : 0.006, 0.004), ink); br.position.set(ex, ey + 0.038, fz(ex, ey + 0.038)); br.rotation.z = -s * 0.12; face.add(br); }
  }
  let mouth;
  if (a.mouth === 'o') mouth = new THREE.Mesh(new THREE.TorusGeometry(0.012, 0.004, 4, 12), ink);
  else if (a.mouth === 'flat') mouth = new THREE.Mesh(new THREE.BoxGeometry(0.035, 0.005, 0.004), ink);
  else { mouth = new THREE.Mesh(new THREE.TorusGeometry(a.mouth === 'grin' ? 0.03 : 0.022, a.mouth === 'grin' ? 0.007 : 0.004, 4, 12, Math.PI), ink); mouth.rotation.z = Math.PI; }
  mouth.position.set(0, -0.062, fz(0, -0.062)); face.add(mouth);
  // Cheeks.
  for (const s of [-1, 1]) { const ch = sph(0.016, flat(0xf7a8a0, { transparent: true, opacity: 0.55 }), 8); ch.scale.z = 0.3; ch.position.set(s * 0.085, -0.025, fz(0.085, -0.025) - 0.002); face.add(ch); }
  if (a.glasses !== 'none') {
    const gm = cel(a.glasses === 'cat' ? 0xf0645a : 0x2e2a3a, { rim: 0.5 });
    for (const s of [-1, 1]) {
      const fr = a.glasses === 'square' ? new THREE.Mesh(new THREE.TorusGeometry(0.036, 0.007, 4, 4), gm) : new THREE.Mesh(new THREE.TorusGeometry(0.034, 0.007, 6, 18), gm);
      if (a.glasses === 'square') fr.rotation.z = Math.PI / 4;
      if (a.glasses === 'cat') fr.scale.set(1.15, 0.85, 1);
      fr.position.set(s * 0.056, 0.022, fz(0.056, 0.022) + 0.012); face.add(fr);
    }
    const bridge = new THREE.Mesh(new THREE.BoxGeometry(0.04, 0.007, 0.007), gm); bridge.position.set(0, 0.026, fz(0, 0.026) + 0.012); face.add(bridge);
  }
  if (a.beard !== 'none') {
    if (a.beard === 'moustache') { const mu = rb(0.07, 0.018, 0.02, hair, 0.008); mu.position.set(0, -0.032, fz(0, -0.032)); face.add(mu); }
    else { const bd = sph(hs * 1.0, a.beard === 'stubble' ? cel(new THREE.Color(a.skin).lerp(new THREE.Color(a.hairColor), 0.35).getHex()) : hair, 20);
      bd.scale.set(0.98, 0.7, 0.9); bd.position.set(0, -0.055, 0.012); head.add(bd);
      // Keep the mouth showing.
      mouth.position.z += 0.02; }
  }
  // Hair.
  const cap0 = (s = 1.06) => { const h = new THREE.Mesh(new THREE.SphereGeometry(hs * s, 28, 16, 0, Math.PI * 2, 0, Math.PI * 0.52), hair); h.castShadow = true; return h; };
  if (a.hair === 'short' || a.hair === 'curly' || a.hair === 'bun' || a.hair === 'ponytail' || a.hair === 'bob' || a.hair === 'long') {
    const c = cap0(1.08); c.scale.set(1.02, 1.12, 1.06); c.rotation.x = -0.5; c.position.set(0, 0.0, -0.02); head.add(c);
    for (const sd of [-1, 1]) { const side = rb(0.05, 0.13, 0.16, hair, 0.024); side.position.set(sd * hs * 0.92, 0.02, -0.035); head.add(side); }
    // A few soft locks on top so the hair has volume.
    for (let i = 0; i < 7; i++) { const t = i / 7 * Math.PI * 2; const lock = sph(0.05, hair, 14); lock.scale.set(1.1, 0.6, 1.0); lock.position.set(Math.cos(t) * 0.07, 0.115 + Math.sin(i * 2.3) * 0.01, Math.sin(t) * 0.06 - 0.02); head.add(lock); }
    const fringe = rb(0.24, 0.06, 0.1, hair, 0.03); fringe.position.set(0.015, 0.11, 0.085); fringe.rotation.set(0.35, 0, -0.18); head.add(fringe);
  }
  if (a.hair === 'curly') for (let i = 0; i < 16; i++) { const t = i / 16 * Math.PI * 2; const b = sph(0.04, hair, 10); b.position.set(Math.cos(t) * hs * 0.95, 0.06 + Math.sin(i * 1.7) * 0.03, Math.sin(t) * hs * 0.9 - 0.01); if (b.position.z > 0.08) continue; head.add(b); }
  if (a.hair === 'bob' || a.hair === 'long') { const len = a.hair === 'long' ? 0.32 : 0.14; const back = rb(hs * 2.15, len + 0.08, hs * 1.4, hair, 0.06); back.position.set(0, 0.03 - len / 2, -0.03); head.add(back); }
  if (a.hair === 'bun') { const b = sph(0.06, hair, 14); b.position.set(0, 0.11, -0.1); head.add(b); }
  if (a.hair === 'ponytail') { const p = cap(0.035, 0.16, hair); p.position.set(0, -0.02, -0.16); p.rotation.x = 0.4; head.add(p); }
  if (a.hair === 'buzz') { const c = cap0(1.02); c.rotation.x = -0.25; head.add(c); }
  root.userData.joints = J;
  root.userData.eye = hipY + 0.05 + torsoH + 0.165 + 0.025;
  root.traverse((o) => { if (o.isMesh) o.userData.avatar = true; });
  return root;
}

/** Puts the character in a pose. t is time in seconds (for walking and breathing). */
export function pose(av, kind, t = 0, amount = 1) {
  const J = av.userData.joints; if (!J) return;
  const set = (n, x = 0, y = 0, z = 0) => J[n]?.rotation.set(x, y, z);
  for (const n of Object.keys(J)) if (J[n].isGroup) J[n].rotation.set(0, 0, 0);
  J.hips.position.y = av.userData.hipY0 ?? (av.userData.hipY0 = J.hips.position.y);
  J.hips.position.z = 0;
  const breathe = Math.sin(t * 1.8) * 0.015;
  if (kind === 'walk') {
    const s = Math.sin(t * 7) * 0.6 * amount;
    set('legL', s); set('legR', -s); set('kneeL', Math.max(0, -s) * 0.9); set('kneeR', Math.max(0, s) * 0.9);
    set('armL', -s * 0.7, 0, 0.08); set('armR', s * 0.7, 0, -0.08); set('elbowL', -0.3); set('elbowR', -0.3);
    J.hips.position.y += Math.abs(Math.cos(t * 7)) * 0.025 * amount;
  } else if (kind === 'sit' || kind === 'sitread') {
    set('legL', -1.5, 0, 0.05); set('legR', -1.5, 0, -0.05); set('kneeL', 1.5); set('kneeR', 1.5);
    J.hips.position.y = 0; // the caller puts the hips on the seat
    set('spine', -0.12 + breathe);
    if (kind === 'sitread') { set('armL', -0.9, 0.35, 0.25); set('armR', -0.9, -0.35, -0.25); set('elbowL', -1.1); set('elbowR', -1.1); set('head', 0.35); }
    else { set('armL', -0.3, 0, 0.12); set('armR', -0.3, 0, -0.12); set('elbowL', -0.6); set('elbowR', -0.6); }
  } else if (kind === 'lie' || kind === 'lieread') {
    // Lying on the back, head on a pillow; the caller turns the whole body.
    set('legL', 0, 0, 0.04); set('legR', 0.12, 0, -0.04); set('kneeR', 0.25);
    if (kind === 'lieread') { set('armL', -1.6, 0.4, 0.3); set('armR', -1.6, -0.4, -0.3); set('elbowL', -0.9); set('elbowR', -0.9); set('head', 0.45); }
    else { set('armL', 0, 0, 0.2); set('armR', 0, 0, -0.2); set('head', 0.15); }
  } else if (kind === 'read') {
    set('armL', -0.9, 0.35, 0.25); set('armR', -0.9, -0.35, -0.25); set('elbowL', -1.0); set('elbowR', -1.0); set('head', 0.3);
  } else {
    set('armL', breathe, 0, 0.08); set('armR', breathe, 0, -0.08); set('elbowL', -0.15); set('elbowR', -0.15); set('spine', breathe * 0.5);
  }
}
