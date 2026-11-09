import assert from 'node:assert/strict';
import test from 'node:test';
import { readScenarioState, activateScenario, stopScenario, parseScenarioState, saveScenarioFile, readScenarioFile, deleteScenarioObject, renameScenarioObject, createScenarioObject, readScenarioTree, readResponseTree, readResponseFile, saveResponseFile, createResponseObject, renameResponseObject, deleteResponseObject } from '../src/responsesApi.js';

test('responses API uses only same-origin GET requests and encodes paths once', async (t) => {
  const calls = [];
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    calls.push({ url, options });
    return { ok: true, status: 200, json: async () => url.includes('/content?') ? { content: 'text' } : { entries: [] } };
  });
  const controller = new AbortController();
  await readResponseTree(controller.signal);
  await readResponseFile('folder/a+b & x.xml', controller.signal);
  assert.equal(calls[0].url, '/__zeta/api/files/responses');
  assert.equal(new URL(calls[1].url, 'http://localhost').searchParams.get('path'), 'folder/a+b & x.xml');
  for (const { url, options } of calls) {
    assert.ok(url.startsWith('/__zeta/api/files/responses'));
    assert.equal(options.method, 'GET');
    assert.equal(options.cache, 'no-store');
    assert.equal(options.signal, controller.signal);
  }
});

test('text is returned without changing Unicode, BOM or line endings', async (t) => {
  const content = '\ufeff<reply>Привет</reply>\r\n';
  t.mock.method(globalThis, 'fetch', async () => ({ ok: true, status: 200, json: async () => ({ content }) }));
  assert.equal(await readResponseFile('reply.xml'), content);
});

test('API error codes and messages are surfaced to the caller', async (t) => {
  t.mock.method(globalThis, 'fetch', async () => ({ ok: false, status: 413,
    json: async () => ({ error: { code: 'FILE_TOO_LARGE', message: 'Size limit exceeded' } }) }));
  await assert.rejects(readResponseFile('large.txt'), /FILE_TOO_LARGE: Size limit exceeded/);
});

test('network, invalid JSON and malformed success payloads are errors', async (t) => {
  const fetch = t.mock.method(globalThis, 'fetch');
  fetch.mock.mockImplementation(async () => { throw new TypeError('Offline'); });
  await assert.rejects(readResponseTree(), /Workspace API/);
  fetch.mock.mockImplementation(async () => ({ ok: true, status: 200, json: async () => { throw new SyntaxError(); } }));
  await assert.rejects(readResponseFile('a.txt'), /HTTP 200/);
  for (const body of [null, {}, { entries: [{ name: '../escape', type: 'file' }] }, { entries: [{ name: 'file', type: 'unknown' }] }, { entries: [{ name: 'dir', type: 'directory' }] },
    { entries: [{ name: 'dir', type: 'directory', children: [{ name: '../bad', type: 'file' }] }] }]) {
    fetch.mock.mockImplementation(async () => ({ ok: true, status: 200, json: async () => body }));
    await assert.rejects(readResponseTree(), /Workspace API/);
  }
  fetch.mock.mockImplementation(async () => ({ ok: true, status: 200, json: async () => ({ content: null }) }));
  await assert.rejects(readResponseFile('a.txt'), /Workspace API/);
});

test('request cancellation is preserved for component cleanup', async (t) => {
  const aborted = new DOMException('Cancelled', 'AbortError');
  t.mock.method(globalThis, 'fetch', async () => { throw aborted; });
  await assert.rejects(readResponseFile('a.txt'), (error) => error === aborted);
});

test('PUT sends the literal path and exact text in a JSON body', async (t) => {
  const controller = new AbortController();
  const content = '\ufeff<reply>\u041f\u0440\u0438\u0432\u0435\u0442</reply>\r\n';
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    assert.equal(url, '/__zeta/api/files/responses/content');
    assert.equal(options.method, 'PUT');
    assert.equal(options.headers['Content-Type'], 'application/json');
    assert.equal(options.signal, controller.signal);
    assert.deepEqual(JSON.parse(options.body), { path: 'folder/a+b %2e%2e.xml', content });
    return { ok: true, status: 200, json: async () => ({ saved: true, mappingUpdated: false }) };
  });
  await saveResponseFile('folder/a+b %2e%2e.xml', content, controller.signal);
});

