// The room's own pages, drawn over it: the menu, the reading nook, reading a book at the desk, the
// commonplace book, a card for things that aren't on your shelves (a new release, a deal, a gap in a
// series), where a book stands at home, lending, and photo mode.
import { Bridge } from './bridge.js';
import { Sound } from './sound.js';

const $ = (s, el = document) => el.querySelector(s);
const esc = s => String(s ?? '').replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
const ICON = {
  more: '<svg viewBox="0 0 24 24"><circle cx="5" cy="12" r="1.3" fill="currentColor"/><circle cx="12" cy="12" r="1.3" fill="currentColor"/><circle cx="19" cy="12" r="1.3" fill="currentColor"/></svg>',
  door: '<svg viewBox="0 0 24 24"><path d="M5 21V4h11v17M3 21h18M13 12h.01"/></svg>',
};

export class Panels {
  constructor(hud) {
    this.hud = hud;
    const root = document.getElementById('hud');
    const add = (html) => { const t = document.createElement('div'); t.innerHTML = html.trim(); const el = t.firstChild; root.appendChild(el); return el; };
    this.menu = add(`<div id="menu" class="panel hidden"></div>`);
    this.info = add(`<div id="info" class="panel hidden"><div class="ink"></div><h2></h2><p class="author"></p><div class="lines"></div><div class="row"></div></div>`);
    this.nook = add(`<div id="nook" class="panel hidden"></div>`);
    this.sheet = add(`<div id="sheet" class="hidden"></div>`);
    this.toastEl = add(`<div id="toast" class="hidden"></div>`);
    this.photo = add(`<div id="photo" class="hidden"><div class="frame"></div><button class="stamp round" id="photoClose" aria-label="Leave photo mode"><svg viewBox="0 0 24 24"><path d="M6 6l12 12M18 6L6 18"/></svg></button><button id="shutter" aria-label="Take the photo"></button><div class="after hidden"><button class="stamp filled" id="photoShare">Share</button><button class="stamp" id="photoAgain">Another</button></div></div>`);
    this.highlights = null;
  }

  // ---- little things ----
  toast(text, ms = 2600) {
    const t = this.toastEl; t.textContent = text; t.classList.remove('hidden');
    clearTimeout(this.toastT); this.toastT = setTimeout(() => t.classList.add('hidden'), ms);
  }
  closeAll() { this.hideMenu(); this.hideInfo(); this.closeSheet(); }
  anyOpen() { return !this.menu.classList.contains('hidden') || !this.info.classList.contains('hidden') || !this.sheet.classList.contains('hidden') || !this.nook.classList.contains('hidden') || !this.photo.classList.contains('hidden'); }

  // ---- the ⋯ menu ----
  showMenu(items) {
    const m = this.menu;
    m.innerHTML = items.map((it, i) => it.head ? `<p class="head">${esc(it.head)}</p>` : `<button data-i="${i}" class="${it.current ? 'on' : ''}"><b>${esc(it.label)}</b>${it.note ? `<span>${esc(it.note)}</span>` : ''}</button>`).join('');
    m.querySelectorAll('button').forEach(b => b.onclick = () => { this.hideMenu(); items[+b.dataset.i].go(); });
    m.classList.remove('hidden');
  }
  hideMenu() { this.menu.classList.add('hidden'); }
  toggleMenu(items) { if (this.menu.classList.contains('hidden')) this.showMenu(items); else this.hideMenu(); }

  // ---- a card for something that isn't a book on your shelves ----
  showInfo({ title, author, lines = [], buttons = [], ink }) {
    const c = this.info;
    $('h2', c).textContent = title || '';
    $('.author', c).textContent = author || '';
    $('.lines', c).innerHTML = lines.map(l => `<p>${esc(l)}</p>`).join('');
    $('.row', c).innerHTML = buttons.map((b, i) => `<button class="stamp ${b.filled ? 'filled' : ''}" data-i="${i}">${esc(b.label)}</button>`).join('') + `<button class="stamp" data-x="1">Close</button>`;
    $('.row', c).querySelectorAll('button').forEach(b => b.onclick = () => { if (b.dataset.x) { this.hideInfo(); return; } buttons[+b.dataset.i].go(); });
    c.style.setProperty('--book', ink || 'var(--teal)');
    c.classList.remove('hidden');
  }
  hideInfo() { this.info.classList.add('hidden'); }

