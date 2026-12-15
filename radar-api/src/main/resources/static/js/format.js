// Pure functions for the web console: no DOM, no network, so they run under node --test as well.
// Every user-facing string is Brazilian Portuguese; see docs/adr/0021-a-web-console-served-by-radar-api.md.

// numeroControlePNCP is "<cnpj>-<esfera>-<sequencial>/<ano>" (docs/samples/contratacoes-proposta.json).
const CONTROL_NUMBER = /^(\d{14})-\d+-(\d{1,6})\/(\d{4})$/;

/** The notice's page on the PNCP portal, or null when the control number has another shape. */
export function pncpNoticeUrl(controlNumber) {
  const parts = CONTROL_NUMBER.exec(controlNumber ?? '');
  if (!parts) {
    return null;
  }
  const [, cnpj, sequence, year] = parts;
  return `https://pncp.gov.br/app/editais/${cnpj}/${year}/${Number(sequence)}`;
}

const BRL = new Intl.NumberFormat('pt-BR', { style: 'currency', currency: 'BRL' });

/** An estimated value in reais. PNCP leaves it out when the buyer keeps it confidential. */
export function formatMoney(value) {
  if (value === null || value === undefined || value === '') {
    return 'sigiloso';
  }
  return BRL.format(Number(value));
}

const HOUR = 3_600_000;
const DAY = 24 * HOUR;

/** Time left to send a proposal; the last three days are urgent. */
export function deadline(closesAt, now = new Date()) {
  const left = new Date(closesAt).getTime() - now.getTime();
  if (left <= 0) {
    return { label: 'encerrado', urgency: 'closed' };
  }
  if (left < DAY) {
    return { label: `fecha em ${Math.max(1, Math.floor(left / HOUR))} h`, urgency: 'soon' };
  }
  const days = Math.floor(left / DAY);
  return {
    label: `fecha em ${days} ${days === 1 ? 'dia' : 'dias'}`,
    urgency: days < 3 ? 'soon' : 'later',
  };
}

/** Splits a hand-typed list on commas and line breaks: trimmed, no blanks, no repeats. */
export function parseList(text) {
  const seen = new Set();
  const items = [];
  for (const raw of (text ?? '').split(/[,\n]/)) {
    const item = raw.trim();
    const key = item.toLowerCase();
    if (item && !seen.has(key)) {
      seen.add(key);
      items.push(item);
    }
  }
  return items;
}

const RULES = {
  KEYWORD: 'Palavras-chave',
  SEGMENT: 'Segmento',
  ESTIMATED_VALUE: 'Valor estimado',
  STATE: 'UF',
  PROPOSAL_DEADLINE: 'Prazo',
};

const OUTCOMES = {
  CONTRIBUTED: 'pontuou',
  SILENT: 'não pontuou',
  UNAVAILABLE: 'sem dado',
  PENDING: 'aguardando classificação',
};

/** A rule's name for people. A rule this console does not know yet shows as the API names it. */
export function ruleLabel(rule) {
  return RULES[rule] ?? rule;
}

export function outcomeLabel(outcome) {
  return OUTCOMES[outcome] ?? outcome;
}

function amount(text, field) {
  const trimmed = (text ?? '').trim();
  if (!trimmed) {
    return null;
  }
  const value = Number(trimmed.replace(',', '.'));
  if (!Number.isFinite(value) || value < 0) {
    throw new Error(`O ${field} precisa ser um valor em reais, zero ou mais.`);
  }
  return trimmed.replace(',', '.');
}

/**
 * The body POST and PUT /profiles expect, from the form's raw strings. Refuses here what the API
 * would refuse anyway, so the message is in Portuguese; the API stays the authority.
 */
export function profileFromForm(form) {
  const keywords = parseList(form.keywords);
  if (keywords.length === 0) {
    throw new Error('Informe pelo menos uma palavra-chave.');
  }
  const score = Number(form.minimumScore);
  if (!Number.isInteger(score) || score < 0 || score > 100 || `${form.minimumScore}`.trim() === '') {
    throw new Error('A pontuação mínima precisa ser um número inteiro entre 0 e 100.');
  }
  const minimum = amount(form.minimum, 'valor mínimo');
  const maximum = amount(form.maximum, 'valor máximo');
  if ((minimum === null) !== (maximum === null)) {
    throw new Error('Para filtrar por valor, informe ambos: o mínimo e o máximo.');
  }
  if (minimum !== null && Number(minimum) > Number(maximum)) {
    throw new Error('O valor mínimo não pode ser maior que o máximo.');
  }
  return {
    keywords,
    cnaes: parseList(form.cnaes),
    states: parseList(form.states).map((state) => state.toUpperCase()),
    valueRange: minimum === null && maximum === null ? null : { minimum, maximum },
    minimumScore: score,
  };
}