test('PUT errors retain HTTP status and reject invalid success confirmations', async (t) => {
  const fetch = t.mock.method(globalThis, 'fetch', async () => ({ ok: false, status: 404,
    json: async () => ({ error: { code: 'NOT_FOUND', message: 'File missing' } }) }));
  await assert.rejects(saveResponseFile('missing', 'draft'), (error) => error.status === 404 && error.code === 'NOT_FOUND');
  for (const body of [null, {}, { saved: false, mappingUpdated: false }, { saved: true }, { saved: true, mappingUpdated: true }]) {
    fetch.mock.mockImplementation(async () => ({ ok: true, status: 200, json: async () => body }));
    await assert.rejects(saveResponseFile('a.txt', 'draft'), /Workspace API/);
  }
});

test('PUT preserves cancellation and reports network and malformed JSON errors', async (t) => {
  const fetch = t.mock.method(globalThis, 'fetch', async () => { throw new DOMException('Cancelled', 'AbortError'); });
  await assert.rejects(saveResponseFile('a.txt', ''), { name: 'AbortError' });
  fetch.mock.mockImplementation(async () => { throw new TypeError('Offline'); });
  await assert.rejects(saveResponseFile('a.txt', ''), /Workspace API/);
  fetch.mock.mockImplementation(async () => ({ ok: true, status: 200, json: async () => { throw new SyntaxError(); } }));
  await assert.rejects(saveResponseFile('a.txt', ''), /HTTP 200/);
});

test('complete metadata tree is validated recursively without file-content requests', async (t) => {
  const entries = [{ name: 'folder', type: 'directory', isScenario: false, children: [
    { name: 'deep', type: 'directory', children: [{ name: 'a.xml', type: 'file' }] },
    { name: 'empty', type: 'directory', children: [] },
  ] }];
  let calls = 0;
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    calls++;
    assert.equal(url, '/__zeta/api/files/responses');
    assert.equal(options.method, 'GET');
    return { ok: true, status: 200, json: async () => ({ entries }) };
  });
  assert.deepEqual(await readResponseTree(), entries);
  assert.equal(calls, 1);
});

test('POST/PATCH use literal JSON paths and DELETE uses a once-encoded query with empty 204', async (t) => {
  const calls = [];
  const controller = new AbortController();
  const path = 'folder/a+b %2e%2e.xml';
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    calls.push({ url, options });
    if (options.method === 'DELETE') return { ok: true, status: 204, json: () => { throw new Error('204 has no JSON'); } };
    const input = JSON.parse(options.body);
    return { ok: true, status: options.method === 'POST' ? 201 : 200,
      json: async () => options.method === 'POST' ? input : { path: 'folder/new.xml' } };
  });
  await createResponseObject(path, 'file', controller.signal);
  await renameResponseObject(path, 'new.xml', controller.signal);
  await deleteResponseObject(path, controller.signal);
  assert.deepEqual(JSON.parse(calls[0].options.body), { path, type: 'file' });
  assert.deepEqual(JSON.parse(calls[1].options.body), { path, newName: 'new.xml' });
  assert.equal(new URL(calls[2].url, 'http://localhost').searchParams.get('path'), path);
  assert.equal(calls[2].options.body, undefined);
  for (const { options } of calls) assert.equal(options.signal, controller.signal);
});

test('structural errors include backend status/code and success confirmations are checked', async (t) => {
  const fetch = t.mock.method(globalThis, 'fetch', async () => ({ ok: false, status: 409,
    json: async () => ({ error: { code: 'ALREADY_EXISTS', message: 'Name already exists' } }) }));
  for (const operation of [() => createResponseObject('a', 'file'), () => renameResponseObject('a', 'b'), () => deleteResponseObject('a')]) {
    await assert.rejects(operation(), (failure) => failure.status === 409 && failure.code === 'ALREADY_EXISTS');
  }
  fetch.mock.mockImplementation(async () => ({ ok: true, status: 200, json: async () => ({ path: 'wrong', type: 'directory' }) }));
  await assert.rejects(createResponseObject('a', 'file'), /Workspace API/);
  await assert.rejects(renameResponseObject('a', 'b'), /Workspace API/);
  await assert.rejects(deleteResponseObject('a'), /HTTP 200/);
});

