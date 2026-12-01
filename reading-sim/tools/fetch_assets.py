#!/usr/bin/env python3
"""Downloads the reading sim's 3D assets into reading-sim/assets (all CC0):
Poly Haven models, skies and textures; Quaternius people, hair, clothes and animations.
Run from anywhere: python3 tools/fetch_assets.py. Files already there are skipped."""
import os, sys, re, json, zipfile, io, time
import urllib.request, urllib.parse

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'assets')
UA = {'User-Agent': 'Mozilla/5.0 (X11; Linux x86_64) Chrome/130'}

MODELS = [
    # sitting and lying
    'sofa_02', 'Sofa_01', 'sofa_03', 'ArmChair_01', 'modern_arm_chair_01', 'mid_century_lounge_chair', 'GreenChair_01',
    'Rockingchair_01', 'Ottoman_01', 'painted_wooden_chair_01', 'dining_chair_02', 'gallinera_chair', 'vintage_day_bed', 'GothicBed_01',
    # tables
    'CoffeeTable_01', 'coffee_table_round_01', 'modern_coffee_table_01', 'side_table_01', 'side_table_tall_01', 'ClassicNightstand_01',
    'small_wooden_table_01', 'SchoolDesk_01', 'metal_office_desk',
    # light
    'desk_lamp_arm_01', 'modern_ceiling_lamp_01', 'vintage_oil_lamp', 'industrial_pipe_lamp', 'Chandelier_02', 'Lantern_01',
    # plants
    'potted_plant_01', 'potted_plant_02', 'potted_plant_04',
    # little things
    'alarm_clock_01', 'mantel_clock_01', 'ceramic_vase_01', 'ceramic_vase_02', 'ceramic_vase_03', 'ceramic_vase_04', 'antique_ceramic_vase_01',
    'brass_vase_01', 'standing_picture_frame_01', 'standing_picture_frame_02', 'hanging_picture_frame_01', 'hanging_picture_frame_02',
    'hanging_picture_frame_03', 'fancy_picture_frame_01', 'throw_pillows_01', 'wicker_basket_01', 'book_encyclopedia_set_01', 'chess_set',
    'wooden_bowl_01', 'jug_01', 'wall_clock', 'ornate_mirror_01', 'vintage_grandfather_clock_01', 'carved_wooden_elephant', 'marble_bust_01',
    'rubber_duck_toy', 'vintage_electric_kettle', 'ceramic_pot',
    # other shelving
    'wooden_bookshelf_worn', 'wooden_display_shelves_01', 'drawer_cabinet', 'Shelf_01',
]
HDRIS = ['alps_field', 'champagne_castle_1', 'clarens_night_01']
TEXTURES = ['wood_floor', 'wood_floor_worn', 'old_wood_floor', 'brown_floor_tiles', 'painted_plaster_wall', 'fabric_pattern_05',
            'fabric_pattern_07', 'quatrefoil_jacquard_fabric', 'fabric_leather_02']
QUATERNIUS = {
    'universal-base-characters': ['Base Characters/Godot - UE/', 'Base Characters/Textures/', 'Hairstyles/Rigged to Head Bone/glTF (Godot -Unreal)/', 'Hairstyles/Textures/'],
    'universal-animation-library': ['Unreal-Godot/UAL1_Standard.glb'],
    'universal-animation-library-2': ['Unreal-Godot/UAL2_Standard.glb'],
    'modular-character-outfits-fantasy': ['Peasant', 'Ranger', 'Textures'],
    # Outside the window: trees, bushes, flowers, grass and rocks in the same painted style.
    'stylized-nature-megakit': ['glTF/'],
    # Little things for tables and shelves: mugs, candles, scrolls, book stacks.
    'fantasy-props-megakit': ['Exports/glTF/'],
}

def get(url, data=None, headers=None):
    req = urllib.request.Request(url, data=data, headers={**UA, **(headers or {})})
    for k in range(4):
        try:
            with urllib.request.urlopen(req, timeout=120) as r: return r.read()
        except Exception as e:
            if k == 3: raise
            time.sleep(2 + k * 3)

def save(path, url, size=None):
    if os.path.exists(path) and (size is None or os.path.getsize(path) == size): return False
    os.makedirs(os.path.dirname(path), exist_ok=True)
    b = get(url); tmp = path + '.part'
    with open(tmp, 'wb') as f: f.write(b)
    os.replace(tmp, path); return True

