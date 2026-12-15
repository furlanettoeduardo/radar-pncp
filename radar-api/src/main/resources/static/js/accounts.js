// The screens before anyone is signed in: sign in, sign up, the operator's first access, and a login
// for a company that only had a key. Each takes { show, done, flash }: where to draw, what to do once
// signed in, and a sentence to open with.
import { createCompanyLogin, createOperator, offers, signIn, signUp } from './api.js';
import { busy, h } from './dom.js';
import { companyFromForm, credentialsFromForm } from './format.js';

function field(id, label, control, hint) {
  if (hint) {
    control.setAttribute('aria-describedby', `${id}-hint`);
  }
  return h(
    'div',
    { class: 'field' },
    h('label', { for: id }, label),
    control,
    hint ? h('span', { class: 'hint', id: `${id}-hint` }, hint) : null,
  );
}

function emailInput() {
  return h('input', { id: 'email', name: 'email', type: 'email', autocomplete: 'username', maxlength: '254', required: true });
}

/** A password and a button to see it, which beats typing a new one twice. */
function passwordField(isNew) {
  const input = h('input', {
    id: 'password',
    name: 'password',
    type: 'password',
    autocomplete: isNew ? 'new-password' : 'current-password',
    maxlength: '128',
    required: true,
  });
  const reveal = h(
    'button',
    {
      type: 'button',
      class: 'link-button',
      'aria-pressed': 'false',
      onClick: () => {
        const visible = input.type === 'password';
        input.type = visible ? 'text' : 'password';
        reveal.textContent = visible ? 'Ocultar senha' : 'Mostrar senha';
        reveal.setAttribute('aria-pressed', String(visible));
      },
    },
    'Mostrar senha',
  );
  const box = field('password', 'Senha', input, isNew ? 'Pelo menos 8 caracteres.' : null);
  box.append(reveal);
  return { input, box };
}

/** One form, one error line, one button. `send` throws a sentence, or signs in. */
function screen({ show, done, flash }, { title, lede, action, fields, send, links }) {
  document.title = `${title.replace(' no Radar PNCP', '')} · Radar PNCP`;
  const error = h('p', { class: 'form-error', role: 'alert' }, flash ?? '');
  const submit = h('button', { type: 'submit', class: 'primary' }, action);
  const form = h(
    'form',
    {
      class: 'panel panel-body',
      novalidate: true,
      onSubmit: async (event) => {
        event.preventDefault();
        error.textContent = '';
        busy(submit, true);
        try {
          await send();
          done();
        } catch (failed) {
          error.textContent = failed.message;
        } finally {
          busy(submit, false);
        }
      },
    },
    error,
    fields,
    h('div', { class: 'actions' }, submit),
  );
  show(
    h(
      'section',
      { class: 'signin' },
      h('h1', {}, title),
      h('p', { class: 'lede' }, lede),
      form,
      h('nav', { class: 'signin-links', 'aria-label': 'Outras formas de acesso' }, links),
    ),
  );
  form.querySelector('input').focus();
}

const link = (href, text) => h('a', { href }, text);
const backToSignIn = () => link('#/entrar', 'Já tenho conta: entrar');

export function signInView(context) {
  const email = emailInput();
  const password = passwordField(false);
  screen(context, {
    title: 'Entrar no Radar PNCP',
    lede: 'Licitações abertas no PNCP, pontuadas contra o que a sua empresa vende.',
    action: 'Entrar',
    fields: [field('email', 'E-mail', email), password.box],
    send: () => signIn(credentialsFromForm({ email: email.value, password: password.input.value })),
    links: [
      offers.signUp ? link('#/criar-conta', 'Criar conta da empresa') : null,
      link('#/criar-login', 'Tenho uma chave de API ou esqueci a senha'),
      offers.operatorSetup ? link('#/operador/criar', 'Primeiro acesso do operador') : null,
    ],
  });
}

export function signUpView(context, states) {
  const cnpj = h('input', { id: 'cnpj', type: 'text', autocomplete: 'off', spellcheck: 'false', required: true });
  const cnae = h('input', { id: 'cnae', type: 'text', autocomplete: 'off', required: true });
  const uf = h('select', { id: 'uf', required: true }, h('option', { value: '' }, 'Escolha'), states.map((value) => h('option', { value }, value)));
  const email = emailInput();
  const password = passwordField(true);
  screen(context, {
    title: 'Criar conta da empresa',
    lede: 'Para quem vende, ou quer vender, para o governo. Depois é só dizer o que a empresa fornece.',
    action: 'Criar conta',
    fields: [
      field('cnpj', 'CNPJ', cnpj, 'Com ou sem pontuação.'),
      h('div', { class: 'row' }, field('cnae', 'CNAE principal', cnae, 'Ex.: 6201-5/01'), field('uf', 'UF', uf)),
      field('email', 'E-mail', email, 'É com ele que você entra.'),
      password.box,
    ],
    send: () =>
      signUp({
        ...companyFromForm({ cnpj: cnpj.value, primaryCnae: cnae.value, state: uf.value }),
        ...credentialsFromForm({ email: email.value, password: password.input.value }, true),
      }),
    links: [backToSignIn()],
  });
}

function secretInput(id) {
  return h('input', { id, type: 'password', autocomplete: 'off', spellcheck: 'false', required: true });
}

function required(input, message) {
  const value = input.value.trim();
  if (!value) {
    throw new Error(message);
  }
  return value;
}

export function operatorSetupView(context) {
  const token = secretInput('token');
  const email = emailInput();
  const password = passwordField(true);
  screen(context, {
    title: 'Primeiro acesso do operador',
    lede: 'O token do servidor é pedido só aqui. Depois você entra com e-mail e senha.',
    action: 'Criar acesso de operador',
    fields: [
      field('token', 'Token do operador', token, 'O valor de RADAR_ADMIN_TOKEN no servidor.'),
      field('email', 'E-mail', email, 'Se já for um operador, a senha dele é trocada.'),
      password.box,
    ],
    send: async () =>
      createOperator({
        token: required(token, 'Informe o token do operador.'),
        ...credentialsFromForm({ email: email.value, password: password.input.value }, true),
      }),
    links: [backToSignIn()],
  });
}

export function companyLoginView(context) {
  const key = secretInput('key');
  const email = emailInput();
  const password = passwordField(true);
  screen(context, {
    title: 'Criar login ou trocar a senha',
    lede: 'A chave de API da empresa prova que ela é sua. Se esqueceu a senha e não tem a chave, peça uma nova a quem opera o Radar.',
    action: 'Salvar e entrar',
    fields: [
      field('key', 'Chave de API da empresa', key, 'Começa com rk_.'),
      field('email', 'E-mail', email, 'Passa a ser o único login da empresa; o anterior deixa de valer.'),
      password.box,
    ],
    send: async () =>
      createCompanyLogin(
        required(key, 'Informe a chave da empresa.'),
        credentialsFromForm({ email: email.value, password: password.input.value }, true),
      ),
    links: [backToSignIn()],
  });
}