test('structural operations preserve cancellation and report network failures', async (t) => {
  const fetch = t.mock.method(globalThis, 'fetch', async () => { throw new DOMException('Cancelled', 'AbortError'); });
  for (const operation of [() => createResponseObject('a', 'directory'), () => renameResponseObject('a', 'b'), () => deleteResponseObject('a')]) {
    await assert.rejects(operation(), { name: 'AbortError' });
  }
  fetch.mock.mockImplementation(async () => { throw new TypeError('Offline'); });
  await assert.rejects(deleteResponseObject('a'), /Workspace API/);
});


test('scenario metadata GET uses the existing API errors and preserves backend scenario flags', async (t) => {
  const entries = [{ name: 'custom', type: 'directory', isScenario: true, children: [] },
    { name: 'group', type: 'directory', isScenario: false, children: [
      { name: 'mappings', type: 'directory', isScenario: false, children: [{ name: 'aux.txt', type: 'file' }] },
    ] }];
  const signal = new AbortController().signal;
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    assert.equal(url, '/__zeta/api/files/scenarios');
    assert.deepEqual(options, { method: 'GET', cache: 'no-store', signal });
    return { ok: true, status: 200, json: async () => ({ entries }) };
  });
  assert.deepEqual(await readScenarioTree(signal), entries);
});

test('scenario tree requires a boolean flag for every directory and rejects unsafe metadata', async (t) => {
  const fetch = t.mock.method(globalThis, 'fetch');
  for (const entry of [
    { name: 'folder', type: 'directory', children: [] },
    { name: 'folder', type: 'directory', isScenario: 'true', children: [] },
    { name: 'folder', type: 'directory', isScenario: true, children: [{ name: 'nested', type: 'directory', children: [] }] },
    { name: '../escape', type: 'file' }, { name: 'folder', type: 'directory', isScenario: false },
  ]) {
    fetch.mock.mockImplementation(async () => ({ ok: true, status: 200, json: async () => ({ entries: [entry] }) }));
    await assert.rejects(readScenarioTree(), /Неверный формат дерева/);
  }
});

test('scenario GET surfaces backend and network failures and preserves AbortError', async (t) => {
  const fetch = t.mock.method(globalThis, 'fetch', async () => ({ ok: false, status: 403,
    json: async () => ({ error: { code: 'FORBIDDEN_PATH', message: 'Link rejected' } }) }));
  await assert.rejects(readScenarioTree(), (failure) => failure.code === 'FORBIDDEN_PATH' && failure.status === 403);
  fetch.mock.mockImplementation(async () => { throw new TypeError('Offline'); });
  await assert.rejects(readScenarioTree(), /Не удалось подключиться/);
  const aborted = new DOMException('Cancelled', 'AbortError');
  fetch.mock.mockImplementation(async () => { throw aborted; });
  await assert.rejects(readScenarioTree(), (failure) => failure === aborted);
});


test('scenario POST sends literal paths and all three types and requires the 201 confirmation', async (t) => {
  const controller = new AbortController();
  const fetch = t.mock.method(globalThis, 'fetch', async (url, options) => {
    assert.equal(url, '/__zeta/api/files/scenarios');
    assert.equal(options.method, 'POST');
    assert.equal(options.signal, controller.signal);
    assert.equal(options.headers['Content-Type'], 'application/json');
    return { ok: true, status: 201, json: async () => JSON.parse(options.body) };
  });
  for (const type of ['directory', 'scenario', 'file']) {
    const path = 'group/name + %2e%2e';
    assert.deepEqual(await createScenarioObject(path, type, controller.signal), { path, type });
  }
  for (const body of [null, {}, { path: 'other', type: 'file' }, { path: 'note', type: 'scenario' }]) {
    fetch.mock.mockImplementation(async () => ({ ok: true, status: 201, json: async () => body }));
    await assert.rejects(createScenarioObject('note', 'file'), /подтверждение/);
  }
  fetch.mock.mockImplementation(async () => ({ ok: true, status: 200, json: async () => ({ path: 'note', type: 'file' }) }));
  await assert.rejects(createScenarioObject('note', 'file'), /HTTP 200/);
});

