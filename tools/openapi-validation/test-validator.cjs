const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');
const yaml = require('js-yaml');

const source = path.resolve(__dirname, '../../docs/api/openapi.yaml');
const validator = path.join(__dirname, 'validate-contract.cjs');
const original = yaml.load(fs.readFileSync(source, 'utf8'));

function run(document) {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'paylink-openapi-'));
  try {
    const fixture = path.join(directory, 'openapi.yaml');
    fs.writeFileSync(fixture, yaml.dump(document), 'utf8');
    return spawnSync(process.execPath, [validator, fixture], { encoding: 'utf8' });
  } finally {
    fs.rmSync(directory, { recursive: true, force: true });
  }
}

const unrelated = structuredClone(original);
unrelated.paths['/health'] = {
  summary: 'Unrelated health check',
  get: { responses: { '200': { description: 'Healthy' } } },
};
const addedResult = run(unrelated);
assert.equal(addedResult.status, 0, addedResult.stderr || addedResult.stdout);
console.log('PASS: unrelated valid endpoint and Path Item metadata are accepted');

const missing = structuredClone(original);
delete missing.paths['/api/v1/payments'].post;
const missingResult = run(missing);
assert.notEqual(missingResult.status, 0, 'missing required Payment operation must fail');
console.log('PASS: removing required Payment operation fails');

const incompatible = structuredClone(original);
incompatible.paths['/api/v1/payments'].post.responses['201'] = { description: 'Changed' };
const incompatibleResult = run(incompatible);
assert.notEqual(incompatibleResult.status, 0, 'incompatible required Payment contract must fail');
console.log('PASS: incompatible required Payment contract fails');

const missingRestOperation = structuredClone(original);
delete missingRestOperation.paths['/api/v1/agents/cash-top-ups'].post;
const missingRestResult = run(missingRestOperation);
assert.notEqual(missingRestResult.status, 0, 'missing D47 HTTP operation must fail');
console.log('PASS: removing the required D47 HTTP adapter fails validation');

const escalatedRole = structuredClone(original);
escalatedRole.paths['/api/v1/agents/cash-top-ups'].post['x-permitted-roles'] = ['CUSTOMER', 'AGENT'];
const escalatedRoleResult = run(escalatedRole);
assert.notEqual(escalatedRoleResult.status, 0, 'D47 role escalation must fail contract validation');
console.log('PASS: widening the D47 role contract fails validation');