  // ---- full-screen pages (the commonplace book, reading at the desk, a shelf photo) ----
  openSheet(html, cls) {
    const s = this.sheet;
    s.className = cls || '';
    s.innerHTML = html;
    s.classList.remove('hidden');
    return s;
  }
  closeSheet() { this.sheet.classList.add('hidden'); this.sheet.innerHTML = ''; this.onSheetClose?.(); this.onSheetClose = null; }
  sheetOpen() { return !this.sheet.classList.contains('hidden'); }

  // ---- the commonplace book ----
  commonplace(startAt) {
    if (!this.highlights) { try { this.highlights = JSON.parse(Bridge.highlights() || '[]'); } catch (e) { this.highlights = []; } }
    const all = this.highlights;
    const books = [...new Map(all.map(h => [h.id, h.title])).entries()].sort((a, b) => a[1].localeCompare(b[1]));
    const years = [...new Set(all.map(h => new Date(h.at * 1000).getFullYear()))].sort((a, b) => b - a);
    let filter = { book: '', year: '' }, page = 0;
    const PER = innerWidth > innerHeight ? 6 : 4;
    const s = this.openSheet(`
      <div class="book-page">
        <header><button class="stamp round" data-close aria-label="Close the commonplace book"><svg viewBox="0 0 24 24"><path d="M6 6l12 12M18 6L6 18"/></svg></button>
          <h1>Commonplace book</h1></header>
        <div class="filters"><select data-book><option value="">Every book</option>${books.map(([id, t]) => `<option value="${esc(id)}">${esc(t)}</option>`).join('')}</select>
          <select data-year><option value="">Every year</option>${years.map(y => `<option>${y}</option>`).join('')}</select></div>
        <div class="leaves"></div>
        <footer><button class="stamp" data-prev>Previous</button><span class="folio"></span><button class="stamp" data-next>Next</button></footer>
      </div>`, 'commonplace');
    const shown = () => all.filter(h => (!filter.book || h.id === filter.book) && (!filter.year || new Date(h.at * 1000).getFullYear() === +filter.year));
    const draw = () => {
      const list = shown(), pages = Math.max(1, Math.ceil(list.length / PER));
      page = Math.min(Math.max(page, 0), pages - 1);
      const items = list.slice(page * PER, page * PER + PER);
      $('.leaves', s).innerHTML = items.length ? items.map((h, i) => `
        <article><blockquote>${esc(h.text)}</blockquote>${h.note ? `<p class="note">${esc(h.note)}</p>` : ''}
          <p class="src"><b>${esc(h.title)}</b>${h.author ? ' · ' + esc(h.author) : ''} · ${new Date(h.at * 1000).toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: 'numeric' })}</p>
          <div class="acts"><button class="text" data-share="${i}">Share</button><button class="text" data-open="${i}">Book page</button></div></article>`).join('')
        : `<p class="empty">No passages here yet. Mark some in your reader and they'll be written in.</p>`;
      $('.folio', s).textContent = list.length ? `${page + 1} of ${pages}` : '';
      s.querySelectorAll('[data-share]').forEach(b => b.onclick = () => { const h = items[+b.dataset.share]; Bridge.share(`“${h.text}”\n— ${h.title}${h.author ? ', ' + h.author : ''}`); });
      s.querySelectorAll('[data-open]').forEach(b => b.onclick = () => Bridge.openBook(items[+b.dataset.open].id));
      $('.leaves', s).scrollTop = 0;
    };
    $('[data-close]', s).onclick = () => this.closeSheet();
    $('[data-prev]', s).onclick = () => { page--; draw(); Bridge.haptic('page'); };
    $('[data-next]', s).onclick = () => { page++; draw(); Bridge.haptic('page'); };
    $('[data-book]', s).onchange = e => { filter.book = e.target.value; page = 0; draw(); };
    $('[data-year]', s).onchange = e => { filter.year = e.target.value; page = 0; draw(); };
    // Swipe to turn the page.
    let x0 = null;
    $('.leaves', s).addEventListener('touchstart', e => { x0 = e.touches[0].clientX; }, { passive: true });
    $('.leaves', s).addEventListener('touchend', e => { if (x0 == null) return; const dx = e.changedTouches[0].clientX - x0; if (Math.abs(dx) > 60) { page += dx < 0 ? 1 : -1; draw(); Bridge.haptic('page'); } x0 = null; });
    if (startAt) { const i = shown().findIndex(h => h.text.trim().slice(0, 60) === startAt.trim().slice(0, 60)); if (i >= 0) page = Math.floor(i / PER); }
    draw();
  }

