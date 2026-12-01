# The reading room's furniture, modelled in Blender (run with the bpy module, no window):
#   bvenv/bin/python models.py out_dir
# Each piece is one object with named material slots (the room puts its own walnut, brass, velvet...
# on them by name), smoothed and bevelled, with its ambient occlusion baked by Cycles into
# <name>_ao.png on its own UV layout. Exported as <name>.glb (Y up, front towards +Z in three.js).
import bpy, bmesh, math, os, sys
from mathutils import Vector, Matrix

OUT = sys.argv[-1] if len(sys.argv) > 1 and not sys.argv[-1].endswith('.py') else '.'
os.makedirs(OUT, exist_ok=True)

COLORS = {
    'walnut': (0.23, 0.12, 0.07, 1), 'varnish': (0.28, 0.14, 0.08, 1), 'brass': (0.8, 0.6, 0.27, 1),
    'velvet': (0.43, 0.1, 0.16, 1), 'leather': (0.11, 0.27, 0.21, 1), 'shade': (0.06, 0.35, 0.23, 1),
    'bulb': (1, 0.85, 0.6, 1), 'paper': (0.93, 0.89, 0.8, 1), 'globe': (0.85, 0.79, 0.62, 1),
    'vinyl': (0.03, 0.03, 0.03, 1), 'wax': (0.95, 0.9, 0.81, 1), 'flame': (1, 0.7, 0.3, 1), 'button': (0.3, 0.07, 0.1, 1),
    'label': (0.85, 0.2, 0.25, 1),
}

def reset():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    sc = bpy.context.scene
    sc.render.engine = 'CYCLES'
    sc.cycles.device = 'CPU'
    sc.cycles.samples = 48
    w = bpy.data.worlds.new('w'); sc.world = w
    w.use_nodes = True
    w.node_tree.nodes['Background'].inputs[1].default_value = 1.0

def mat(name):
    m = bpy.data.materials.get(name)
    if m: return m
    m = bpy.data.materials.new(name); m.use_nodes = True
    b = m.node_tree.nodes['Principled BSDF']
    b.inputs['Base Color'].default_value = COLORS.get(name, (0.5, 0.5, 0.5, 1))
    b.inputs['Roughness'].default_value = 0.35 if name in ('brass', 'varnish', 'vinyl') else 0.7
    b.inputs['Metallic'].default_value = 1.0 if name == 'brass' else 0.0
    return m

def finish(obj, m, bevel=0.0, segs=2, sub=0, smooth=True):
    obj.data.materials.append(mat(m))
    bpy.context.view_layer.objects.active = obj
    if bevel:
        md = obj.modifiers.new('bv', 'BEVEL'); md.width = bevel; md.segments = segs; md.limit_method = 'ANGLE'
    if sub:
        md = obj.modifiers.new('sb', 'SUBSURF'); md.levels = sub; md.render_levels = sub
    for md in list(obj.modifiers):
        bpy.ops.object.select_all(action='DESELECT'); obj.select_set(True)
        bpy.ops.object.modifier_apply(modifier=md.name)
    if smooth:
        bpy.ops.object.select_all(action='DESELECT'); obj.select_set(True)
        try: bpy.ops.object.shade_auto_smooth(angle=math.radians(40))
        except Exception: bpy.ops.object.shade_smooth()
    return obj

def mesh_obj(name, verts, faces):
    me = bpy.data.meshes.new(name); me.from_pydata(verts, [], faces); me.update()
    o = bpy.data.objects.new(name, me); bpy.context.collection.objects.link(o); return o