test('scenario POST preserves 400 and 409 errors, network failures and cancellation', async (t) => {
  const fetch = t.mock.method(globalThis, 'fetch');
  for (const [status, code] of [[400, 'INVALID_PATH'], [409, 'ALREADY_EXISTS']]) {
    fetch.mock.mockImplementation(async () => ({ ok: false, status, json: async () => ({ error: { code, message: 'Rejected' } }) }));
    await assert.rejects(createScenarioObject('note', 'file'), (error) => error.status === status && error.code === code);
  }
  fetch.mock.mockImplementation(async () => { throw new TypeError('Offline'); });
  await assert.rejects(createScenarioObject('note', 'file'), /Не удалось подключиться/);
  const aborted = new DOMException('Cancelled', 'AbortError');
  fetch.mock.mockImplementation(async () => { throw aborted; });
  await assert.rejects(createScenarioObject('note', 'file'), (error) => error === aborted);
});


test('scenario PATCH sends literal path and name and checks the 200 updated path confirmation', async (t) => {
  const signal = new AbortController().signal;
  const fetch = t.mock.method(globalThis, 'fetch', async (url, options) => {
    assert.equal(url, '/__zeta/api/files/scenarios');
    assert.equal(options.method, 'PATCH');
    assert.equal(options.signal, signal);
    assert.deepEqual(JSON.parse(options.body), { path: 'group/old + %2e%2e', newName: 'new & name.xml' });
    return { ok: true, status: 200, json: async () => ({ path: 'group/new & name.xml' }) };
  });
  assert.equal(await renameScenarioObject('group/old + %2e%2e', 'new & name.xml', signal), 'group/new & name.xml');
  for (const [status, body] of [[201, { path: 'new' }], [200, {}], [200, { path: 'other/new' }]]) {
    fetch.mock.mockImplementation(async () => ({ ok: true, status, json: async () => body }));
    await assert.rejects(renameScenarioObject('old', 'new'), /подтверждение/);
  }
});

test('scenario PATCH preserves API errors and cancellation', async (t) => {
  const fetch = t.mock.method(globalThis, 'fetch');
  for (const [status, code] of [[400, 'INVALID_PATH'], [409, 'ALREADY_EXISTS']]) {
    fetch.mock.mockImplementation(async () => ({ ok: false, status, json: async () => ({ error: { code, message: 'Rejected' } }) }));
    await assert.rejects(renameScenarioObject('old', 'new'), (failure) => failure.status === status && failure.code === code);
  }
  const aborted = new DOMException('Cancelled', 'AbortError');
  fetch.mock.mockImplementation(async () => { throw aborted; });
  await assert.rejects(renameScenarioObject('old', 'new'), (failure) => failure === aborted);
});


test('scenario DELETE encodes only the path query and accepts bodyless 204 with cancellation signal', async (t) => {
  const controller = new AbortController();
  const path = 'группа/a+b & %2f.xml';
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    const parsed = new URL(url, 'http://localhost');
    assert.equal(parsed.pathname, '/__zeta/api/files/scenarios');
    assert.deepEqual([...parsed.searchParams], [['path', path]]);
    assert.deepEqual(options, { method: 'DELETE', signal: controller.signal });
    return { ok: true, status: 204, json: async () => { throw new Error('204 must not be parsed'); } };
  });
  assert.equal(await deleteScenarioObject(path, controller.signal), undefined);
});

test('scenario DELETE rejects incorrect success, preserves 400/403/404/500 and handles network and abort errors', async (t) => {
  const fetch = t.mock.method(globalThis, 'fetch');
  for (const status of [200, 201, 202]) {
    fetch.mock.mockImplementation(async () => ({ ok: true, status }));
    await assert.rejects(deleteScenarioObject('folder'), /подтверждение удаления/);
  }
  for (const [status, code] of [[400, 'INVALID_PATH'], [403, 'ACCESS_DENIED'], [404, 'NOT_FOUND'], [500, 'IO_ERROR']]) {
    fetch.mock.mockImplementation(async () => ({ ok: false, status, json: async () => ({ error: { code, message: 'Rejected' } }) }));
    await assert.rejects(deleteScenarioObject('folder'), (error) => error.status === status && error.code === code);
  }
  fetch.mock.mockImplementation(async () => { throw new TypeError('offline'); });
  await assert.rejects(deleteScenarioObject('folder'), /Workspace API/);
  fetch.mock.mockImplementation(async () => { throw new DOMException('Cancelled', 'AbortError'); });
  await assert.rejects(deleteScenarioObject('folder'), { name: 'AbortError' });
});


