// The web console: a hash router and one function per screen. Every value from the API is set as
// text, never as markup, and every handler is attached here: the page's policy allows no inline
// script (see SecurityHeadersFilter).
import { ApiError, call, session, signIn, signOut } from './api.js';
import {
  deadline,
  emailFromForm,
  formatCnpj,
  formatMoney,
  outcomeLabel,
  pncpNoticeUrl,
  profileFromForm,
  profileTitle,
  ruleLabel,
  scoreBand,
} from './format.js';

const STATES = [
  'AC', 'AL', 'AP', 'AM', 'BA', 'CE', 'DF', 'ES', 'GO', 'MA', 'MT', 'MS', 'MG', 'PA',
  'PB', 'PR', 'PE', 'PI', 'RJ', 'RN', 'RS', 'RO', 'RR', 'SC', 'SP', 'SE', 'TO',
];

const PAGE_SIZE = 20;

/** Ids come from the address bar; only a UUID reaches an API path built from one. */
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

const main = document.getElementById('main');
const statusLine = document.getElementById('status');
const sessionBox = document.getElementById('session');

/** What the console remembers between screens; cleared on sign out. */
const state = { company: null, profiles: null, flash: null };

// ---------------------------------------------------------------- DOM helpers

/** Builds an element. Strings become text nodes, so nothing from the API is ever parsed. */
function h(tag, props = {}, ...children) {
  const element = document.createElement(tag);
  for (const [key, value] of Object.entries(props)) {
    if (value === null || value === undefined || value === false) {
      continue;
    }
    if (key.startsWith('on') && typeof value === 'function') {
      element.addEventListener(key.slice(2).toLowerCase(), value);
    } else if (key === 'class') {
      element.className = value;
    } else if (key === 'value') {
      element.value = value;
    } else if (key === 'checked') {
      element.checked = Boolean(value);
    } else {
      element.setAttribute(key, value === true ? '' : String(value));
    }
  }
  for (const child of children.flat(Infinity)) {
    if (child === null || child === undefined || child === false) {
      continue;
    }
    element.append(child instanceof Node ? child : document.createTextNode(String(child)));
  }
  return element;
}

function show(...nodes) {
  main.replaceChildren(...nodes);
  const heading = main.querySelector('h1');
  if (heading) {
    heading.setAttribute('tabindex', '-1');
    heading.focus({ preventScroll: true });
  }
}

/** A message on the status line. One made just before a navigation survives that navigation. */
function announce(message, kind = 'ok', beforeNavigation = false) {
  statusLine.replaceChildren(h('p', { class: kind === 'error' ? 'error' : '' }, message));
  statusLine.dataset.keep = String(beforeNavigation);
}

function clearAnnouncement() {
  statusLine.replaceChildren();
}

function go(hash) {
  if (location.hash === hash) {
    statusLine.dataset.keep = 'false'; // no hashchange will come to spend it
    route();
  } else {
    location.hash = hash;
  }
}

function loading(text = 'Carregando…') {
  return h('div', { class: 'loading', 'aria-busy': 'true' }, text);
}

function failure(error, retry) {
  return h(
    'div',
    { class: 'alert', role: 'alert' },
    h('p', {}, error.message),
    retry ? h('button', { type: 'button', onClick: retry }, 'Tentar novamente') : null,
  );
}

/** A 401 means the key stopped being good: back to the sign in, saying why. */
function handle(error, retry) {
  if (error instanceof ApiError && error.status === 401) {
    endSession(error.message);
    return null;
  }
  if (!(error instanceof ApiError)) {
    console.error(error);
  }
  return failure(error instanceof ApiError ? error : new ApiError(500, null), retry);
}

function endSession(message) {
  signOut();
  state.company = null;
  state.profiles = null;
  state.flash = message ?? null;
  go('#/entrar');
}

function busy(button, isBusy) {
  button.disabled = isBusy;
  button.setAttribute('aria-busy', String(isBusy));
}

// ---------------------------------------------------------------- session header

async function renderSession() {
  const current = session();
  if (!current) {
    sessionBox.replaceChildren();
    return;
  }
  const leave = h('button', { type: 'button', onClick: () => endSession() }, 'Sair');
  if (current.kind === 'operator') {
    sessionBox.replaceChildren(h('span', { class: 'who' }, 'Operador'), leave);
    return;
  }
  if (!state.company) {
    try {
      state.company = await call('GET', '/company');
    } catch (error) {
      handle(error);
      return;
    }
  }
  const company = state.company;
  sessionBox.replaceChildren(
    h(
      'span',
      { class: 'who', title: `CNAE ${company.primaryCnae} · ${company.state}` },
      `CNPJ ${formatCnpj(company.cnpj)} · ${company.state}`,
    ),
    leave,
  );
}

// ---------------------------------------------------------------- sign in