def lathe(name, prof, m, n=40, at=(0, 0, 0), cap=True, **kw):
    """A turned piece from (radius, height) points, bottom to top, with UVs that run round it
    (u) and along its profile (v), so wood grain follows the turning."""
    verts, faces = [], []
    cols = n + 1
    for (r, z) in prof:
        for k in range(cols):
            a = 2 * math.pi * (k % n) / n
            verts.append((at[0] + r * math.cos(a), at[1] + r * math.sin(a), at[2] + z))
    for i in range(len(prof) - 1):
        for k in range(n):
            a, b = i * cols + k, i * cols + k + 1
            faces.append((a, b, b + cols, a + cols))
    nside = len(faces)
    if cap:
        if prof[0][0] > 0: faces.append(tuple(reversed(range(0, n))))
        if prof[-1][0] > 0: faces.append(tuple(range((len(prof) - 1) * cols, (len(prof) - 1) * cols + n)))
    o = mesh_obj(name, verts, faces)
    # Profile length, for v.
    acc = [0.0]
    for i in range(1, len(prof)): acc.append(acc[-1] + math.hypot(prof[i][0] - prof[i - 1][0], prof[i][1] - prof[i - 1][1]))
    uv = o.data.uv_layers.new(name='UVMap')
    for fi, poly in enumerate(o.data.polygons):
        for li in poly.loop_indices:
            vi = o.data.loops[li].vertex_index
            ring, k = divmod(vi, cols)
            if fi < nside: uv.data[li].uv = (k / n, acc[ring] * 2.0)
            else:
                v = o.data.vertices[vi].co
                uv.data[li].uv = (0.5 + (v.x - at[0]) * 2, 0.5 + (v.y - at[1]) * 2)
    o.data.validate()
    return finish(o, m, **kw)

def box(name, size, loc, m, rot=(0, 0, 0), **kw):
    bpy.ops.mesh.primitive_cube_add(size=1, location=loc, rotation=rot)
    o = bpy.context.active_object; o.name = name; o.scale = size
    bpy.ops.object.transform_apply(scale=True, rotation=True, location=False)
    return finish(o, m, **kw)

def cyl(name, r, h, loc, m, rot=(0, 0, 0), n=24, **kw):
    bpy.ops.mesh.primitive_cylinder_add(vertices=n, radius=r, depth=h, location=loc, rotation=rot)
    o = bpy.context.active_object; o.name = name
    bpy.ops.object.transform_apply(rotation=True, location=False)
    return finish(o, m, **kw)