def polyhaven():
    for m in MODELS:
        files = json.loads(get(f'https://api.polyhaven.com/files/{m}'))
        g = files['gltf'].get('1k', files['gltf'].get('2k'))['gltf']
        d = os.path.join(ROOT, 'ph', 'models', m)
        n = save(os.path.join(d, os.path.basename(urllib.parse.urlparse(g['url']).path)), g['url'], g.get('size'))
        for rel, inc in g.get('include', {}).items(): n |= save(os.path.join(d, rel), inc['url'], inc.get('size'))
        print('model', m, 'new' if n else 'ok', flush=True)
    for h in HDRIS:
        files = json.loads(get(f'https://api.polyhaven.com/files/{h}'))
        e = files['hdri']['2k']['hdr']
        save(os.path.join(ROOT, 'ph', 'sky', h + '_2k.hdr'), e['url'], e.get('size')); print('sky', h, flush=True)
    for t in TEXTURES:
        files = json.loads(get(f'https://api.polyhaven.com/files/{t}'))
        for kind in ['Diffuse', 'nor_gl', 'Rough', 'arm']:
            if kind in files and '1k' in files[kind]:
                f = files[kind]['1k'].get('jpg') or files[kind]['1k'].get('png')
                save(os.path.join(ROOT, 'ph', 'tex', t, os.path.basename(urllib.parse.urlparse(f['url']).path)), f['url'], f.get('size'))
        print('texture', t, flush=True)

def quaternius():
    import http.cookiejar
    cj = http.cookiejar.CookieJar(); op = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cj))
    def rq(url, data=None, h=None):
        r = urllib.request.Request(url, data=urllib.parse.urlencode(data).encode() if data is not None else None, headers={**UA, **(h or {})})
        with op.open(r, timeout=600) as f: return f.read()
    for game, keep in QUATERNIUS.items():
        d = os.path.join(ROOT, 'q', game)
        done = os.path.join(d, '.done')
        if os.path.exists(done) and open(done).read().strip() == '|'.join(keep): print('pack', game, 'ok'); continue
        page = rq(f'https://quaternius.itch.io/{game}').decode('utf8', 'ignore')
        csrf = re.search(r'name="csrf_token" value="([^"]+)"', page).group(1)
        url = json.loads(rq(f'https://quaternius.itch.io/{game}/download_url', {'csrf_token': csrf}))['url']
        dl = rq(url).decode('utf8', 'ignore')
        csrf2 = re.search(r'name="csrf_token" value="([^"]+)"', dl).group(1)
        up = re.search(r'data-upload_id="(\d+)"', dl).group(1)
        f = json.loads(rq(f'https://quaternius.itch.io/{game}/file/{up}?source=view_game&as_props=1&after_download_lightbox=true', {'csrf_token': csrf2}, {'X-Requested-With': 'XMLHttpRequest'}))['url']
        z = zipfile.ZipFile(io.BytesIO(rq(f)))
        for n in z.namelist():
            # Most zips have one top folder ("Name[Standard]/"); some don't.
            inner = n.split('/', 1)[1] if '/' in n and n.split('/')[0].endswith(']') else n
            if n.endswith('/') or not any(k in inner for k in keep): continue
            if game == 'modular-character-outfits-fantasy' and not ('Godot' in n or 'Textures' in n): continue
            out = os.path.join(d, inner); os.makedirs(os.path.dirname(out), exist_ok=True)
            with open(out, 'wb') as o: o.write(z.read(n))
        tidy(game, d)
        open(done, 'w').write('|'.join(keep)); print('pack', game, 'new', flush=True)

def tidy(game, d):
    """Keeps only what the sim uses: the outfits need the skin textures beside them."""
    import shutil, glob
    if game == 'modular-character-outfits-fantasy':
        base = os.path.join(d, 'Textures', 'Base')
        for sub in ['Outfits', 'Modular Parts']:
            to = os.path.join(d, 'Exports', 'glTF (Godot-Unreal)', sub)
            for f in glob.glob(os.path.join(base, 'T_Regular_*')): shutil.copy(f, to)
        drop(os.path.join(d, 'Textures'))
    if game == 'universal-base-characters':
        for sub in ['Base Characters/Textures', 'Hairstyles/Textures']: drop(os.path.join(d, sub))
    for f in glob.glob(os.path.join(d, '**', '*.fbx'), recursive=True):
        try: os.remove(f)
        except OSError: pass

def drop(p):
    """Removes a folder; where deleting isn't allowed (some drives), Godot is told to ignore it."""
    import shutil
    shutil.rmtree(p, ignore_errors=True)
    if os.path.isdir(p): open(os.path.join(p, '.gdignore'), 'w').close()

if __name__ == '__main__':
    what = sys.argv[1:] or ['polyhaven', 'quaternius']
    if 'polyhaven' in what: polyhaven()
    if 'quaternius' in what: quaternius()
    open(os.path.join(ROOT, 'LICENSES.txt'), 'w').write(
        'Every asset in this folder is CC0 1.0 (public domain):\n'
        '- ph/: Poly Haven (polyhaven.com) models, HDRI skies and textures.\n'
        '- q/: Quaternius (quaternius.com): Universal Base Characters, Universal Animation Library 1 and 2,\n'
        '  Modular Character Outfits - Fantasy (peasant set).\n')
