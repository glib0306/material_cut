// Bundles the Node test runner with esbuild (works on Node 12).
const esbuild = require('esbuild');
const path = require('path');
esbuild.buildSync({
  entryPoints: [path.join(__dirname, '..', 'test', 'run.ts'), path.join(__dirname, '..', 'test', 'bench.ts')],
  outdir: path.join(__dirname, '..', 'dist-test', 'test'),
  bundle: true,
  platform: 'node',
  target: 'node12',
  external: ['sql.js', 'exceljs', 'electron'],
  loader: { '.sql': 'text', '.pem': 'text' },
  logLevel: 'warning',
});