def sphere(name, r, loc, m, seg=24, scale=(1, 1, 1), **kw):
    bpy.ops.mesh.primitive_uv_sphere_add(segments=seg, ring_count=seg // 2, radius=r, location=loc)
    o = bpy.context.active_object; o.name = name; o.scale = scale
    bpy.ops.object.transform_apply(scale=True)
    return finish(o, m, **kw)

def torus(name, R, r, loc, m, rot=(0, 0, 0), maj=48, mn=10, **kw):
    bpy.ops.mesh.primitive_torus_add(major_radius=R, minor_radius=r, major_segments=maj, minor_segments=mn, location=loc, rotation=rot)
    o = bpy.context.active_object; o.name = name
    bpy.ops.object.transform_apply(rotation=True, location=False)
    return finish(o, m, **kw)

def extrude(name, pts, depth, m, plane='XZ', at=(0, 0, 0), rot_z=0.0, **kw):
    """A flat outline (in the XZ plane by default) given thickness along the other axis."""
    bm = bmesh.new()
    vs = [bm.verts.new((x, -depth / 2, z) if plane == 'XZ' else (x, z, -depth / 2)) for (x, z) in pts]
    f = bm.faces.new(vs)
    r = bmesh.ops.extrude_face_region(bm, geom=[f])
    moved = [e for e in r['geom'] if isinstance(e, bmesh.types.BMVert)]
    bmesh.ops.translate(bm, verts=moved, vec=(0, depth, 0) if plane == 'XZ' else (0, 0, depth))
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    me = bpy.data.meshes.new(name); bm.to_mesh(me); bm.free()
    o = bpy.data.objects.new(name, me); bpy.context.collection.objects.link(o)
    o.rotation_euler = (0, 0, rot_z); o.location = at
    bpy.context.view_layer.objects.active = o
    bpy.ops.object.select_all(action='DESELECT'); o.select_set(True)
    bpy.ops.object.transform_apply(rotation=True, location=True)
    return finish(o, m, **kw)

def bezier_pts(segs, steps=10):
    """Points along cubic Béziers [(p0, c1, c2, p1), ...] in 2D."""
    out = []
    for (p0, c1, c2, p1) in segs:
        for i in range(steps):
            t = i / steps; u = 1 - t
            out.append((u**3 * p0[0] + 3 * u * u * t * c1[0] + 3 * u * t * t * c2[0] + t**3 * p1[0],
                        u**3 * p0[1] + 3 * u * u * t * c1[1] + 3 * u * t * t * c2[1] + t**3 * p1[1]))
    out.append(segs[-1][3])
    return out

def join_all(name):
    objs = [o for o in bpy.context.scene.objects if o.type == 'MESH']
    bpy.ops.object.select_all(action='DESELECT')
    for o in objs: o.select_set(True)
    bpy.context.view_layer.objects.active = objs[0]
    bpy.ops.object.join()
    o = bpy.context.active_object; o.name = name
    return o

def bake_and_export(name, size=1024):
    # Every part needs its own texture UVs first (turned parts have theirs; the rest are projected).
    for o in [o for o in bpy.context.scene.objects if o.type == 'MESH']:
        if not o.data.uv_layers:
            bpy.ops.object.select_all(action='DESELECT'); o.select_set(True); bpy.context.view_layer.objects.active = o
            bpy.ops.object.mode_set(mode='EDIT'); bpy.ops.mesh.select_all(action='SELECT')
            bpy.ops.uv.smart_project(angle_limit=math.radians(60), island_margin=0.02)
            bpy.ops.object.mode_set(mode='OBJECT')
        o.data.uv_layers[0].name = 'UVMap'
        while len(o.data.uv_layers) > 1: o.data.uv_layers.remove(o.data.uv_layers[1])
    o = join_all(name)
    # A second UV layout, its own, for the baked shading (TEXCOORD_1 in the glb).
    ao = o.data.uv_layers.new(name='AO'); o.data.uv_layers.active = ao
    bpy.ops.object.mode_set(mode='EDIT'); bpy.ops.mesh.select_all(action='SELECT')
    bpy.ops.uv.smart_project(angle_limit=math.radians(60), island_margin=0.012)
    bpy.ops.object.mode_set(mode='OBJECT')
    img = bpy.data.images.new(name + '_ao', size, size); img.generated_color = (1, 1, 1, 1)
    for slot in o.material_slots:
        nt = slot.material.node_tree
        n = nt.nodes.new('ShaderNodeTexImage'); n.image = img; nt.nodes.active = n
    sc = bpy.context.scene
    sc.cycles.bake_type = 'AO'
    sc.render.bake.margin = 6
    bpy.ops.object.select_all(action='DESELECT'); o.select_set(True); bpy.context.view_layer.objects.active = o
    bpy.ops.object.bake(type='AO')
    img.filepath_raw = os.path.join(OUT, name + '_ao.png'); img.file_format = 'PNG'; img.save()
    for slot in o.material_slots:
        nt = slot.material.node_tree
        for n in [n for n in nt.nodes if n.type == 'TEX_IMAGE']: nt.nodes.remove(n)
    bpy.ops.export_scene.gltf(filepath=os.path.join(OUT, name + '.glb'), export_format='GLB', use_selection=True,
                              export_materials='EXPORT', export_yup=True, export_apply=True)
    print('done', name, len(o.data.polygons), 'faces')

# ------------------------------------------------------------------------------------------------
# Blender: Z up, front towards -Y (it becomes +Z in three.js).

def armchair():
    reset()
    W, D = 0.84, 0.82
    # Turned legs.
    for sx in (-1, 1):
        for sy in (-1, 1):
            lathe('leg', [(0.022, 0), (0.026, 0.02), (0.03, 0.06), (0.022, 0.1), (0.028, 0.14), (0.034, 0.16), (0.0, 0.16)], 'walnut', n=16,
                  at=(sx * (W / 2 - 0.07), sy * (D / 2 - 0.08), 0), bevel=0.003)
    # Seat base and cushion.
    box('base', (W - 0.04, D - 0.06, 0.18), (0, 0.02, 0.25), 'velvet', bevel=0.03, segs=3)
    box('cushion', (W - 0.24, D - 0.24, 0.12), (0, -0.04, 0.38), 'velvet', bevel=0.045, segs=4)
    # Back: a curved, tufted panel.
    bm = bmesh.new()
    nx, nz = 14, 12
    for j in range(nz + 1):
        for i in range(nx + 1):
            u = i / nx - 0.5; v = j / nz
            x = u * (W - 0.18); z = 0.42 + v * 0.66
            y = D / 2 - 0.12 + 0.07 * (2 * u) ** 2 - 0.02 * math.sin(v * math.pi)
            bm.verts.new((x, y, z))
    bm.verts.ensure_lookup_table()
    for j in range(nz):
        for i in range(nx):
            a = j * (nx + 1) + i
            bm.faces.new((bm.verts[a], bm.verts[a + 1], bm.verts[a + nx + 2], bm.verts[a + nx + 1]))
    me = bpy.data.meshes.new('back'); bm.to_mesh(me); bm.free()
    back = bpy.data.objects.new('back', me); bpy.context.collection.objects.link(back)
    sol = back.modifiers.new('s', 'SOLIDIFY'); sol.thickness = 0.12; sol.offset = 1
    finish(back, 'velvet', bevel=0.02, segs=3, sub=1)
    # Buttons in the tufting.
    for j in range(3):
        for i in range(4 - (j % 2)):
            u = (i - (3 - (j % 2)) / 2) * 0.15
            z = 0.62 + j * 0.16
            y = D / 2 - 0.125 + 0.07 * (2 * u / (W - 0.18)) ** 2 - 0.02 * math.sin((z - 0.42) / 0.66 * math.pi)
            sphere('btn', 0.012, (u, y - 0.005, z), 'button', seg=10)
    # Wings and rolled arms.
    for s in (-1, 1):
        wing = bezier_pts([((0.0, 0.42), (0.0, 0.75), (0.05, 0.95), (0.22, 1.02)), ((0.22, 1.02), (0.4, 1.06), (0.5, 0.9), (0.52, 0.62)), ((0.52, 0.62), (0.53, 0.5), (0.5, 0.45), (0.45, 0.42))], 8)
        pts = [(D / 2 - 0.06 - y * 1.0, z) for (y, z) in wing]
        w = extrude('wing', [(-p[0], p[1]) for p in pts], 0.055, 'velvet', bevel=0.02, segs=3)
        w.rotation_euler = (0, 0, math.pi / 2); w.location = (s * (W / 2 - 0.035), 0, 0)
        bpy.context.view_layer.objects.active = w; bpy.ops.object.select_all(action='DESELECT'); w.select_set(True)
        bpy.ops.object.transform_apply(rotation=True, location=True)
        arm = cyl('arm', 0.065, D - 0.12, (s * (W / 2 - 0.06), -0.02, 0.6), 'velvet', rot=(math.pi / 2, 0, 0), n=24, bevel=0.02, segs=3)
        box('armside', (0.1, D - 0.14, 0.24), (s * (W / 2 - 0.06), -0.02, 0.46), 'velvet', bevel=0.03, segs=3)
    bake_and_export('armchair')

def table():
    reset()
    cyl('top', 0.78, 0.05, (0, 0, 0.745), 'varnish', n=96, bevel=0.012, segs=3)
    cyl('inlay', 0.66, 0.006, (0, 0, 0.772), 'leather', n=96)
    torus('inlayEdge', 0.664, 0.004, (0, 0, 0.773), 'brass', maj=96, mn=6)
    lathe('apron', [(0.74, 0.63), (0.725, 0.66), (0.73, 0.7), (0.74, 0.72)], 'varnish', n=96, cap=False)
    lathe('pedestal', [(0.0, 0.12), (0.13, 0.12), (0.15, 0.16), (0.11, 0.22), (0.09, 0.3), (0.12, 0.36), (0.075, 0.46), (0.065, 0.55), (0.09, 0.6), (0.1, 0.63), (0.0, 0.63)], 'varnish', n=48, bevel=0.004)
    foot = bezier_pts([((0.06, 0.2), (0.12, 0.17), (0.14, 0.1), (0.3, 0.07)), ((0.3, 0.07), (0.4, 0.055), (0.46, 0.05), (0.5, 0.03)),
                       ((0.5, 0.03), (0.53, 0.015), (0.53, 0.0), (0.5, 0.0)), ((0.5, 0.0), (0.43, 0.0), (0.36, 0.012), (0.25, 0.022)),
                       ((0.25, 0.022), (0.16, 0.035), (0.08, 0.06), (0.04, 0.1))], 8)
    foot.append((0.04, 0.2))
    for k in range(4):
        a = k * math.pi / 2 + math.pi / 4
        extrude('foot', foot, 0.07, 'varnish', rot_z=a, bevel=0.012, segs=3)
        cyl('cap', 0.032, 0.022, (0.475 * math.cos(a), 0.475 * math.sin(a), 0.011), 'brass', n=18)
    bake_and_export('table', 1024)

def lamp():
    reset()
    lathe('base', [(0.0, 0), (0.11, 0), (0.115, 0.01), (0.1, 0.025), (0.04, 0.035), (0.025, 0.05), (0.0, 0.05)], 'brass', n=40, bevel=0.002)
    cyl('stem', 0.009, 0.3, (0, 0, 0.2), 'brass', n=12)
    lathe('knuckle', [(0.0, 0.34), (0.018, 0.34), (0.018, 0.365), (0.0, 0.365)], 'brass', n=16)
    cyl('arm', 0.007, 0.16, (0, -0.07, 0.36), 'brass', rot=(math.pi / 2, 0, 0), n=10)
    # Green glass shade: a half cylinder, ends closed.
    bm = bmesh.new()
    n = 20
    ring = [(0.075 * math.cos(math.pi * k / n), 0.075 * math.sin(math.pi * k / n)) for k in range(n + 1)]
    bpy.ops.mesh.primitive_cylinder_add(vertices=40, radius=0.075, depth=0.36, location=(0, -0.09, 0.39), rotation=(0, math.pi / 2, 0))
    sh = bpy.context.active_object; sh.name = 'shade'
    bpy.ops.object.mode_set(mode='EDIT'); bpy.ops.mesh.select_all(action='DESELECT'); bpy.ops.object.mode_set(mode='OBJECT')
    for v in sh.data.vertices:
        if v.co.x < -1e-4: v.select = True  # local x after rotation is world -z: the lower half
    bpy.ops.object.mode_set(mode='EDIT'); bpy.ops.mesh.delete(type='VERT'); bpy.ops.object.mode_set(mode='OBJECT')
    bpy.ops.object.transform_apply(rotation=True, location=False)
    sol = sh.modifiers.new('s', 'SOLIDIFY'); sol.thickness = 0.004
    finish(sh, 'shade', bevel=0.0015)
    cyl('bulb', 0.012, 0.3, (0, -0.09, 0.375), 'bulb', rot=(0, math.pi / 2, 0), n=12, smooth=False)
    for s in (-1, 1): cyl('endcap', 0.077, 0.006, (s * 0.181, -0.09, 0.39), 'brass', rot=(0, math.pi / 2, 0), n=40)
    bake_and_export('lamp', 512)

def lectern():
    reset()
    lathe('base', [(0.0, 0), (0.3, 0), (0.3, 0.025), (0.26, 0.06), (0.0, 0.06)], 'varnish', n=48, bevel=0.006)
    lathe('column', [(0.0, 0.06), (0.08, 0.06), (0.055, 0.16), (0.05, 0.4), (0.065, 0.46), (0.045, 0.52), (0.045, 0.85), (0.07, 0.92), (0.06, 0.96), (0.0, 0.96)], 'varnish', n=32, bevel=0.003)
    top = box('board', (0.64, 0.48, 0.04), (0, 0, 1.0), 'varnish', bevel=0.012, segs=3)
    lip = box('lip', (0.62, 0.025, 0.05), (0, -0.235, 1.03), 'varnish', bevel=0.006)
    for o in (top, lip):
        o.rotation_euler = (math.radians(24), 0, 0); bpy.context.view_layer.objects.active = o
        bpy.ops.object.select_all(action='DESELECT'); o.select_set(True)
        bpy.ops.object.transform_apply(rotation=True)
    bake_and_export('lectern', 512)

def globe():
    reset()
    lathe('stand', [(0.0, 0), (0.12, 0), (0.12, 0.015), (0.08, 0.03), (0.03, 0.06), (0.02, 0.2), (0.035, 0.24), (0.0, 0.24)], 'walnut', n=32, bevel=0.003)
    torus('meridian', 0.17, 0.006, (0, 0, 0.42), 'brass', rot=(math.pi / 2, 0, math.radians(23)), maj=64, mn=8)
    sphere('ball', 0.16, (0, 0, 0.42), 'globe', seg=48)
    bake_and_export('globe', 512)

def gramophone():
    reset()
    box('case', (0.36, 0.36, 0.13), (0, 0, 0.075), 'walnut', bevel=0.012, segs=3)
    for sx in (-1, 1):
        for sy in (-1, 1): sphere('foot', 0.018, (sx * 0.15, sy * 0.15, 0.01), 'brass', seg=12)
    cyl('platter', 0.15, 0.012, (0, 0, 0.146), 'brass', n=48)
    cyl('record', 0.145, 0.004, (0, 0, 0.154), 'vinyl', n=64)
    cyl('label', 0.045, 0.0045, (0, 0, 0.1545), 'label', n=32)
    cyl('crank', 0.006, 0.12, (0.2, 0.05, 0.08), 'brass', rot=(0, math.pi / 2, 0), n=8)
    # Tonearm and the horn rising behind it.
    lathe('post', [(0.0, 0.14), (0.02, 0.14), (0.016, 0.2), (0.0, 0.2)], 'brass', n=16, at=(0.13, 0.12, 0))
    pts = []
    for i in range(16):
        t = i / 15
        pts.append((0.012 + 0.2 * t ** 3.2, t * 0.42))
    horn = lathe('horn', pts, 'brass', n=40, cap=False)
    sol = horn.modifiers.new('s', 'SOLIDIFY'); sol.thickness = 0.003
    bpy.context.view_layer.objects.active = horn; bpy.ops.object.select_all(action='DESELECT'); horn.select_set(True); bpy.ops.object.modifier_apply(modifier='s')
    horn.rotation_euler = (math.radians(-55), 0, 0); horn.location = (0.13, 0.12, 0.2)
    bpy.ops.object.transform_apply(rotation=True, location=True)
    cyl('arm', 0.007, 0.16, (0.08, 0.06, 0.2), 'brass', rot=(0, math.pi / 2, math.radians(-35)), n=10)
    bake_and_export('gramophone', 512)

def ladder():
    reset()
    H, lean = 2.95, 0.6
    ang = math.atan2(lean, H)
    for s in (-1, 1):
        box('rail', (0.05, 0.03, H / math.cos(ang)), (s * 0.24, -lean / 2, H / 2), 'varnish', rot=(-ang, 0, 0), bevel=0.006)
    for i in range(1, 11):
        z = i * H / 11
        y = -lean * (1 - z / H)
        cyl('rung', 0.016, 0.48, (0, y, z), 'varnish', rot=(0, math.pi / 2, 0), n=14, bevel=0.002)
    for s in (-1, 1):
        torus('hook', 0.03, 0.007, (s * 0.24, 0.02, H + 0.01), 'brass', rot=(0, math.pi / 2, 0), maj=20, mn=6)
        cyl('wheel', 0.03, 0.02, (s * 0.24, -lean, 0.03), 'brass', rot=(0, math.pi / 2, 0), n=20)
    bake_and_export('ladder', 512)

def chandelier():
    reset()
    lathe('column', [(0.0, -0.3), (0.05, -0.3), (0.08, -0.22), (0.05, -0.12), (0.03, 0.0), (0.04, 0.12), (0.02, 0.3), (0.012, 0.9), (0.0, 0.9)], 'brass', n=24, bevel=0.002)
    torus('ring', 0.62, 0.012, (0, 0, -0.12), 'brass', maj=96, mn=8)
    for k in range(10):
        a = 2 * math.pi * k / 10
        c, s = math.cos(a), math.sin(a)
        cyl('spoke', 0.006, 0.6, (0.31 * c, 0.31 * s, -0.12), 'brass', rot=(0, math.pi / 2, a), n=8)
        lathe('cup', [(0.0, 0), (0.02, 0), (0.035, 0.03), (0.03, 0.035), (0.0, 0.035)], 'brass', n=16, at=(0.62 * c, 0.62 * s, -0.12))
        cyl('candle', 0.012, 0.09, (0.62 * c, 0.62 * s, -0.04), 'wax', n=12)
        sphere('flame', 0.011, (0.62 * c, 0.62 * s, 0.02), 'flame', seg=10, scale=(1, 1, 1.8), smooth=False)
    bake_and_export('chandelier', 512)

def sidetable():
    reset()
    cyl('top', 0.26, 0.035, (0, 0, 0.6), 'varnish', n=48, bevel=0.008, segs=3)
    lathe('column', [(0.0, 0.04), (0.16, 0.04), (0.17, 0.06), (0.06, 0.1), (0.035, 0.2), (0.05, 0.3), (0.03, 0.45), (0.045, 0.56), (0.07, 0.585), (0.0, 0.585)], 'varnish', n=32, bevel=0.003)
    bake_and_export('sidetable', 512)

for f in (armchair, table, lamp, lectern, globe, gramophone, ladder, sidetable):
    try:
        f()
    except Exception as e:
        import traceback; traceback.print_exc(); print('FAILED', f.__name__, e)