function signInView() {
  document.title = 'Entrar · Radar PNCP';
  let kind = 'company';
  const error = h('p', { class: 'form-error', role: 'alert' }, state.flash ?? '');
  state.flash = null;
  const tokenInput = h('input', {
    id: 'token',
    type: 'password',
    autocomplete: 'off',
    spellcheck: 'false',
    required: true,
  });
  const tokenLabel = h('label', { for: 'token' }, 'Chave de API da empresa');
  const tokenHint = h('span', { class: 'hint', id: 'token-hint' }, 'Começa com rk_. Quem opera o Radar entrega a chave ao cadastrar a empresa.');
  tokenInput.setAttribute('aria-describedby', 'token-hint');
  const submit = h('button', { type: 'submit', class: 'primary' }, 'Entrar');

  const tabs = ['company', 'operator'].map((value) =>
    h(
      'button',
      {
        type: 'button',
        role: 'tab',
        'aria-selected': String(value === kind),
        onClick: () => {
          kind = value;
          for (const tab of tabs) {
            tab.setAttribute('aria-selected', String(tab === tabs[value === 'company' ? 0 : 1]));
          }
          tokenLabel.textContent = value === 'company' ? 'Chave de API da empresa' : 'Token do operador';
          tokenHint.textContent =
            value === 'company'
              ? 'Começa com rk_. Quem opera o Radar entrega a chave ao cadastrar a empresa.'
              : 'O valor de RADAR_ADMIN_TOKEN no servidor. Serve só para cadastrar empresas e emitir chaves.';
          tokenInput.focus();
        },
      },
      value === 'company' ? 'Empresa' : 'Operador',
    ),
  );

  const form = h(
    'form',
    {
      class: 'panel panel-body',
      novalidate: true,
      onSubmit: async (event) => {
        event.preventDefault();
        error.textContent = '';
        const token = tokenInput.value.trim();
        if (!token) {
          error.textContent = 'Informe a chave para entrar.';
          tokenInput.focus();
          return;
        }
        signIn(kind, token);
        if (kind === 'operator') {
          go('#/operador');
          return;
        }
        busy(submit, true);
        try {
          state.company = await call('GET', '/company');
          go('#/');
        } catch (failed) {
          signOut();
          error.textContent = failed.message;
          tokenInput.focus();
        } finally {
          busy(submit, false);
        }
      },
    },
    h('div', { class: 'tabs', role: 'tablist', 'aria-label': 'Tipo de acesso' }, tabs),
    error,
    h('div', { class: 'field' }, tokenLabel, tokenInput, tokenHint),
    h('div', { class: 'actions' }, submit),
  );

  show(
    h(
      'section',
      { class: 'signin' },
      h('h1', {}, 'Entrar no Radar PNCP'),
      h(
        'p',
        { class: 'lede' },
        'Licitações abertas no PNCP, pontuadas contra o que a sua empresa vende.',
      ),
      form,
      h(
        'p',
        { class: 'hint' },
        'A chave fica só nesta aba e é apagada quando você a fecha.',
      ),
    ),
  );
  tokenInput.focus();
}

// ---------------------------------------------------------------- company: layout and profiles

async function loadProfiles(force = false) {
  if (!state.profiles || force) {
    state.profiles = (await call('GET', '/profiles')).data;
  }
  return state.profiles;
}

function sidebar(profiles, currentId) {
  return h(
    'aside',
    { class: 'panel', 'aria-label': 'Perfis de busca' },
    h('div', { class: 'side-head' }, h('h2', {}, 'Perfis'), h('span', { class: 'muted' }, `${profiles.length} de 20`)),
    profiles.length === 0
      ? h('p', { class: 'muted panel-body' }, 'Nenhum perfil ainda.')
      : h(
          'ul',
          { class: 'profiles' },
          profiles.map((profile) =>
            h(
              'li',
              {},
              h(
                'a',
                {
                  href: `#/perfis/${profile.id}`,
                  'aria-current': profile.id === currentId ? 'page' : null,
                },
                h('span', { class: 'title' }, profileTitle(profile)),
                h(
                  'span',
                  { class: 'meta' },
                  [
                    profile.states.length ? profile.states.join(', ') : 'todo o Brasil',
                    `mínimo ${profile.minimumScore}`,
                  ].join(' · '),
                ),
              ),
            ),
          ),
        ),
    h(
      'div',
      { class: 'side-foot' },
      profiles.length < 20
        ? h('a', { class: 'button primary', href: '#/perfis/novo' }, 'Novo perfil')
        : h('p', { class: 'hint' }, 'Limite de 20 perfis atingido.'),
      h('a', { class: 'button', href: '#/notificacoes' }, 'Notificações por e-mail'),
    ),
  );
}

