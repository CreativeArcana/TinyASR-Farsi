// Rebuild the portable app with "node persian/build.cjs". No packages required.
const fs = require('node:fs');
const path = require('node:path');
process.chdir(path.join(__dirname, '..'));
const upstream = fs.readFileSync('upstream/web/index.html', 'utf8');
const worker = ['threads-src', 'worker-src'].map(id => {
  const tag = '<script id="' + id + '" type="text/plain">';
  const code = upstream.split(tag)[1]?.split('</script>')[0];
  if (!code) throw Error('Missing TinyASR worker ' + id);
  return code;
}).join('\n').replace('const BEAM = 1;', 'const BEAM = 4;');
const files = {
  wasm: 'upstream/web/tinyasr.wasm',
  vad: 'upstream/models/silero_vad.onnx.gz',
  para: 'upstream/models/tinypar.tpar.gz',
  persian: 'upstream/models/fa.tzf.gz'
};
const data = Object.entries(files).map(([id, name]) =>
  '<script type="application/octet-stream" id="' + id + '">' +
  fs.readFileSync(name).toString('base64') + '</script>').join('\n');
const output = fs.readFileSync('persian/page.html', 'utf8')
  .replace('<!--ASSETS-->', () => data)
  .replace('/*WORKER*/', () => worker);
fs.writeFileSync('TinyASR-Farsi.html', output);

