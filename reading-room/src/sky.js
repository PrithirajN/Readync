// The sky through the window and the oculus, and the light of the hour: day, golden hour, dusk,
// night (moon and stars). Driven by the phone's clock, or a chosen hour.
import * as THREE from 'three';

const skyVert = /* glsl */`
varying vec3 vDir;
void main() {
  vDir = normalize((modelMatrix * vec4(position, 1.0)).xyz - cameraPosition * 0.0);
  vec4 p = projectionMatrix * modelViewMatrix * vec4(position, 1.0);
  gl_Position = p.xyww;
}`;
const skyFrag = /* glsl */`
uniform vec3 sunDir; uniform vec3 zenith; uniform vec3 horizon; uniform vec3 ground;
uniform float night; uniform float time; uniform vec3 sunColor; uniform float moon;
varying vec3 vDir;
float hash(vec2 p){ return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
float noise(vec2 p){ vec2 i = floor(p), f = fract(p); f = f*f*(3.0-2.0*f);
  return mix(mix(hash(i), hash(i+vec2(1,0)), f.x), mix(hash(i+vec2(0,1)), hash(i+vec2(1,1)), f.x), f.y); }
float fbm(vec2 p){ float s = 0.0, a = 0.5; for (int i = 0; i < 5; i++){ s += a*noise(p); p *= 2.03; a *= 0.5; } return s; }
void main() {
  vec3 d = normalize(vDir);
  float h = d.y;
  vec3 col = mix(horizon, zenith, pow(clamp(h, 0.0, 1.0), 0.55));
  // Hills far off, two ridges, only through the window.
  float az = atan(d.x, -d.z);
  float r1 = 0.06 + 0.035 * fbm(vec2(az * 3.0, 1.0)) + 0.02 * sin(az * 5.0);
  float r2 = 0.03 + 0.03 * fbm(vec2(az * 6.0 + 7.0, 3.0));
  // Sun / moon glow.
  float sd = max(dot(d, normalize(sunDir)), 0.0);
  col += sunColor * (pow(sd, 6.0) * 0.35 + pow(sd, 60.0) * 0.6) * (1.0 - night * 0.7);
  col += sunColor * smoothstep(0.9995, 0.99975, sd) * (night > 0.5 ? 1.2 : 6.0);
  // Clouds.
  vec2 cp = d.xz / max(h + 0.15, 0.05) * 1.2 + vec2(time * 0.004, time * 0.001);
  float cl = smoothstep(0.52, 0.85, fbm(cp));
  vec3 cloudCol = mix(vec3(1.0), sunColor * 1.2, 0.35) * mix(1.0, 0.12, night);
  col = mix(col, cloudCol, cl * smoothstep(0.0, 0.25, h) * 0.75);
  // Stars.
  if (night > 0.01) {
    vec2 sp = vec2(az * 260.0, h * 260.0);
    vec2 cell = floor(sp), f = fract(sp) - 0.5;
    float st = step(0.985, hash(cell)) * smoothstep(0.18, 0.0, length(f)) * smoothstep(0.0, 0.15, h);
    float tw = 0.6 + 0.4 * sin(time * 2.0 + hash(floor(sp)) * 40.0);
    col += vec3(1.0, 0.95, 0.85) * st * tw * night * (1.0 - cl);
  }
  // Ridges in front of everything.
  vec3 hill = mix(ground, horizon * 0.4, 0.35);
  col = mix(col, hill * 0.8, smoothstep(r1 + 0.004, r1 - 0.002, h));
  col = mix(col, hill * 0.5, smoothstep(r2 + 0.004, r2 - 0.002, h));
  col = mix(col, ground, smoothstep(0.0, -0.02, h));
  gl_FragColor = vec4(col, 1.0);
  #include <tonemapping_fragment>
  #include <colorspace_fragment>
}`;