async function companyHome() {
  document.title = 'Perfis · Radar PNCP';
  show(loading());
  let profiles;
  try {
    profiles = await loadProfiles(true);
  } catch (error) {
    const shown = handle(error, companyHome);
    if (shown) show(shown);
    return;
  }
  if (profiles.length > 0) {
    location.replace(`#/perfis/${profiles[0].id}`);
    return;
  }
  show(
    h(
      'div',
      { class: 'layout' },
      sidebar(profiles, null),
      h(
        'section',
        { class: 'panel empty' },
        h('h1', {}, 'Comece descrevendo o que a empresa vende'),
        h(
          'p',
          {},
          'Um perfil reúne palavras-chave, CNAEs, UFs e uma faixa de valor. A cada hora, toda licitação aberta é pontuada contra ele de 0 a 100.',
        ),
        h('a', { class: 'button primary', href: '#/perfis/novo' }, 'Criar o primeiro perfil'),
      ),
    ),
  );
}

// ---------------------------------------------------------------- company: matches

const PIECE_ORDER = { earned: 0, pending: 1, missed: 2, unavailable: 3 };
const PIECE_LABEL = {
  pending: 'aguardando classificação',
  missed: 'não pontuou',
  unavailable: 'sem dado',
};

/**
 * The score strip, a stacked bar out of 100: the points each rule gave, from the left, then what
 * is still waiting for an input, what was missed, and what could not be evaluated. The mark is the
 * profile's minimum score, so the bar reads against it.
 */
function strip(match, minimumScore) {
  const pieces = [];
  for (const reason of match.reasons) {
    const label = ruleLabel(reason.rule);
    if (reason.points > 0) {
      pieces.push({ kind: 'earned', grow: reason.points, title: `${label}: ${reason.points} de ${reason.weight}` });
    }
    const left = reason.weight - reason.points;
    if (left > 0) {
      const kind =
        reason.outcome === 'PENDING' ? 'pending' : reason.outcome === 'UNAVAILABLE' ? 'unavailable' : 'missed';
      pieces.push({ kind, grow: left, title: `${label}: ${left} ${PIECE_LABEL[kind]}` });
    }
  }
  pieces.sort((a, b) => PIECE_ORDER[a.kind] - PIECE_ORDER[b.kind]);
  const description = match.reasons
    .map((reason) => `${ruleLabel(reason.rule)} ${reason.points} de ${reason.weight}`)
    .join('; ');
  const bar = h(
    'div',
    {
      class: 'strip',
      role: 'img',
      'aria-label': `Composição da pontuação: ${description}. Mínimo do perfil: ${minimumScore}.`,
    },
    pieces.map((piece) => h('span', { class: `seg ${piece.kind}`, title: piece.title, 'data-grow': piece.grow })),
    h('span', { class: 'threshold', 'data-at': minimumScore, title: `Mínimo do perfil: ${minimumScore}` }),
  );
  sizeStrip(bar);
  return bar;
}

/**
 * Widths come from data attributes through the CSSOM: the policy forbids style attributes written
 * as markup, but setting a property from script is allowed.
 */
function sizeStrip(bar) {
  for (const seg of bar.querySelectorAll('.seg')) {
    seg.style.flex = `${seg.dataset.grow} 1 0`;
  }
  const threshold = bar.querySelector('.threshold');
  threshold.style.left = `calc(${threshold.dataset.at}% - 1px)`;
}

function verdictButtons(match) {
  const make = (verdict, label, extra) =>
    h(
      'button',
      {
        type: 'button',
        class: extra,
        'aria-pressed': String(match.feedback === verdict),
        onClick: async (event) => {
          const buttons = event.currentTarget.parentElement.querySelectorAll('button');
          buttons.forEach((button) => busy(button, true));
          try {
            await call('POST', `/matches/${match.id}/feedback`, { verdict });
            match.feedback = verdict;
            buttons.forEach((button) =>
              button.setAttribute('aria-pressed', String(button.dataset.verdict === verdict)),
            );
            announce(
              verdict === 'RELEVANT'
                ? 'Anotado: oportunidade relevante.'
                : 'Anotado: oportunidade não relevante.',
            );
          } catch (error) {
            if (error.status === 401) {
              handle(error);
              return;
            }
            announce(error.message, 'error');
          } finally {
            buttons.forEach((button) => busy(button, false));
          }
        },
        'data-verdict': verdict,
      },
      label,
    );
  return h(
    'div',
    { class: 'verdicts', role: 'group', 'aria-label': 'Esta oportunidade é relevante?' },
    make('RELEVANT', 'Relevante', 'yes'),
    make('NOT_RELEVANT', 'Não relevante', 'no'),
  );
}

