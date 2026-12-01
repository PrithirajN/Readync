// Readync's reading room: a walkable 3D library of your books.
import * as THREE from 'three';
import { EffectComposer } from 'three/examples/jsm/postprocessing/EffectComposer.js';
import { RenderPass } from 'three/examples/jsm/postprocessing/RenderPass.js';
import { UnrealBloomPass } from 'three/examples/jsm/postprocessing/UnrealBloomPass.js';
import { OutputPass } from 'three/examples/jsm/postprocessing/OutputPass.js';
import { SMAAPass } from 'three/examples/jsm/postprocessing/SMAAPass.js';
import { buildRoom, wallDir, A } from './room.js';
import { buildSky, hourLook } from './sky.js';
import { Library } from './library.js';
import { Controls } from './controls.js';
import { Hand } from './hand.js';
import { Atmosphere } from './atmosphere.js';
import { Hud } from './hud.js';
import { Bridge } from './bridge.js';
import { Panels } from './panels.js';
import { Rooms } from './rooms.js';
import { Interact } from './interact.js';
import { buildLectern, buildQuoteFrame, buildNextTable, buildStreakCandles } from './furniture.js';
import { loadModels, swapIn } from './models.js';
import { Sound } from './sound.js';
import { CASE } from './room.js';

const params = new URLSearchParams(location.search);

