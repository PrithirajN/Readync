// What's drawn over the room: leaving, finding a book, the tour, the light, the book in your hand.
import { Bridge } from './bridge.js';

const $ = (s) => document.querySelector(s);
const icon = {
  close: '<svg viewBox="0 0 24 24"><path d="M6 6l12 12M18 6L6 18"/></svg>',
  find: '<svg viewBox="0 0 24 24"><circle cx="11" cy="11" r="6"/><path d="M20 20l-4.5-4.5"/></svg>',
  tour: '<svg viewBox="0 0 24 24"><path d="M4 18c3-8 6-11 8-11s4 4 8 11"/><circle cx="12" cy="5" r="1.4" fill="currentColor"/></svg>',
  sun: '<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4"/></svg>',
  moon: '<svg viewBox="0 0 24 24"><path d="M20 14.5A8 8 0 019.5 4a8 8 0 1010.5 10.5z"/></svg>',
  dusk: '<svg viewBox="0 0 24 24"><path d="M3 18h18M7 18a5 5 0 0110 0M12 7v3M5 11l1.6 1.6M19 11l-1.6 1.6"/></svg>',
  camera: '<svg viewBox="0 0 24 24"><path d="M4 8h3l2-2.5h6L17 8h3v11H4z"/><circle cx="12" cy="13" r="3.4"/></svg>',
  clock: '<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="8"/><path d="M12 8v4l3 2"/></svg>',
};
const LIGHTS = [
  { key: 'now', label: 'Now', hour: null, icon: 'clock' },
  { key: 'day', label: 'Day', hour: 11, icon: 'sun' },
  { key: 'dusk', label: 'Dusk', hour: 18.7, icon: 'dusk' },
  { key: 'night', label: 'Night', hour: 22.5, icon: 'moon' },
];

export class Hud {
  constructor() {
    this.el = $('#hud');
    this.el.innerHTML = `
      <div id="loading"><div class="mark"><svg viewBox="0 0 24 24" aria-hidden="true"><path class="rib" d="M6 3H18V21L12 17L6 21Z"/><path class="ar up" d="M9.3 9.5H14.2M12.6 7.9L14.2 9.5L12.6 11.1"/><path class="ar dn" d="M14.7 13.7H9.8M11.4 12.1L9.8 13.7L11.4 15.3"/></svg></div><h1>The reading room</h1><div class="bar"><i></i></div><p></p></div>
      <div class="top">
        <button class="stamp round" id="leave" aria-label="Leave the reading room">${icon.close}</button>
        <button class="stamp round" id="spinesBtn" aria-label="Photograph a shelf for your books' real spines">${icon.camera}</button>
        <div class="grow"></div>
        <button class="stamp" id="findBtn">${icon.find}<span>Find</span></button>
        <button class="stamp" id="tourBtn">${icon.tour}<span>Tour</span></button>
        <button class="stamp round" id="menuBtn" aria-label="More: the reading nook, the commonplace book, rooms, photo, light"><svg viewBox="0 0 24 24"><circle cx="5" cy="12" r="1.4" fill="currentColor"/><circle cx="12" cy="12" r="1.4" fill="currentColor"/><circle cx="19" cy="12" r="1.4" fill="currentColor"/></svg></button>
      </div>
      <div id="find" class="panel hidden"><input id="q" placeholder="A title or an author" autocomplete="off"/><div id="results"></div></div>
      <div id="hint" class="hidden"></div>
      <div id="caption" class="panel hidden"><div class="cap-top"><b></b><span class="count"></span></div><p></p><button class="text" id="stopTour">Stop the tour</button></div>
      <div id="card" class="panel hidden">
        <div class="ink"></div>
        <h2></h2><p class="author"></p>
        <div class="status"></div>
        <div class="progress"><i></i></div>
        <div class="row">
          <button class="stamp filled" id="leaf">Open it</button>
          <button class="stamp" id="page">Book page</button>
          <button class="stamp" id="back">Put back</button>
        </div>
        <div class="row row2"></div>
        <p class="tip">Drag to turn it · tap it to open the cover</p>
      </div>`;
    this.lightIndex = 0;
  }

  progress(p, msg) {
    const l = $('#loading');
    l.querySelector('i').style.width = `${Math.round(p * 100)}%`;
    l.querySelector('p').textContent = msg || '';
    if (p >= 1) setTimeout(() => { l.classList.add('gone'); this.firstHint(); }, 350);
  }