  // ---- reading a book at the desk ----
  reader(bk) {
    const id = bk.data.id;
    let outline = [];
    try { outline = JSON.parse(Bridge.outline(id) || '[]'); } catch (e) { }
    if (!outline.length) { this.toast("This phone doesn't have this book's text"); return; }
    const saved = +(Bridge.recall('read.' + id) || 0);
    let chap = outline.reduce((best, h, i) => (h.share <= (saved || (bk.data.percent || 0) / 100) ? i : best), 0);
    let size = +(Bridge.recall('read.size') || 19);
    const s = this.openSheet(`
      <div class="reader">
        <header><button class="stamp round" data-close aria-label="Stop reading"><svg viewBox="0 0 24 24"><path d="M6 6l12 12M18 6L6 18"/></svg></button>
          <select data-ch>${outline.map((h, i) => `<option value="${i}">${esc(h.title)}</option>`).join('')}</select>
          <button class="stamp round" data-small aria-label="Smaller text">A−</button><button class="stamp round" data-big aria-label="Larger text">A+</button></header>
        <div class="text"></div>
        <footer><span class="pct"></span><button class="stamp filled" data-save>Save my place</button></footer>
      </div>`, 'reading');
    const text = $('.text', s);
    const where = () => {
      const h = outline[chap], next = outline[chap + 1]?.share ?? 1;
      const within = text.scrollHeight > text.clientHeight ? text.scrollTop / (text.scrollHeight - text.clientHeight) : 0;
      return h.share + (next - h.share) * within;
    };
    const load = (i, toEnd) => {
      chap = Math.min(Math.max(i, 0), outline.length - 1);
      let c = {};
      try { c = JSON.parse(Bridge.chapter(id, outline[chap].spine) || '{}'); } catch (e) { }
      const paras = c.paras || [];
      text.style.fontSize = size + 'px';
      text.innerHTML = paras.map(p => p.startsWith('# ') ? `<h2>${esc(p.slice(2))}</h2>` : `<p>${esc(p)}</p>`).join('')
        + `<nav>${chap > 0 ? '<button class="stamp" data-prevch>Previous chapter</button>' : ''}${chap < outline.length - 1 ? '<button class="stamp filled" data-nextch>Next chapter</button>' : ''}</nav>`;
      $('[data-ch]', s).value = chap;
      text.scrollTop = toEnd ? text.scrollHeight : 0;
      const pn = $('[data-prevch]', s), nn = $('[data-nextch]', s);
      if (pn) pn.onclick = () => load(chap - 1, true);
      if (nn) nn.onclick = () => { load(chap + 1); Bridge.haptic('page'); };
      upd();
    };
    const upd = () => { const w = where(); $('.pct', s).textContent = `${Math.round(w * 100)}%`; Bridge.remember('read.' + id, w.toFixed(4)); };
    text.addEventListener('scroll', () => { clearTimeout(this.rt); this.rt = setTimeout(upd, 200); }, { passive: true });
    $('[data-ch]', s).onchange = e => load(+e.target.value);
    $('[data-small]', s).onclick = () => { size = Math.max(14, size - 1); text.style.fontSize = size + 'px'; Bridge.remember('read.size', size); };
    $('[data-big]', s).onclick = () => { size = Math.min(28, size + 1); text.style.fontSize = size + 'px'; Bridge.remember('read.size', size); };
    $('[data-close]', s).onclick = () => this.closeSheet();
    $('[data-save]', s).onclick = () => { const r = Bridge.savePlace(id, where()); this.toast(r || 'Saved'); };
    load(chap);
    // Back to where you were within the chapter.
    if (saved) {
      const h = outline[chap], next = outline[chap + 1]?.share ?? 1;
      const f = (saved - h.share) / Math.max(1e-6, next - h.share);
      requestAnimationFrame(() => { text.scrollTop = f * (text.scrollHeight - text.clientHeight); upd(); });
    }
  }

