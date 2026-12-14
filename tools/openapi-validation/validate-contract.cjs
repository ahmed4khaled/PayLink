const assert = require('node:assert/strict');
const fs = require('node:fs');
const yaml = require('js-yaml');
const Ajv2020 = require('ajv/dist/2020');
const addFormats = require('ajv-formats');

const doc = yaml.load(fs.readFileSync(process.argv[2], 'utf8'));
const root = 'urn:paylink:openapi';
const ajv = new Ajv2020({ allErrors: true, strict: false, validateSchema: false });
addFormats(ajv);
ajv.addSchema(doc, root);
let checks = 0;
let examples = 0;
const check = (condition, name) => {
  assert.ok(condition, name);
  checks++;
};
const resolve = (item) => item.$ref
  ? item.$ref.slice(2).split('/').reduce((current, key) => current[key], doc)
  : item;
const validate = (schema, value, expected, label) => {
  const test = ajv.compile(schema.$ref ? { $ref: root + schema.$ref } : schema);
  check(test(value) === expected, label + ' ' + ajv.errorsText(test.errors));
};
const component = (name, value, expected = true) =>
  validate({ $ref: '#/components/schemas/' + name }, value, expected, name);
const content = (mediaTypes, label) => {
  for (const [mime, media] of Object.entries(mediaTypes ?? {})) {
    const values = [media.example, ...Object.values(media.examples ?? {}).map(entry => entry.value)];
    for (const value of values.filter(value => value !== undefined)) {
      validate(media.schema, value, true, label + ' ' + mime);
      if (mime === 'application/problem+json') check(value.status === Number(label.split(' ').at(-1)), label);
      examples++;
    }
  }
};

const operations = [
  ['/api/v1/payments/inquiries', 'post', 'inquireBill', '201,400,401,403,404,422,500,503'],
  ['/api/v1/payments', 'post', 'executePayment', '200,201,400,401,403,404,409,410,500'],
  ['/api/v1/payments/{reference}', 'get', 'getPayment', '200,400,401,403,404,500'],
];
for (const [path, method, id, statuses] of operations) {
  const item = doc.paths[path];
  check(item && typeof item === 'object', path + ' exists');
  check(item[method]?.operationId === id, path + ' ' + method + ' operation exists');
  const op = item[method];
  check(Object.keys(op.responses).sort().join(',') === statuses, id + ' statuses');
  check(op.security.length === 1 && Object.hasOwn(op.security[0], 'bearerAuth'), id + ' auth');
  check(op['x-permitted-roles'].join(',') === 'CUSTOMER,AGENT', id + ' roles');
  content(op.requestBody?.content, id + ' request');
  for (const [status, responseRef] of Object.entries(op.responses)) {
    const response = resolve(responseRef);
    check(resolve(response.headers['X-Correlation-Id']).required, id + ' correlation');
    content(response.content, id + ' ' + status);
  }
  const unauthorized = resolve(op.responses['401']);
  check(unauthorized.headers['WWW-Authenticate'].required, id + ' challenge');
  const forbidden = resolve(op.responses['403']).content['application/problem+json'];
  check(Boolean(forbidden.examples?.accountBlocked) === (id === 'executePayment'), id + ' block scope');
}

const pay = doc.paths['/api/v1/payments'].post.responses;
const conflict = pay['409'].content['application/problem+json'].examples;
check(Object.values(conflict).map(example => example.value.code).sort().join(',') ===
  'IDEMPOTENCY_CONFLICT,PAYER_WALLET_MISSING,RECONFIRMATION_REQUIRED', 'Conflict mapping');
const block = pay['403'].content['application/problem+json'].examples.accountBlocked.value;
check(block.code === 'ACCOUNT_BLOCKED' && !Object.hasOwn(block, 'state'), 'Block problem');
const created = pay['201'].content['application/json'].examples;
check(created.unknownAfterTimeout.value.state === 'UNKNOWN' &&
  created.unknownAfterTimeout.value.resultCode === 'BILLER_TIMEOUT', 'Timeout outcome');
check(created.confirmedFailureReleased.value.resultCode === 'BILLER_DECLINED', 'Definitive decline');
check(!JSON.stringify(created).includes('ACCOUNT_BLOCKED'), 'No persisted block example');
const unavailable = doc.paths['/api/v1/payments/inquiries'].post.responses['503'];
check(!Object.hasOwn(unavailable.headers, 'Retry-After'), 'No retry policy in 503');
check(doc.components.securitySchemes.bearerAuth.scheme === 'bearer', 'Bearer scheme');
check(!JSON.stringify(doc.components.securitySchemes).includes('JWT'), 'Opaque scheme');

const money = (amount = '350.00', currency = 'EGP') => ({ amount, currency });
const payment = (state) => ({
  reference: 'PAY-20261213-000001', state,
  principal: money(), fee: money('2.50'), total: money('352.50')
});
for (const state of ['INITIATED', 'FUNDS_HELD', 'SENT_TO_BILLER', 'COMPLETED',
  'FAILED', 'UNKNOWN', 'REJECTED', 'REFUNDED']) {
  component('PaymentState', state);
  component('PaymentView', payment(state));
  component('PaymentView', { ...payment(state), receiptReference: 'receipt-000001' }, state === 'COMPLETED');
}
component('PaymentState', 'CANCELLED', false);
component('NonNilUuid', '22222222-2222-4222-8222-222222222222');
component('NonNilUuid', '00000000-0000-0000-0000-000000000000', false);
component('NonNilUuid', 'invalid-uuid', false);
component('ContractToken64', 'A.valid_token:-9');
for (const token of ['-invalid', 'has space', 'A'.repeat(65)]) component('ContractToken64', token, false);
component('ContractToken128', 'A'.repeat(128));
component('ContractToken128', 'A'.repeat(129), false);
component('Money', money('0'));
component('Money', money());
for (const invalid of [money('350.001'), money('-1'), money('10000000000000000.00'),
  money(350), money('350', 'USD'), { ...money(), extra: true }]) component('Money', invalid, false);
const request = { quoteId: '22222222-2222-4222-8222-222222222222', idempotencyKey: 'demo-payment-001' };
component('PayRequest', request);
for (const extra of [{ total: money() }, { walletId: request.quoteId }, { payerId: request.quoteId }, { role: 'ADMIN' }])
  component('PayRequest', { ...request, ...extra }, false);
const inquiry = { serviceId: request.quoteId, subscriberFields: { meterNumber: '1234567890' } };
component('InquiryRequest', inquiry);
component('InquiryRequest', { ...inquiry, principal: money() }, false);
console.log(`PASS: ${checks} assertions, including ${examples} request/response examples`);
