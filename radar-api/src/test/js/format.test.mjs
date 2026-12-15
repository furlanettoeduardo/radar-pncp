// The web console's pure logic: what a notice links to, how money, deadlines and a breakdown read,
// and what a profile form sends. Run with: node --test radar-api/src/test/js
import { test } from 'node:test';
import assert from 'node:assert/strict';
import {
  pncpNoticeUrl,
  formatMoney,
  deadline,
  parseList,
  ruleLabel,
  outcomeLabel,
  profileFromForm,
  problemMessage,
  scoreBand,
  formatCnpj,
  profileTitle,
  emailFromForm,
  credentialsFromForm,
  companyFromForm,
} from '../../main/resources/static/js/format.js';

test('a control number links to the notice on the PNCP portal', () => {
  assert.equal(
    pncpNoticeUrl('44935278000126-1-000101/2026'),
    'https://pncp.gov.br/app/editais/44935278000126/2026/101',
  );
});

test('a control number in any other shape links nowhere rather than somewhere wrong', () => {
  assert.equal(pncpNoticeUrl('not-a-control-number'), null);
  assert.equal(pncpNoticeUrl('44935278000126-1-000101/26'), null);
  assert.equal(pncpNoticeUrl(null), null);
  assert.equal(pncpNoticeUrl('javascript:alert(1)//-1-000001/2026'), null);
});

test('money reads as Brazilian reais, and a hidden value says so', () => {
  assert.equal(formatMoney(50000).replace(/\s/g, ' '), 'R$ 50.000,00');
  assert.equal(formatMoney('1234.5').replace(/\s/g, ' '), 'R$ 1.234,50');
  assert.equal(formatMoney(null), 'sigiloso');
});

test('a deadline reads as time left, and the last three days are urgent', () => {
  const now = new Date('2026-12-14T12:00:00Z');
  assert.deepEqual(deadline('2026-12-14T11:00:00Z', now), { label: 'encerrado', urgency: 'closed' });
  assert.deepEqual(deadline('2026-12-14T17:00:00Z', now), { label: 'fecha em 5 h', urgency: 'soon' });
  assert.deepEqual(deadline('2026-12-15T13:00:00Z', now), { label: 'fecha em 1 dia', urgency: 'soon' });
  assert.deepEqual(deadline('2026-12-16T13:00:00Z', now), { label: 'fecha em 2 dias', urgency: 'soon' });
  assert.deepEqual(deadline('2026-12-24T12:00:00Z', now), { label: 'fecha em 10 dias', urgency: 'later' });
});

test('a list typed by hand splits on commas and lines, trimmed, without blanks or repeats', () => {
  assert.deepEqual(parseList(' notebook, Computador\nnotebook,, \n impressora '), [
    'notebook',
    'Computador',
    'impressora',
  ]);
  assert.deepEqual(parseList(''), []);
});

test('every rule and outcome the API sends has a Portuguese label, and an unknown one shows as is', () => {
  for (const rule of ['KEYWORD', 'SEGMENT', 'ESTIMATED_VALUE', 'STATE', 'PROPOSAL_DEADLINE']) {
    assert.notEqual(ruleLabel(rule), rule);
  }
  for (const outcome of ['CONTRIBUTED', 'SILENT', 'UNAVAILABLE', 'PENDING']) {
    assert.notEqual(outcomeLabel(outcome), outcome);
  }
  assert.equal(ruleLabel('NEW_RULE'), 'NEW_RULE');
});

test('a profile form becomes the body the API expects', () => {
  assert.deepEqual(
    profileFromForm({
      keywords: 'notebook, computador',
      cnaes: '6201-5/01',
      states: 'sp, rj',
      minimum: '1000',
      maximum: '100000',
      minimumScore: '50',
    }),
    {
      keywords: ['notebook', 'computador'],
      cnaes: ['6201-5/01'],
      states: ['SP', 'RJ'],
      valueRange: { minimum: '1000', maximum: '100000' },
      minimumScore: 50,
    },
  );
});

test('a profile without a value range sends none, and a range needs both ends, as the API does', () => {
  const base = { keywords: 'x', cnaes: '', states: '', minimumScore: '0' };
  assert.equal(profileFromForm({ ...base, minimum: '', maximum: '' }).valueRange, null);
  assert.deepEqual(profileFromForm({ ...base, minimum: '0,5', maximum: '10' }).valueRange, {
    minimum: '0.5',
    maximum: '10',
  });
  assert.throws(() => profileFromForm({ ...base, minimum: '500', maximum: '' }), /ambos/);
  assert.throws(() => profileFromForm({ ...base, minimum: '', maximum: '500' }), /ambos/);
});

