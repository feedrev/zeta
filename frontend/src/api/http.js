export const API_BASE = '/__zeta/api';

export async function requestJson(path, { method = 'GET', query, body, signal, expectedStatus = 200 } = {}) {
  const params = new URLSearchParams(query).toString();
  const url = API_BASE + path + (params ? '?' + params : '');
  const options = { method, signal };
  if (body !== undefined) {
    options.headers = { 'Content-Type': 'application/json' };
    options.body = JSON.stringify(body);
  }

  let response;
  let result;
  try {
    response = await fetch(url, options);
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
