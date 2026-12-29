# The reading room

Readync's 3D library (Library › the library icon): your books on walnut shelves in an octagonal
room you can walk round, built with three.js and shown in a WebView by `LibraryRoomActivity`.

- `src/` — the room: `room.js` (architecture), `library.js` (shelving, spines, the table),
  `spines.js` (spine painting into atlases), `hand.js` (the book in your hand, bookplate),
  `controls.js` (touch, tour), `sky.js` (the hour's light), `atmosphere.js` (dust, light shafts),
  `decor.js`, `textures.js` (procedural wood, parquet, the riso rug), `hud.js`, `bridge.js`.
- Build: `npm install`, then `npx esbuild src/main.js --bundle --minify --format=iife --target=es2020 --outfile=../app/src/main/assets/library/library.js`
  and copy `src/index.html` to `app/src/main/assets/library/`. Fonts come from the app's own
  `res/font` (served by the activity), covers from its cover cache.
- `dev/data.json` is sample data for working on it in a desktop browser (serve a folder holding
  the built page, `data.json`, `covers/` and `fonts/`).
