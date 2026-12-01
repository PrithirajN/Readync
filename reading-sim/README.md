# Reading sim (Readync pro)

Your reading room as a small game, made with Godot 4.7 and embedded in the full (pro) build as
`ReadingSimActivity` (process `:sim`). The lite and public builds keep the octagon room.

- `scripts/` – main (modes, input), room, furniture, billy (IKEA BILLY at real sizes), books,
  player, avatar, open_book, ui, stick, layout, catalog, look/tex (cel look), bridge (to Readync).
- `shaders/` – toon (cel bands + lavender shadow), ink (outlines, hatching, grain), book, pages, glass, shade.
- `assets/` – fetched, not committed: `python3 tools/fetch_assets.py` (Poly Haven + Quaternius, all CC0).
- Build: `build-pro.ps1` imports, bakes the animations (`scripts/bake_anims.gd` → `assets/anim/ual.res`) and exports `sim.pck` into `app/src/private/corner/assets/sim/`
  with Godot from `E:\Dev\Readync\tools\godot`. Without the pack, the Room button opens the web corner.
- Desktop test: run the project; it reads `dev/data.json` instead of Readync's books.
