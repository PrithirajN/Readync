// Quiet sounds for the reading nook, made on the phone (no recordings): rain on the window, a fire,
// or your own music (a file you pick, played as it is).
let ctx = null, nodes = [], music = null;

function noiseBuffer(c, seconds, brown) {
  const n = c.sampleRate * seconds, buf = c.createBuffer(1, n, c.sampleRate), d = buf.getChannelData(0);
  let last = 0;
  for (let i = 0; i < n; i++) {
    const w = Math.random() * 2 - 1;
    if (brown) { last = (last + 0.02 * w) / 1.02; d[i] = last * 3.5; } else d[i] = w;
  }
  return buf;
}

function loop(c, buf) { const s = c.createBufferSource(); s.buffer = buf; s.loop = true; return s; }

export const Sound = {
  kind: 'off',
  stop() {
    nodes.forEach(n => { try { n.stop?.(); n.disconnect(); } catch (e) { } });
    nodes = [];
    if (music) { music.pause(); }
    this.kind = 'off';
  },
  play(kind) {
    this.stop();
    if (kind === 'off') return;
    if (kind === 'music') { if (music) { music.play().catch(() => { }); this.kind = 'music'; } return; }
    ctx = ctx || new (window.AudioContext || window.webkitAudioContext)();
    ctx.resume();
    const out = ctx.createGain(); out.gain.value = 0; out.connect(ctx.destination);
    out.gain.linearRampToValueAtTime(kind === 'rain' ? 0.5 : 0.6, ctx.currentTime + 2);
    nodes.push(out);
    if (kind === 'rain') {
      // A steady hush (filtered noise), with drops on the glass.
      const hush = loop(ctx, noiseBuffer(ctx, 4, false));
      const bp = ctx.createBiquadFilter(); bp.type = 'bandpass'; bp.frequency.value = 1400; bp.Q.value = 0.5;
      const lp = ctx.createBiquadFilter(); lp.type = 'lowpass'; lp.frequency.value = 5200;
      const g = ctx.createGain(); g.gain.value = 0.28;
      hush.connect(bp); bp.connect(lp); lp.connect(g); g.connect(out); hush.start();
      const low = loop(ctx, noiseBuffer(ctx, 4, true)); const lg = ctx.createGain(); lg.gain.value = 0.25; low.connect(lg); lg.connect(out); low.start();
      nodes.push(hush, bp, lp, g, low, lg);
      const drops = () => {
        if (this.kind !== 'rain') return;
        const t = ctx.currentTime;
        const o = ctx.createOscillator(), og = ctx.createGain();
        o.frequency.value = 2200 + Math.random() * 2600; og.gain.setValueAtTime(0.0, t); og.gain.linearRampToValueAtTime(0.03 + Math.random() * 0.03, t + 0.002); og.gain.exponentialRampToValueAtTime(0.0001, t + 0.05);
        o.connect(og); og.connect(out); o.start(t); o.stop(t + 0.06);
        setTimeout(drops, 40 + Math.random() * 220);
      };
      this.kind = 'rain'; drops(); return;
    }
    if (kind === 'fire') {
      // A low roar and crackles.
      const roar = loop(ctx, noiseBuffer(ctx, 4, true)); const lp = ctx.createBiquadFilter(); lp.type = 'lowpass'; lp.frequency.value = 420;
      const rg = ctx.createGain(); rg.gain.value = 0.55; roar.connect(lp); lp.connect(rg); rg.connect(out); roar.start();
      nodes.push(roar, lp, rg);
      const crackle = loop(ctx, noiseBuffer(ctx, 2, false));
      const hp = ctx.createBiquadFilter(); hp.type = 'highpass'; hp.frequency.value = 2500;
      const cg = ctx.createGain(); cg.gain.value = 0; crackle.connect(hp); hp.connect(cg); cg.connect(out); crackle.start();
      nodes.push(crackle, hp, cg);
      const pop = () => {
        if (this.kind !== 'fire') return;
        const t = ctx.currentTime, a = 0.15 + Math.random() * 0.5;
        cg.gain.setValueAtTime(a, t); cg.gain.exponentialRampToValueAtTime(0.0001, t + 0.02 + Math.random() * 0.06);
        setTimeout(pop, Math.random() < 0.3 ? 30 + Math.random() * 60 : 150 + Math.random() * 600);
      };
      this.kind = 'fire'; pop(); return;
    }
  },
  /** Your own music, from a file you pick (the picker is the phone's own). */
  pickMusic(done) {
    const input = document.createElement('input');
    input.type = 'file'; input.accept = 'audio/*';
    input.onchange = () => {
      const f = input.files && input.files[0];
      if (!f) return;
      if (music) { music.pause(); URL.revokeObjectURL(music.src); }
      music = new Audio(URL.createObjectURL(f)); music.loop = true; music.volume = 0.6;
      this.stop(); music.play().catch(() => { }); this.kind = 'music';
      done?.(f.name.replace(/\.[^.]+$/, ''));
    };
    input.click();
  },
};
