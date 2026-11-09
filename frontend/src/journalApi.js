import { ZETA_API_BASE } from './zetaPaths.js';

const base = `${ZETA_API_BASE}/requests`;

function query(filter, unmatched) {
  const params = new URLSearchParams(filter ? { scenario: filter } : { noScenario: 'true' });
  if (unmatched) params.set('unmatched', 'true');
  return params;
}

async function request(url, options) {
  const response = await fetch(url, { cache: 'no-store', ...options });
  if (response.ok && options.method === 'DELETE') {
    if (response.status !== 204) throw new Error('Неверное подтверждение очистки журнала. Обновите список.');
    return;
  }
  let body;
  try { body = await response.json(); }
  catch { throw new Error('Журнал вернул некорректный ответ (HTTP ' + response.status + ').'); }
  if (!response.ok) throw Object.assign(new Error(body?.error?.message || 'Ошибка журнала: HTTP ' + response.status), { status: response.status });
  if (response.status !== 200) throw new Error('Неожиданный ответ журнала: HTTP ' + response.status);
  return body;
}

export async function readJournal(filter, unmatched, offset, signal) {
  const params = query(filter, unmatched);
  params.set('limit', '25');
  params.set('offset', String(offset));
  const body = await request(base + '?' + params, { method: 'GET', signal });
  if (!Array.isArray(body?.requests) || !body.requests.every(row =>
    row && typeof row.id === 'string' && typeof row.timestamp === 'string'
    && typeof row.method === 'string' && typeof row.url === 'string' && typeof row.matched === 'boolean')
      || typeof body.hasMore !== 'boolean' || !Number.isInteger(body.total)
      || !Array.isArray(body.scenarios) || !body.scenarios.every(path => typeof path === 'string')) {
    throw new Error('Неверный формат списка журнала.');
  }
  return body;
}

export async function readJournalDetail(id, signal) {
  const body = await request(base + '/' + encodeURIComponent(id), { method: 'GET', signal });
  if (body?.id !== id || !body.request || !body.response || typeof body.matched !== 'boolean')
    throw new Error('Неверный формат подробностей журнала.');
  return body;
}

export function clearJournal(filter, signal) {
  return request(base + '?' + query(filter), { method: 'DELETE', signal });
}
