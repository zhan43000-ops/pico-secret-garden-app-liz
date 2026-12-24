// 模型：Blender 导出的 glb（见 tools/export_models.py）→ 贴图缩到 1024 webp、网格量化 + meshopt 压缩
import { execFileSync } from 'node:child_process'; import fs from 'node:fs'; const G = process.argv[2];
const run = (...a) => execFileSync('npx', ['gltf-transform', ...a], { stdio: 'pipe' });
const T = { scene: '1024', boat: '512' };
for (const n of ['scene', 'boat', 'trash03', 'trash04', 'trash05', 'trash06', 'trash07']) {
  run('optimize', `${G}/${n}.glb`, `public/garden/${n}.glb`, '--compress', 'meshopt', '--texture-compress', 'webp', '--texture-size', T[n] || '256', '--simplify', 'false', '--join', 'false', '--flatten', 'false', '--palette', 'false', '--instance', 'false');
  console.log(n, (fs.statSync(`public/garden/${n}.glb`).size / 1024 | 0) + ' KB'); }