test('scenario content GET shares text decoding, encodes the path once and preserves exact Unicode/BOM/line endings', async (t) => {
  const path = 'группа/a+b & %2f.xml';
  const controller = new AbortController();
  const fetch = t.mock.method(globalThis, 'fetch');
  for (const content of ['', '{"text":"Привет"}', '\ufeff<r>世界</r>\r\n', 'text\rnext\n']) {
    fetch.mock.mockImplementation(async (url, options) => {
      const parsed = new URL(url, 'http://localhost');
      assert.equal(parsed.pathname, '/__zeta/api/files/scenarios/content');
      assert.deepEqual([...parsed.searchParams], [['path', path]]);
      assert.deepEqual(options, { method: 'GET', cache: 'no-store', signal: controller.signal });
      return { ok: true, status: 200, json: async () => ({ content }) };
    });
    assert.equal(await readScenarioFile(path, controller.signal), content);
  }
});

test('scenario content GET checks 200 and string payload, surfaces errors and preserves cancellation', async (t) => {
  const fetch = t.mock.method(globalThis, 'fetch');
  for (const body of [null, {}, { content: null }, { content: 42 }]) {
    fetch.mock.mockImplementation(async () => ({ ok: true, status: 200, json: async () => body }));
    await assert.rejects(readScenarioFile('file'), /формат содержимого/);
  }
  fetch.mock.mockImplementation(async () => ({ ok: true, status: 201, json: async () => ({ content: '' }) }));
  await assert.rejects(readScenarioFile('file'), /подтверждение/);
  for (const status of [403, 404, 413, 500]) {
    fetch.mock.mockImplementation(async () => ({ ok: false, status, json: async () => ({ error: { code: 'READ_FAILED', message: 'Rejected' } }) }));
    await assert.rejects(readScenarioFile('file'), (error) => error.status === status && error.code === 'READ_FAILED');
  }
  fetch.mock.mockImplementation(async () => ({ ok: true, status: 200, json: async () => { throw new SyntaxError(); } }));
  await assert.rejects(readScenarioFile('file'), /некорректный ответ/);
  fetch.mock.mockImplementation(async () => { throw new TypeError('Offline'); });
  await assert.rejects(readScenarioFile('file'), /Workspace API/);
  fetch.mock.mockImplementation(async () => { throw new DOMException('Cancelled', 'AbortError'); });
  await assert.rejects(readScenarioFile('file'), { name: 'AbortError' });
});


test('scenario PUT accepts both mappingUpdated values and requires saved true with HTTP 200', async (t) => {
  const path = 'группа/a+b %2e.json';
  const content = '\ufeff{invalid JSON\r\n';
  const controller = new AbortController();
  const fetch = t.mock.method(globalThis, 'fetch', async (url, options) => {
    assert.equal(url, '/__zeta/api/files/scenarios/content');
    assert.equal(options.method, 'PUT');
    assert.equal(options.signal, controller.signal);
    assert.equal(options.headers['Content-Type'], 'application/json');
    assert.deepEqual(JSON.parse(options.body), { path, content });
    return { ok: true, status: 200, json: async () => ({ saved: true, mappingUpdated: false }) };
  });
  await saveScenarioFile(path, content, controller.signal);
  fetch.mock.mockImplementation(async () => ({ ok: true, status: 200, json: async () => ({ saved: true, mappingUpdated: true }) }));
  assert.deepEqual(await saveScenarioFile(path, content), { saved: true, mappingUpdated: true });
  for (const body of [null, {}, { saved: false, mappingUpdated: false }, { saved: true }]) {
    fetch.mock.mockImplementation(async () => ({ ok: true, status: 200, json: async () => body }));
    await assert.rejects(saveScenarioFile(path, ''), /подтверждения сохранения/);
  }
  fetch.mock.mockImplementation(async () => ({ ok: true, status: 201, json: async () => ({ saved: true, mappingUpdated: false }) }));
  await assert.rejects(saveScenarioFile(path, ''), /подтверждение/);
});

