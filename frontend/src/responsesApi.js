import { ZETA_API_BASE } from './zetaPaths.js';

const base = `${ZETA_API_BASE}/files/responses`;
const unconfirmed = (message, result) => Object.assign(new Error(message), { outcomeUnknown: true, result });

async function request(url, options, expectedStatus) {
  let response;
  try {
    response = await fetch(url, options);
  } catch (failure) {
    if (failure.name === 'AbortError') throw failure;
    const error = new Error('Не удалось подключиться к Workspace API. Проверьте запуск backend.');
    error.outcomeUnknown = options.method !== 'GET';
    throw error;
  }
  if (response.ok && options.method === 'DELETE') {
    if (response.status !== 204) throw unconfirmed('Неверное подтверждение удаления Workspace API (HTTP ' + response.status + ').');
    return;
  }
  let body;
  try { body = await response.json(); }
  catch {
    const failure = new Error('Workspace API вернул некорректный ответ (HTTP ' + response.status + ').');
    failure.outcomeUnknown = options.method !== 'GET';
    throw failure;
  }
  if (!response.ok) {
    const detail = body?.error?.message
      ? (body.error.code ? body.error.code + ': ' : '') + body.error.message
      : 'Ошибка Workspace API: HTTP ' + response.status;
    const failure = new Error((body?.error?.code === 'ALREADY_EXISTS' ? 'Имя уже занято. ' : '') + detail);
    failure.status = response.status;
    failure.code = body?.error?.code;
    failure.result = body;
    throw failure;
  }
  if (expectedStatus && response.status !== expectedStatus) {
    throw Object.assign(new Error('Неверное подтверждение Workspace API (HTTP ' + response.status + ').'),
      { outcomeUnknown: options.method !== 'GET', result: body });
  }
  return body;
}

async function readTree(url, signal, scenarios = false) {
  const body = await request(url, { method: 'GET', cache: 'no-store', signal });
  const valid = (entries) => Array.isArray(entries) && entries.every((entry) =>
    entry && typeof entry.name === 'string' && entry.name && !/[/\\]/.test(entry.name)
    && !['.', '..'].includes(entry.name)
    && (entry.type === 'directory' ? (!scenarios || typeof entry.isScenario === 'boolean') && valid(entry.children)
      : entry.type === 'file' && entry.children === undefined));
  if (!valid(body?.entries)) throw new Error('Неверный формат дерева в ответе Workspace API.');
  return body.entries;
}

export function readResponseTree(signal) {
  return readTree(base, signal);
}

export function readScenarioTree(signal) {
  return readTree(`${ZETA_API_BASE}/files/scenarios`, signal, true);
}

async function readFile(url, path, signal, expectedStatus) {
  const body = await request(url + '/content?' + new URLSearchParams({ path }), {
    method: 'GET', cache: 'no-store', signal,
  }, expectedStatus);
  if (typeof body?.content !== 'string') throw new Error('Неверный формат содержимого в ответе Workspace API.');
  return body.content;
}

export function readResponseFile(path, signal) {
  return readFile(base, path, signal);
}

export function readScenarioFile(path, signal) {
  return readFile(`${ZETA_API_BASE}/files/scenarios`, path, signal, 200);
}

async function saveFile(url, path, content, signal, expectedStatus) {
  const body = await request(url + '/content', {
    method: 'PUT', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ path, content }), signal,
  }, expectedStatus);
  if (body?.saved !== true || typeof body?.mappingUpdated !== 'boolean' || (url === base && body.mappingUpdated)) {
    const failure = new Error('Неверный формат подтверждения сохранения Workspace API.');
    failure.result = body;
    failure.outcomeUnknown = true;
    throw failure;
  }
  return body;
}

export function saveResponseFile(path, content, signal) {
  return saveFile(base, path, content, signal);
}

export function saveScenarioFile(path, content, signal) {
  return saveFile(`${ZETA_API_BASE}/files/scenarios`, path, content, signal, 200);
}

export async function createResponseObject(path, type, signal) {
  const body = await request(base, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ path, type }), signal,
  });
  if (body?.path !== path || body?.type !== type) throw unconfirmed('Неверное подтверждение создания Workspace API.', body);
  return body;
}

export async function createScenarioObject(path, type, signal) {
  const body = await request(`${ZETA_API_BASE}/files/scenarios`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ path, type }), signal,
  }, 201);
  if (body?.path !== path || body?.type !== type) throw unconfirmed('Неверное подтверждение создания Workspace API.', body);
  return body;
}

export async function renameResponseObject(path, newName, signal) {
  const body = await request(base, {
    method: 'PATCH', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ path, newName }), signal,
  });
  const expected = path.includes('/') ? path.slice(0, path.lastIndexOf('/') + 1) + newName : newName;
  if (body?.path !== expected) throw unconfirmed('Неверное подтверждение переименования Workspace API.', body);
  return body.path;
}

export async function renameScenarioObject(path, newName, signal) {
  const body = await request(`${ZETA_API_BASE}/files/scenarios`, {
    method: 'PATCH', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ path, newName }), signal,
  }, 200);
  const expected = path.includes('/') ? path.slice(0, path.lastIndexOf('/') + 1) + newName : newName;
  if (body?.path !== expected) throw unconfirmed('Неверное подтверждение переименования Workspace API.', body);
  return body.path;
}

export async function deleteResponseObject(path, signal) {
  await request(base + '?' + new URLSearchParams({ path }), { method: 'DELETE', signal });
}

export async function deleteScenarioObject(path, signal) {
  await request(`${ZETA_API_BASE}/files/scenarios?` + new URLSearchParams({ path }), { method: 'DELETE', signal });
}

// Only these two server fields drive lifecycle UI; the runtime UUID index is not frontend state.
export function parseScenarioState(body) {
  if (!body || !(body.activeScenario === null || typeof body.activeScenario === 'string' && body.activeScenario.length > 0)
      || typeof body.cleanupRequired !== 'boolean') throw new Error('Неверный формат состояния сценария backend.');
  return { activeScenario: body.activeScenario, cleanupRequired: body.cleanupRequired };
}

export async function readScenarioState(signal) {
  return parseScenarioState(await request(`${ZETA_API_BASE}/scenarios`, { method: 'GET', cache: 'no-store', signal }, 200));
}

export async function activateScenario(path, signal) {
  return parseScenarioState(await request(`${ZETA_API_BASE}/scenarios/activate`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ path }), signal,
  }, 200));
}

export async function stopScenario(signal) {
  return parseScenarioState(await request(`${ZETA_API_BASE}/scenarios/stop`, { method: 'POST', signal }, 200));
}
