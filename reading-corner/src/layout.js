// The room as data: its size, the door and window on the walls, the furniture, your avatar, and
// where you've put each book. Saved through Readync (prefs) after every change.
import { Bridge } from './bridge.js';

const KEY = 'corner.layout.v1';

/** Walls by compass on the plan: N at the top, E on the right. "at" is metres along the wall
 * from its west (N/S walls) or north (E/W walls) end, to the opening's centre. */
export const WALLS = ['N', 'E', 'S', 'W'];

export const WINDOW_STYLES = [
  { id: 'casement', name: 'Casement' },
  { id: 'sash', name: 'Sash' },
  { id: 'arched', name: 'Arched' },
  { id: 'picture', name: 'Picture' },
  { id: 'round', name: 'Round' },
  { id: 'french', name: 'French' },
];

let nextId = 1;
export const newId = (p = 'i') => p + Date.now().toString(36) + (nextId++).toString(36);

/** The starting room, as in his sketch: door low on the left wall, window on the right. */
export function defaultLayout() {
  return {
    v: 1,
    room: { w: 4.2, d: 3.6, h: 2.7, wallColor: 0xf4d7b0, floor: 'oak', accentWall: 'N', accentColor: 0xbfe3d4 },
    door: { wall: 'W', at: 2.85, width: 0.86, height: 2.08, hinge: 'left', color: 0xf7f1e4 },
    windows: [{ id: 'w1', wall: 'E', at: 1.5, width: 1.3, height: 1.35, sill: 0.82, style: 'casement', color: 0xfff8ea }],
    items: [
      { id: 'b1', type: 'billy', variant: '80x202', color: 'white', x: -1.4, z: -1.66, rot: 0 },
      { id: 'b2', type: 'billy', variant: '80x202', color: 'white', x: -0.6, z: -1.66, rot: 0 },
      { id: 'b3', type: 'billy', variant: '40x202', color: 'white', x: 0.0, z: -1.66, rot: 0 },
      { id: 'b4', type: 'billy', variant: 'ext80', color: 'white', on: 'b1' },
      { id: 'b5', type: 'billy', variant: 'ext80', color: 'white', on: 'b2' },
      { id: 'b6', type: 'billy', variant: 'ext40', color: 'white', on: 'b3' },
      { id: 'pl', type: 'plant', x: 0.55, z: -1.52, rot: 0, color: 0x5a9a6e, seed: 12 },
      { id: 'a1', type: 'armchair', x: 1.42, z: 0.62, rot: -2.25, color: 0xf0645a, seed: 3 },
      { id: 's1', type: 'sidetable', x: 1.72, z: -0.2, rot: 0, color: 0xd9b07a, seed: 5 },
      { id: 'v1', type: 'vase', on: 's1', color: 0x5cc4bd, seed: 7 },
      { id: 'l1', type: 'floorlamp', x: 1.78, z: 1.45, rot: 0, color: 0xffe08a, seed: 2 },
      { id: 'c1', type: 'curtains', window: 'w1', color: 0xf7a8c4, seed: 4 },
      { id: 'r1', type: 'rug', x: 0.35, z: 0.5, rot: 0, color: 0xc8a8f0, seed: 11, variant: 'round' },
      { id: 'd1', type: 'sofa', x: -0.25, z: 1.35, rot: Math.PI, color: 0x5cc4bd, seed: 6 },
      { id: 't1', type: 'coffeetable', x: -0.25, z: 0.45, rot: 0, color: 0xd9b07a, seed: 8 },
      { id: 'p1', type: 'painting', wall: 'S', at: 2.0, y: 1.6, color: 0x8fd1f2, seed: 9, variant: 'landscape' },
      { id: 'p2', type: 'painting', wall: 'W', at: 1.1, y: 1.5, color: 0xf7a8c4, seed: 21, variant: 'abstract' },
    ],
    avatar: null,
    books: {},
    you: { x: 0.6, z: -0.5, yaw: Math.PI / 2 },
  };
}

export function loadLayout() {
  try {
    const s = Bridge.recall(KEY);
    if (s) { const l = JSON.parse(s); if (l && l.v === 1 && l.room) return l; }
  } catch (e) { console.warn('layout', e); }
  return defaultLayout();
}

let saveTimer = 0;
export function saveLayout(l, now = false) {
  clearTimeout(saveTimer);
  const go = () => Bridge.remember(KEY, JSON.stringify(l));
  if (now) go(); else saveTimer = setTimeout(go, 400);
}

/** A wall's ends and inward normal, in room coordinates (x right, z towards the viewer/south). */
export function wallFrame(room, wall) {
  const hw = room.w / 2, hd = room.d / 2;
  switch (wall) {
    case 'N': return { wall: 'N', ax: -hw, az: -hd, dx: 1, dz: 0, nx: 0, nz: 1, len: room.w };
    case 'S': return { wall: 'S', ax: -hw, az: hd, dx: 1, dz: 0, nx: 0, nz: -1, len: room.w };
    case 'W': return { wall: 'W', ax: -hw, az: -hd, dx: 0, dz: 1, nx: 1, nz: 0, len: room.d };
    case 'E': return { wall: 'E', ax: hw, az: -hd, dx: 0, dz: 1, nx: -1, nz: 0, len: room.d };
  }
}

/** A point on a wall (metres along it) in room coordinates, and the yaw that faces into the room. */
export function onWall(room, wall, at, inset = 0) {
  const f = wallFrame(room, wall);
  return { x: f.ax + f.dx * at + f.nx * inset, z: f.az + f.dz * at + f.nz * inset, yaw: Math.atan2(f.nx, f.nz) };
}

/** Openings on a wall: door and windows, as [from, to, bottom, top] in metres. */
export function openings(layout, wall) {
  const out = [];
  const d = layout.door;
  if (d.wall === wall) out.push({ kind: 'door', a: d.at - d.width / 2, b: d.at + d.width / 2, y0: 0, y1: d.height, ref: d });
  for (const w of layout.windows) if (w.wall === wall) {
    const y1 = w.style === 'french' ? Math.min(layout.room.h - 0.2, 2.2) : Math.min(layout.room.h - 0.15, w.sill + w.height);
    out.push({ kind: 'window', a: w.at - w.width / 2, b: w.at + w.width / 2, y0: w.style === 'french' ? 0 : w.sill, y1, ref: w });
  }
  return out.sort((p, q) => p.a - q.a);
}
