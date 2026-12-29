#!/usr/bin/env python3
"""Makes every fetched texture GPU-compressed with mipmaps (ETC2/ASTC on phones), normal maps
marked as such, and the 4K character textures capped at 2K. Godot otherwise imports textures that
scripts load by path as lossless, which is huge in the pack and in GPU memory. Rewrites the
.import files in place (no deleting), so Godot re-imports them. Run after the first import."""
import os, re, sys
ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'assets')
n = 0
for d, _, fs in os.walk(ROOT):
    if os.path.exists(os.path.join(d, '.gdignore')): continue
    for f in fs:
        if not f.endswith('.import') or f.endswith('.hdr.import'): continue
        p = os.path.join(d, f)
        s = open(p, encoding='utf8').read()
        if 'importer="texture"' not in s: continue
        t = s
        t = re.sub(r'compress/mode=\d', 'compress/mode=2', t)
        t = re.sub(r'mipmaps/generate=\w+', 'mipmaps/generate=true', t)
        t = re.sub(r'detect_3d/compress_to=\d', 'detect_3d/compress_to=0', t)
        if re.search(r'(nor_gl|Normal)', f): t = re.sub(r'compress/normal_map=\d', 'compress/normal_map=1', t)
        if '/q/' in p.replace('\\', '/'): t = re.sub(r'process/size_limit=\d+', 'process/size_limit=2048', t)
        if t != s:
            with open(p, 'w', encoding='utf8') as o: o.write(t)
            n += 1
print('textures set to GPU compression:', n)
