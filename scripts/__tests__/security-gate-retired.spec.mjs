import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const projectRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const script = path.join(projectRoot, 'scripts', 'security-gate.sh');

const bash = process.platform === 'win32' ? 'C:\\Program Files\\Git\\bin\\bash.exe' : 'bash';
const result = spawnSync(bash, [script], {
  cwd: projectRoot,
  encoding: 'utf8',
});

assert.equal(result.error, undefined, 'a POSIX shell is required to execute the compatibility gate');
assert.equal(result.status, 2, 'retired V1 security gate must fail closed with a distinct retired status');

const output = `${result.stdout}\n${result.stderr}`;
assert.match(output, /V1 security gate is retired/i);
assert.match(output, /ci-v2\.yml/);
assert.match(output, /V2-RELEASE-CHECKLIST\.md/);

console.log('security-gate retired-entry regression: PASS');
