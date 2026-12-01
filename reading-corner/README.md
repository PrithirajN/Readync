# Reading corner (pro)

One room you lay out and furnish yourself, your books on its shelves, and you in it. Drawn like a
European comic (cel shading in three bands plus a sunlit one, coloured shadows, ink lines from depth,
normals and object ids, hatching in shadow), in the spirit of Dungeons of Hinterberg.

- `src/main.js` app, cameras (Room dollhouse view, Walk at 5.5 ft eye height, Me), on-demand frames
- `src/toon.js` cel materials; `src/ink.js` outline + paper pass
- `src/room.js` walls with door/window openings, window styles, the valley outside, light
- `src/layout.js` the room as data (saved through the bridge, key `corner.layout.v1`)
- `src/catalog.js` BILLY (real sizes/finishes) and furniture built from code, designs from a seed
- `src/furnish.js` placing (floor, on top, wall, window), snapping, stacking extensions
- `src/books.js` books by genre on the shelves, moved one by one, spine atlas
- `src/avatar.js` avatar maker parts and poses; `src/plan.js` the 2D floor plan; `src/ui.js` panels

Build: `npm install && ./build.sh` (writes app/src/private/corner/assets/corner). Preview in a
browser: serve `dist/` (it has dev/data.json and fonts); `?tod=day|dusk|night` fixes the light.