function matchItem(match, profile) {
  const notice = match.procurement;
  const due = deadline(notice.proposalClosesAt);
  const link = pncpNoticeUrl(notice.controlNumber);
  const band = scoreBand(match.score, profile.minimumScore);
  return h(
    'li',
    { class: 'panel match' },
    h(
      'div',
      { class: `score ${band}`, 'aria-label': `Pontuação ${match.score} de 100` },
      String(match.score),
      h('small', { 'aria-hidden': 'true' }, 'de 100'),
    ),
    h(
      'div',
      { class: 'match-body' },
    h('h2', {}, notice.objectDescription),
    h(
      'div',
      { class: 'facts' },
      h('span', { class: 'chip' }, notice.state),
      h('span', {}, notice.modality),
      h('span', {}, formatMoney(notice.estimatedValue)),
      h(
        'span',
        {
          class: `chip ${due.urgency === 'later' ? '' : due.urgency}`.trim(),
          title: new Date(notice.proposalClosesAt).toLocaleString('pt-BR', { timeZone: 'America/Sao_Paulo' }),
        },
        due.label,
      ),
      match.provisional
        ? h(
            'span',
            { class: 'chip provisional', title: 'Algum critério ainda espera dados, hoje o segmento que a classificação preenche. A pontuação ainda pode subir.' },
            'provisória',
          )
        : null,
    ),
    h(
      'div',
      {},
      strip(match, profile.minimumScore),
      h(
        'div',
        { class: 'legend' },
        h('span', {}, `cobertura ${match.evidenceCoverage}%`),
        h('span', {}, `controle ${notice.controlNumber}`),
      ),
    ),
    h(
      'div',
      { class: 'foot' },
      verdictButtons(match),
      link
        ? h('a', { href: link, target: '_blank', rel: 'noopener noreferrer' }, 'Ver edital no PNCP ↗')
        : null,
    ),
    h(
      'details',
      { class: 'breakdown' },
      h('summary', {}, `Por que ${match.score} pontos?`),
      h(
        'table',
        { class: 'reasons' },
        h('thead', {}, h('tr', {}, h('th', { scope: 'col' }, 'Critério'), h('th', { scope: 'col' }, 'Pontos'), h('th', { scope: 'col' }, 'Situação'), h('th', { scope: 'col' }, 'Detalhe'))),
        h(
          'tbody',
          {},
          match.reasons.map((reason) =>
            h(
              'tr',
              {},
              h('td', {}, ruleLabel(reason.rule)),
              h('td', { class: 'points' }, `${reason.points} / ${reason.weight}`),
              h('td', {}, outcomeLabel(reason.outcome)),
              h('td', { class: 'note' }, reason.reason),
            ),
          ),
        ),
      ),
    ),
    ),
  );
}

function profileSummary(profile) {
  const range = profile.valueRange
    ? `${formatMoney(profile.valueRange.minimum)} a ${formatMoney(profile.valueRange.maximum)}`
    : 'qualquer valor';
  const chips = (items, empty) =>
    items.length ? h('div', { class: 'chips' }, items.map((item) => h('span', { class: 'chip' }, item))) : h('span', { class: 'muted' }, empty);
  return h(
    'section',
    { class: 'panel panel-body', 'aria-label': 'Resumo do perfil' },
    h(
      'dl',
      { class: 'summary-grid' },
      h('div', {}, h('dt', {}, 'Palavras-chave'), h('dd', {}, chips(profile.keywords, 'nenhuma'))),
      h('div', {}, h('dt', {}, 'CNAEs'), h('dd', {}, chips(profile.cnaes, 'nenhum'))),
      h('div', {}, h('dt', {}, 'UFs'), h('dd', {}, chips(profile.states, 'todo o Brasil'))),
      h('div', {}, h('dt', {}, 'Valor'), h('dd', {}, range)),
      h('div', {}, h('dt', {}, 'Pontuação mínima'), h('dd', {}, String(profile.minimumScore))),
    ),
  );
}