  bind({ controls, library, hand, setHour }) {
    this.controls = controls; this.library = library; this.hand = hand;
    $('#leave').onclick = () => Bridge.close();
    $('#spinesBtn').onclick = () => Bridge.scanShelf();
    // Only in the app (a browser has no camera route here).
    if (!window.ReadyncLibrary) $('#spinesBtn').style.display = 'none';
    $('#tourBtn').onclick = () => {
      if (controls.tour) { controls.stopTour(); return; }
      if (hand.holding) hand.putBack();
      this.closeFind();
      this.beforeTour?.();
      $('#tourBtn span').textContent = 'Stop';
      controls.startTour();
    };
    $('#stopTour').onclick = () => controls.stopTour();
    this.setHourFn = setHour;
    $('#findBtn').onclick = () => {
      const f = $('#find');
      if (f.classList.contains('hidden')) { f.classList.remove('hidden'); $('#q').value = ''; $('#results').innerHTML = ''; setTimeout(() => $('#q').focus(), 50); }
      else this.closeFind();
    };
    $('#q').oninput = () => {
      const res = library.find($('#q').value);
      $('#results').innerHTML = res.map((b, i) => `<button data-i="${i}"><b>${esc(b.data.title)}</b><span>${esc(b.data.author || '')}${b.section ? ' · ' + esc(b.section.title) + (b.section.loft ? ' (the loft)' : '') : ' · on the table'}</span></button>`).join('')
        || ($('#q').value.trim() ? '<p class="none">Not on these shelves</p>' : '');
      $('#results').querySelectorAll('button').forEach(btn => btn.onclick = () => {
        const bk = res[+btn.dataset.i];
        this.closeFind();
        if (hand.holding) hand.putBack();
        if (this.onFindPick) this.onFindPick(bk); else controls.goTo(bk);
      });
    };
  }
  /** The light: Now, Day, Dusk, Night, in turn. */
  nextLight() {
    this.lightIndex = (this.lightIndex + 1) % LIGHTS.length;
    const L = LIGHTS[this.lightIndex];
    this.setHourFn(L.hour);
    Bridge.haptic('tick');
    return L.label;
  }
  lightLabel() { return LIGHTS[this.lightIndex].label; }
  closeFind() { $('#find').classList.add('hidden'); $('#q').blur(); }

  firstHint() {
    if (Bridge.recall('hinted')) return;
    const h = $('#hint');
    h.textContent = 'Drag to look round. Thumb low on the left to walk.\nTap the floor to go there, a book to take it down.';
    h.style.whiteSpace = 'pre-line';
    h.classList.remove('hidden');
    setTimeout(() => h.classList.add('hidden'), 7000);
    Bridge.remember('hinted', '1');
  }

  setHour(hour, L) {
    document.documentElement.style.setProperty('--night', L.night.toFixed(2));
  }

  caption(title, text, i, n) {
    const c = $('#caption');
    if (!title) { c.classList.add('hidden'); return; }
    c.querySelector('b').textContent = title;
    c.querySelector('p').textContent = text || '';
    c.querySelector('.count').textContent = `${i} of ${n}`;
    c.classList.remove('hidden');
  }
  tourStopped() { $('#tourBtn span').textContent = 'Tour'; }

  showBook(bk, actions) {
    const b = bk.data, c = $('#card');
    c.querySelector('h2').textContent = b.title || 'Untitled';
    c.querySelector('.author').textContent = b.author || '';
    const st = { READING: 'Reading', FINISHED: 'Read', TO_READ: 'Want to read', DNF: 'Set aside' }[b.status] || 'On the shelf';
    const bits = [st];
    if (b.status === 'FINISHED' && b.finished) bits[0] = `Read ${new Date(b.finished * 1000).toLocaleDateString(undefined, { month: 'short', year: 'numeric' })}`;
    if (b.status === 'READING' || b.status === 'DNF') bits.push(`${b.percent || 0}%`);
    if (b.rating) bits.push('★'.repeat(Math.floor(b.rating)) + (b.rating % 1 ? '½' : ''));
    if (b.pages) bits.push(`${b.pages} pages`);
    if (b.highlights) bits.push(`${b.highlights} highlight${b.highlights === 1 ? '' : 's'}`);
    c.querySelector('.status').textContent = bits.join(' · ');
    const pct = b.status === 'FINISHED' ? 100 : (b.percent || 0);
    c.querySelector('.progress').style.display = b.status === 'TO_READ' || !b.status ? 'none' : '';
    c.querySelector('.progress i').style.width = pct + '%';
    const col = bk.colours ? `rgb(${bk.colours.vivid.map(v => v | 0).join(',')})` : 'var(--red)';
    c.style.setProperty('--book', col);
    // More for this book: where it is at home, lending it, reading it here.
    const extra = this.extraFor?.(bk) || [];
    const r2 = c.querySelector('.row2');
    r2.innerHTML = extra.map((e, i) => `<button class="stamp" data-x="${i}">${esc(e.label)}</button>`).join('');
    r2.style.display = extra.length ? '' : 'none';
    r2.querySelectorAll('button').forEach(b => b.onclick = () => extra[+b.dataset.x].go());
    $('#leaf').textContent = 'Open it';
    $('#leaf').onclick = actions.leaf;
    $('#page').onclick = actions.open;
    $('#back').onclick = actions.back;
    c.classList.remove('hidden');
    this.closeFind();
  }
  bookOpened(open) { $('#leaf').textContent = open ? 'Close it' : 'Open it'; }
  hideBook() { $('#card').classList.add('hidden'); }
}

function esc(s) { return String(s).replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c])); }
