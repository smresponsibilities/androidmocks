const fs = require('node:fs');
const validator = require('gltf-validator');

async function main() {
  if (process.argv.length !== 3) throw new Error('Usage: node validate.cjs fixture.glb');
  const filename = process.argv[2];
  const report = await validator.validateBytes(new Uint8Array(fs.readFileSync(filename)), {
    uri: 'fixture.glb', format: 'glb', maxIssues: 0,
  });
  console.log(JSON.stringify(report, null, 2));
  if (report.issues.numErrors !== 0 || report.issues.numWarnings !== 0) {
    throw new Error('GLB failed strict Khronos validation');
  }
}
main().catch(error => { console.error(error); process.exitCode = 1; });
