// Builds main, preload, renderer and solver worker with esbuild (Node 12 compatible toolchain).
const esbuild = require('esbuild');
const fs = require('fs');
const path = require('path');

const root = path.join(__dirname, '..');
const out = path.join(root, 'dist');
const prod = process.env.NODE_ENV !== 'development';
const loader = { '.sql': 'text', '.pem': 'text' };

if (fs.existsSync(out)) fs.rmdirSync(out, { recursive: true });
fs.mkdirSync(path.join(out, 'renderer'), { recursive: true });

const common = { bundle: true, minify: prod, sourcemap: !prod, logLevel: 'warning', loader, legalComments: 'none' };

esbuild.buildSync({ ...common, entryPoints: [path.join(root, 'src/main/main.ts')], outfile: path.join(out, 'main.js'),
  platform: 'node', target: 'node16', external: ['electron', 'sql.js', 'exceljs', 'docx'] });
esbuild.buildSync({ ...common, entryPoints: [path.join(root, 'src/preload/preload.ts')], outfile: path.join(out, 'preload.js'),
  platform: 'node', target: 'node16', external: ['electron'] });
esbuild.buildSync({ ...common, entryPoints: [path.join(root, 'src/renderer/index.tsx')], outfile: path.join(out, 'renderer/app.js'),
  platform: 'browser', target: 'chrome108', jsx: 'automatic', define: { 'process.env.NODE_ENV': prod ? '"production"' : '"development"' } });
esbuild.buildSync({ ...common, entryPoints: [path.join(root, 'src/renderer/solver.worker.ts')], outfile: path.join(out, 'renderer/solver.worker.js'),
  platform: 'browser', target: 'chrome108' });

for (const f of ['index.html', 'styles.css']) fs.copyFileSync(path.join(root, 'src/renderer', f), path.join(out, 'renderer', f));
const icon = path.join(root, 'build', 'icon.png');
if (fs.existsSync(icon)) fs.copyFileSync(icon, path.join(out, 'renderer', 'icon.png'));
console.log('Built to', out);
