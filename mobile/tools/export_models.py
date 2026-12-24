# 用法：Blender -b -P tools/export_models.py，再 node tools/build-models.mjs <导出目录>
import bpy,struct,mathutils
import os; A=os.path.join(os.path.dirname(os.path.abspath(__file__)),'../../app/src/main/assets/garden/'); O=os.environ['GLB_OUT']+'/'  # 导出目录
import os; os.makedirs(O,exist_ok=True)
def load(f):
    bpy.ops.wm.read_factory_settings(use_empty=True); bpy.ops.wm.usd_import(filepath=A+f)
def exp(name,sel=None):
    bpy.ops.object.select_all(action='DESELECT')
    for o in bpy.data.objects:
        if sel is None or o in sel: o.select_set(True)
    bpy.ops.export_scene.gltf(filepath=O+name+'.glb',use_selection=True,export_apply=True,export_yup=True,export_vertex_color='ACTIVE')
load('scene_visible.usdz')
for i in bpy.data.images: print('IMG',i.name,i.size[0])
for m in bpy.data.materials:
    if m.use_nodes: print('MAT',m.name,[(n.type) for n in m.node_tree.nodes],[(l.from_node.name,l.to_socket.name) for l in m.node_tree.links])
ms=[o for o in bpy.data.objects if o.type=='MESH']
def dec(o,r):
    md=o.modifiers.new('d','DECIMATE'); md.ratio=r
# 植物叶片很薄，减面会碎成三角片，只减木栈道和灯笼
for o in ms:
    if 'Dock' in o.name or 'Nepenthes' in o.name: dec(o,.45)
    elif 'Clusters' in o.name: dec(o,.6)
# 叶片和小花的贴图小块只有几个像素，缩图后会糊成灰黑：直接把原贴图颜色取样到每个面角，导出为顶点色
import numpy as np
for o in ms:
    if not any(k in o.name for k in ('Clusters','Flower_bank','Wildflower','Wild_daisies')): continue
    bpy.context.view_layer.objects.active=o
    for m in list(o.modifiers): bpy.ops.object.modifier_apply(modifier=m.name)
    me=o.data; img=next(n.image for n in me.materials[0].node_tree.nodes if n.type=='TEX_IMAGE'); w,h=img.size
    px=np.empty(w*h*4,np.float32); img.pixels.foreach_get(px); px=px.reshape(h,w,4)
    me.calc_loop_triangles(); L=len(me.loops); uv=np.empty(L*2,np.float32); (me.uv_layers.active or me.uv_layers[0]).data.foreach_get('uv',uv); uv=uv.reshape(L,2)
    P=len(me.polygons); st=np.empty(P,np.int32); tot=np.empty(P,np.int32); me.polygons.foreach_get('loop_start',st); me.polygons.foreach_get('loop_total',tot)
    f=np.empty(L,np.int32); f[np.concatenate([np.arange(a,a+b) for a,b in zip(st,tot)])]=np.repeat(np.arange(P),tot)
    c=np.stack([np.bincount(f,uv[:,k],P)/tot for k in (0,1)],1); d=c[f]-uv; r=np.linalg.norm(d,axis=1,keepdims=True)+1e-9; q=uv+d/r*np.minimum(r*.45,2.5/w)  # 只往里缩 2.5 个像素，避开黑边
    x=np.clip((q[:,0]%1*w).astype(int),0,w-1); y=np.clip((q[:,1]%1*h).astype(int),0,h-1); col=px[y,x].copy(); col[:,3]=1
    vi=np.empty(L,np.int32); me.loops.foreach_get('vertex_index',vi); V=len(me.vertices); cnt=np.bincount(vi,minlength=V)  # 同一顶点颜色相近就取平均，地面才平滑
    for _ in range(1):
        mean=np.stack([np.bincount(vi,col[:,k],V)/np.maximum(cnt,1) for k in range(3)],1)[vi]; near=np.abs(col[:,:3]-mean).max(1)<.16; col[near,:3]=mean[near]
    col[:,:3]=np.round(col[:,:3]*120)/120
    print('BAKE',o.name,img.name,img.colorspace_settings.name,col[:,:3].mean(0))
    for a in list(me.color_attributes): me.color_attributes.remove(a)
    at=me.color_attributes.new('Col','BYTE_COLOR','CORNER'); at.data.foreach_set('color_srgb',col.ravel()); me.color_attributes.active_color=at; me.color_attributes.render_color_index=0; me.color_attributes.active_color_index=0
    for u in list(me.uv_layers): me.uv_layers.remove(u)
    m=bpy.data.materials.new('vc_'+o.name[:12]); me.materials.clear(); me.materials.append(m)
boat=[o for o in ms if 'Boat' in o.name]
b=boat[0]; print('BOAT origin',b.matrix_world.translation, b.parent)
river=[o for o in ms if 'River' in o.name]
exp('boat',boat); exp('scene',[o for o in ms if o not in boat])
for i in range(3,8):
    load(f'trash0{i}.usdz'); exp(f'trash0{i}')
    for m in bpy.data.materials: 
        for n in (m.node_tree.nodes if m.use_nodes else []):
            if n.type=='BSDF_PRINCIPLED': print('T',i,m.name,[round(x,2) for x in n.inputs['Base Color'].default_value],round(n.inputs['Alpha'].default_value,2))
