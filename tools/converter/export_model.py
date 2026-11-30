"""Convert the authored Blender set to a batched, indexed glTF mesh for the phone.
Run from render_scenes.py with MODEL_OUT pointing at models/<place>.bin (gzip-wrapped GLB).
"""

import bpy, struct, json, gzip, math, random
from collections import defaultdict
from mathutils import Vector


def write_model(out, scene, place, trees, sheet_anchor):
    scene.view_layers[0].update()
    batches = {}
    tree_meshes = {obj.data.name for obj in trees}
    instances = []

    def group(material):
        name = material.name
        if name not in batches:
            p = material.node_tree.nodes.get("Principled BSDF")
            color = list(p.inputs["Base Color"].default_value)[:3] if p else [0.22, 0.26, 0.24]
            ramp = next((n for n in material.node_tree.nodes if n.type == "VALTORGB"), None)
            if ramp:
                ends = ramp.color_ramp.elements
                color = [(ends[0].color[j] + ends[-1].color[j]) * 0.5 for j in range(3)]
            props = dict(
                color=color,
                rough=p.inputs["Roughness"].default_value if p else 0.65,
                metal=p.inputs["Metallic"].default_value if p else 0,
                emissive=p.inputs["Emission Strength"].default_value if p else 0,
            )
            batches[name] = ([], [], {}, props)
        return batches[name]

    def triangle(mat, pt, norm):
        verts, indices, lookup, _ = group(mat)
        for co, no in zip(pt, norm):
            key = tuple(round(v * 5000) for v in co) + tuple(round(v * 100) for v in no)
            idx = lookup.get(key)
            if idx is None:
                idx = len(verts)
                lookup[key] = idx
                verts.append(key)
            indices.append(idx)

    for obj in scene.objects:
        if obj.type != "MESH" or obj.hide_render:
            continue
        name = obj.name.split(".")[0]
        if name in [
            "Rippling surface",
            "Open water",
            "Haze",
            "Alder shoot",
            "Leaf stalk",
            "Alder bough",
            "Rained-on alder leaves",
        ]:
            continue
        if obj.data.name in tree_meshes:
            instances.append([round(i, 3) for i in (*obj.location, *obj.scale, obj.rotation_euler.z)])
            continue
        mat = obj.data.materials
        if not mat:
            continue
        matrix = obj.matrix_world
        normalMatrix = matrix.to_3x3().inverted_safe().transposed()
        mesh = obj.data
        pts = [tuple(matrix @ v.co) for v in mesh.vertices]
        normals = [tuple((normalMatrix @ v.normal).normalized()) for v in mesh.vertices]
        if name == "Boulder stream bed":
            nx, ny = 116, 190
            for y in range(0, ny, 3):
                for x in range(0, nx, 3):
                    xx, yy = min(x + 3, nx), min(y + 3, ny)
                    i, j, k, l = y * (nx + 1) + x, y * (nx + 1) + xx, yy * (nx + 1) + xx, yy * (nx + 1) + x
                    for tri in [[i, j, k], [i, k, l]]:
                        triangle(mat[0], [pts[v] for v in tri], [normals[v] for v in tri])
            continue
        mesh.calc_loop_triangles()
        for t in mesh.loop_triangles:
            face = mesh.polygons[t.polygon_index]
            ns = (
                [normals[v] for v in t.vertices]
                if face.use_smooth
                else [tuple((normalMatrix @ face.normal).normalized())] * 3
            )
            triangle(mat[t.material_index], [pts[v] for v in t.vertices], ns)
    binary = bytearray()
    views = []
    access = []
    materials = []
    prims = []

    def acc(data, typ, component, count, mn=None, mx=None, normalized=False):
        while len(binary) % 4:
            binary.append(0)
        views.append(dict(buffer=0, byteOffset=len(binary), byteLength=len(data)))
        binary.extend(data)
        a = dict(bufferView=len(views) - 1, componentType=component, count=count, type=typ)
        if mn is not None:
            a.update(min=mn, max=mx)
        if normalized:
            a["normalized"] = True
        access.append(a)
        return len(access) - 1

    for name, (verts, inds, _, props) in batches.items():
        # Convert Blender Z-up to glTF Y-up during packing. All nodes share the same world origin.
        p = [(v[0] / 5000, v[2] / 5000, -v[1] / 5000) for v in verts]
        n = [(v[3] / 100, v[5] / 100, -v[4] / 100) for v in verts]
        points = b"".join(struct.pack("<fff", *v) for v in p)
        ns = b"".join(struct.pack("<fff", *v) for v in n)
        short = len(verts) < 65536
        inds_raw = struct.pack("<" + ("H" if short else "I") * len(inds), *inds)
        pi = acc(points, "VEC3", 5126, len(p), [min(t) for t in zip(*p)], [max(t) for t in zip(*p)])
        ni = acc(ns, "VEC3", 5126, len(n))
        ii = acc(inds_raw, "SCALAR", 5123 if short else 5125, len(inds))
        materials.append(
            dict(
                name=name,
                doubleSided=True,
                pbrMetallicRoughness=dict(
                    baseColorFactor=props["color"] + [1],
                    roughnessFactor=props["rough"],
                    metallicFactor=props["metal"],
                ),
                extras=props,
            )
        )
        prims.append(dict(attributes=dict(POSITION=pi, NORMAL=ni), indices=ii, material=len(materials) - 1))
    extras = dict(place=place, trees=instances, paper=[sheet_anchor.x, sheet_anchor.z, -sheet_anchor.y])
    doc = dict(
        asset={"version": "2.0", "generator": "InfoSET scene builder"},
        scene=0,
        scenes=[{"nodes": [0], "extras": extras}],
        nodes=[dict(mesh=0)],
        meshes=[dict(primitives=prims)],
        materials=materials,
        buffers=[dict(byteLength=len(binary))],
        bufferViews=views,
        accessors=access,
    )
    js = json.dumps(doc, separators=(",", ":")).encode()
    js += b" " * ((-len(js)) % 4)
    binary += b"\0" * ((-len(binary)) % 4)
    length = 12 + 8 + len(js) + 8 + len(binary)
    with gzip.GzipFile(str(out), "wb", compresslevel=8, mtime=0) as f:
        f.write(struct.pack("<4sII", b"glTF", 2, length))
        f.write(struct.pack("<I4s", len(js), b"JSON") + js)
        f.write(struct.pack("<I4s", len(binary), b"BIN\0"))
        f.write(binary)