async function matchesView(profileId, query) {
  const includeClosed = query.get('encerrados') === '1';
  const page = Math.max(1, Number.parseInt(query.get('pagina') ?? '1', 10) || 1);
  show(loading());
  let profiles;
  let result;
  try {
    profiles = await loadProfiles(true);
    const params = new URLSearchParams({
      limit: String(PAGE_SIZE),
      offset: String((page - 1) * PAGE_SIZE),
      includeClosed: String(includeClosed),
    });
    result = await call('GET', `/profiles/${encodeURIComponent(profileId)}/matches?${params}`);
  } catch (error) {
    const shown = handle(error, () => matchesView(profileId, query));
    if (shown) show(h('div', { class: 'layout' }, profiles ? sidebar(profiles, profileId) : h('div'), shown));
    return;
  }
  const profile = profiles.find((candidate) => candidate.id === profileId);
  if (!profile) {
    show(failure(new ApiError(404, { code: 'not_found' })));
    return;
  }
  document.title = `${profileTitle(profile)} · Radar PNCP`;

  const queryFor = (changes) => {
    const next = new URLSearchParams({ encerrados: includeClosed ? '1' : '0', pagina: String(page), ...changes });
    return `#/perfis/${profileId}?${next}`;
  };
  const closedToggle = h('input', {
    type: 'checkbox',
    id: 'closed',
    checked: includeClosed,
    onChange: (event) => go(queryFor({ encerrados: event.target.checked ? '1' : '0', pagina: '1' })),
  });
  const { total } = result.meta;
  const pages = Math.max(1, Math.ceil(total / PAGE_SIZE));

  const list =
    result.data.length === 0
      ? h(
          'div',
          { class: 'panel empty' },
          h('h2', {}, includeClosed ? 'Nenhuma oportunidade para este perfil' : 'Nenhuma oportunidade aberta por enquanto'),
          h(
            'p',
            {},
            'A pontuação roda a cada hora sobre as licitações abertas. Um perfil novo ou alterado aparece na próxima rodada. Se continuar vazio, experimente mais palavras-chave, mais UFs ou uma pontuação mínima menor.',
          ),
          h('a', { class: 'button', href: `#/perfis/${profileId}/editar` }, 'Ajustar o perfil'),
        )
      : h('ol', { class: 'matches' }, result.data.map((match) => matchItem(match, profile)));

  const provisional = result.data.filter((match) => match.provisional).length;

  show(
    h(
      'div',
      { class: 'layout' },
      sidebar(profiles, profileId),
      h(
        'section',
        { 'aria-labelledby': 'profile-heading' },
        h(
          'div',
          { class: 'page-head' },
          h(
            'div',
            {},
            h('h1', { id: 'profile-heading' }, profileTitle(profile)),
            h(
              'p',
              {},
              total === 1 ? '1 oportunidade' : `${total} oportunidades`,
              includeClosed ? ', incluindo encerradas' : ' com proposta aberta',
              provisional ? ` · ${provisional} com pontuação provisória` : '',
            ),
          ),
          h('a', { class: 'button', href: `#/perfis/${profileId}/editar` }, 'Editar perfil'),
        ),
        profileSummary(profile),
        h(
          'div',
          { class: 'toolbar' },
          h('label', { for: 'closed' }, closedToggle, 'Incluir encerradas'),
          h('span', { class: 'muted' }, 'Melhor pontuação primeiro'),
        ),
        list,
        pages > 1
          ? h(
              'nav',
              { class: 'pager', 'aria-label': 'Páginas' },
              page > 1 ? h('a', { class: 'button', href: queryFor({ pagina: String(page - 1) }) }, '← Anteriores') : h('span'),
              h('span', { class: 'muted' }, `Página ${page} de ${pages}`),
              page < pages ? h('a', { class: 'button', href: queryFor({ pagina: String(page + 1) }) }, 'Próximas →') : h('span'),
            )
          : null,
      ),
    ),
  );
}

// ---------------------------------------------------------------- company: profile form

