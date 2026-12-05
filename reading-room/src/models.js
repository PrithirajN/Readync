// The furniture modelled in Blender (blender/models.py): loaded from models/<name>.glb, given the
// room's own materials by name, with the shading Blender baked for each (models/<name>_ao.png on
// their second UV set). Each replaces the code-built piece it stands for; if one can't be loaded,
// the code-built one stays.
import * as THREE from 'three';
import { GLTFLoader } from 'three/examples/jsm/loaders/GLTFLoader.js';

const loader = new GLTFLoader();
const texLoader = new THREE.TextureLoader();

function load(name) {
  return new Promise(res => loader.load(`models/${name}.glb`, g => res(g.scene), undefined, () => res(null)));
}
function loadAo(name) {
  return new Promise(res => texLoader.load(`models/${name}_ao.png`, t => { t.flipY = false; t.channel = 1; t.colorSpace = THREE.NoColorSpace; res(t); }, undefined, () => res(null)));
}

/** The room's materials for each material name in the models. */
function materialFor(name, M, extra) {
  const base = {
    walnut: M.walnut, varnish: M.varnish, brass: M.brass, velvet: M.velvet, leather: M.leather,
    shade: M.glassShade, bulb: M.bulb, flame: M.flame, wax: extra.wax, vinyl: extra.vinyl, label: extra.label,
    globe: extra.globe, paper: extra.paper, button: extra.button,
  }[name.replace(/\.\d+$/, '')];
  return base || null;
}

export async function loadModels(names, M) {
  const extra = {
    wax: new THREE.MeshStandardMaterial({ color: '#f2e6cf', roughness: 0.6 }),
    vinyl: new THREE.MeshPhysicalMaterial({ color: '#0c0b0c', roughness: 0.25, clearcoat: 1, clearcoatRoughness: 0.2 }),
    label: new THREE.MeshStandardMaterial({ color: '#d8333f', roughness: 0.7 }),
    paper: new THREE.MeshStandardMaterial({ color: '#efe3cb', roughness: 0.9 }),
    button: new THREE.MeshPhysicalMaterial({ color: '#4a1220', roughness: 0.5, sheen: 0.5 }),
    globe: globeMaterial(),
  };
  const out = {};
  await Promise.all(names.map(async n => {
    const [scene, ao] = await Promise.all([load(n), loadAo(n)]);
    if (!scene) return;
    const cache = new Map();
    scene.traverse(o => {
      if (!o.isMesh) return;
      const mats = Array.isArray(o.material) ? o.material : [o.material];
      const mapped = mats.map(m => {
        if (cache.has(m.name)) return cache.get(m.name);
        const room = materialFor(m.name, M, extra);
        let mm = room ? room.clone() : m;
        if (ao && !['bulb', 'flame'].includes(m.name)) { mm.aoMap = ao; mm.aoMapIntensity = 1.0; }
        cache.set(m.name, mm);
        return mm;
      });
      o.material = Array.isArray(o.material) ? mapped : mapped[0];
      o.castShadow = true; o.receiveShadow = true;
    });
    out[n] = scene;
  }));
  return out;
}

function globeMaterial() {
  const c = document.createElement('canvas'); c.width = 1024; c.height = 512;
  const x = c.getContext('2d');
  x.fillStyle = '#cdbb8e'; x.fillRect(0, 0, 1024, 512);
  let s = 77; const R = () => ((s = (s * 16807) % 2147483647) / 2147483647);
  x.fillStyle = '#8a6a3a';
  for (let i = 0; i < 14; i++) { x.beginPath(); const cx = R() * 1024, cy = 80 + R() * 340; for (let k = 0; k < 14; k++) { const a = k / 14 * Math.PI * 2; const r = 30 + R() * 70; x.lineTo(cx + Math.cos(a) * r * 1.4, cy + Math.sin(a) * r); } x.fill(); }
  x.strokeStyle = 'rgba(90,60,30,0.35)'; x.lineWidth = 1.5;
  for (let i = 0; i < 1024; i += 64) { x.beginPath(); x.moveTo(i, 0); x.lineTo(i, 512); x.stroke(); }
  for (let j = 0; j < 512; j += 64) { x.beginPath(); x.moveTo(0, j); x.lineTo(1024, j); x.stroke(); }
  const t = new THREE.CanvasTexture(c); t.colorSpace = THREE.SRGBColorSpace; t.flipY = false;
  return new THREE.MeshPhysicalMaterial({ map: t, roughness: 0.4, clearcoat: 0.7 });
}

/** Puts [model] in place of [group]'s own parts (hidden, kept), at the same spot. */
export function swapIn(group, model, { parts, scale = 1, pos, rotY = 0 } = {}) {
  if (!group || !model) return null;
  (parts || group.children.slice()).forEach(o => (o.visible = false));
  const m = model.clone(true);
  m.scale.setScalar(scale);
  if (pos) m.position.copy(pos);
  m.rotation.y = rotY;
  group.add(m);
  return m;
}