async function start() {
  const canvas = document.getElementById('scene');
  const quality = params.get('q') || Bridge.quality();
  const renderer = new THREE.WebGLRenderer({ canvas, antialias: false, powerPreference: 'high-performance', stencil: false });
  const dpr = Math.min(window.devicePixelRatio || 1, quality === 'low' ? 1.1 : 1.5);
  renderer.setPixelRatio(dpr);
  renderer.setSize(window.innerWidth, window.innerHeight, false);
  renderer.outputColorSpace = THREE.SRGBColorSpace;
  renderer.toneMapping = THREE.AgXToneMapping;
  renderer.toneMappingExposure = 1.0;
  renderer.shadowMap.enabled = true;
  renderer.shadowMap.type = THREE.PCFSoftShadowMap;
  renderer.shadowMap.autoUpdate = false;

  const scene = new THREE.Scene();
  scene.fog = new THREE.FogExp2(0x1a0d12, 0.012);
  const camera = new THREE.PerspectiveCamera(62, window.innerWidth / window.innerHeight, 0.03, 200);
  camera.position.set(0, 1.6, A - 1.1);
  scene.add(camera);

  await Bridge.fonts();
  const hud = new Hud();
  hud.progress(0.1, 'Laying the floor');
  const room = buildRoom(scene, renderer);
  const sky = buildSky(scene);

  // ---- lights ----
  const hemi = new THREE.HemisphereLight(0xffe2c2, 0x2a1418, 0.35);
  scene.add(hemi);
  const sun = new THREE.DirectionalLight(0xffffff, 3);
  sun.castShadow = true;
  sun.shadow.mapSize.set(2048, 2048);
  Object.assign(sun.shadow.camera, { left: -5.5, right: 5.5, top: 5.5, bottom: -5.5, near: 1, far: 30 });
  sun.shadow.bias = -0.0004; sun.shadow.normalBias = 0.02; sun.shadow.radius = 4;
  scene.add(sun, sun.target);
  const chandelierLight = new THREE.PointLight(0xffc27a, 30, 0, 2);
  chandelierLight.position.set(0, 3.6, 0);
  scene.add(chandelierLight);
  const lampLight = new THREE.SpotLight(0xffd59a, 14, 6, 1.05, 0.7, 2);
  const lampWorld = room.lamp.group.localToWorld(room.lamp.lightPos.clone());
  room.table.updateMatrixWorld(true);
  lampLight.position.copy(room.lamp.group.localToWorld(room.lamp.lightPos.clone()));
  lampLight.target.position.copy(lampLight.position).add(new THREE.Vector3(0.15, -1, 0.1));
  lampLight.castShadow = true; lampLight.shadow.mapSize.set(1024, 1024); lampLight.shadow.bias = -0.0005; lampLight.shadow.radius = 5;
  scene.add(lampLight, lampLight.target);
  const caseLights = room.cases.map(c => {
    c.group.updateMatrixWorld(true);
    const l = new THREE.SpotLight(0xffcf96, 9, 7, 0.85, 0.7, 0.9);
    l.position.copy(c.group.localToWorld(c.light.clone()));
    l.target.position.copy(c.group.localToWorld(new THREE.Vector3(0, 1.1, 0.0)));
    scene.add(l, l.target);
    return l;
  });

  // ---- post ----
  const size = new THREE.Vector2(window.innerWidth * dpr, window.innerHeight * dpr);
  const rt = new THREE.WebGLRenderTarget(size.x, size.y, { type: THREE.HalfFloatType, samples: quality === 'low' ? 0 : 2 });
  const composer = new EffectComposer(renderer, rt);
  composer.addPass(new RenderPass(scene, camera));
  // The book in your hand, drawn over the room (depth cleared first): held close to a bookcase it
  // would otherwise sink into the shelves. Lit warm from above-left, as if by the lamps.
  const handScene = new THREE.Scene();
  handScene.add(new THREE.HemisphereLight(0xfff0dc, 0x3a2028, 1.1));
  const handKey = new THREE.DirectionalLight(0xffe2bc, 2.2);
  handKey.position.set(-1, 2, 1.5);
  handScene.add(handKey);
  const handPass = new RenderPass(handScene, camera);
  handPass.clear = false; handPass.clearDepth = true;
  composer.addPass(handPass);
  const bloom = new UnrealBloomPass(new THREE.Vector2(size.x / 2, size.y / 2), 0.32, 0.42, 1.05);
  composer.addPass(bloom);
  composer.addPass(new OutputPass());
  if (quality === 'low') composer.addPass(new SMAAPass(size.x, size.y));

  // ---- the hour ----
  let wantFrame = true;
  let lightsAfterHour = null;
  let hourOverride = params.has('hour') ? parseFloat(params.get('hour')) : null;
  const envState = { pmrem: new THREE.PMREMGenerator(renderer), rt: null };
  const applyHour = () => {
    const d = new Date(Bridge.now());
    const hour = hourOverride ?? (d.getHours() + d.getMinutes() / 60);
    const L = hourLook(hour);
    Object.assign(sky.uniforms.sunDir.value, L.sunDir);
    sky.uniforms.zenith.value.copy(L.zenith); sky.uniforms.horizon.value.copy(L.horizon); sky.uniforms.ground.value.copy(L.ground);
    sky.uniforms.sunColor.value.copy(L.sunColor); sky.uniforms.night.value = L.night;
    sun.color.copy(L.sunColor);
    sun.intensity = L.windowLight * (L.night > 0.5 ? 0.5 : 1.0);
    sun.position.copy(L.sunDir).multiplyScalar(14); sun.target.position.set(0, 0, 0.5);
    // Lamps carry the room at night and soften by day.
    const lampK = 0.45 + 0.55 * L.night;
    chandelierLight.intensity = 10 + 6 * lampK;
    lampLight.intensity = 7 + 4 * L.night;
    caseLights.forEach(l => { l.intensity = 16 + 6 * L.night; });
    hemi.intensity = 0.3 + 0.35 * (1 - L.night);
    hemi.color.copy(L.zenith).lerp(new THREE.Color(0xffe2c2), 0.6);
    renderer.toneMappingExposure = L.exposure;
    lightsAfterHour?.();
    scene.fog.color.set(L.night > 0.5 ? 0x120a10 : 0x2a1a16);
    atmosphere?.setHour(L);
    hud.setHour(hour, L);
    renderer.shadowMap.needsUpdate = true;
    // Reflections from the room as it is now lit.
    requestAnimationFrame(() => {
      envState.rt?.dispose();
      const hidden = [];
      scene.traverse(o => { if (o.userData.noEnv && o.visible) { o.visible = false; hidden.push(o); } });
      envState.rt = envState.pmrem.fromScene(scene, 0.02, 0.1, 40, { position: new THREE.Vector3(0, 1.6, 0) });
      hidden.forEach(o => (o.visible = true));
      scene.environment = envState.rt.texture;
      handScene.environment = envState.rt.texture;
      scene.environmentIntensity = 0.8;
      wantFrame = true;
    });
    return L;
  };

  hud.progress(0.3, 'Bringing the books');
  const data = await Bridge.data();
  const library = new Library(scene, renderer, room, data, hud);
  await library.build((p, msg) => hud.progress(0.3 + p * 0.6, msg));

  let atmosphere = new Atmosphere(scene, room);
  applyHour();

  const hand = new Hand(handScene, camera, library, hud);
  const controls = new Controls(camera, canvas, room, library, hand, hud);
  hud.bind({ controls, library, hand, setHour: h => { hourOverride = h; applyHour(); }, room });

  // ---- the room's own uses: the nook, the commonplace book, next up, the streak, more rooms ----
  const panels = new Panels(hud);
  const lectern = buildLectern(scene, room.M, () => panels.commonplace());
  // The furniture modelled in Blender, in place of the code-built pieces (which stay if one fails).
  hud.progress(0.9, 'Bringing in the furniture');
  const models = await loadModels(['armchair', 'table', 'lamp', 'lectern', 'globe', 'gramophone', 'ladder', 'sidetable'], room.M);
  swapIn(room.chair, models.armchair);
  swapIn(room.table, models.table, { parts: room.tableParts });
  swapIn(room.lamp.group, models.lamp);
  swapIn(lectern, models.lectern, { parts: lectern.userData.parts });
  let ladder = room.ladder;
  if (models.ladder && room.ladder?.parent) {
    room.ladder.visible = false;
    ladder = models.ladder.clone(true);
    ladder.position.set(0.55, 0, CASE.depth + 0.07);
    room.ladder.parent.add(ladder);
  }
  const globes = room.cases.flatMap(cs => (cs.decor || []).filter(o => o.userData.kind === 'globe'));
  if (models.globe) globes.forEach(gl => swapIn(gl, models.globe, { scale: 0.53 }));
  // A side table by the armchair with a gramophone on it: tap it for rain, a fire or your music.
  const side = new THREE.Group(); side.position.set(1.02, 0, -1.78); side.rotation.y = -0.5; scene.add(side);
  let record = null;
  if (models.sidetable && models.gramophone) {
    side.add(models.sidetable.clone(true));
    const gram = models.gramophone.clone(true); gram.position.y = 0.6175; gram.scale.setScalar(0.92); side.add(gram);
    gram.traverse(o => { if (o.isMesh && /vinyl|label/.test(o.material?.name || '') ) record = record || o; });
  }
  const quoteFrame = buildQuoteFrame(scene, room.M, data.quote, q => panels.commonplace(q.text));
  const nextTable = buildNextTable(scene, room.M, nextUp(data, library), it => nextTap(it));
  const candles = buildStreakCandles(scene, room.M, data.streak || 0);
  const mainHide = [room.room, library.group, sun, chandelierLight, lampLight, ...caseLights, sky.sky, atmosphere.dust, atmosphere.shafts, lectern, nextTable, candles.group, side].filter(Boolean);
  if (quoteFrame) mainHide.push(quoteFrame);
  const rooms = new Rooms({ scene, camera, controls, library, room, mainHide, panels, hud, hand, renderer });
  controls.rooms = rooms;
  rooms.onChange = name => { if (name === 'main') applyHour(); else hemi.intensity = 0.15; };

  function nextTap(it) {
    if (it.kind === 'deal') panels.showInfo({ title: it.title, author: it.author, ink: 'var(--red)', lines: [`${it.price}${it.mrp ? ' \u00B7 was ' + it.mrp : ''}`, `At ${it.store}${it.lowest ? ' \u00B7 the lowest it has been' : ''}`],
      buttons: [it.url ? { label: 'Open the deal', filled: true, go: () => Bridge.openLink(it.url) } : null, it.id ? { label: 'Book page', go: () => Bridge.openBook(it.id) } : null].filter(Boolean) });
    else if (it.kind === 'release') panels.showInfo({ title: it.title, author: it.author, ink: 'var(--teal)', lines: [it.tag],
      buttons: [{ label: 'Add it', filled: true, go: () => Bridge.addBook(`${it.title} ${it.author || ''}`.trim()) }, it.url ? { label: 'Open', go: () => Bridge.openLink(it.url) } : null].filter(Boolean) });
    else panels.showInfo({ title: it.title, author: it.author, ink: 'var(--amber)', lines: [it.note || 'Next on your Want to read'],
      buttons: [{ label: 'Book page', filled: true, go: () => Bridge.openBook(it.id) }] });
  }

  // Sitting in the armchair to read: the room dims, a timer and the pages you read.
  let seated = null;
  const enterNook = () => {
    if (rooms.current !== 'main') rooms.go('main');
    if (hand.holding) hand.putBack();
    seated = { pos: camera.position.clone(), yaw: controls.yaw, pitch: controls.pitch };
    controls.seated = true;
    controls.glideTo(new THREE.Vector3(0.26, 1.12, -1.52), new THREE.Vector3(0.05, 0.86, 0.3), null, { free: true });
    chandelierLight.intensity *= 0.35; caseLights.forEach(l => (l.intensity *= 0.3)); lampLight.intensity *= 1.4;
    const books = library.books.filter(bk => bk.data.status === 'READING').sort((a, b) => (b.onTable - a.onTable) || (b.data.updated || 0) - (a.data.updated || 0));
    panels.openNook({ books, onLeave: () => { controls.seated = false; applyHour(); if (seated) controls.glideTo(seated.pos, null); seated = null; } });
  };
  Interact.add(room.chair, enterNook);
  Interact.add(lectern, () => panels.commonplace());

  // ---- things to touch ----
  // The ladder: climb it to the top shelves (it slides along the rail with you), or go up to the loft.
  Interact.add(ladder, () => panels.showMenu([
    { head: 'The ladder' },
    { label: 'Climb up', note: 'To the top shelves; the joystick slides it along', go: () => climb() },
    { label: 'Up to the manga loft', go: () => rooms.go('loft') },
  ]));
  const climb = () => {
    if (hand.holding) hand.putBack();
    const cs = ladder.parent;
    controls.climbing = { cs, ladder, x: ladder.position.x, min: -CASE.width / 2 + 0.35, max: CASE.width / 2 - 0.35, back: { pos: camera.position.clone(), yaw: controls.yaw, pitch: controls.pitch } };
    const p = cs.localToWorld(new THREE.Vector3(ladder.position.x, 2.55, CASE.depth + 0.85));
    const look = cs.localToWorld(new THREE.Vector3(ladder.position.x, 2.45, 0));
    controls.glideTo(p, look, null, { free: true });
    panels.toast('Back, or tap the floor, to climb down', 2600);
  };
  controls.onClimbDown = () => { const c = controls.climbing; controls.climbing = null; if (c) controls.glideTo(c.back.pos, null); };
  // The desk lamp and the chandelier: switch them.
  let lampOn = true, chandK = 1;
  const lightsNow = () => { lampLight.visible = lampOn; room.M.bulb.color.setScalar(lampOn ? 1 : 0.06); chandelierLight.intensity *= chandK; caseLights.forEach(l => (l.intensity *= chandK > 0.5 ? 1 : 0.7)); };
  Interact.add(room.lamp.group, () => { lampOn = !lampOn; applyHour(); Bridge.haptic('tick'); panels.toast(lampOn ? 'Lamp on' : 'Lamp off', 1200); });
  if (room.chandelier) Interact.add(room.chandelier, () => { chandK = chandK === 1 ? 0.45 : chandK > 0.4 ? 0.08 : 1; applyHour(); Bridge.haptic('tick'); panels.toast(chandK === 1 ? 'Chandelier bright' : chandK > 0.4 ? 'Chandelier soft' : 'Chandelier low', 1200); });
  lightsAfterHour = lightsNow;
  // The window: the light outside, now, by day, at dusk or at night.
  if (room.windowHit) Interact.add(room.windowHit, () => panels.toast(`Light: ${hud.nextLight()}`, 1400));
  // Cupboard doors: open and shut (what you've set aside is in them).
  const swing = (door, to) => {
    const d = door.userData.door; d.to = to ?? (d.to > 0.5 ? 0 : 1);
    Interact.animate(dt => { d.open += (d.to - d.open) * Math.min(1, dt * 7); door.rotation.y = -d.dir * d.open * 1.75; if (Math.abs(d.to - d.open) < 0.002) { d.open = d.to; door.rotation.y = -d.dir * d.open * 1.75; renderer.shadowMap.needsUpdate = true; return false; } return true; });
  };
  room.cases.forEach(cs => (cs.doors || []).forEach(door => Interact.add(door, () => { swing(door); Bridge.haptic('tick'); })));
  library.openCupboard = doors => doors?.forEach(d => swing(d, 1));
  // Globes spin; plants rustle; the clock tells the time.
  const spin = (obj, v0) => { let v = v0; Interact.animate(dt => { obj.rotation.y += v * dt; v *= Math.pow(0.35, dt); return Math.abs(v) > 0.05; }); };
  globes.forEach(gl => Interact.add(gl, () => { spin(gl, 9 + Math.random() * 4); Bridge.haptic('tick'); }));
  const opened = Date.now();
  room.cases.forEach(cs => (cs.decor || []).forEach(o => {
    if (o.userData.kind === 'plant') Interact.add(o, () => { let t = 0; Bridge.haptic('tick'); Interact.animate(dt => { t += dt; o.rotation.z = Math.sin(t * 18) * 0.08 * Math.exp(-t * 3); return t < 1.6; }); });
    if (o.userData.kind === 'clock') Interact.add(o, () => {
      const mins = Math.round((Date.now() - opened) / 60000);
      panels.toast(`It's ${new Date().toLocaleTimeString(undefined, { hour: 'numeric', minute: '2-digit' })}. You've been here ${mins < 1 ? 'a moment' : mins === 1 ? 'a minute' : mins + ' minutes'}.`, 3000);
    });
  }));
  // The candles on the sill.
  if (candles.group.children.length) Interact.add(candles.group, () => panels.toast(data.streak ? `${data.streak} day${data.streak === 1 ? '' : 's'} in a row. Read today and another candle is lit.` : 'Read a page today to light the first candle.', 3000));
  // The gramophone: rain, a fire, your own music, or quiet, in turn; the record turns while it plays.
  if (record) {
    const order = ['rain', 'fire', 'music', 'off'];
    Interact.add(side, () => {
      const next = order[(order.indexOf(Sound.kind) + 1) % order.length];
      if (next === 'music') { Sound.pickMusic(name => panels.toast(`Playing ${name}`, 1800)); }
      else { Sound.play(next); panels.toast({ rain: 'Rain on the window', fire: 'A fire in the grate', off: 'Quiet' }[next], 1400); }
      Bridge.haptic('tick');
      if (next !== 'off') Interact.animate(dt => { record.rotation.y -= dt * 3.5; return Sound.kind !== 'off' && rooms.current === 'main'; });
    });
  }
  if (room.door) Interact.add(room.door, () => panels.showMenu([
    { head: 'Through the door' },
    { label: 'Archive', note: 'Your finished years, month by month', go: () => rooms.go('archive') },
    { label: 'Bookshop', note: 'Your wishlist, deals and what\u2019s new', go: () => rooms.go('shop') },
    { label: 'Manga loft', note: 'Up the ladder', go: () => rooms.go('loft') },
  ]));

  // More for a book in your hand: where it stands at home, lending it, reading it here.
  hud.extraFor = bk => [
    bk.data.hasCopy ? { label: 'Read here', go: () => { hand.putBack(); setTimeout(() => panels.reader(bk), 350); } } : null,
    bk.data.home ? { label: 'At home', go: () => panels.showHome(bk) } : null,
    { label: bk.data.lent ? `Lent to ${bk.data.lent.to}` : 'Lend it', go: () => panels.lend(bk, () => { library.setLent(bk); hud.showBook(bk, hand.cardActions); }) },
  ].filter(Boolean);
  hud.onFindPick = bk => {
    if (bk.section?.loft) { rooms.go('loft'); return; }
    if (rooms.current !== 'main') rooms.go('main');
    if (bk.cupboard) library.openCupboard(bk.cupboard);
    controls.goTo(bk);
  };
  hud.beforeTour = () => { if (rooms.current !== 'main') rooms.go('main'); panels.closeAll(); };

  const photo = () => panels.photoMode({
    onEnter: () => { if (hand.holding) hand.putBack(); panels.closeAll(); hud.closeFind(); },
    capture: () => { try { composer.render(0); return canvas.toDataURL('image/jpeg', 0.92); } catch (e) { return null; } },
  });
  document.getElementById('menuBtn').onclick = () => panels.toggleMenu([
    { label: 'Reading nook', note: 'Sit by the window and read, with a timer', go: enterNook },
    { label: 'Commonplace book', note: 'Every passage you\u2019ve marked', go: () => panels.commonplace() },
    { label: 'Photo', note: 'Frame a shot of the room and save it', go: photo },
    { label: `Light: ${hud.lightLabel()}`, note: 'Now, day, dusk or night', go: () => { const l = hud.nextLight(); panels.toast(`Light: ${l}`, 1400); } },
    { head: 'Rooms' },
    { label: 'Reading room', current: rooms.current === 'main', go: () => rooms.go('main') },
    { label: 'Archive', current: rooms.current === 'archive', note: 'Your finished years, month by month', go: () => rooms.go('archive') },
    { label: 'Manga loft', current: rooms.current === 'loft', note: 'Each series together, gaps and all', go: () => rooms.go('loft') },
    { label: 'Bookshop', current: rooms.current === 'shop', note: 'Your wishlist, deals, new & coming', go: () => rooms.go('shop') },
  ]);

  if (params.has('cam')) {
    const [x, y, z] = params.get('cam').split(',').map(Number);
    camera.position.set(x, y, z);
  }
  if (params.has('look')) {
    const [x, y, z] = params.get('look').split(',').map(Number);
    controls.lookAt(new THREE.Vector3(x, y, z));
  } else controls.lookAt(new THREE.Vector3(0, 1.3, -A));

  window.addEventListener('resize', () => {
    camera.aspect = window.innerWidth / window.innerHeight; camera.updateProjectionMatrix();
    renderer.setSize(window.innerWidth, window.innerHeight, false);
    composer.setSize(window.innerWidth, window.innerHeight);
  });

  // Hand the GPU its work a piece at a time before the first frame: shaders compiled in the
  // background where the phone can, then the textures uploaded one per frame. All at once, a phone's
  // GPU queue filled up and Android's own thread waited on it (the room reported as not responding).
  hud.progress(0.93, 'Lighting the lamps');
  try { await renderer.compileAsync(scene, camera); } catch (e) { }
  try { await renderer.compileAsync(handScene, camera); } catch (e) { }
  const textures = new Set();
  scene.traverse(o => {
    const ms = Array.isArray(o.material) ? o.material : o.material ? [o.material] : [];
    for (const m of ms) for (const k of ['map', 'roughnessMap', 'normalMap', 'alphaMap', 'emissiveMap']) if (m[k]?.isTexture) textures.add(m[k]);
  });
  let up = 0;
  for (const t of textures) {
    renderer.initTexture(t);
    if (++up % 2 === 0) await new Promise(r => requestAnimationFrame(() => r()));
  }
  hud.progress(1, '');
  const clock = new THREE.Clock();
  // Drawing only when something changes. A full frame of this room is a lot of work for a phone's
  // graphics chip, and drawn 60 (or 90, 120) times a second for a room standing still, it ran the
  // chip flat out and the phone got hot. So: at most 60 a second while you move, look, hold a book
  // or tour; 12 a second for a moment after (the dust settling, the candles); then nothing until you
  // touch it again, or the light changes, or a cover arrives.
  let idle = 0, lastDraw = 0;
  const wake = () => { idle = 0; };
  for (const ev of ['pointerdown', 'pointermove', 'wheel']) canvas.addEventListener(ev, wake, { passive: true });
  window.addEventListener('keydown', wake);
  document.addEventListener('click', wake, true);
  window.__wake = wake;
  const frame = () => {
    requestAnimationFrame(frame);
    const now = performance.now();
    const busyNow = controls.pointers.size > 0 || hand.holding || controls.tour || library.glow || controls.stick;
    const gap = busyNow || idle < 1.2 ? 15 : idle < 8 ? 1000 / 12 : Infinity;
    if (now - lastDraw < gap && !wantFrame) return;
    const dt = Math.min(clock.getDelta(), 0.05);
    const t = clock.elapsedTime;
    sky.sky.position.copy(camera.position);
    sky.uniforms.time.value = t;
    handKey.position.copy(camera.position).add(new THREE.Vector3(-1, 2, 1.5));
    handKey.target.position.copy(camera.position);
    handKey.target.updateMatrixWorld();
    const moving = controls.update(dt) | hand.update(dt, t) | library.update(dt, t) | Interact.update(dt);
    atmosphere.update(dt, t, camera);
    // Candle flicker.
    chandelierLight.intensity *= 1 + Math.sin(t * 13.1) * 0.008 + Math.sin(t * 7.3) * 0.01;
    idle = moving || busyNow ? 0 : idle + Math.max(dt, (now - lastDraw) / 1000);
    composer.render(dt);
    lastDraw = now; wantFrame = false;
  };
  // The hour, checked once a minute whether or not anything is being drawn.
  if (hourOverride === null) setInterval(() => { if (hourOverride === null) applyHour(); }, 60_000);
  requestAnimationFrame(frame);
  // The phone's Back: put the book back, stop the tour, close Find, else leave.
  window.__back = () => {
    if (!panels.photo.classList.contains('hidden')) { document.getElementById('photoClose').click(); return true; }
    if (controls.climbing) { controls.onClimbDown(); return true; }
    if (panels.sheetOpen()) { panels.closeSheet(); return true; }
    if (panels.nookOpen()) { panels.leaveNook(); return true; }
    if (!panels.info.classList.contains('hidden')) { panels.hideInfo(); return true; }
    if (!panels.menu.classList.contains('hidden')) { panels.hideMenu(); return true; }
    if (hand.holding) { hand.putBack(); return true; }
    if (controls.tour) { controls.stopTour(); return true; }
    const f = document.getElementById('find');
    if (f && !f.classList.contains('hidden')) { hud.closeFind(); return true; }
    if (rooms.current !== 'main') { rooms.go('main'); return true; }
    return false;
  };
  window.__ready = true;
  // Two frames on screen, then let touches through (until now the phone holds them back, so taps
  // made while the room is still being built can't pile up behind it).
  requestAnimationFrame(() => requestAnimationFrame(() => Bridge.ready()));
  window.__room = { scene, camera, controls, library, hand, renderer, applyHour, rooms, panels };
}

start().catch(e => { console.error(e); Bridge.ready(); document.body.dataset.error = e.stack || String(e); const el = document.getElementById('err'); if (el) el.textContent = String(e.stack || e); });

/** What to read next, for the table by the door: your Want to read, then new releases, then deals. */
function nextUp(data, library) {
  const out = [];
  const want = library.books.filter(bk => bk.data.status === 'TO_READ').sort((a, b) => (b.data.added || 0) - (a.data.added || 0));
  want.slice(0, 3).forEach(bk => out.push({ kind: 'want', tag: 'Next in your list', id: bk.data.id, title: bk.data.title, author: bk.data.author, cover: bk.data.cover }));
  (data.releases || []).slice(0, 2).forEach(r => {
    const when = r.date ? new Date(r.date * 1000) : null;
    out.push({ kind: 'release', tag: when ? (when > new Date() ? `Out ${when.toLocaleDateString(undefined, { day: 'numeric', month: 'short' })}` : 'Out now') : 'Coming', title: r.title, author: r.author || r.series, cover: r.cover, url: r.url });
  });
  (data.deals || []).slice(0, 2).forEach(d => out.push({ kind: 'deal', tag: d.price, ...d }));
  return out.slice(0, 6);
}