async function profileForm(profileId) {
  const editing = Boolean(profileId);
  document.title = `${editing ? 'Editar perfil' : 'Novo perfil'} · Radar PNCP`;
  show(loading());
  let profiles;
  try {
    profiles = await loadProfiles(true);
  } catch (error) {
    const shown = handle(error, () => profileForm(profileId));
    if (shown) show(shown);
    return;
  }
  const existing = editing ? profiles.find((candidate) => candidate.id === profileId) : null;
  if (editing && !existing) {
    show(failure(new ApiError(404, { code: 'not_found' })));
    return;
  }
  const company = state.company;
  const initial = existing ?? {
    keywords: [],
    cnaes: company ? [company.primaryCnae] : [],
    states: company ? [company.state] : [],
    valueRange: null,
    minimumScore: 50,
  };

  const error = h('p', { class: 'form-error', role: 'alert' });
  const field = (id, label, control, hint) =>
    h(
      'div',
      { class: 'field' },
      h('label', { for: id }, label),
      control,
      hint ? h('span', { class: 'hint', id: `${id}-hint` }, hint) : null,
    );
  const keywords = h('textarea', { id: 'keywords', 'aria-describedby': 'keywords-hint', required: true }, initial.keywords.join('\n'));
  const cnaes = h('textarea', { id: 'cnaes', 'aria-describedby': 'cnaes-hint' }, initial.cnaes.join('\n'));
  const minimum = h('input', { id: 'minimum', type: 'text', inputmode: 'decimal', value: initial.valueRange?.minimum ?? '' });
  const maximum = h('input', { id: 'maximum', type: 'text', inputmode: 'decimal', value: initial.valueRange?.maximum ?? '' });
  const minimumScore = h('input', { id: 'minimumScore', type: 'number', min: '0', max: '100', step: '1', value: String(initial.minimumScore), 'aria-describedby': 'minimumScore-hint' });
  const stateBoxes = STATES.map((uf) => h('input', { type: 'checkbox', name: 'states', value: uf, checked: initial.states.includes(uf) }));
  const save = h('button', { type: 'submit', class: 'primary' }, editing ? 'Salvar alterações' : 'Criar perfil');

  const remove = editing
    ? h('button', {
        type: 'button',
        class: 'danger',
        onClick: async (event) => {
          const button = event.currentTarget;
          if (button.dataset.armed !== 'true') {
            button.dataset.armed = 'true';
            button.textContent = 'Confirmar exclusão';
            return;
          }
          busy(button, true);
          try {
            await call('DELETE', `/profiles/${encodeURIComponent(profileId)}`);
            state.profiles = null;
            announce('Perfil excluído, junto com as oportunidades dele.', 'ok', true);
            go('#/');
          } catch (failed) {
            if (failed.status === 401) {
              handle(failed);
              return;
            }
            error.textContent = failed.message;
            busy(button, false);
          }
        },
      }, 'Excluir perfil')
    : null;

  const form = h(
    'form',
    {
      class: 'panel panel-body',
      novalidate: true,
      onSubmit: async (event) => {
        event.preventDefault();
        error.textContent = '';
        let body;
        try {
          body = profileFromForm({
            keywords: keywords.value,
            cnaes: cnaes.value,
            states: stateBoxes.filter((box) => box.checked).map((box) => box.value).join(','),
            minimum: minimum.value,
            maximum: maximum.value,
            minimumScore: minimumScore.value,
          });
        } catch (invalid) {
          error.textContent = invalid.message;
          return;
        }
        busy(save, true);
        try {
          const saved = editing
            ? await call('PUT', `/profiles/${encodeURIComponent(profileId)}`, body)
            : await call('POST', '/profiles', body);
          state.profiles = null;
          announce(
            editing
              ? 'Perfil salvo. A pontuação nova vale a partir da próxima rodada, que roda a cada hora.'
              : 'Perfil criado. As oportunidades aparecem na próxima rodada de pontuação, que roda a cada hora.',
            'ok',
            true,
          );
          go(`#/perfis/${saved.id}`);
        } catch (failed) {
          if (failed.status === 401) {
            handle(failed);
            return;
          }
          error.textContent = failed.message;
        } finally {
          busy(save, false);
        }
      },
    },
    error,
    field('keywords', 'Palavras-chave', keywords, 'Uma por linha, ou separadas por vírgula. Até 50. Ex.: notebook, computador portátil.'),
    field('cnaes', 'CNAEs', cnaes, 'Uma por linha, no formato 6201-5/01. Ajudam a descartar o que a empresa não pode fornecer.'),
    h(
      'fieldset',
      {},
      h('legend', {}, 'UFs'),
      h('div', { class: 'states' }, stateBoxes.map((box) => h('label', {}, box, box.value))),
      h('span', { class: 'hint' }, 'Nenhuma marcada vale para todo o Brasil.'),
    ),
    h(
      'div',
      { class: 'row' },
      field('minimum', 'Valor mínimo (R$)', minimum),
      field('maximum', 'Valor máximo (R$)', maximum),
      field('minimumScore', 'Pontuação mínima', minimumScore, 'De 0 a 100. Abaixo dela, a oportunidade não aparece.'),
    ),
    h(
      'div',
      { class: 'actions' },
      save,
      h('a', { class: 'button', href: editing ? `#/perfis/${profileId}` : '#/' }, 'Cancelar'),
      remove,
    ),
  );

  show(
    h(
      'div',
      { class: 'layout' },
      sidebar(profiles, profileId),
      h(
        'section',
        {},
        h(
          'div',
          { class: 'page-head' },
          h(
            'div',
            {},
            h('h1', {}, editing ? 'Editar perfil' : 'Novo perfil'),
            h('p', {}, 'Descreva o que a empresa vende. Cada licitação aberta é pontuada contra isso de 0 a 100.'),
          ),
        ),
        form,
      ),
    ),
  );
}

// ---------------------------------------------------------------- operator

function keyReveal(title, key) {
  const copy = h(
    'button',
    {
      type: 'button',
      onClick: async () => {
        try {
          await navigator.clipboard.writeText(key);
          copy.textContent = 'Copiada';
        } catch {
          copy.textContent = 'Selecione e copie manualmente';
        }
      },
    },
    'Copiar chave',
  );
  return h(
    'div',
    // Not a live region: a screen reader would read the key aloud.
    { class: 'reveal' },
    h('p', {}, h('strong', {}, title), ' Ela não será mostrada de novo: entregue-a à empresa agora.'),
    h('code', {}, key),
    h(
      'div',
      { class: 'actions' },
      copy,
      h(
        'button',
        {
          type: 'button',
          onClick: () => {
            signIn('company', key);
            state.company = null;
            state.profiles = null;
            go('#/');
          },
        },
        'Abrir o console desta empresa',
      ),
    ),
  );
}

