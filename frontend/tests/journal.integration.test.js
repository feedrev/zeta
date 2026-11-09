import assert from 'node:assert/strict';
import test from 'node:test';
import { randomUUID } from 'node:crypto';
import { JSDOM } from 'jsdom';

const target = process.env.ZETA_LIVE_TARGET;
test('real WireMock journal passes through Vite into App and the existing editor', { skip: !target }, async () => {
  const originalFetch = globalThis.fetch;
  const api = '/__zeta/api';
  const native = process.env.ZETA_LIVE_API || 'http://127.0.0.1:8081';
  const name = '__journal_check_' + randomUUID().replaceAll('-', '');
  const a = name + '/a', b = name + '/b', url = '/check/' + name;
  const file = a + '/mappings/rule.json';
  const responseFile = name + '.xml';
  const call = async (method, path, body, expected = 200) => {
    const response = await originalFetch(new URL(api + path, target), {
      method, headers: { 'Content-Type': 'application/json', Origin: new URL(target).origin }, body: body === undefined ? undefined : JSON.stringify(body),
    });
    assert.equal(response.status, expected, method + ' ' + path + ': ' + await response.clone().text());
    return expected === 204 ? null : response.json();
  };
  const assertXmlBody = (body, expected) => {
    const xml = new JSDOM(body, { contentType: 'application/xml' });
    try {
      assert.equal(xml.window.document.documentElement.outerHTML, expected);
    } finally {
      xml.window.close();
    }
  };
  let root, dom;
  const initial = await call('GET', '/scenarios');
  try {
    await call('POST', '/files/scenarios', { path: name, type: 'directory' }, 201);
    for (const scenario of [a, b]) {
      await call('POST', '/files/scenarios', { path: scenario, type: 'scenario' }, 201);
      await call('POST', '/files/scenarios', { path: scenario + '/mappings/rule.json', type: 'file' }, 201);
      await call('PUT', '/files/scenarios/content', { path: scenario + '/mappings/rule.json', content: JSON.stringify({
        request: { method: 'POST', urlPath: url },
        response: scenario === a ? { status: 202, headers: { 'Content-Type': 'text/xml' }, bodyFileName: responseFile, transformers: ['response-template'] }
          : { status: 201, body: '<other/>' },
      }) });
    }
    await call('POST', '/files/responses', { path: responseFile, type: 'file' }, 201);
    await call('PUT', '/files/responses/content', { path: responseFile, content: '<reply>{{request.query.name}}</reply>' });
    await call('POST', '/scenarios/activate', { path: a });
    const initialResponse = await originalFetch(native + url + '?name=Alice', { method: 'POST', body: '<Envelope/>', headers: { 'Content-Type': 'application/soap+xml' } });
    assert.equal(initialResponse.status, 202, await initialResponse.clone().text()); assert.equal(await initialResponse.text(), '<reply>Alice</reply>');
    await originalFetch(native + url + '/missing', { method: 'POST', body: 'unmatched' });
    const first = await call('GET', '/requests?' + new URLSearchParams({ scenario: a }));
    assert.equal(first.total, 2);
    assert.equal(first.requests[0].request, undefined);
    await call('POST', '/scenarios/activate', { path: b });
    assert.equal((await call('GET', '/requests?' + new URLSearchParams({ scenario: a }))).total, 0);
    assert.equal((await call('GET', '/requests?' + new URLSearchParams({ scenario: b }))).total, 0);
    for (const row of first.requests) {
      assert.equal((await call('GET', '/requests/' + row.id, undefined, 404)).error.code, 'NOT_FOUND');
    }
    const otherResponse = await originalFetch(native + url, { method: 'POST' });
    assert.equal(otherResponse.status, 201); assert.equal(await otherResponse.text(), '<other/>');
    const other = await call('GET', '/requests?' + new URLSearchParams({ scenario: b }));
    assert.equal(other.total, 1);
    await call('POST', '/scenarios/activate', { path: a });
    assert.equal((await call('GET', '/requests?' + new URLSearchParams({ scenario: b }))).total, 0);
    assert.equal((await call('GET', '/requests/' + other.requests[0].id, undefined, 404)).error.code, 'NOT_FOUND');

    // Fresh entries from the final activation drive all subsequent React checks.
    const response = await originalFetch(native + url + '?name=Alice', { method: 'POST', body: '<Envelope/>', headers: { 'Content-Type': 'application/soap+xml' } });
    assert.equal(response.status, 202); assert.equal(await response.text(), '<reply>Alice</reply>');
    assert.equal((await originalFetch(native + url + '/missing', { method: 'POST', body: 'unmatched' })).status, 404);
    const fresh = await call('GET', '/requests?' + new URLSearchParams({ scenario: a }));
    assert.equal(fresh.total, 2);
    assert.equal(fresh.requests.filter(row => row.matched).length, 1);
    const id = fresh.requests.find(row => row.matched).id;
    assert.ok(first.requests.every(row => row.id !== id));
    await call('POST', '/scenarios/stop');
    const stopped = await call('GET', '/requests?' + new URLSearchParams({ scenario: a }));
    assert.deepEqual(stopped.requests.map(row => row.id).sort(), fresh.requests.map(row => row.id).sort());
    assert.equal((await originalFetch(native + url + '/stopped', { method: 'POST' })).status, 404);
    const history = await call('GET', '/requests/' + id);
    assertXmlBody(history.request.body, '<Envelope/>');
    assertXmlBody(history.response.body, '<reply>Alice</reply>');
    assert.equal(history.mapping.file.path, file);

    dom = new JSDOM('<div id="root"></div>', { url: target, pretendToBeVisual: true });
    const { window } = dom;
    for (const key of ['window', 'document', 'navigator', 'HTMLElement', 'Element', 'Node', 'SVGElement', 'MutationObserver', 'Window', 'DOMRect', 'Image']) {
      Object.defineProperty(globalThis, key, { configurable: true, value: key === 'window' ? window : window[key] });
    }
    globalThis.getComputedStyle = window.getComputedStyle.bind(window);
    globalThis.requestAnimationFrame = window.requestAnimationFrame.bind(window);
    globalThis.cancelAnimationFrame = window.cancelAnimationFrame.bind(window);
    globalThis.IS_REACT_ACT_ENVIRONMENT = true;
    window.matchMedia = () => ({ matches: false, addEventListener() {}, removeEventListener() {} });
    window.HTMLElement.prototype.getBoundingClientRect = () => new window.DOMRect(0, 0, 1360, 760);
    window.HTMLElement.prototype.scrollTo = () => {};
    window.Range.prototype.getClientRects = () => [];
    window.Range.prototype.getBoundingClientRect = () => new window.DOMRect(0, 0, 0, 0);
    globalThis.ResizeObserver = window.ResizeObserver = class {
      constructor(callback) { this.callback = callback; this.targets = new Set(); }
      observe(target) {
        this.targets.add(target);
        queueMicrotask(() => { if (this.targets.has(target)) this.callback([{ target, contentRect: target.getBoundingClientRect(),
          borderBoxSize: [{ inlineSize: 1360, blockSize: 760 }], contentBoxSize: [{ inlineSize: 1360, blockSize: 760 }] }]); });
      }
      unobserve(target) { this.targets.delete(target); } disconnect() { this.targets.clear(); }
    };
    globalThis.fetch = (url, options) => originalFetch(new URL(url, target), {
      ...options, headers: { ...options?.headers, Origin: new URL(target).origin },
    });
    const React = await import('react');
    const { createRoot } = await import('react-dom/client');
    const { EditorView } = await import('@codemirror/view');
    const { default: App } = await import('../src/App.jsx');
    const document = window.document;
    const act = async fn => React.act(async () => { await fn?.(); await new Promise(done => setTimeout(done, 40)); });
    const until = async predicate => {
      for (let i = 0; i < 100 && !predicate(); i++) await act();
      assert.ok(predicate(), 'live React state reached');
    };
    root = createRoot(document.getElementById('root'));
    await act(() => root.render(React.createElement(App)));
    await until(() => document.querySelector('option[value="' + a + '"]'));
    await act(() => {
      const select = document.querySelector('[aria-label="Сценарий журнала"]');
      select.value = a; select.dispatchEvent(new window.Event('change', { bubbles: true }));
    });
    await until(() => document.querySelector('[data-request-id="' + id + '"]'));
    await act(() => document.querySelector('[data-request-id="' + id + '"]').click());
    await until(() => document.querySelector('.request-json .cm-content'));
    const viewer = () => EditorView.findFromDOM(document.querySelector('.request-json .cm-content'));
    assert.equal(JSON.parse(viewer().state.doc.toString()).body, history.request.body);
    await act(() => document.getElementById('journal-tab-response').click());
    assert.equal(JSON.parse(viewer().state.doc.toString()).body, history.response.body);
    await act(() => [...document.querySelectorAll('button')].find(button => button.textContent === 'Только тело').click());
    assert.equal(viewer().state.doc.toString(), history.response.body);
    await act(() => document.getElementById('journal-tab-mapping').click());
    assert.equal(JSON.parse(viewer().state.doc.toString()).response.bodyFileName, responseFile);
    await act(() => [...document.querySelectorAll('button')].find(button => button.textContent === 'Открыть исходный файл').click());
    await until(() => document.querySelector('[aria-label="Редактор scenarios"] .editor-path')?.title === 'scenarios/' + file);
    await until(() => document.querySelector('[aria-label="Редактор scenarios"] .cm-content')?.textContent.includes(responseFile));

    await call('PATCH', '/files/scenarios', { path: file, newName: 'moved.json' });
    await act(() => document.querySelector('.close-details').click());
    await act(() => document.querySelector('[data-request-id="' + id + '"]').click());
    await until(() => document.querySelector('.journal-detail-tools')?.textContent.includes('Исходный файл недоступен'));
    assert.match(viewer().state.doc.toString(), /bodyFileName/);
    const beforeClear = await call('GET', '/requests?' + new URLSearchParams({ scenario: a }));
    assert.deepEqual(beforeClear.requests.map(row => row.id).sort(), fresh.requests.map(row => row.id).sort());
    const noScenarioBefore = await call('GET', '/requests?noScenario=true');
    assert.ok(noScenarioBefore.requests.some(row => row.url === url + '/stopped'));
    await call('DELETE', '/requests?' + new URLSearchParams({ scenario: a }), undefined, 204);
    assert.equal((await call('GET', '/requests?' + new URLSearchParams({ scenario: a }))).total, 0);
    assert.equal((await call('GET', '/requests/' + id, undefined, 404)).error.code, 'NOT_FOUND');
    const noScenarioAfter = await call('GET', '/requests?noScenario=true');
    assert.equal(noScenarioAfter.total, noScenarioBefore.total);
    assert.deepEqual(noScenarioAfter.requests.map(row => row.id).sort(), noScenarioBefore.requests.map(row => row.id).sort());
    console.log('LIVE: activation clears history and IDs; stop and file rename preserve fresh matched/unmatched entries; templated bodyFileName, no-scenario, Vite proxy, React request/response/XML, editor, missing file and selective clear verified');
  } finally {
    if (root) {
      const React = await import('react');
      await React.act(async () => root.unmount());
    }
    globalThis.fetch = originalFetch;
    dom?.window.close();
    await call('POST', '/scenarios/stop');
    await call('DELETE', '/requests?' + new URLSearchParams({ scenario: a }), undefined, 204);
    await call('DELETE', '/requests?' + new URLSearchParams({ scenario: b }), undefined, 204);
    const none = await call('GET', '/requests?noScenario=true&limit=100');
    for (const row of none.requests.filter(row => row.url.startsWith(url))) {
      const result = await originalFetch(native + '/__admin/requests/' + row.id, { method: 'DELETE' });
      assert.equal(result.status, 200);
    }
    await call('DELETE', '/files/scenarios?' + new URLSearchParams({ path: name }), undefined, 204);
    await call('DELETE', '/files/responses?' + new URLSearchParams({ path: responseFile }), undefined, 204);
    if (initial.activeScenario) await call('POST', '/scenarios/activate', { path: initial.activeScenario });
  }
});