  // ---- where a book stands at home ----
  showHome(bk) {
    const h = bk.data.home; if (!h) return;
    const s = this.openSheet(`
      <div class="home">
        <header><button class="stamp round" data-close aria-label="Close"><svg viewBox="0 0 24 24"><path d="M6 6l12 12M18 6L6 18"/></svg></button>
          <div><h1>${esc(h.shelf)}</h1><p>${ordinal(h.pos)} from the left</p></div></header>
        <div class="pic"><img src="${esc(h.photo)}" alt="The shelf at home"><i></i></div>
      </div>`, 'homeview');
    const img = $('img', s), box = $('i', s);
    const place = () => {
      const [x0, y0, x1, y1] = h.rect;
      box.style.left = (x0 * 100) + '%'; box.style.top = (y0 * 100) + '%'; box.style.width = ((x1 - x0) * 100) + '%'; box.style.height = ((y1 - y0) * 100) + '%';
    };
    img.onload = place; place();
    $('[data-close]', s).onclick = () => this.closeSheet();
  }

  // ---- lending ----
  lend(bk, done) {
    const l = bk.data.lent;
    if (l) {
      this.showInfo({ title: bk.data.title, author: bk.data.author, lines: [`Lent to ${l.to} since ${new Date(l.at * 1000).toLocaleDateString(undefined, { day: 'numeric', month: 'short' })}.`],
        buttons: [{ label: "It's back", filled: true, go: () => { Bridge.lend(bk.data.id, ''); bk.data.lent = null; this.hideInfo(); done?.(); this.toast('Back on the shelf'); } }] });
      return;
    }
    const s = this.openSheet(`
      <div class="ask"><h1>Lend “${esc(bk.data.title)}”</h1><p>Who has it?</p>
        <input type="text" maxlength="60" placeholder="A name" autocomplete="off">
        <div class="row"><button class="stamp filled" data-ok>Lend it</button><button class="stamp" data-close>Cancel</button></div></div>`, 'askview');
    const input = $('input', s); setTimeout(() => input.focus(), 60);
    $('[data-close]', s).onclick = () => this.closeSheet();
    $('[data-ok]', s).onclick = () => {
      const to = input.value.trim(); if (!to) return;
      Bridge.lend(bk.data.id, to); bk.data.lent = { to, at: Date.now() / 1000 | 0 };
      this.closeSheet(); done?.(); this.toast(`Lent to ${to}`);
    };
  }

