# 在 Blender 后台运行：把 scene_visible 的各模型按面积采样成带颜色的点，供 build_intro_particles.py 使用
# Blender -b --factory-startup --python tools/sample_garden_meshes.py -- scene_visible.usdc 输出.npz
import bpy, sys, numpy as np
src, out = sys.argv[-2:]
bpy.ops.wm.read_factory_settings(use_empty=True); bpy.ops.wm.usd_import(filepath=src); bpy.context.view_layer.update()
rng = np.random.default_rng(1); res = {}
for o in bpy.data.objects:
    if o.type != 'MESH': continue
    me = o.data; me.calc_loop_triangles(); t = len(me.loop_triangles)
    vi = np.zeros(t * 3, np.int32); me.loop_triangles.foreach_get('vertices', vi); li = np.zeros(t * 3, np.int32); me.loop_triangles.foreach_get('loops', li)
    co = np.zeros(len(me.vertices) * 3, np.float32); me.vertices.foreach_get('co', co); M = np.array(o.matrix_world); co = co.reshape(-1, 3) @ M[:3, :3].T + M[:3, 3]
    uv = np.zeros(len(me.loops) * 2, np.float32); me.uv_layers.active.data.foreach_get('uv', uv); uv = uv.reshape(-1, 2)
    img = next((n.image for s in o.material_slots for n in s.material.node_tree.nodes if n.type == 'TEX_IMAGE' and n.image), None)
    a, b, c = (co[vi.reshape(-1, 3)[:, k]] for k in range(3)); ar = np.linalg.norm(np.cross(b - a, c - a), axis=1)
    n = 60000; f = rng.choice(t, n, p=ar / ar.sum()); r = rng.random((n, 2)); s = np.sqrt(r[:, :1]); w = np.concatenate([1 - s, s * (1 - r[:, 1:]), s * r[:, 1:]], 1)
    P = a[f] * w[:, :1] + b[f] * w[:, 1:2] + c[f] * w[:, 2:]; L = li.reshape(-1, 3)[f]; T = sum(uv[L[:, k]] * w[:, k:k + 1] for k in range(3))
    W, H = img.size; px = np.zeros(W * H * 4, np.float32); img.pixels.foreach_get(px); px = px.reshape(H, W, 4)
    C = px[np.clip((T[:, 1] % 1 * H).astype(int), 0, H - 1), np.clip((T[:, 0] % 1 * W).astype(int), 0, W - 1)]
    k = C[:, 3] > .4; res[o.name] = np.c_[P, C[:, :3]][k].astype(np.float32); print('SAMPLED', o.name, k.sum(), round(float(ar.sum() / 2), 2), 'm2', C[k, :3].mean(0).round(2))
np.savez(out, **res)