test('scenario PUT exposes backend failures, malformed responses, network errors and abort', async (t) => {
  const fetch = t.mock.method(globalThis, 'fetch');
  for (const status of [400, 403, 404, 413, 415, 500]) {
    fetch.mock.mockImplementation(async () => ({ ok: false, status, json: async () => ({ error: { code: 'SAVE_FAILED', message: 'Rejected' } }) }));
    await assert.rejects(saveScenarioFile('file', 'draft'), (error) => error.status === status && error.code === 'SAVE_FAILED');
  }
  fetch.mock.mockImplementation(async () => ({ ok: true, status: 200, json: async () => { throw new SyntaxError(); } }));
  await assert.rejects(saveScenarioFile('file', 'draft'), /некорректный ответ/);
  fetch.mock.mockImplementation(async () => { throw new TypeError('offline'); });
  await assert.rejects(saveScenarioFile('file', 'draft'), /Workspace API/);
  fetch.mock.mockImplementation(async () => { throw new DOMException('Cancelled', 'AbortError'); });
  await assert.rejects(saveScenarioFile('file', 'draft'), { name: 'AbortError' });
});


test('lifecycle uses existing same-origin endpoints and bodyless stop, returning only server state', async (t) => {
  const calls = [];
  const state = { activeScenario: 'группа/scenario', cleanupRequired: false, installedMappings: [], scenarios: [] };
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    calls.push({ url, options }); return { ok: true, status: 200, json: async () => state };
  });
  const signal = new AbortController().signal;
  assert.deepEqual(await readScenarioState(signal), parseScenarioState(state));
  await activateScenario('группа/scenario', signal); await stopScenario(signal);
  assert.deepEqual(calls.map(({ url }) => url), ['/__zeta/api/scenarios', '/__zeta/api/scenarios/activate', '/__zeta/api/scenarios/stop']);
  assert.equal(calls[0].options.cache, 'no-store');
  assert.deepEqual(JSON.parse(calls[1].options.body), { path: 'группа/scenario' });
  assert.equal(calls[2].options.body, undefined);
  assert.ok(calls.every(({ options }) => options.signal === signal));
});

test('lifecycle validates state and propagates errors, cleanupRequired and cancellation', async (t) => {
  const fetch = t.mock.method(globalThis, 'fetch');
  for (const state of [null, {}, { activeScenario: null }, { activeScenario: 1, cleanupRequired: true }, { activeScenario: '', cleanupRequired: false }]) {
    fetch.mock.mockImplementation(async () => ({ ok: true, status: 200, json: async () => state }));
    await assert.rejects(readScenarioState(), /состояния/);
  }
  const result = { error: { code: 'CLEANUP_FAILED', message: 'Reset failed' }, state: { activeScenario: null, cleanupRequired: true } };
  fetch.mock.mockImplementation(async () => ({ ok: false, status: 500, json: async () => result }));
  await assert.rejects(stopScenario(), (error) => error.result === result && error.code === 'CLEANUP_FAILED');
  fetch.mock.mockImplementation(async () => { throw new DOMException('Cancelled', 'AbortError'); });
  await assert.rejects(readScenarioState(), { name: 'AbortError' });
});

test('file errors preserve complete partial results and 409 is a name conflict only for ALREADY_EXISTS', async (t) => {
  const result = { saved: true, renamed: true, deleted: false, deletionStarted: true, path: 's/mappings/a.json',
    state: { activeScenario: null, cleanupRequired: true }, error: { code: 'MAPPING_ID_CHANGE', message: 'UUID cannot change' } };
  const fetch = t.mock.method(globalThis, 'fetch', async () => ({ ok: false, status: 409, json: async () => result }));
  await assert.rejects(saveScenarioFile(result.path, '{}'), (error) => {
    assert.equal(error.result, result); assert.equal(error.status, 409); assert.doesNotMatch(error.message, /Имя уже занято/); return true;
  });
  fetch.mock.mockImplementation(async () => ({ ok: false, status: 409, json: async () => ({ error: { code: 'ALREADY_EXISTS', message: 'Exists' } }) }));
  await assert.rejects(createScenarioObject('taken', 'file'), /Имя уже занято/);
});

test('a lost mutation response is explicitly unknown and never automatically retried', async (t) => {
  let count = 0;
  t.mock.method(globalThis, 'fetch', async () => { count++; throw new TypeError('Connection lost'); });
  await assert.rejects(renameScenarioObject('old', 'new'), (error) => error.outcomeUnknown === true);
  assert.equal(count, 1);
});
