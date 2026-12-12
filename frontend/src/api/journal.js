import { requestJson } from './http.js';

function isSummary(row) {
  return typeof row?.id === 'string' && typeof row.timestamp === 'string' &&
    typeof row.method === 'string' && typeof row.url === 'string' &&
    typeof row.matched === 'boolean' && (row.status === null || Number.isInteger(row.status));
}

export async function readJournal(match, offset, signal) {
  const page = await requestJson('/requests', { query: { match, limit: 25, offset }, signal });
  if (!Array.isArray(page.requests) || !page.requests.every(isSummary) ||
      !Number.isInteger(page.limit) || page.limit < 1 || page.offset !== offset ||
      !Number.isInteger(page.total) || typeof page.hasMore !== 'boolean') {
    throw new Error('Некорректная страница HTTP-журнала.');
  }
  return page;
}

export async function readJournalDetail(id, signal) {
  const data = await requestJson('/requests/' + encodeURIComponent(id), { signal });
  if (!isSummary(data) || data.id !== id || !data.request || !data.response ||
      typeof data.sourceAvailable !== 'boolean') {
    throw new Error('Некорректные данные HTTP-запроса.');
  }
  return data;
}

export function clearJournal() {
  return requestJson('/requests', { method: 'DELETE', expectedStatus: 204 });
}