function operatorView() {
  document.title = 'Operador · Radar PNCP';
  const registerResult = h('div');
  const registerError = h('p', { class: 'form-error', role: 'alert' });
  const cnpj = h('input', { id: 'cnpj', type: 'text', autocomplete: 'off', required: true, 'aria-describedby': 'cnpj-hint' });
  const cnae = h('input', { id: 'cnae', type: 'text', autocomplete: 'off', required: true, 'aria-describedby': 'cnae-hint' });
  const uf = h('select', { id: 'uf', required: true }, h('option', { value: '' }, 'Escolha'), STATES.map((value) => h('option', { value }, value)));
  const register = h('button', { type: 'submit', class: 'primary' }, 'Cadastrar e emitir chave');

  const registerForm = h(
    'form',
    {
      class: 'panel panel-body',
      novalidate: true,
      onSubmit: async (event) => {
        event.preventDefault();
        registerError.textContent = '';
        registerResult.replaceChildren();
        if (!cnpj.value.trim() || !cnae.value.trim() || !uf.value) {
          registerError.textContent = 'Preencha CNPJ, CNAE principal e UF.';
          return;
        }
        busy(register, true);
        try {
          const created = await call('POST', '/admin/companies', {
            cnpj: cnpj.value.trim(),
            primaryCnae: cnae.value.trim(),
            state: uf.value,
          });
          registerForm.reset();
          registerResult.replaceChildren(
            h('p', { class: 'muted' }, `Empresa ${formatCnpj(created.cnpj)} cadastrada. Identificador: ${created.id}`),
            keyReveal('Chave de API emitida.', created.apiKey),
          );
        } catch (failed) {
          if (failed.status === 401) {
            handle(failed);
            return;
          }
          registerError.textContent = failed.message;
        } finally {
          busy(register, false);
        }
      },
    },
    h('h2', {}, 'Cadastrar empresa'),
    registerError,
    h('div', { class: 'field' }, h('label', { for: 'cnpj' }, 'CNPJ'), cnpj, h('span', { class: 'hint', id: 'cnpj-hint' }, 'Com ou sem máscara; numérico ou alfanumérico.')),
    h('div', { class: 'row' },
      h('div', { class: 'field' }, h('label', { for: 'cnae' }, 'CNAE principal'), cnae, h('span', { class: 'hint', id: 'cnae-hint' }, 'Ex.: 6201-5/01')),
      h('div', { class: 'field' }, h('label', { for: 'uf' }, 'UF'), uf),
    ),
    h('div', { class: 'actions' }, register),
    registerResult,
  );

  const rotateResult = h('div');
  const rotateError = h('p', { class: 'form-error', role: 'alert' });
  const companyId = h('input', { id: 'company-id', type: 'text', autocomplete: 'off', spellcheck: 'false', required: true });
  const rotate = h('button', { type: 'submit' }, 'Emitir nova chave');
  const rotateForm = h(
    'form',
    {
      class: 'panel panel-body',
      novalidate: true,
      onSubmit: async (event) => {
        event.preventDefault();
        rotateError.textContent = '';
        rotateResult.replaceChildren();
        const id = companyId.value.trim();
        if (!UUID.test(id)) {
          rotateError.textContent = 'Informe o identificador da empresa (UUID), mostrado no cadastro.';
          return;
        }
        busy(rotate, true);
        try {
          const issued = await call('POST', `/admin/companies/${encodeURIComponent(id)}/api-keys`);
          rotateResult.replaceChildren(keyReveal('Nova chave emitida; a anterior foi revogada.', issued.apiKey));
        } catch (failed) {
          if (failed.status === 401) {
            handle(failed);
            return;
          }
          rotateError.textContent = failed.message;
        } finally {
          busy(rotate, false);
        }
      },
    },
    h('h2', {}, 'Trocar a chave de uma empresa'),
    h('p', { class: 'muted' }, 'Para uma chave perdida ou vazada. A chave atual para de funcionar na hora.'),
    rotateError,
    h('div', { class: 'field' }, h('label', { for: 'company-id' }, 'Identificador da empresa'), companyId),
    h('div', { class: 'actions' }, rotate),
    rotateResult,
  );

  show(
    h(
      'section',
      {},
      h('div', { class: 'page-head' }, h('div', {}, h('h1', {}, 'Operação'), h('p', {}, 'Cadastre empresas e entregue as chaves de acesso.'))),
      h('div', { class: 'two-col' }, registerForm, rotateForm),
    ),
  );
}

// ---------------------------------------------------------------- notifications

