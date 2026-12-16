// Packages the built app as a portable Windows x64 folder:
//   release/SmartCut-win32-x64/SmartCut.exe
// Run `npm run package` (it builds first). Works on Node 12.
'use strict';
const path = require('path');
const fs = require('fs');
const packager = require('electron-packager');

const root = path.resolve(__dirname, '..');
const pkg = require(path.join(root, 'package.json'));

if (!fs.existsSync(path.join(root, 'dist', 'main.js'))) {
  console.error('dist/main.js is missing. Run "npm run build" first.');
  process.exit(1);
}

// Only dist/, package.json and the production node_modules ship.
const KEEP = [/^\/dist(\/|$)/, /^\/package\.json$/, /^\/node_modules(\/|$)/];

packager({
  dir: root,
  out: path.join(root, 'release'),
  name: pkg.productName,
  executableName: pkg.productName,
  appVersion: pkg.version,
  platform: 'win32',
  arch: 'x64',
  icon: path.join(root, 'build', 'icon.ico'),
  asar: true,
  prune: true,
  overwrite: true,
  ignore: (p) => p !== '' && !KEEP.some((re) => re.test(p)),
  win32metadata: {
    CompanyName: 'SmartCut',
    FileDescription: 'SmartCut - offline material cutting optimizer',
    ProductName: pkg.productName,
    OriginalFilename: pkg.productName + '.exe',
  },
})
  .then((paths) => {
    console.log('Packaged:');
    paths.forEach((p) => console.log('  ' + p));
  })
  .catch((err) => {
    console.error(err);
    process.exit(1);
  });
