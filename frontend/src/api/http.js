export const API_BASE = '/__zeta/api';

export async function readDocument(path, query, mediaType, signal) {
  const url = API_BASE + path + '?' + new URLSearchParams(query);
  let response;
  try {
    response = await fetch(url, { signal });
    const type = response.headers.get('Content-Type')?.split(';')[0].trim().toLowerCase();
    if (response.status === 200 && type === mediaType) return response;
    const result = type === 'application/json' ? await response.json() : null;
    throw new Error(result?.error?.message || 'Неожиданный ответ API Zeta (HTTP ' + response.status + ').');
  } catch (error) {
    if (response || signal.aborted) throw error;
    throw new Error('Нет связи с API Zeta.', { cause: error });
  }
}

export async function requestJson(path, { method = 'GET', query, body, text, bytes, signal, expectedStatus = 200 } = {}) {
  const params = new URLSearchParams(query).toString();
  const url = API_BASE + path + (params ? '?' + params : '');
  const options = { method, signal };
  if (bytes !== undefined) {
    options.headers = { 'Content-Type': 'application/octet-stream' };
    options.body = bytes;
  } else if (text !== undefined) {
    options.headers = { 'Content-Type': 'text/plain; charset=utf-8' };
    options.body = text;
  } else if (body !== undefined) {
    options.headers = { 'Content-Type': 'application/json' };
    options.body = JSON.stringify(body);
  }

  let response;
  let result;
  try {
    response = await fetch(url, options);
    if (expectedStatus === 204 && response.status === 204) return;
    if (response.headers.get('Content-Type')?.split(';')[0].trim().toLowerCase() === 'application/json') {
      result = await response.json();
    }
  } catch (cause) {
    if (cause.name === 'AbortError' && method === 'GET') throw cause;
    const message = response ? 'Не удалось прочитать ответ API Zeta.' : 'Нет связи с API Zeta.';
    throw Object.assign(new Error(message, { cause }), {
      status: response?.status, outcomeUnknown: method !== 'GET',
    });
  }

  if (response.status === expectedStatus && result && !result.error) return result;

  // A failed Runtime update can accompany a confirmed Catalog change.
  const detail = result?.error;
  const message = detail?.message || `Неожиданный ответ API Zeta (HTTP ${response.status}).`;
  const failure = new Error(message);
  failure.status = response.status;
  failure.code = detail?.code;
  failure.phase = detail?.phase;
  failure.result = result;
  failure.outcomeUnknown = method !== 'GET' && (
    result?.changed === null || result?.saved === null ||
    (!Object.hasOwn(result ?? {}, 'changed') && !Object.hasOwn(result ?? {}, 'saved')
      && (!detail || response.status >= 500))
  );
  throw failure;
}
