import assert from 'node:assert/strict';
import test from 'node:test';
import { JSDOM } from 'jsdom';

test('native journal UI loads only the selected history and protects async results', async t => {
  const dom = new JSDOM('<div id="root"></div>', { url: 'http://localhost', pretendToBeVisual: true });
  const { window } = dom;
  for (const name of ['window', 'document', 'navigator', 'HTMLElement', 'Element', 'Node', 'SVGElement', 'MutationObserver', 'Window', 'DOMRect']) {
    Object.defineProperty(globalThis, name, { value: name === 'window' ? window : window[name], configurable: true });
  }
  globalThis.getComputedStyle = window.getComputedStyle.bind(window);
  globalThis.requestAnimationFrame = window.requestAnimationFrame.bind(window);
  globalThis.cancelAnimationFrame = window.cancelAnimationFrame.bind(window);
  globalThis.IS_REACT_ACT_ENVIRONMENT = true;
  window.matchMedia = () => ({ matches: false, addEventListener() {}, removeEventListener() {} });
  window.HTMLElement.prototype.getBoundingClientRect = () => new window.DOMRect(0, 0, 600, 400);
  window.Range.prototype.getClientRects = () => [];
  window.Range.prototype.getBoundingClientRect = () => new window.DOMRect(0, 0, 0, 0);
  window.HTMLElement.prototype.scrollTo = () => {};
  globalThis.ResizeObserver = window.ResizeObserver = class {
    observe() {} unobserve() {} disconnect() {}
  };
  window.confirm = () => true;
  const React = await import('react');
  const { createRoot } = await import('react-dom/client');
  const { EditorView } = await import('@codemirror/view');
  const { default: HttpJournal } = await import('../src/HttpJournal.jsx');
  const oldFetch = globalThis.fetch;
  const document = window.document;
  const calls = [];
  let handler;
  let root;
  const row = (id, url = '/' + id) => ({ id, timestamp: '2026-10-21T12:00:00Z', method: 'POST', url, status: 200, matched: true });
  const page = (id = 'one', extra = {}) => ({ requests: [row(id)], total: 1, hasMore: false, scenarios: ['a', 'b', 'deleted/scenario'], ...extra });
  const detail = (id, extra = {}) => ({ ...row(id), request: { method: 'POST', url: '/' + id, headers: { 'Content-Type': ['text/xml'] }, body: '<Envelope>' + id + '</Envelope>' },
    response: { status: 200, headers: {}, body: 'plain response ' + id },
    mapping: { id: 'mapping-' + id, definition: { response: { status: 200 } }, file: { path: 'a/mappings/rule.json', available: true } }, ...extra });
  const ok = data => ({ ok: true, status: 200, json: async () => data });
  const fail = (status, message) => ({ ok: false, status, json: async () => ({ error: { code: 'TEST', message } }) });
  const gate = () => { let resolve; const promise = new Promise(done => { resolve = done; }); return { resolve, promise }; };
  const settle = () => new Promise(resolve => setTimeout(resolve, 25));
  const act = async fn => React.act(async () => { await fn?.(); await settle(); });
  const mount = async props => {
    if (root) await act(() => root.unmount());
    root = createRoot(document.getElementById('root'));
    await act(() => root.render(React.createElement(HttpJournal, { scenario: 'a', scenarios: ['a', 'b'], ...props })));
  };
  const button = text => [...document.querySelectorAll('button')].find(item => item.textContent.includes(text) || item.getAttribute('aria-label') === text);
  const click = async element => { assert.ok(element, 'button or row exists'); await act(() => element.click()); };
  const select = async value => act(() => {
    const select = document.querySelector('select');
    select.value = value; select.dispatchEvent(new window.Event('change', { bubbles: true }));
  });
  const view = () => EditorView.findFromDOM(document.querySelector('.request-json .cm-content'));
  globalThis.fetch = async (url, options) => {
    const call = { url: new URL(url, 'http://localhost'), options };
    calls.push(call);
    return handler(call);
  };
  try {
    await t.test('list uses server pagination; full XML and text load only on selection', async () => {
      calls.length = 0;
      handler = ({ url }) => ok(url.pathname.endsWith('/one') ? detail('one') : page());
      await mount();
      assert.equal(calls.length, 1);
      assert.equal(calls[0].url.searchParams.get('scenario'), 'a');
      assert.equal(calls[0].url.searchParams.get('limit'), '25');
      assert.equal(calls[0].url.searchParams.get('offset'), '0');
      assert.equal(document.querySelector('.request-details'), null);
      await click(document.querySelector('[data-request-id="one"]'));
      assert.equal(calls.length, 2);
      assert.equal(JSON.parse(view().state.doc.toString()).body, '<Envelope>one</Envelope>');
      await click(button('Только тело'));
      assert.equal(view().state.doc.toString(), '<Envelope>one</Envelope>');
      assert.equal(view().state.readOnly, true);
      await click(document.getElementById('journal-tab-response'));
      assert.equal(view().state.doc.toString(), 'plain response one');
      await click(document.getElementById('journal-tab-mapping'));
      assert.equal(JSON.parse(view().state.doc.toString()).response.status, 200);
    });

    await t.test('aborted and late list responses cannot overwrite another scenario', async () => {
      const slow = gate();
      handler = ({ url }) => url.searchParams.get('scenario') === 'a' ? slow.promise : ok(page('b'));
      calls.length = 0;
      await mount();
      assert.match(document.body.textContent, /Загрузка журнала/);
      const first = calls[0];
      await select('b');
      assert.equal(first.options.signal.aborted, true);
      assert.ok(document.querySelector('[data-request-id="b"]'));
      await act(() => slow.resolve(ok(page('stale'))));
      assert.equal(document.querySelector('[data-request-id="stale"]'), null);
      assert.ok(document.querySelector('[data-request-id="b"]'));
    });

    await t.test('changing history immediately hides previous records and keeps historical paths available', async () => {
      const slow = gate();
      handler = ({ url }) => url.searchParams.get('scenario') === 'b' ? slow.promise : ok(page());
      await mount();
      assert.ok(document.querySelector('option[value="deleted/scenario"]'));
      await select('b');
      assert.equal(document.querySelector('[data-request-id="one"]'), null);
      assert.match(document.body.textContent, /Загрузка журнала/);
      await act(() => slow.resolve(ok(page('new'))));
      await select('deleted/scenario');
      assert.equal(calls.at(-1).url.searchParams.get('scenario'), 'deleted/scenario');
    });

    await t.test('tree scenario changes fetch its history; unchanged selection does not refetch', async () => {
      handler = () => ok(page());
      await mount(); calls.length = 0;
      await act(() => root.render(React.createElement(HttpJournal, { scenario: 'b', scenarios: ['a', 'b'] })));
      assert.equal(calls.at(-1).url.searchParams.get('scenario'), 'b');
      calls.length = 0;
      await act(() => root.render(React.createElement(HttpJournal, { scenario: 'b', scenarios: ['a', 'b'] })));
      assert.equal(calls.length, 0);
    });

    await t.test('details abort independently and ignore late results', async () => {
      const slow = gate();
      handler = ({ url }) => url.pathname.endsWith('/one') ? slow.promise
        : url.pathname.endsWith('/two') ? ok(detail('two')) : ok(page('one', { requests: [row('one'), row('two')], total: 2 }));
      await mount();
      await click(document.querySelector('[data-request-id="one"]'));
      const first = calls.at(-1);
      await click(document.querySelector('[data-request-id="two"]'));
      assert.equal(first.options.signal.aborted, true);
      assert.equal(JSON.parse(view().state.doc.toString()).url, '/two');
      await act(() => slow.resolve(ok(detail('one'))));
      assert.equal(JSON.parse(view().state.doc.toString()).url, '/two');
    });

    await t.test('next and previous page use offset; manual refresh returns to first page', async () => {
      calls.length = 0;
      handler = ({ url }) => ok(page(url.searchParams.get('offset') === '25' ? 'second' : 'first', { total: 26, hasMore: url.searchParams.get('offset') !== '25' }));
      await mount(); await click(button('Далее'));
      assert.equal(calls.at(-1).url.searchParams.get('offset'), '25');
      assert.ok(document.querySelector('[data-request-id="second"]'));
      await click(button('Назад'));
      assert.equal(calls.at(-1).url.searchParams.get('offset'), '0');
      await click(button('Далее')); await click(button('Обновить журнал'));
      assert.equal(calls.at(-1).url.searchParams.get('offset'), '0');
    });

    await t.test('list and detail failures expose retries and 404 explains eviction', async () => {
      handler = () => fail(500, 'Offline');
      await mount(); assert.match(document.body.textContent, /Offline/);
      handler = ({ url }) => url.pathname.endsWith('/one') ? fail(404, 'Gone') : ok(page());
      await click(button('Повторить загрузку журнала'));
      await click(document.querySelector('[data-request-id="one"]'));
      assert.match(document.body.textContent, /удалена или вытеснена/);
      handler = ({ url }) => ok(url.pathname.endsWith('/one') ? detail('one') : page());
      await click(button('Повторить загрузку записи'));
      assert.equal(JSON.parse(view().state.doc.toString()).url, '/one');
    });

    await t.test('no-scenario selection and clear stay scoped while unmatched controls and count remain hidden', async () => {
      calls.length = 0;
      handler = ({ options }) => options.method === 'DELETE' ? { ok: true, status: 204 } : ok(page('missing', { requests: [{ ...row('missing'), matched: false }] }));
      await mount();
      await select('');
      assert.equal(calls.at(-1).url.searchParams.get('noScenario'), 'true');
      assert.equal(document.querySelector('.journal-actions input'), null);
      assert.equal(document.querySelector('.journal-heading .count'), null);
      assert.equal(calls.at(-1).url.searchParams.has('unmatched'), false);
      assert.match(document.body.textContent, /Нет совпадения/);
      await click(button('Очистить'));
      const deleted = calls.find(call => call.options.method === 'DELETE');
      assert.equal(deleted.url.searchParams.get('noScenario'), 'true');
      assert.equal(deleted.url.searchParams.has('unmatched'), false);
      assert.equal(deleted.url.searchParams.has('scenario'), false);
      await select('b'); await click(button('Очистить'));
      assert.equal(calls.filter(call => call.options.method === 'DELETE').at(-1).url.searchParams.get('scenario'), 'b');
    });

    await t.test('API unmatched filtering stays supported but the journal UI never enables it', async () => {
      handler = () => ok(page());
      await mount();
      const { readJournal } = await import('../src/journalApi.js');
      await readJournal('a', true, 0);
      assert.equal(calls.at(-1).url.searchParams.get('unmatched'), 'true');
      await click(button('Обновить журнал'));
      assert.equal(calls.at(-1).url.searchParams.has('unmatched'), false);
      await select('b');
      assert.equal(calls.at(-1).url.searchParams.has('unmatched'), false);
      assert.equal(document.querySelector('.journal-actions input'), null);
    });

    await t.test('clear failure stays local, and cancellation sends no mutation', async () => {
      handler = ({ options }) => options.method === 'DELETE' ? fail(500, 'Clear failed') : ok(page());
      await mount(); calls.length = 0;
      window.confirm = () => false;
      await click(button('Очистить'));
      assert.equal(calls.length, 0);
      window.confirm = () => true;
      await click(button('Очистить'));
      assert.match(document.body.textContent, /Clear failed/);
      await click(button('Обновить журнал'));
      assert.ok(document.querySelector('[data-request-id="one"]'));
    });

    await t.test('opening source delegates to editor; unavailable files retain historical mapping', async () => {
      let opened;
      handler = ({ url }) => ok(url.pathname.endsWith('/one') ? detail('one') : page());
      await mount({ onOpenMapping: async path => { opened = path; } });
      await click(document.querySelector('[data-request-id="one"]'));
      await click(document.getElementById('journal-tab-mapping'));
      await click(button('Открыть исходный файл'));
      assert.equal(opened, 'a/mappings/rule.json');
      await mount({ onOpenMapping: async () => { throw new Error('NOT_FOUND'); } });
      await click(document.querySelector('[data-request-id="one"]'));
      await click(document.getElementById('journal-tab-mapping'));
      await click(button('Открыть исходный файл'));
      assert.match(document.body.textContent, /Сохранённый mapping остаётся/);
      handler = ({ url }) => ok(url.pathname.endsWith('/one') ? detail('one', {
        mapping: { id: 'old', definition: { response: { body: 'historical' } }, file: { path: 'gone.json', available: false } },
      }) : page());
      await mount();
      await click(document.querySelector('[data-request-id="one"]'));
      await click(document.getElementById('journal-tab-mapping'));
      assert.equal(button('Открыть исходный файл'), undefined);
      assert.match(view().state.doc.toString(), /historical/);
      assert.match(document.body.textContent, /Исходный файл недоступен/);
    });

    await t.test('invalid list payload and unexpected clear confirmation are rejected', async () => {
      const { readJournal, clearJournal } = await import('../src/journalApi.js');
      handler = () => ok({ requests: 'invalid' });
      await assert.rejects(readJournal('a', false, 0), /Неверный формат/);
      handler = () => ok({});
      await assert.rejects(clearJournal('a'), /Неверное подтверждение/);
    });

    await t.test('unmatched record has no mapping; unmount aborts a pending detail', async () => {
      const slow = gate();
      handler = ({ url }) => url.pathname.endsWith('/one') ? slow.promise : ok(page());
      await mount(); await click(document.querySelector('[data-request-id="one"]'));
      const pending = calls.at(-1);
      await mount();
      assert.equal(pending.options.signal.aborted, true);
      handler = ({ url }) => ok(url.pathname.endsWith('/one') ? detail('one', { matched: false, mapping: null }) : page());
      await click(document.querySelector('[data-request-id="one"]'));
      assert.match(document.body.textContent, /Подходящий mapping не найден/);
      await act(() => slow.resolve(ok(detail('one'))));
      assert.match(document.body.textContent, /Подходящий mapping не найден/);
    });
  } finally {
    if (root) await act(() => root.unmount());
    globalThis.fetch = oldFetch;
    dom.window.close();
  }
});