  // ---- the reading nook ----
  openNook({ books, onLeave }) {
    const n = this.nook;
    let pick = books[0], running = false, started = 0, elapsed = 0, timer = null;
    const draw = () => {
      const b = pick?.data;
      n.innerHTML = `
        <div class="nook-top"><h2>Reading nook</h2><button class="text" data-leave>Leave the nook</button></div>
        ${books.length ? `<div class="chips">${books.map((bk, i) => `<button class="chip ${bk === pick ? 'on' : ''}" data-b="${i}">${esc(bk.data.title)}</button>`).join('')}</div>` : '<p class="dim">Nothing on your Reading shelf yet.</p>'}
        <div class="clock">${fmt(elapsed + (running ? Date.now() - started : 0))}</div>
        <div class="pages"><label>From page<input type="number" inputmode="numeric" data-from value="${b ? (b.page || '') : ''}"></label>
          <label>To page<input type="number" inputmode="numeric" data-to placeholder="when you stop"></label></div>
        <div class="row"><button class="stamp filled" data-go>${running ? 'Pause' : elapsed ? 'Carry on' : 'Start reading'}</button>
          <button class="stamp" data-done ${elapsed || running ? '' : 'disabled'}>Save session</button></div>
        <div class="sounds"><span>Sound</span>${['off', 'rain', 'fire', 'music'].map(k => `<button class="chip ${Sound.kind === k ? 'on' : ''}" data-s="${k}">${{ off: 'Quiet', rain: 'Rain', fire: 'Fire', music: this.musicName ? this.musicName.slice(0, 18) : 'Your music' }[k]}</button>`).join('')}</div>`;
      n.querySelectorAll('[data-b]').forEach(x => x.onclick = () => { pick = books[+x.dataset.b]; draw(); });
      $('[data-leave]', n).onclick = () => leave();
      $('[data-go]', n).onclick = () => {
        if (running) { elapsed += Date.now() - started; running = false; clearInterval(timer); }
        else { started = Date.now(); running = true; timer = setInterval(() => { const c = $('.clock', n); if (c) c.textContent = fmt(elapsed + Date.now() - started); }, 1000); }
        Bridge.haptic('tick'); draw();
      };
      $('[data-done]', n).onclick = () => {
        if (!pick) return;
        const total = elapsed + (running ? Date.now() - started : 0);
        const from = +$('[data-from]', n).value || 0, to = +$('[data-to]', n).value || 0;
        const msg = Bridge.logSession(pick.data.id, Math.max(1, Math.round(total / 60000)), from, to || from);
        clearInterval(timer); running = false; elapsed = 0;
        if (to > from) pick.data.page = to;
        this.toast(msg || 'Session saved', 3200); draw();
      };
      n.querySelectorAll('[data-s]').forEach(x => x.onclick = () => {
        const k = x.dataset.s;
        if (k === 'music') { Sound.pickMusic(name => { this.musicName = name; draw(); }); return; }
        Sound.play(k); draw();
      });
    };
    const leave = () => {
      if ((elapsed || running) && !confirmLeave()) return;
      clearInterval(timer); Sound.stop(); n.classList.add('hidden'); onLeave?.();
    };
    const confirmLeave = () => {
      // A session still going: save it first rather than lose it.
      $('[data-done]', n).click(); return true;
    };
    this.leaveNook = leave;
    draw();
    n.classList.remove('hidden');
  }
  nookOpen() { return !this.nook.classList.contains('hidden'); }

  // ---- photo mode ----
  photoMode({ onEnter, onLeave, capture }) {
    const p = this.photo;
    document.body.classList.add('photo-mode');
    p.classList.remove('hidden'); $('.after', p).classList.add('hidden');
    onEnter?.();
    $('#photoClose').onclick = () => { p.classList.add('hidden'); document.body.classList.remove('photo-mode'); onLeave?.(); };
    $('#shutter').onclick = () => {
      const url = capture();
      if (!url) { this.toast("Couldn't take the photo"); return; }
      p.classList.add('flash'); setTimeout(() => p.classList.remove('flash'), 220);
      Bridge.haptic('thud');
      const r = Bridge.savePhoto(url);
      this.toast(r || 'Saved');
      $('.after', p).classList.remove('hidden');
    };
    $('#photoShare').onclick = () => Bridge.sharePhoto();
    $('#photoAgain').onclick = () => $('.after', p).classList.add('hidden');
  }
}

function fmt(ms) { const s = Math.floor(ms / 1000), h = Math.floor(s / 3600), m = Math.floor(s / 60) % 60; return (h ? h + ':' + String(m).padStart(2, '0') : m) + ':' + String(s % 60).padStart(2, '0'); }
function ordinal(n) { const s = ['th', 'st', 'nd', 'rd'], v = n % 100; return n + (s[(v - 20) % 10] || s[v] || s[0]); }
