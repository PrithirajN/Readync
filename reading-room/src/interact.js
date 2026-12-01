// Things in the room you can tap that aren't books on the shelves: the armchair, the lectern, the
// frame on the wall, the next-up table, the door, the ladder, a gap in a series. Each registers an
// object and what a tap on it does; the controls ask here before walking to where you tapped.
import * as THREE from 'three';

export const Interact = {
  items: [],
  anims: [],
  /** Something moving by itself for a while (a door swinging, a globe spinning): [fn(dt)] returns false when done. */
  animate(fn) { this.anims.push(fn); window.__wake?.(); },
  /** Runs the moving things; true while any still move (so the room keeps drawing). */
  update(dt) { this.anims = this.anims.filter(fn => fn(dt) !== false); return this.anims.length > 0; },
  add(object, onTap, { label } = {}) {
    object.traverse(o => { o.userData.tap = onTap; if (label) o.userData.tapLabel = label; });
    this.items.push(object);
    return object;
  },
  remove(object) { this.items = this.items.filter(o => o !== object); },
  /** The nearest tappable thing the ray hits (only visible ones): {object, point, distance, onTap}. */
  pick(ray) {
    const live = this.items.filter(o => visible(o));
    const hit = ray.intersectObjects(live, true).find(h => h.object.userData.tap && visible(h.object));
    return hit ? { object: hit.object, point: hit.point, distance: hit.distance, onTap: () => hit.object.userData.tap(hit) } : null;
  },
};

function visible(o) {
  for (let x = o; x; x = x.parent) if (!x.visible) return false;
  return true;
}

/** A soft pulse of light on something you can tap, the first few times you're near it. */
export function hintGlow(object, color = 0xffd9a0) {
  const box = new THREE.Box3().setFromObject(object);
  const s = box.getSize(new THREE.Vector3()), c = box.getCenter(new THREE.Vector3());
  const m = new THREE.Mesh(new THREE.SphereGeometry(Math.max(s.x, s.z) * 0.7, 20, 14), new THREE.MeshBasicMaterial({ color, transparent: true, opacity: 0, depthWrite: false, blending: THREE.AdditiveBlending }));
  m.position.copy(c);
  m.userData.noEnv = true;
  return m;
}
