// 塑料盒、塑料瓶（顶点色网格 .bin）→ 减面后的 glb
import fs from 'node:fs'; import { Document, NodeIO } from '@gltf-transform/core'; import { ALL_EXTENSIONS } from '@gltf-transform/extensions'; import { weld, simplify, quantize, meshopt, dedup } from '@gltf-transform/functions'; import { MeshoptSimplifier, MeshoptEncoder } from 'meshoptimizer';
await MeshoptSimplifier.ready; await MeshoptEncoder.ready;
for (const n of ['trash01', 'trash02']) {
  const b = fs.readFileSync(`../app/src/main/assets/garden/${n}.bin`), nv = b.readUInt32LE(0), ni = b.readUInt32LE(4), P = new Float32Array(nv * 3), C = new Float32Array(nv * 3), I = new Uint32Array(ni);
  const lin = x => x <= .04045 ? x / 12.92 : ((x + .055) / 1.055) ** 2.4;
  for (let i = 0; i < nv; i++) { const o = 8 + i * 16; for (let a = 0; a < 3; a++) { P[i * 3 + a] = b.readFloatLE(o + a * 4); C[i * 3 + a] = lin(b[o + 12 + a] / 255); } }
  for (let i = 0; i < ni; i++) I[i] = b.readUInt32LE(8 + nv * 16 + i * 4);
  const d = new Document(), buf = d.createBuffer(), acc = (t, a) => d.createAccessor().setType(t).setArray(a).setBuffer(buf);
  const pr = d.createPrimitive().setAttribute('POSITION', acc('VEC3', P)).setAttribute('COLOR_0', acc('VEC3', C)).setIndices(acc('SCALAR', I)).setMaterial(d.createMaterial('painted').setDoubleSided(true));
  d.createScene().addChild(d.createNode(n).setMesh(d.createMesh(n).addPrimitive(pr)));
  await d.transform(weld(), simplify({ simplifier: MeshoptSimplifier, ratio: Math.min(1, 9000 / (ni / 3)), error: .004 }), dedup(), meshopt({ encoder: MeshoptEncoder }));
  await new NodeIO().registerExtensions(ALL_EXTENSIONS).registerDependencies({ 'meshopt.encoder': MeshoptEncoder }).write(`public/garden/${n}.glb`, d); console.log(n, nv, ni / 3, fs.statSync(`public/garden/${n}.glb`).size / 1024 | 0, 'KB');
}
