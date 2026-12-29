// Air in the room: shafts of light from the window by day, dust turning in them, and a few motes
// in the lamplight at night.
import * as THREE from 'three';
import { A } from './room.js';

export class Atmosphere {
  constructor(scene, room) {
    this.scene = scene;
    this.windowCentre = new THREE.Vector3(0, 2.4, -A + 0.3);
    this.beamDir = new THREE.Vector3(0, -0.4, 1).normalize();
    // ---- dust ----
    const N = 1400;
    const pos = new Float32Array(N * 3), seed = new Float32Array(N);
    for (let i = 0; i < N; i++) {
      pos[i * 3] = (Math.random() - 0.5) * 6.5;
      pos[i * 3 + 1] = Math.random() * 3.6 + 0.1;
      pos[i * 3 + 2] = (Math.random() - 0.5) * 7.5;
      seed[i] = Math.random();
    }
    const geo = new THREE.BufferGeometry();
    geo.setAttribute('position', new THREE.BufferAttribute(pos, 3));
    geo.setAttribute('seed', new THREE.BufferAttribute(seed, 1));
    this.dustU = {
      time: { value: 0 }, beamO: { value: this.windowCentre.clone() }, beamD: { value: this.beamDir.clone() },
      day: { value: 1 }, colour: { value: new THREE.Color(1, 0.9, 0.75) }, px: { value: window.devicePixelRatio || 1 },
    };
    const mat = new THREE.ShaderMaterial({
      uniforms: this.dustU, transparent: true, depthWrite: false, blending: THREE.AdditiveBlending,
      vertexShader: /* glsl */`
        attribute float seed; uniform float time; uniform vec3 beamO; uniform vec3 beamD; uniform float day; uniform float px;
        varying float vA;
        void main() {
          vec3 p = position;
          float t = time * (0.05 + seed * 0.08);
          p += vec3(sin(t * 3.1 + seed * 40.0) * 0.25, sin(t * 2.0 + seed * 17.0) * 0.18 + fract(seed * 7.0 + time * 0.004) * 0.3, cos(t * 2.6 + seed * 23.0) * 0.25);
          vec3 rel = p - beamO;
          float along = dot(rel, beamD);
          vec3 perp = rel - beamD * along;
          float inBeam = smoothstep(1.3, 0.4, length(perp * vec3(1.0, 0.7, 1.0))) * smoothstep(-0.2, 0.6, along) * smoothstep(7.0, 3.0, along);
          vA = (inBeam * day * 0.85 + 0.06 * (1.0 - day)) * (0.5 + 0.5 * sin(time * (1.0 + seed) + seed * 50.0));
          vec4 mv = modelViewMatrix * vec4(p, 1.0);
          gl_PointSize = (1.2 + seed * 2.2) * px * (2.2 / max(-mv.z, 0.3));
          gl_Position = projectionMatrix * mv;
        }`,
      fragmentShader: /* glsl */`
        uniform vec3 colour; varying float vA;
        void main() {
          float d = length(gl_PointCoord - 0.5);
          float a = smoothstep(0.5, 0.0, d) * vA;
          gl_FragColor = vec4(colour * 2.0 * a, a);
        }`,
    });
    this.dust = new THREE.Points(geo, mat);
    this.dust.frustumCulled = false;
    this.dust.userData.noEnv = true;
    scene.add(this.dust);

    // ---- shafts: soft slats along the light, from the window opening ----
    const c = document.createElement('canvas'); c.width = 64; c.height = 256;
    const g = c.getContext('2d');
    for (let x = 0; x < 64; x++) {
      const k = Math.sin(Math.PI * x / 63);
      const grd = g.createLinearGradient(0, 0, 0, 256);
      grd.addColorStop(0, `rgba(255,255,255,${0.9 * k})`); grd.addColorStop(0.5, `rgba(255,255,255,${0.35 * k})`); grd.addColorStop(1, 'rgba(255,255,255,0)');
      g.fillStyle = grd; g.fillRect(x, 0, 1, 256);
    }
    const shaftTex = new THREE.CanvasTexture(c);
    this.shaftMat = new THREE.MeshBasicMaterial({ map: shaftTex, transparent: true, opacity: 0.1, blending: THREE.AdditiveBlending, depthWrite: false, side: THREE.DoubleSide, color: new THREE.Color(1, 0.9, 0.75) });
    this.shafts = new THREE.Group();
    this.shafts.userData.noEnv = true;
    const len = 6.5;
    for (let i = 0; i < 7; i++) {
      const w = 0.25 + Math.random() * 0.5;
      const geo2 = new THREE.PlaneGeometry(w, len); geo2.translate(0, -len / 2, 0);
      const m = new THREE.Mesh(geo2, this.shaftMat);
      m.userData.offset = new THREE.Vector3((i / 6 - 0.5) * 1.8, (Math.random() - 0.5) * 1.6, 0);
      m.userData.spin = Math.random() * Math.PI;
      this.shafts.add(m);
    }
    scene.add(this.shafts);
  }

  setHour(L) {
    const day = Math.max(0, 1 - L.night * 1.4) * Math.min(1, L.windowLight / 3);
    this.dustU.day.value = day;
    this.beamDir.copy(L.sunDir).multiplyScalar(-1).normalize();
    this.dustU.beamD.value.copy(this.beamDir);
    this.dustU.colour.value.copy(L.sunColor).lerp(new THREE.Color(1, 0.85, 0.65), 0.4);
    this.shaftMat.color.copy(L.sunColor);
    this.shaftMat.opacity = 0.13 * day;
    this.shafts.visible = day > 0.05;
    // Each slat starts at the window and runs along the light.
    const q = new THREE.Quaternion().setFromUnitVectors(new THREE.Vector3(0, -1, 0), this.beamDir);
    this.shafts.children.forEach(m => {
      m.position.copy(this.windowCentre).add(m.userData.offset);
      m.quaternion.copy(q);
      m.rotateY(m.userData.spin);
    });
  }

  update(dt, t, camera) {
    this.dustU.time.value = t;
  }
}