test('a profile form the API would refuse is refused here first, in words the user reads', () => {
  const base = { keywords: 'x', cnaes: '', states: '', minimum: '', maximum: '', minimumScore: '50' };
  assert.throws(() => profileFromForm({ ...base, keywords: ' , ' }), /palavra-chave/);
  assert.throws(() => profileFromForm({ ...base, minimumScore: '101' }), /0 e 100/);
  assert.throws(() => profileFromForm({ ...base, minimumScore: 'abc' }), /0 e 100/);
  assert.throws(() => profileFromForm({ ...base, minimum: '-1' }), /valor/);
  assert.throws(() => profileFromForm({ ...base, minimum: '10', maximum: '5' }), /mínimo/);
});

test('a problem from the API becomes a sentence, without guessing beyond what it said', () => {
  assert.match(problemMessage(401, { code: 'unauthorized' }), /entre novamente/i);
  assert.match(problemMessage(401, { code: 'bad_credentials' }), /não conferem/i);
  assert.match(problemMessage(409, { code: 'email_taken' }), /e-mail/i);
  assert.match(problemMessage(409, { code: 'cnpj_taken' }), /CNPJ/);
  assert.match(problemMessage(429, { code: 'too_many_attempts' }), /15 minutos/);
  assert.match(problemMessage(403, { code: 'sign_up_closed' }), /fechado/i);
  assert.match(problemMessage(409, { code: 'limit_reached' }), /20 perfis/);
  assert.match(problemMessage(409, { code: 'conflict' }), /CNPJ/);
  assert.match(problemMessage(400, { code: 'invalid_request', detail: 'bad cnae' }), /bad cnae/);
  assert.match(problemMessage(500, null), /tente novamente/i);
  assert.match(problemMessage(0, null), /conectar/i);
});

test('a score falls in a band that matches what the profile asks for', () => {
  assert.equal(scoreBand(80, 50), 'high');
  assert.equal(scoreBand(55, 50), 'medium');
  assert.equal(scoreBand(40, 50), 'low');
});

test('a CNPJ reads with its mask, numeric or alphanumeric, and anything else as it came', () => {
  assert.equal(formatCnpj('11222333000181'), '11.222.333/0001-81');
  assert.equal(formatCnpj('12ABC34501DE35'), '12.ABC.345/01DE-35');
  assert.equal(formatCnpj('123'), '123');
});

test('a profile is named by its first keywords, and says how many more it has', () => {
  assert.equal(profileTitle({ keywords: ['medicamentos', 'farmacia'] }), 'medicamentos, farmacia');
  assert.equal(profileTitle({ keywords: ['a', 'b', 'c', 'd', 'e'] }), 'a, b, c +2');
});

test('a notification address is trimmed, and a blank one means no emails', () => {
  assert.equal(emailFromForm('  compras@empresa.com.br '), 'compras@empresa.com.br');
  assert.equal(emailFromForm('   '), null);
  assert.equal(emailFromForm(''), null);
});

test('something that cannot be an address is refused in Portuguese before it is sent', () => {
  for (const value of ['sem-arroba', '@empresa.com.br', 'compras@', 'a@@b.com', 'com pras@x.com', 'compras@empresa']) {
    assert.throws(() => emailFromForm(value), /e-mail/i, value);
  }
});

test('signing in asks for both fields and leaves judging the password to the server', () => {
  assert.deepEqual(credentialsFromForm({ email: ' a@empresa.com.br ', password: 'curta' }), {
    email: 'a@empresa.com.br',
    password: 'curta',
  });
  assert.throws(() => credentialsFromForm({ email: '', password: 'uma senha' }), /e-mail/i);
  assert.throws(() => credentialsFromForm({ email: 'a@empresa.com.br', password: '' }), /senha/i);
});

test('a new password must be long enough, and its spaces are part of it', () => {
  const fresh = (password) => credentialsFromForm({ email: 'a@empresa.com.br', password }, true);
  assert.throws(() => fresh('1234567'), /8/);
  assert.throws(() => fresh('x'.repeat(129)), /128/);
  assert.equal(fresh(' com espaco ').password, ' com espaco ');
});

test('a company needs a CNPJ, a CNAE and a state, each named when it is missing', () => {
  const company = { cnpj: ' 11.222.333/0001-81 ', primaryCnae: ' 6201-5/01 ', state: 'SP' };
  assert.deepEqual(companyFromForm(company), {
    cnpj: '11.222.333/0001-81',
    primaryCnae: '6201-5/01',
    state: 'SP',
  });
  assert.throws(() => companyFromForm({ ...company, cnpj: '123' }), /CNPJ/);
  assert.throws(() => companyFromForm({ ...company, primaryCnae: '' }), /CNAE/);
  assert.throws(() => companyFromForm({ ...company, state: '' }), /UF/);
});
