// Ink: the black outline of a comic panel, drawn from the scene's depth, its surface normals and
// which object each pixel belongs to (so two books side by side still get a line between them).
// Then a faint paper grain. One extra scene pass at the same resolution, one full-screen pass.
import * as THREE from 'three';

const quadVert = /* glsl */`varying vec2 vUv; void main() { vUv = uv; gl_Position = vec4(position.xy, 0.0, 1.0); }`;

export class Ink {
  constructor(renderer) {
    this.renderer = renderer;
    this.size = new THREE.Vector2(1, 1);
    const gl2 = renderer.capabilities.isWebGL2;
    this.colorRT = new THREE.WebGLRenderTarget(1, 1, { samples: gl2 ? 2 : 0, type: THREE.HalfFloatType });
    this.normRT = new THREE.WebGLRenderTarget(1, 1, { type: THREE.UnsignedByteType });
    this.normRT.depthTexture = new THREE.DepthTexture(1, 1);
    this.normRT.depthTexture.type = THREE.UnsignedIntType;

    // View-space normal in rg, a per-object id in b, 1 in a where lines are wanted.
    this.normMat = new THREE.ShaderMaterial({
      uniforms: { uId: { value: 0 }, uLine: { value: 1 } },
      vertexShader: /* glsl */`
        #include <common>
        #include <skinning_pars_vertex>
        varying vec3 vN;
        void main() {
          #include <beginnormal_vertex>
          #include <skinbase_vertex>
          #include <skinnormal_vertex>
          #include <defaultnormal_vertex>
          #include <begin_vertex>
          #include <skinning_vertex>
          vec4 mv = vec4(transformed, 1.0);
          #ifdef USE_INSTANCING
            mv = instanceMatrix * mv;
          #endif
          mv = modelViewMatrix * mv;
          vN = normalize(transformedNormal);
          gl_Position = projectionMatrix * mv;
        }`,
      fragmentShader: /* glsl */`
        uniform float uId; uniform float uLine; varying vec3 vN;
        void main() {
          vec3 n = normalize(vN);
          if (!gl_FrontFacing) n = -n;
          gl_FragColor = vec4(n.xy * 0.5 + 0.5, uId, uLine);
        }`,
    });
    const self = this;
    this.normMat.onBeforeRender = function (r, s, c, g, object) {
      const ud = object.userData;
      self.normMat.uniforms.uId.value = ud.inkId ?? ((object.id * 0.618034) % 1);
      self.normMat.uniforms.uLine.value = ud.noLines ? 0 : 1;
      self.normMat.uniformsNeedUpdate = true;
    };

    this.mat = new THREE.ShaderMaterial({
      uniforms: {
        tColor: { value: this.colorRT.texture }, tNorm: { value: this.normRT.texture }, tDepth: { value: this.normRT.depthTexture },
        uRes: { value: new THREE.Vector2(1, 1) }, uLine: { value: 1.2 }, uInk: { value: new THREE.Color(0x1b1622) },
        uNear: { value: 0.05 }, uFar: { value: 60 }, uTime: { value: 0 }, uGrain: { value: 1 },
      },
      vertexShader: quadVert,
      fragmentShader: /* glsl */`
        uniform sampler2D tColor, tNorm, tDepth; uniform vec2 uRes; uniform float uLine, uNear, uFar, uGrain; uniform vec3 uInk;
        varying vec2 vUv;
        float lin(float d) { float z = d * 2.0 - 1.0; return (2.0 * uNear * uFar) / (uFar + uNear - z * (uFar - uNear)); }
        float hash(vec2 p) { return fract(sin(dot(p, vec2(41.3, 289.1))) * 43758.5453); }
        void main() {
          vec2 px = uLine / uRes;
          float d0 = lin(texture2D(tDepth, vUv).r);
          vec4 n0 = texture2D(tNorm, vUv);
          float edge = 0.0;
          float dsum = 0.0;
          // Four neighbours at the line's width, then four diagonals.
          vec2 o[8];
          o[0] = vec2(1,0); o[1] = vec2(-1,0); o[2] = vec2(0,1); o[3] = vec2(0,-1);
          o[4] = vec2(0.7,0.7); o[5] = vec2(-0.7,0.7); o[6] = vec2(0.7,-0.7); o[7] = vec2(-0.7,-0.7);
          float lineHere = n0.a;
          for (int i = 0; i < 8; i++) {
            vec2 uv = vUv + o[i] * px;
            vec4 n = texture2D(tNorm, uv);
            float d = lin(texture2D(tDepth, uv).r);
            float wants = max(lineHere, n.a);
            if (wants < 0.5) continue;
            // Depth: a step relative to the distance (silhouettes and creases).
            float dd = abs(d - d0) / max(d0, 0.05);
            float e = smoothstep(0.035, 0.07, dd);
            // Normals: a fold of more than ~35 degrees.
            float dn = length((n.xy - n0.xy) * 2.0);
            e = max(e, smoothstep(0.55, 0.8, dn));
            // Another object (books in a row, a cushion on a sofa).
            e = max(e, step(0.002, abs(n.b - n0.b)) * step(0.5, n.a) * step(0.5, n0.a));
            edge = max(edge, e);
          }
          vec3 col = texture2D(tColor, vUv).rgb;
          // Lines thin out and fade a little with distance, like a far background in a comic.
          float far = smoothstep(9.0, 22.0, d0);
          edge *= mix(1.0, 0.45, far);
          col = mix(col, uInk, edge * 0.94);
          // Paper: a faint grain, a little warmth at the edges.
          float g = hash(floor(gl_FragCoord.xy / 1.5)) - 0.5;
          col *= 1.0 + g * 0.035 * uGrain;
          vec2 c = vUv - 0.5;
          col *= 1.0 - dot(c, c) * 0.22;
          gl_FragColor = vec4(col, 1.0);
          #include <colorspace_fragment>
        }`,
      depthTest: false, depthWrite: false,
    });
    this.quad = new THREE.Mesh(new THREE.PlaneGeometry(2, 2), this.mat);
    this.quad.frustumCulled = false;
    this.qScene = new THREE.Scene(); this.qScene.add(this.quad);
    this.qCam = new THREE.OrthographicCamera(-1, 1, 1, -1, 0, 1);
  }

