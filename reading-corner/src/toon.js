// The look: a European-comic cel shade (Dungeons of Hinterberg, Moebius, ligne claire).
// Every surface is flat colour in three bands: lit, a coloured shadow (each material tints its own
// shadow towards a cooler, more saturated hue, never grey) and a deep shadow that gets ink
// hatching. Black outlines come later from depth and normals (ink.js).
import * as THREE from 'three';

const cache = new Map();
/** Hatching spacing follows the screen's pixel ratio, so strokes look the same size on any phone. */
export const PX = { value: 1.5 };

/** A colour's shadow: multiplied by a cool lavender (how comic colourists shade), a touch richer. */
export function shadowOf(color, amount = 1) {
  const c = new THREE.Color(color);
  const tint = new THREE.Color(1, 1, 1).lerp(new THREE.Color(0.7, 0.64, 0.86), amount);
  const out = c.clone().multiply(tint);
  const hsl = {}; out.getHSL(hsl);
  return out.setHSL(hsl.h, Math.min(1, hsl.s * (1 + 0.15 * amount)), hsl.l);
}

/**
 * A cel material. opts: map (texture, multiplied), shade (0..1 how dark the shadow tint is),
 * hatch (0..1 ink hatching in deep shadow), rim (0..1 a pale rim light), emissive, side,
 * transparent/opacity, noLines (the ink pass skips it: glass, glow, sky).
 */
export function cel(color, opts = {}) {
  const key = opts.unique ? null : opts.map ? (opts.mapKey ? JSON.stringify([new THREE.Color(color).getHex(), opts.mapKey, { ...opts, map: 0 }]) : null) : JSON.stringify([new THREE.Color(color).getHex(), opts]);
  if (key && cache.has(key)) return cache.get(key);
  const m = new THREE.MeshLambertMaterial({
    color, map: opts.map || null, side: opts.side ?? THREE.FrontSide,
    transparent: !!opts.transparent, opacity: opts.opacity ?? 1,
    emissive: opts.emissive ?? 0x000000, emissiveIntensity: opts.emissiveIntensity ?? 1,
    alphaTest: opts.alphaTest ?? 0,
  });
  const tint = shadowOf(color, opts.shade ?? 1);
  m.userData.cel = true;
  m.userData.noLines = !!opts.noLines;
  m.userData.uniforms = {
    uShadow: { value: ratio(color, tint) },
    uHatch: { value: opts.hatch ?? 0.55 },
    uRim: { value: opts.rim ?? 0.0 },
    uFlat: { value: opts.flat ?? 0 },
    uPx: PX,
  };
  m.onBeforeCompile = (sh) => {
    Object.assign(sh.uniforms, m.userData.uniforms);
    sh.fragmentShader = sh.fragmentShader
      .replace('#include <common>', `#include <common>
uniform vec3 uShadow; uniform float uHatch; uniform float uPx; uniform float uRim; uniform float uFlat;
float celHatch(vec2 p, float k) {
  // Diagonal pen strokes, a second crossing set when it's darker. Screen space, like a drawing.
  p /= uPx;
  float a = abs(fract((p.x + p.y) / 6.0) - 0.5);
  float b = abs(fract((p.x - p.y) / 8.0) - 0.5);
  float l1 = smoothstep(0.09, 0.035, a);
  float l2 = smoothstep(0.08, 0.03, b) * step(0.6, k);
  return max(l1 * step(0.2, k), l2) * min(1.0, k * 1.4);
}`)
      .replace('#include <opaque_fragment>', `
  // How much light reached the surface, against its own colour.
  vec3 alb = max(diffuseColor.rgb, vec3(0.002));
  vec3 lightAmt = (reflectedLight.directDiffuse + reflectedLight.indirectDiffuse) / alb;
  float L = dot(lightAmt, vec3(0.299, 0.587, 0.114)) * PI;
  // Three bands with a hand-cut, slightly soft edge.
  float lit = smoothstep(0.52, 0.58, L);
  float deep = 1.0 - smoothstep(0.17, 0.22, L);
  float sunny = smoothstep(1.30, 1.38, L);
  vec3 shadowCol = alb * uShadow;
  vec3 litCol = alb * (0.97 + 0.08 * smoothstep(1.1, 1.6, L));
  // A little of the light's warmth on lit faces.
  litCol *= mix(vec3(1.0), vec3(1.04, 1.0, 0.94), lit);
  // Inside each band, a gentle gradient follows the form, so round things read as round.
  litCol *= mix(0.93, 1.03, smoothstep(0.55, 1.25, L));
  shadowCol *= mix(0.9, 1.04, smoothstep(0.2, 0.55, L));
  vec3 col = mix(shadowCol, litCol, lit);
  col = mix(col, shadowCol * 0.72, deep);
  // Where the sun falls: a warm, brighter fourth band.
  col = mix(col, min(litCol * vec3(1.2, 1.1, 0.88) + vec3(0.07, 0.045, 0.0), vec3(1.0)), sunny);
  if (uFlat > 0.5) col = alb;
  // Ink hatching in the deepest shadow.
  // Ink hatching: light single strokes in shadow, crossed in deep shadow.
  float shadowAmt = (1.0 - lit) * 0.32 + deep * 0.68;
  float h = celHatch(gl_FragCoord.xy, shadowAmt * uHatch);
  col = mix(col, col * 0.42, h * 0.8);
  // Pale rim where the surface turns away (soft comic highlight).
  float fres = pow(1.0 - abs(dot(normalize(normal), normalize(vViewPosition))), 3.0);
  col += uRim * fres * 0.35 * (0.4 + 0.6 * lit);
  outgoingLight = col + totalEmissiveRadiance;
#include <opaque_fragment>`);
  };
  m.customProgramCacheKey = () => 'cel2';
  if (key) cache.set(key, m);
  return m;
}

function ratio(color, tint) {
  const b = new THREE.Color(color);
  const f = (t, x) => Math.min(2.5, t / Math.max(x, 0.02));
  return new THREE.Vector3(f(tint.r, b.r), f(tint.g, b.g), f(tint.b, b.b));
}

/** A flat, unlit colour (sky, glow, glass). */
export function flat(color, opts = {}) {
  const m = new THREE.MeshBasicMaterial({ color, map: opts.map || null, transparent: !!opts.transparent, opacity: opts.opacity ?? 1, side: opts.side ?? THREE.FrontSide, depthWrite: opts.depthWrite ?? true, fog: false });
  m.userData.noLines = opts.noLines ?? true;
  return m;
}

/** Pastel palette, saturated like a sunny Alpine comic. */
export const PAL = {
  ink: 0x1b1622,
  cream: 0xfff1d6, paper: 0xfbe9c8,
  wall: 0xf4d7b0, wallAlt: 0xbfe3d4, floor: 0xd9a26a, floorDark: 0xb87c4c, ceiling: 0xfff4e2,
  skirting: 0xfffaf0,
  red: 0xf0645a, coral: 0xff8f73, peach: 0xffbf8f, butter: 0xffe08a, mint: 0x9fe0bf, sage: 0xa9c79a,
  teal: 0x5cc4bd, sky: 0x8fd1f2, cornflower: 0x8aa6ff, lilac: 0xc8a8f0, rose: 0xf7a8c4, plum: 0x8a4f7d,
  forest: 0x5a9a6e, ochre: 0xe0a640, walnut: 0x8a5a3c, oak: 0xd9b07a,
};