export function buildSky(scene) {
  const uniforms = {
    sunDir: { value: new THREE.Vector3(0, 0.3, -1) },
    zenith: { value: new THREE.Color() }, horizon: { value: new THREE.Color() }, ground: { value: new THREE.Color() },
    sunColor: { value: new THREE.Color() }, night: { value: 0 }, time: { value: 0 }, moon: { value: 0 },
  };
  const mat = new THREE.ShaderMaterial({ uniforms, vertexShader: skyVert, fragmentShader: skyFrag, side: THREE.BackSide, depthWrite: false });
  const sky = new THREE.Mesh(new THREE.SphereGeometry(80, 48, 24), mat);
  sky.renderOrder = -10;
  sky.frustumCulled = false;
  scene.add(sky);
  return { sky, uniforms };
}

const lerp = (a, b, t) => a + (b - a) * t;
const C = (h) => new THREE.Color(h);

/**
 * The look of an hour (0..24): sun direction (it rises left of the window and sets right),
 * sky colours, how bright the window light is, and how much the lamps carry the room.
 */
export function hourLook(hour) {
  // Sun elevation from a simple day curve: up at 6, highest at 13, down at 20.
  const dayT = (hour - 6) / 14;                      // 0 at sunrise, 1 at sunset
  const elev = Math.sin(Math.PI * Math.min(Math.max(dayT, 0), 1)) * 0.95 - (dayT < 0 || dayT > 1 ? 0.25 : 0);
  const az = lerp(-1.0, 1.0, Math.min(Math.max(dayT, 0), 1)); // across the window
  const up = Math.max(elev, -0.3);
  const sunDir = new THREE.Vector3(Math.sin(az) * 0.9, Math.max(0.08, up * 0.9 + 0.1), -Math.cos(az) * 0.9 - 0.3).normalize();
  const k = [
    // [hour, zenith, horizon, ground, sun colour, window light intensity, night factor, exposure]
    [0, '#05060f', '#141a33', '#07070c', '#a9b8ff', 0.35, 1.0, 1.05],
    [5, '#0b1030', '#3d3255', '#0b0a12', '#b8b4ff', 0.4, 0.85, 1.0],
    [6.5, '#3b4a86', '#f2a274', '#1d1714', '#ffb27a', 1.6, 0.25, 0.95],
    [8, '#5e8fd8', '#f6d2a8', '#2e2a20', '#ffe0b8', 2.6, 0.0, 0.72],
    [13, '#3f7fe0', '#bcd7f2', '#36352a', '#fff3e0', 2.9, 0.0, 0.68],
    [17, '#4b77c9', '#f7cf9a', '#3a3020', '#ffc58a', 2.7, 0.0, 0.74],
    [18.5, '#4d4c8f', '#ff9a5a', '#2a1c14', '#ff8f4a', 2.6, 0.1, 0.95],
    [19.5, '#251f4d', '#b05a6a', '#140e10', '#ff7a5a', 0.9, 0.5, 1.0],
    [21, '#080a1c', '#22223f', '#08080c', '#aab6ff', 0.4, 0.95, 1.05],
    [24, '#05060f', '#141a33', '#07070c', '#a9b8ff', 0.35, 1.0, 1.05],
  ];
  let i = 0; while (i < k.length - 2 && hour > k[i + 1][0]) i++;
  const a = k[i], b = k[i + 1];
  const t = Math.min(Math.max((hour - a[0]) / (b[0] - a[0]), 0), 1);
  const mix = (x, y) => C(x).lerp(C(y), t);
  const night = lerp(a[6], b[6], t);
  // At night the "sun" is the moon, high over the window.
  const moonDir = new THREE.Vector3(0.35, 0.55, -1).normalize();
  return {
    sunDir: night > 0.5 ? moonDir : sunDir,
    zenith: mix(a[1], b[1]), horizon: mix(a[2], b[2]), ground: mix(a[3], b[3]), sunColor: mix(a[4], b[4]),
    windowLight: lerp(a[5], b[5], t), night, exposure: lerp(a[7], b[7], t),
  };
}