async function notificationsView() {
  document.title = 'Notificações · Radar PNCP';
  show(loading());
  let profiles;
  let current;
  try {
    [profiles, current] = await Promise.all([loadProfiles(), call('GET', '/company/notifications')]);
  } catch (error) {
    const shown = handle(error, () => notificationsView());
    if (shown) show(shown);
    return;
  }

  const error = h('p', { class: 'form-error', role: 'alert' });
  const email = h('input', {
    id: 'email',
    type: 'email',
    autocomplete: 'email',
    maxlength: '254',
    value: current.email ?? '',
    'aria-describedby': 'email-hint',
  });
  const save = h('button', { type: 'submit', class: 'primary' }, 'Salvar');
  const stop = current.email
    ? h(
        'button',
        {
          type: 'button',
          class: 'danger',
          onClick: async () => {
            busy(stop, true);
            try {
              await call('PUT', '/company/notifications', { email: null });
              announce('Pronto. A empresa não recebe mais e-mails do Radar.', 'ok', true);
              go('#/notificacoes');
            } catch (failed) {
              if (failed.status === 401) {
                handle(failed);
                return;
              }
              error.textContent = failed.message;
            } finally {
              busy(stop, false);
            }
          },
        },
        'Parar de receber',
      )
    : null;

  const form = h(
    'form',
    {
      class: 'panel panel-body',
      novalidate: true,
      onSubmit: async (event) => {
        event.preventDefault();
        error.textContent = '';
        let address;
        try {
          address = emailFromForm(email.value);
        } catch (invalid) {
          error.textContent = invalid.message;
          return;
        }
        busy(save, true);
        try {
          const saved = await call('PUT', '/company/notifications', { email: address });
          announce(
            saved.email
              ? `Salvo. As novas oportunidades vão para ${saved.email} às 8h10, 13h10 e 18h10.`
              : 'Pronto. A empresa não recebe mais e-mails do Radar.',
            'ok',
            true,
          );
          go('#/notificacoes');
        } catch (failed) {
          if (failed.status === 401) {
            handle(failed);
            return;
          }
          error.textContent = failed.message;
        } finally {
          busy(save, false);
        }
      },
    },
    error,
    h(
      'div',
      { class: 'field' },
      h('label', { for: 'email' }, 'E-mail para avisos'),
      email,
      h(
        'span',
        { class: 'hint', id: 'email-hint' },
        'Um resumo com as oportunidades novas, no máximo três vezes por dia, só quando houver alguma. Deixe em branco para não receber.',
      ),
    ),
    h('div', { class: 'actions' }, save, stop),
  );

  show(
    h(
      'div',
      { class: 'layout' },
      sidebar(profiles, null),
      h(
        'section',
        {},
        h(
          'div',
          { class: 'page-head' },
          h(
            'div',
            {},
            h('h1', {}, 'Notificações'),
            h(
              'p',
              {},
              current.email
                ? `Os avisos vão para ${current.email}.`
                : 'A empresa ainda não recebe avisos por e-mail.',
            ),
          ),
        ),
        form,
      ),
    ),
  );
}

// ---------------------------------------------------------------- router

async function route() {
  const hash = location.hash.startsWith('#/') ? location.hash : '#/';
  const [path, search] = hash.slice(1).split('?');
  const query = new URLSearchParams(search ?? '');
  const parts = path.split('/').filter(Boolean);
  const current = session();

  if (!current || parts[0] === 'entrar') {
    if (current && parts[0] === 'entrar') {
      signOut();
    }
    await renderSession();
    signInView();
    return;
  }
  await renderSession();
  if (!session()) {
    return; // the session ended while loading the header
  }

  if (current.kind === 'operator') {
    if (parts[0] !== 'operador') {
      location.replace('#/operador');
      return;
    }
    operatorView();
    return;
  }

  if (parts[0] === 'operador') {
    location.replace('#/');
    return;
  }
  const id = parts[0] === 'perfis' && UUID.test(parts[1] ?? '') ? parts[1].toLowerCase() : null;
  if (parts[0] === 'notificacoes') {
    await notificationsView();
  } else if (parts[0] === 'perfis' && parts[1] === 'novo') {
    await profileForm(null);
  } else if (id && parts[2] === 'editar') {
    await profileForm(id);
  } else if (id) {
    await matchesView(id, query);
  } else {
    await companyHome();
  }
}

// The skip link moves focus without touching the hash, which belongs to the router.
document.querySelector('.skip').addEventListener('click', (event) => {
  event.preventDefault();
  main.focus();
});

window.addEventListener('hashchange', () => {
  // A confirmation survives the screen change it announces, and goes with the next one.
  if (statusLine.dataset.keep === 'true') {
    statusLine.dataset.keep = 'false';
  } else {
    clearAnnouncement();
  }
  route();
});

route();
