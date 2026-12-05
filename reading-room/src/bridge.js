// The room's line to Readync: the books, haptics, opening a book's page, leaving. In a browser
// (while building it) the same calls read dev/data.json and do nothing else.
const native = () => window.ReadyncLibrary;

export const FONTS = {
  Bodoni: 'riso_bodoni.ttf', BodoniItalic: 'riso_bodoni_italic.ttf', Literata: 'riso_literata.ttf', LiterataItalic: 'riso_literata_italic.ttf',
  Inter: 'inter.ttf', YoungSerif: 'book_youngserif.ttf', Tektur: 'book_tektur.ttf', Instrument: 'book_instrument.ttf', Jura: 'book_jura.ttf',
  OldStandard: 'book_oldstandard.ttf', Spectral: 'book_spectral.ttf', Plex: 'book_plex.ttf', Caveat: 'caveat.ttf',
};

export const Bridge = {
  async fonts() {
    await Promise.all(Object.entries(FONTS).map(async ([name, file]) => {
      try {
        const italic = name.endsWith('Italic');
        const f = new FontFace(italic ? name.replace('Italic', '') : name, `url(fonts/${file})`, italic ? { style: 'italic' } : {});
        document.fonts.add(await f.load());
      } catch (e) { console.warn('font', name, e); }
    }));
  },
  async data() {
    if (native()) return JSON.parse(native().data());
    const r = await fetch('data.json');
    return r.json();
  },
  now() { return native()?.now ? Number(native().now()) : Date.now(); },
  quality() { return native()?.quality ? native().quality() : 'high'; },
  /** The room is drawn and answering: the activity stops holding back touches. */
  ready() { try { native()?.ready?.(); } catch (e) { } },
  haptic(kind) { try { native()?.haptic(kind); } catch (e) { } },
  openBook(id) { try { native()?.openBook(id); } catch (e) { } },
  highlights() { try { return native()?.highlights?.() || JSON.stringify(window.__devHighlights || []); } catch (e) { return '[]'; } },
  outline(id) { try { return native()?.outline?.(id) || '[]'; } catch (e) { return '[]'; } },
  chapter(id, i) { try { return native()?.chapter?.(id, i) || '{}'; } catch (e) { return '{}'; } },
  logSession(id, minutes, from, to) { try { return native()?.logSession?.(id, minutes, from, to) || `Session saved: ${minutes} min`; } catch (e) { return String(e); } },
  savePlace(id, f) { try { return native()?.savePlace?.(id, f) || `Saved at ${Math.round(f * 100)}%`; } catch (e) { return String(e); } },
  lend(id, to) { try { native()?.lend?.(id, to); } catch (e) { } },
  share(text) { try { if (native()) native().share(text); else navigator.clipboard?.writeText(text); } catch (e) { } },
  openLink(url) { try { if (native()) native().openLink(url); else window.open(url, '_blank'); } catch (e) { } },
  addBook(q) { try { native()?.addBook?.(q); } catch (e) { } },
  savePhoto(url) { try { return native()?.savePhoto?.(url) || 'Saved'; } catch (e) { return String(e); } },
  sharePhoto() { try { native()?.sharePhoto?.(); } catch (e) { } },
  scanShelf() { try { native()?.scanShelf?.(); } catch (e) { } },
  close() { if (native()) native().close(); else history.back(); },
  remember(key, value) { try { native()?.remember(key, String(value)); } catch (e) { } try { localStorage.setItem('room.' + key, value); } catch (e) { } },
  recall(key) { try { const v = native()?.recall?.(key); if (v) return v; } catch (e) { } try { return localStorage.getItem('room.' + key); } catch (e) { return null; } },
};