/** A sentence for an API problem (RFC 9457, with a stable code), or for no answer at all. */
export function problemMessage(status, problem) {
  const code = problem?.code;
  if (status === 0) {
    return 'Não foi possível conectar ao servidor. Verifique a conexão e tente novamente.';
  }
  switch (code) {
    case 'unauthorized':
      return 'Acesso inválido ou expirado. Entre novamente.';
    case 'bad_credentials':
      return 'Os dados de acesso não conferem. Verifique e tente de novo.';
    case 'too_many_attempts':
      return 'Muitas tentativas seguidas. Aguarde até 15 minutos e tente de novo.';
    case 'email_taken':
      return 'Esse e-mail já tem uma conta. Entre com ele ou use outro.';
    case 'cnpj_taken':
      return 'Esse CNPJ já está cadastrado. Se a empresa é sua, entre com a conta dela ou peça uma chave a quem opera o Radar.';
    case 'sign_up_closed':
      return 'O cadastro está fechado neste servidor. Fale com quem opera o Radar.';
    case 'not_found':
      return 'Não encontrado. Pode ter sido excluído.';
    case 'limit_reached':
      return 'Limite atingido: uma empresa pode ter no máximo 20 perfis.';
    case 'conflict':
      return 'Já existe uma empresa com esse CNPJ.';
    case 'too_large':
      return 'O pedido é grande demais.';
    case 'invalid_request':
      return `Pedido recusado: ${problem.detail ?? 'dados inválidos'}.`;
    default:
      return 'Algo deu errado no servidor. Tente novamente em instantes.';
  }
}

/** high from 20 points above the profile's minimum, medium from the minimum, low below it. */
export function scoreBand(score, minimumScore) {
  if (score >= Math.min(100, minimumScore + 20)) {
    return 'high';
  }
  return score >= minimumScore ? 'medium' : 'low';
}

/** A CNPJ with its mask. Since IN RFB 2.229/2024 the first twelve characters may be letters. */
export function formatCnpj(cnpj) {
  const parts = /^([0-9A-Z]{2})([0-9A-Z]{3})([0-9A-Z]{3})([0-9A-Z]{4})(\d{2})$/.exec(cnpj ?? '');
  return parts ? `${parts[1]}.${parts[2]}.${parts[3]}/${parts[4]}-${parts[5]}` : (cnpj ?? '');
}

/** A profile has no name of its own: it is called by its first three keywords. */
export function profileTitle(profile) {
  const keywords = profile.keywords ?? [];
  const shown = keywords.slice(0, 3).join(', ');
  return keywords.length > 3 ? `${shown} +${keywords.length - 3}` : shown;
}

// The same shape the API checks (EmailAddress): one @, something on each side, a dot in the
// domain, no blanks. Checked here only to answer in Portuguese before the round trip.
const EMAIL = /^[^@\s]+@[^@\s.]+(\.[^@\s.]+)+$/;

/** The notification address typed in the console: trimmed, null when blank (no emails). */
export function emailFromForm(value) {
  const typed = (value ?? '').trim();
  if (typed === '') {
    return null;
  }
  if (typed.length > 254 || !EMAIL.test(typed)) {
    throw new Error('Informe um e-mail válido, como compras@empresa.com.br.');
  }
  return typed;
}

const PASSWORD_MIN = 8;
const PASSWORD_MAX = 128;

/**
 * An email and a password, as typed. Only a new password is held to the rules: an existing one is
 * right or wrong, and the server says which.
 */
export function credentialsFromForm({ email, password }, isNew = false) {
  const address = emailFromForm(email);
  if (!address) {
    throw new Error('Informe o e-mail.');
  }
  if (!password) {
    throw new Error('Informe a senha.');
  }
  if (isNew && password.length < PASSWORD_MIN) {
    throw new Error(`A senha precisa ter pelo menos ${PASSWORD_MIN} caracteres.`);
  }
  if (isNew && password.length > PASSWORD_MAX) {
    throw new Error(`A senha pode ter no máximo ${PASSWORD_MAX} caracteres.`);
  }
  return { email: address, password };
}

/** What identifies a company when it signs up. Checked for presence and length; the API decides. */
export function companyFromForm({ cnpj, primaryCnae, state }) {
  const company = {
    cnpj: (cnpj ?? '').trim(),
    primaryCnae: (primaryCnae ?? '').trim(),
    state: state ?? '',
  };
  if (company.cnpj.replace(/[^0-9a-z]/gi, '').length !== 14) {
    throw new Error('Informe o CNPJ completo, com 14 caracteres.');
  }
  if (company.primaryCnae.replace(/\D/g, '').length < 2) {
    throw new Error('Informe o CNAE principal, como 6201-5/01.');
  }
  if (!company.state) {
    throw new Error('Escolha a UF da empresa.');
  }
  return company;
}