  setSize(w, h, dpr) {
    const W = Math.round(w * dpr), H = Math.round(h * dpr);
    this.colorRT.setSize(W, H); this.normRT.setSize(W, H);
    this.mat.uniforms.uRes.value.set(W, H);
    // About 1.6 px of ink on a 1080-wide phone, wider on bigger screens.
    this.mat.uniforms.uLine.value = Math.max(1.0, Math.min(W, H) / 700);
  }

  render(scene, camera) {
    const r = this.renderer;
    this.mat.uniforms.uNear.value = camera.near; this.mat.uniforms.uFar.value = camera.far;
    r.setRenderTarget(this.colorRT); r.clear(); r.render(scene, camera);
    // Normals and ids: glass, sky and glows are left out.
    const hidden = [];
    scene.traverseVisible((o) => {
      if (o.isMesh && (o.material?.userData?.noLines || o.material?.transparent) && !o.userData.forceLines) { o.visible = false; hidden.push(o); }
    });
    const bg = scene.background; scene.background = null;
    const fog = scene.fog; scene.fog = null;
    scene.overrideMaterial = this.normMat;
    const cc = r.getClearColor(new THREE.Color()), ca = r.getClearAlpha();
    r.setClearColor(0x808000, 0);
    r.setRenderTarget(this.normRT); r.clear(); r.render(scene, camera);
    r.setClearColor(cc, ca);
    scene.overrideMaterial = null; scene.background = bg; scene.fog = fog;
    for (const o of hidden) o.visible = true;
    r.setRenderTarget(null);
    r.render(this.qScene, this.qCam);
  }
}
