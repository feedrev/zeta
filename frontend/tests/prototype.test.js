import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import { JSDOM } from 'jsdom';
import { findNode, parentPath, inside, movePath } from '../src/fileTreeModel.js';
import {
  collectScenarios, demoDocuments, demoRequests, initialMapping, initialResponse,
  scenarioForPath, scenarioPaths, scenarioTree, responseTree as responseFixtureTree,
} from '../src/demo.js';

test('demo data follows the requested structure and contains a large valid JSON response', () => {
  assert.deepEqual(scenarioPaths, [
    'from-petya/kasko-success', 'from-petya/kasko-error', 'osago/success',
  ]);
  assert.deepEqual(collectScenarios([{ id: 'group', name: 'group', children: [
    { id: 'group/custom', name: 'custom', children: [
      { id: 'group/custom/mappings', name: 'mappings', children: [] },
    ] },
  ] }]), ['group/custom']);
  assert.equal(scenarioForPath('from-petya'), null);
  assert.equal(scenarioForPath(initialMapping), 'from-petya/kasko-success');
  assert.equal(scenarioForPath('from-petya/kasko-success-other'), null);
  for (const value of Object.values(demoDocuments)) assert.doesNotThrow(() => JSON.parse(value));
  assert.equal(JSON.parse(demoDocuments[initialResponse]).offers.length, 100);
  assert.ok(demoDocuments[initialResponse].split('\n').length > 1000);
  assert.equal(new Set(demoRequests.map((request) => request.id)).size, demoRequests.length);
  for (const entry of demoRequests) {
    assert.equal(entry.request.method, entry.method);
    assert.equal(entry.request.url, entry.url);
    assert.equal(entry.response.status, entry.status);
    assert.ok(entry.request.headers);
    assert.ok(entry.response.headers);
  }
  assert.ok(JSON.stringify(demoRequests[0].response, null, 2).split('\n').length > 1000);
  const leaves = (nodes) => nodes.flatMap((node) => node.children ? leaves(node.children) : [node.id]);
  for (const path of leaves(scenarioTree)) assert.ok(demoDocuments[path]);
});

test('Workspace trees, response editing and server lifecycle work together', async (t) => {
  const dom = new JSDOM('<!doctype html><html><body><div id="root"></div></body></html>', {
    url: 'http://localhost/',
    pretendToBeVisual: true,
  });
  const { window } = dom;
  const stylesheet = window.document.createElement('style');
  stylesheet.textContent = readFileSync(new URL('../src/styles.css', import.meta.url), 'utf8');
  window.document.head.append(stylesheet);
  for (const name of ['window', 'document', 'navigator', 'HTMLElement', 'Element', 'Node', 'SVGElement', 'MutationObserver', 'Window', 'DOMRect', 'Image']) {
    Object.defineProperty(globalThis, name, { value: name === 'window' ? window : window[name], configurable: true });
  }
  globalThis.getComputedStyle = window.getComputedStyle.bind(window);
  globalThis.requestAnimationFrame = window.requestAnimationFrame.bind(window);
  globalThis.cancelAnimationFrame = window.cancelAnimationFrame.bind(window);
  globalThis.IS_REACT_ACT_ENVIRONMENT = true;
  window.matchMedia = () => ({ matches: false, addListener() {}, removeListener() {}, addEventListener() {}, removeEventListener() {} });
  window.HTMLElement.prototype.scrollTo = function () {};
  window.Range.prototype.getClientRects = () => [];
  window.Range.prototype.getBoundingClientRect = () => ({ x: 0, y: 0, left: 0, top: 0, right: 0, bottom: 0, width: 0, height: 0 });

  let mockWidth = 1360;
  let mockHeight = 760;
  const rect = (element) => {
    const bounds = (left, top, width, height) => new window.DOMRect(left, top, width, height);
    if (element.hasAttribute?.('data-grid')) return bounds(0, 0, mockWidth, mockHeight);
    if (element.parentElement?.hasAttribute('data-grid')) {
      const grid = element.parentElement;
      const gridBounds = rect(grid);
      const axis = (template, placement, total, gutter) => {
        const weights = [...template.matchAll(/minmax\(0,\s*([\d.]+)fr\)/g)].map((match) => Number(match[1]));
        const available = total - (weights.length - 1) * gutter;
        const sum = weights.reduce((a, b) => a + b, 0);
        const lengths = weights.flatMap((weight, index) => index ? [gutter, available * weight / sum] : [available * weight / sum]);
        const [start, end] = placement.split('/').map((part) => part.trim());
        const first = Number(start) - 1;
        const last = end === '-1' ? lengths.length : end.startsWith('span') ? first + Number(end.slice(4)) : Number(end) - 1;
        return [lengths.slice(0, first).reduce((a, b) => a + b, 0), lengths.slice(first, last).reduce((a, b) => a + b, 0)];
      };
      const [left, width] = axis(grid.style.gridTemplateColumns, element.style.gridColumn, gridBounds.width, 5);
      const [top, height] = axis(grid.style.gridTemplateRows, element.style.gridRow, gridBounds.height, 6);
      return bounds(gridBounds.left + left, gridBounds.top + top, width, height);
    }
    if (element.hasAttribute?.('data-group')) {
      const parentPanel = element.parentElement?.closest('[data-panel], [data-cell]');
      return parentPanel ? rect(parentPanel) : bounds(0, 0, mockWidth, mockHeight);
    }
    if (element.matches?.('[data-panel], [data-separator]')) {
      const group = element.parentElement;
      const groupBounds = rect(group);
      const vertical = group.style.flexDirection === 'column';
      const children = [...group.children].filter((child) => child.matches('[data-panel], [data-separator]'));
      const panelWeight = children.filter((child) => child.hasAttribute('data-panel'))
        .reduce((sum, child) => sum + Number(child.style.flexGrow || 1), 0);
      const separatorSize = vertical ? 6 : 5;
      const available = (vertical ? groupBounds.height : groupBounds.width)
        - children.filter((child) => child.hasAttribute('data-separator')).length * separatorSize;
      let offset = 0;
      for (const child of children) {
        const length = child.hasAttribute('data-separator') ? separatorSize
          : available * Number(child.style.flexGrow || 1) / panelWeight;
        if (child === element) return vertical
          ? bounds(groupBounds.left, groupBounds.top + offset, groupBounds.width, length)
          : bounds(groupBounds.left + offset, groupBounds.top, length, groupBounds.height);
        offset += length;
      }
    }
    const parentPanel = element.closest?.('[data-panel], [data-cell]');
    return parentPanel ? rect(parentPanel) : bounds(0, 0, mockWidth, mockHeight);
  };
  window.HTMLElement.prototype.getBoundingClientRect = function () { return rect(this); };
  for (const property of ['clientWidth', 'offsetWidth', 'clientHeight', 'offsetHeight', 'offsetLeft', 'offsetTop']) {
    Object.defineProperty(window.HTMLElement.prototype, property, {
      configurable: true,
      get() { return rect(this)[property === 'offsetLeft' ? 'left' : property === 'offsetTop' ? 'top' : property.endsWith('Width') ? 'width' : 'height']; },
    });
  }
  const observers = new Set();
  class MockResizeObserver {
    constructor(callback) { this.callback = callback; this.targets = new Set(); observers.add(this); }
    observe(target) { this.targets.add(target); queueMicrotask(() => { if (this.targets.has(target)) this.emit(); }); }
    unobserve(target) { this.targets.delete(target); }
    disconnect() { this.targets.clear(); observers.delete(this); }
    emit() {
      this.callback([...this.targets].map((target) => ({
        target,
        contentRect: rect(target),
        borderBoxSize: [{ inlineSize: rect(target).width, blockSize: rect(target).height }],
        contentBoxSize: [{ inlineSize: rect(target).width, blockSize: rect(target).height }],
      })), this);
    }
  }
  globalThis.ResizeObserver = window.ResizeObserver = MockResizeObserver;
  const React = await import('react');
  const { createRoot } = await import('react-dom/client');
  const { EditorView } = await import('@codemirror/view');
  const { isolateHistory, undoDepth, redoDepth, historyField } = await import('@codemirror/commands');
  const { forceLinting, diagnosticCount, forEachDiagnostic, setDiagnostics } = await import('@codemirror/lint');
  const { default: App } = await import('../src/App.jsx');
  const { TreeApi } = await import('react-arborist');
  const treeApis = new Map();
  const treeScrolls = [];
  const originalTreeScrollTo = TreeApi.prototype.scrollTo;
  TreeApi.prototype.scrollTo = function (id, ...args) {
    const name = this.listEl.current?.closest('.file-panel')?.getAttribute('aria-label');
    const result = originalTreeScrollTo.call(this, id, ...args);
    if (name) { treeApis.set(name, this); treeScrolls.push({ name, id, result }); }
    return result;
  };
  const root = createRoot(window.document.getElementById('root'));
  const document = window.document;
  const act = React.act;
  const settle = () => new Promise((resolve) => setTimeout(resolve, 40));
  // Lint transactions may replace EditorState without changing document editing state.
  const assertEditingState = (actual, expected) => {
    assert.equal(actual.doc, expected.doc);
    assert.ok(actual.selection.eq(expected.selection));
    assert.equal(actual.field(historyField, false), expected.field(historyField, false));
    assert.equal(actual.readOnly, expected.readOnly);
  };
  const lint = async (panel) => {
    await act(async () => { forceLinting(editor(panel)); await settle(); });
    const diagnostics = [];
    forEachDiagnostic(editor(panel).state, (diagnostic) => diagnostics.push(diagnostic));
    return diagnostics;
  };
  const pane = (name) => document.querySelector('[aria-label="' + name + '"]');
  const tree = () => pane('Дерево scenarios');
  const responseTree = () => pane('Дерево __files');
  const mappingPane = () => pane('Редактор scenarios');
  const responsePane = () => pane('Редактор __files');
  const editor = (element) => EditorView.findFromDOM(element.querySelector('.cm-content'));
  const node = (element, path) => element.querySelector('[title="' + path + '"].tree-node');
  const button = (element, text) => [...element.querySelectorAll('button')].find((item) => item.getAttribute('aria-label') === text || item.textContent.includes(text));
  const click = async (element) => { assert.ok(element, 'click target exists'); await act(async () => { element.click(); await settle(); }); };
  const doubleClick = async (element) => {
    assert.ok(element, 'double-click target exists');
    await act(async () => {
      element.click();
      element.dispatchEvent(new window.MouseEvent('dblclick', { bubbles: true, detail: 2 }));
      await settle();
    });
  };
  // Legacy workflows need one selected editor document. Close inactive test
  // tabs explicitly; their cached drafts/history remain available on reopening.
  const openNode = async (element) => {
    if (!element?.matches('.tree-node') || element.querySelector('button.disclosure')) return click(element);
    const rootName = element.closest('.file-panel').getAttribute('aria-label').slice('Дерево '.length);
    const panel = pane('Редактор ' + rootName);
    const confirm = window.confirm;
    window.confirm = () => true;
    try {
      for (const tab of panel.querySelectorAll('.editor-tab:not(.is-active) .tab-close')) await click(tab);
    } finally { window.confirm = confirm; }
    await doubleClick(element);
    window.confirm = () => true;
    try {
      for (const tab of panel.querySelectorAll('.editor-tab:not(.is-active) .tab-close')) await click(tab);
    } finally { window.confirm = confirm; }
  };
  const historyButton = (element, name) => element.querySelector('button[aria-label="' + name + '"]');
  const edit = async (element, value) => act(async () => {
    const view = editor(element);
    view.dispatch({
      changes: { from: 0, to: view.state.doc.length, insert: value },
      annotations: isolateHistory.of('full'),
    });
    await settle();
  });
  const keypress = async (element, key, modifiers = {}) => act(async () => {
    editor(element).focus();
    element.querySelector('.cm-content').dispatchEvent(new window.KeyboardEvent('keydown', {
      key, code: 'Key' + key.toUpperCase(), keyCode: key.toUpperCase().charCodeAt(0),
      ctrlKey: true, bubbles: true, cancelable: true, ...modifiers,
    }));
    await settle();
  });
  const searchKey = async (element, key, modifiers = {}) => {
    const event = new window.KeyboardEvent('keydown', { key, bubbles: true, cancelable: true, ...modifiers });
    const before = treeScrolls.length;
    await act(async () => { element.dispatchEvent(event); await settle(); });
    if (treeScrolls.length > before) await act(async () => { await treeScrolls.at(-1).result; });
    return event;
  };
  const search = async (element, value) => {
    if (!element.querySelector('input[type="search"]')) {
      await act(async () => { element.focus(); });
      await searchKey(element, 'f', { ctrlKey: true });
    }
    const input = element.querySelector('input[type="search"]');
    assert.ok(input, 'tree search is open');
    const before = treeScrolls.length;
    await act(async () => {
      Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set.call(input, value);
      input.dispatchEvent(new window.Event('input', { bubbles: true }));
      await settle();
    });
    if (treeScrolls.length > before) await act(async () => { await treeScrolls.at(-1).result; });
  };
  const reveal = async (element, path, align = 'smart') => {
    const api = treeApis.get(element.getAttribute('aria-label'));
    assert.ok(api, 'tree public API is available');
    let pending;
    await act(async () => { pending = api.scrollTo(path, align); });
    await act(async () => { await pending; });
  };
  // File-operation fixtures explicitly expand their group through Arborist's
  // public API. Search behavior itself is exercised with search(), not browse().
  const browse = async (element, value) => {
    await search(element, value);
    const api = treeApis.get(element.getAttribute('aria-label'));
    if (!api) return;
    if (!value.trim()) {
      await act(async () => { api.scrollToOffset(0); await settle(); });
      return;
    }
    const matches = [];
    const collect = (nodes) => nodes.forEach((entry) => {
      if (entry.name.toLowerCase().includes(value.toLowerCase())) matches.push(entry);
      if (entry.children) collect(entry.children);
    });
    collect(api.props.data);
    const open = (entry) => {
      if (!entry.children || api.openState[entry.id] === false) return;
      api.open(entry.id);
      entry.children.forEach(open);
    };
    await act(async () => { matches.forEach(open); await settle(); });
    if (matches.length) await reveal(element, matches[0].id, 'start');
  };

  const originalFetch = globalThis.fetch;
  const apiCalls = [];
  const apiNodes = structuredClone(responseFixtureTree);
  findNode(apiNodes, 'responses').children.push({ id: 'responses/deep', name: 'deep', children: [
    { id: 'responses/deep/live.xml', name: 'live.xml' },
  ] });
  apiNodes.push({ id: 'formats', name: 'formats', children: [
    { id: 'formats/result.xml', name: 'result.xml' }, { id: 'formats/notes.txt', name: 'notes.txt' },
  ] });
  const contents = { ...demoDocuments, 'responses/deep/live.xml': '<live />\r\n',
    'formats/result.xml': '<response>ok</response>\r\n', 'formats/notes.txt': 'plain text\n' };
  const faults = new Map();
  const gates = new Map();
  const deferred = () => { let resolve; const promise = new Promise((done) => { resolve = done; }); return { promise, resolve }; };
  const rootGate = deferred();
  gates.set('dir:', rootGate);
  let rootUnavailable = true;
  const scenarioCalls = [];
  const scenarioFileCalls = [];
  const scenarioPutCalls = [];
  const scenarioPutFaults = new Map();
  const scenarioPutGates = new Map();
  const scenarioContents = { ...demoDocuments };
  const scenarioFileFaults = new Map();
  const scenarioFileGates = new Map();
  const asScenarioEntries = (nodes) => nodes.map((node) => ({ name: node.name,
    type: node.children ? 'directory' : 'file', ...(node.children ? {
      isScenario: scenarioPaths.includes(node.id), children: asScenarioEntries(node.children),
    } : {}) }));
  let scenarioEntries = asScenarioEntries(scenarioTree);
  let scenarioFault = { status: 503, body: { error: { code: 'UNAVAILABLE', message: 'Scenarios unavailable' } } };
  let scenarioGate = deferred();
  const scenarioPostFaults = new Map();
  const scenarioPostGates = new Map();
  const scenarioPatchFaults = new Map();
  const scenarioPatchGates = new Map();
  const scenarioDeleteFaults = new Map();
  const scenarioDeleteGates = new Map();
  const lifecycleCalls = [];
  const lifecycleFaults = new Map();
  const lifecycleGates = new Map();
  let lifecycleState = { activeScenario: null, cleanupRequired: true };
  let journalMappingPath = null;
  globalThis.fetch = async (url, options) => {
    const parsed = new URL(url, 'http://localhost');
    if (parsed.pathname.startsWith('/__zeta/api/requests')) {
      const id = parsed.pathname.split('/').at(-1);
      const row = demoRequests.find(item => item.id === id);
      const data = row ? { ...row, matched: true, ...(journalMappingPath ? { mapping: { id: 'tabs-mapping', definition: {}, file: { path: journalMappingPath, available: true } } } : {}) } : {
        requests: demoRequests.map(item => ({ ...item, request: undefined, response: undefined,
          timestamp: '2026-10-21T12:00:00Z', matched: true })),
        total: demoRequests.length, hasMore: false, scenarios: [],
      };
      return { ok: true, status: 200, json: async () => data };
    }
    if (parsed.pathname.startsWith('/__zeta/api/scenarios')) {
      const action = parsed.pathname.split('/').at(-1);
      lifecycleCalls.push({ url, options, action });
      const before = structuredClone(lifecycleState);
      const fault = lifecycleFaults.get(action);
      const gate = lifecycleGates.get(action);
      if (gate) await gate.promise; // Ignore AbortSignal to verify response identity checks.
      if (options.method === 'GET') {
        assert.equal(options.cache, 'no-store');
        if (fault?.network) throw new TypeError('Lifecycle offline');
        return { ok: !fault, status: fault?.status ?? 200,
          json: async () => fault?.body ?? { ...before, installedMappings: [], scenarios: [] } };
      }
      assert.equal(options.method, 'POST');
      if (action === 'stop') assert.equal(options.body, undefined);
      if (!fault || fault.commit) lifecycleState = { activeScenario: action === 'activate' ? JSON.parse(options.body).path : null, cleanupRequired: false };
      if (fault?.body?.state) lifecycleState = structuredClone(fault.body.state);
      if (fault?.network) throw new TypeError('Lifecycle response lost');
      return { ok: !fault, status: fault?.status ?? 200, json: async () => fault?.body ?? lifecycleState };
    }
    if (parsed.pathname === '/__zeta/api/files/scenarios/content') {
      if (options.method === 'PUT') {
        const payload = JSON.parse(options.body);
        scenarioPutCalls.push({ url, options, ...payload });
        assert.equal(parsed.search, '');
        assert.equal(options.headers['Content-Type'], 'application/json');
        const gate = scenarioPutGates.get(payload.path);
        if (gate) await gate.promise;
        let entries = scenarioEntries;
        let entry;
        for (const part of payload.path.split('/')) { entry = entries?.find((item) => item.name === part); entries = entry?.children; }
        const fault = scenarioPutFaults.get(payload.path) ?? (!entry || entry.type !== 'file' ? { status: 404, code: 'NOT_FOUND' } : null);
        if (fault?.network) throw new TypeError('Save offline');
        if (!fault || fault.body?.saved === true) scenarioContents[payload.path] = payload.content;
        if (fault?.body?.state) lifecycleState = structuredClone(fault.body.state);
        return { ok: !fault, status: fault?.status ?? 200, json: async () => fault
          ? fault.body ?? { error: { code: fault.code, message: 'Scenario save rejected' } }
          : { saved: true, mappingUpdated: inside(payload.path, lifecycleState.activeScenario) } };
      }
      const path = parsed.searchParams.get('path');
      scenarioFileCalls.push({ path, url, options });
      assert.equal(options.method, 'GET');
      assert.equal(options.cache, 'no-store');
      assert.deepEqual([...parsed.searchParams.keys()], ['path']);
      const gate = scenarioFileGates.get(path);
      if (gate) await gate.promise; // Deliberately ignore AbortSignal to exercise stale-result guards.
      const parts = path.split('/');
      let entries = scenarioEntries;
      let entry;
      for (const part of parts) { entry = entries?.find((item) => item.name === part); entries = entry?.children; }
      const fault = scenarioFileFaults.get(path) ?? (!entry || entry.type !== 'file'
        ? { status: 404, code: 'NOT_FOUND' } : null);
      if (fault?.network) throw new TypeError('Scenario file offline');
      return { ok: !fault, status: fault?.status ?? 200, json: async () => {
        if (fault?.invalidJson) throw new SyntaxError('Invalid file JSON response');
        return fault ? { error: { code: fault.code, message: 'Scenario file unavailable' } }
          : { content: scenarioContents[path] ?? '' };
      } };
    }
    if (parsed.pathname === '/__zeta/api/files/scenarios') {
      scenarioCalls.push({ url, options });
      if (options.method === 'DELETE') {
        const path = parsed.searchParams.get('path');
        assert.equal(options.body, undefined);
        assert.deepEqual([...parsed.searchParams.keys()], ['path']);
        const gate = scenarioDeleteGates.get(path);
        if (gate) await gate.promise;
        const parts = path.split('/');
        const name = parts.pop();
        let siblings = scenarioEntries;
        let parent;
        for (const part of parts) { parent = siblings?.find((entry) => entry.name === part); siblings = parent?.children; }
        const source = siblings?.find((entry) => entry.name === name);
        let fault = scenarioDeleteFaults.get(path);
        if (!fault && !source) fault = { status: 404, code: 'NOT_FOUND' };
        if (!fault && source.type === 'directory' && name === 'mappings' && parent?.isScenario) fault = { status: 400, code: 'INVALID_PATH' };
        if (fault) {
          fault.mutate?.(source, siblings);
          if (fault.body?.state) lifecycleState = structuredClone(fault.body.state);
          if (fault.network) throw new TypeError('Delete connection lost');
          return { ok: false, status: fault.status, json: async () => (fault.body ?? { error: { code: fault.code, message: 'Scenario delete rejected' } }) };
        }
        if (source.type === 'directory' && inside(lifecycleState.activeScenario, path)) lifecycleState = { activeScenario: null, cleanupRequired: false };
        siblings.splice(siblings.indexOf(source), 1);
        for (const key of Object.keys(scenarioContents)) if (inside(key, path)) delete scenarioContents[key];
        return { ok: true, status: 204, json: async () => { throw new Error('204 has no body'); } };
      }
      assert.equal(parsed.search, '');
      if (options.method === 'PATCH') {
        const payload = JSON.parse(options.body);
        assert.equal(options.headers['Content-Type'], 'application/json');
        const gate = scenarioPatchGates.get(payload.path);
        if (gate) await gate.promise;
        const parts = payload.path.split('/');
        const name = parts.pop();
        let siblings = scenarioEntries;
        let parent = null;
        for (const part of parts) { parent = siblings?.find((entry) => entry.name === part); siblings = parent?.children; }
        const source = siblings?.find((entry) => entry.name === name);
        let fault = scenarioPatchFaults.get(payload.path);
        if (!fault && !source) fault = { status: 404, code: 'NOT_FOUND' };
        if (!fault && siblings.some((entry) => entry.name === payload.newName)) fault = { status: 409, code: 'ALREADY_EXISTS' };
        if (!fault && source.type === 'directory' && (name === 'mappings' || (payload.newName === 'mappings' && (!parent || source.isScenario)))) fault = { status: 400, code: 'INVALID_PATH' };
        if (fault && !fault.body?.renamed && !fault.commit) {
          if (fault.body?.state) lifecycleState = structuredClone(fault.body.state);
          if (fault.network) throw new TypeError('Rename response lost');
          return { ok: false, status: fault.status, json: async () => fault.body ?? { error: { code: fault.code, message: 'Scenario rename rejected' } } };
        }
        const destination = [...parts, payload.newName].join('/');
        for (const key of Object.keys(scenarioContents)) if (inside(key, payload.path)) {
          scenarioContents[movePath(key, payload.path, destination)] = scenarioContents[key];
          delete scenarioContents[key];
        }
        if (source.type === 'directory' && inside(lifecycleState.activeScenario, payload.path)) lifecycleState = { activeScenario: null, cleanupRequired: false };
        source.name = payload.newName;
        if (source.type === 'directory' && payload.newName === 'mappings') parent.isScenario = true;
        if (fault?.body?.state) lifecycleState = structuredClone(fault.body.state);
        if (fault?.network) throw new TypeError('Rename response lost');
        if (fault) return { ok: false, status: fault.status, json: async () => fault.body };
        return { ok: true, status: 200, json: async () => ({ path: [...parts, payload.newName].join('/') }) };
      }
      if (options.method === 'POST') {
        const payload = JSON.parse(options.body);
        assert.equal(options.headers['Content-Type'], 'application/json');
        const gate = scenarioPostGates.get(payload.path);
        if (gate) await gate.promise;
        const parts = payload.path.split('/');
        const name = parts.pop();
        let siblings = scenarioEntries;
        let parent = null;
        for (const part of parts) { parent = siblings?.find((entry) => entry.name === part); siblings = parent?.children; }
        let fault = scenarioPostFaults.get(payload.path);
        if (!fault && (!parent && name === 'mappings' && payload.type !== 'file')) fault = { status: 400, code: 'INVALID_PATH' };
        if (!fault && siblings?.some((entry) => entry.name === name)) fault = { status: 409, code: 'ALREADY_EXISTS' };
        if (!fault && !siblings) fault = { status: 404, code: 'NOT_FOUND' };
        if (fault) {
          fault.mutate?.(siblings);
          if (fault.body?.state) lifecycleState = structuredClone(fault.body.state);
          if (fault.network) throw new TypeError('Create response lost');
          return { ok: false, status: fault.status, json: async () => fault.body ?? { error: { code: fault.code, message: 'Scenario creation rejected' } } };
        }
        siblings.push({ name, type: payload.type === 'file' ? 'file' : 'directory', ...(payload.type !== 'file'
          ? { isScenario: payload.type === 'scenario', children: payload.type === 'scenario'
            ? [{ name: 'mappings', type: 'directory', isScenario: false, children: [] }] : [] } : {}) });
        if (payload.type === 'file') scenarioContents[payload.path] = '';
        if (name === 'mappings' && payload.type === 'directory') parent.isScenario = true;
        return { ok: true, status: 201, json: async () => payload };
      }
      assert.equal(options.method, 'GET');
      assert.equal(options.cache, 'no-store');
      const gate = scenarioGate;
      if (gate) await gate.promise;
      if (scenarioFault?.network) throw new TypeError('Scenarios offline');
      const fault = scenarioFault;
      return { ok: !fault, status: fault?.status ?? 200, json: async () => {
        if (fault?.invalidJson) throw new SyntaxError('Invalid JSON');
        return fault?.body ?? { entries: structuredClone(scenarioEntries) };
      } };
    }
    const payload = ['PUT', 'POST', 'PATCH'].includes(options.method) ? JSON.parse(options.body) : null;
    const path = payload?.path ?? parsed.searchParams.get('path') ?? '';
    const kind = ({ PUT: 'save', POST: 'create', PATCH: 'rename', DELETE: 'delete' })[options.method] ?? (parsed.pathname.endsWith('/content') ? 'file' : 'dir');
    const key = kind + ':' + path;
    apiCalls.push({ url, method: options.method, signal: options.signal, kind, path, content: payload?.content, payload });
    assert.ok(['GET', 'PUT', 'POST', 'PATCH', 'DELETE'].includes(options.method));
    if (options.method === 'GET') assert.equal(options.cache, 'no-store');
    else if (options.method !== 'DELETE') assert.equal(options.headers['Content-Type'], 'application/json');
    assert.ok(parsed.pathname.startsWith('/__zeta/api/files/responses'));
    if (gates.has(key)) await gates.get(key).promise;
    const fault = faults.get(key) ?? (kind === 'dir' && path === '' && rootUnavailable
      ? { status: 503, body: { error: { code: 'UNAVAILABLE', message: 'Workspace unavailable' } } } : null);
    if (fault?.network) throw new TypeError('Network unavailable');
    let status = fault?.status ?? 200;
    let body = fault?.body;
    if (!fault) {
      if (['create', 'rename', 'delete'].includes(kind)) {
        const siblings = parentPath(path) ? findNode(apiNodes, parentPath(path))?.children : apiNodes;
        const entry = siblings?.find((node) => node.id === path);
        const fail = (code, message, http) => { status = http; body = { error: { code, message } }; };
        if (!siblings || (kind !== 'create' && !entry)) fail('NOT_FOUND', 'File missing', 404);
        else if (kind === 'create') {
          if (entry) fail('ALREADY_EXISTS', 'Name already exists', 409);
          else {
            const node = { id: path, name: path.split('/').at(-1), ...(payload.type === 'directory' ? { children: [] } : {}) };
            siblings.push(node);
            if (payload.type === 'file') contents[path] = '';
            status = 201;
            body = { path, type: payload.type };
          }
        } else if (kind === 'rename') {
          const newPath = parentPath(path) ? parentPath(path) + '/' + payload.newName : payload.newName;
          if (siblings.some((node) => node.id === newPath)) fail('ALREADY_EXISTS', 'Name already exists', 409);
          else {
            const moveNode = (node) => { node.id = movePath(node.id, path, newPath); node.children?.forEach(moveNode); };
            moveNode(entry);
            entry.name = payload.newName;
            const moved = Object.entries(contents).filter(([key]) => inside(key, path));
            for (const [key] of moved) delete contents[key];
            for (const [key, text] of moved) contents[movePath(key, path, newPath)] = text;
            body = { path: newPath };
          }
        } else {
          siblings.splice(siblings.indexOf(entry), 1);
          for (const key of Object.keys(contents)) if (inside(key, path)) delete contents[key];
          status = 204;
          body = undefined;
        }
      } else if (kind === 'dir') {
        assert.equal(parsed.search, '');
        const entries = (nodes) => nodes.map((node) => ({ name: node.name, type: node.children ? 'directory' : 'file',
          ...(node.children ? { isScenario: false, children: entries(node.children) } : {}) }));
        body = { entries: entries(apiNodes) };
      } else if (Object.hasOwn(contents, path)) {
        if (kind === 'save') {
          contents[path] = payload.content;
          body = { saved: true, mappingUpdated: false };
        } else body = { content: contents[path] };
      }
      else { status = 404; body = { error: { code: 'NOT_FOUND', message: 'File missing' } }; }
    }
    return { ok: status < 400, status, json: async () => {
      if (fault?.invalidJson) throw new SyntaxError('Invalid JSON');
      return body;
    } };
  };

  try {
    await t.test('visual indicators delay for 250ms, cancel quick loads, hide immediately and reset between operations', async (t) => {
      const { default: useDelayedIndicator } = await import('../src/useDelayedIndicator.js');
      const host = document.createElement('div');
      document.body.append(host);
      const indicatorRoot = createRoot(host);
      function Indicator({ active }) {
        return useDelayedIndicator(active) ? React.createElement('span', { role: 'status' }) : null;
      }
      const render = async (active) => {
        await act(async () => { indicatorRoot.render(React.createElement(React.StrictMode, null, React.createElement(Indicator, { active }))); });
      };
      const tick = async (ms) => { await act(async () => { t.mock.timers.tick(ms); }); };
      t.mock.timers.enable({ apis: ['setTimeout'] });
      try {
        await render(true);
        await tick(249);
        assert.equal(host.querySelector('[role="status"]'), null);
        await render(false);
        await tick(1000);
        assert.equal(host.querySelector('[role="status"]'), null, 'a completed quick load never shows later');
        await render(true);
        await tick(249);
        assert.equal(host.querySelector('[role="status"]'), null);
        await tick(1);
        assert.ok(host.querySelector('[role="status"]'));
        await render(false);
        assert.equal(host.querySelector('[role="status"]'), null, 'no minimum display time');
        await render(true);
        assert.equal(host.querySelector('[role="status"]'), null, 'a new operation starts hidden');
        await tick(249);
        assert.equal(host.querySelector('[role="status"]'), null);
      } finally {
        await act(async () => { indicatorRoot.unmount(); });
        await tick(1000);
        t.mock.timers.reset();
        host.remove();
      }
    });
    await t.test('tab cosmetics reserve close and dirty slots, reveal close on hover or focus and retain rounded background selection', async () => {
      const { default: EditorTabs } = await import('../src/EditorTabs.jsx');
      const host = document.createElement('div');
      document.body.append(host);
      const tabsRoot = createRoot(host);
      const originalStyles = stylesheet.textContent;
      // Class selectors preserve specificity while simulating browser-only states.
      stylesheet.textContent = originalStyles.replaceAll(':hover', '.test-hover').replaceAll(':focus-within', '.test-focus-within');
      const closed = [];
      const paths = ['first.json', 'second.json'];
      const render = async (dirty) => {
        await act(async () => { tabsRoot.render(React.createElement('header', { className: 'editor-heading' },
          React.createElement(EditorTabs, { root: 'scenarios', paths, active: paths[0],
            documents: { 'scenarios/first.json': { saved: '{}', draft: dirty ? '{"changed":true}' : '{}' } },
            onSelect() {}, onClose: (path) => closed.push(path) }))); });
      };
      try {
        await render(false);
        const tab = host.querySelector('.editor-tab');
        const close = tab.querySelector('.tab-close');
        const otherClose = host.querySelectorAll('.tab-close')[1];
        const marker = tab.querySelector('.tab-dirty');
        const label = tab.querySelector('.editor-path');
        assert.equal(window.getComputedStyle(tab).height, '27px');
        assert.equal(window.getComputedStyle(tab).borderBottomWidth, '0px');
        assert.equal(window.getComputedStyle(tab).borderRadius, '5px');
        assert.equal(window.getComputedStyle(tab).backgroundColor, 'var(--tree-selected-bg)');
        assert.equal(window.getComputedStyle(close).opacity, '0');
        assert.equal(window.getComputedStyle(close).width, '20px');
        assert.equal(close.disabled, false);
        assert.equal(close.tabIndex, 0);
        for (const state of ['test-hover', 'test-focus-within']) {
          tab.classList.add(state);
          if (state === 'test-focus-within') { close.focus(); assert.equal(document.activeElement, close); }
          assert.equal(window.getComputedStyle(close).opacity, '1');
          assert.equal(window.getComputedStyle(otherClose).opacity, '0');
          assert.equal(window.getComputedStyle(close).width, '20px');
          assert.equal(tab.querySelector('.tab-close'), close);
          tab.classList.remove(state);
          assert.equal(window.getComputedStyle(close).opacity, '0');
        }
        for (const dirty of [false, true, false]) {
          await render(dirty);
          assert.equal(tab.querySelector('.tab-dirty'), marker, 'the marker slot is never mounted or removed on edits');
          assert.equal(tab.querySelector('.editor-path'), label);
          assert.equal(tab.querySelector('.tab-close'), close);
          assert.equal(window.getComputedStyle(marker).width, '5px');
          assert.equal(window.getComputedStyle(marker).height, '5px');
          assert.equal(window.getComputedStyle(marker).flexBasis, '5px');
          assert.equal(window.getComputedStyle(marker).backgroundColor, 'var(--dirty-indicator)');
          assert.equal(window.getComputedStyle(marker).opacity, dirty ? '1' : '0');
          assert.equal(marker.getAttribute('aria-hidden'), String(!dirty));
          assert.equal(marker.getAttribute('role'), dirty ? 'img' : null);
          assert.equal(label.textContent, 'scenarios/first.json');
        }
        await click(close);
        assert.deepEqual(closed, ['first.json']);
      } finally {
        await act(async () => { tabsRoot.unmount(); });
        stylesheet.textContent = originalStyles;
        host.remove();
      }
    });
    await t.test('search uses public scrollTo to reveal a virtualized collapsed descendant without selection or activation', async () => {
      const { default: FileTree } = await import('../src/FileTree.jsx');
      const host = document.createElement('div'); document.body.append(host);
      const searchRoot = createRoot(host);
      const selected = []; const opened = [];
      const data = [
        { id: 'manual', name: 'manual', children: [{ id: 'manual/keep.txt', name: 'keep.txt' }] },
        ...Array.from({ length: 80 }, (_, index) => ({ id: 'filler-' + index + '.txt', name: 'filler-' + index + '.txt' })),
        { id: 'nested', name: 'outer', children: [{ id: 'nested/deeper', name: 'deeper', children: [
          { id: 'nested/deeper/needle.txt', name: 'needle.txt' },
        ] }] },
      ];
      try {
        await act(async () => { searchRoot.render(React.createElement(FileTree, { title: 'search-test', data,
          onSelect: (entry) => selected.push(entry.id), onOpen: (entry) => opened.push(entry.id),
          onRefresh() {}, loadState: { status: 'ready' } })); await settle(); });
        const panel = host.querySelector('.file-panel');
        assert.equal(panel.querySelector('input[type="search"]'), null);
        const otherInput = document.createElement('input'); panel.append(otherInput);
        await act(async () => { otherInput.focus(); });
        const ignored = await searchKey(otherInput, 'а', { ctrlKey: true, code: 'KeyF' });
        assert.equal(ignored.defaultPrevented, false);
        assert.equal(panel.querySelector('input[type="search"]'), null);
        otherInput.remove();
        await click(node(panel, 'manual').querySelector('.disclosure'));
        assert.equal(node(panel, 'nested/deeper/needle.txt'), null);
        await search(panel, 'NEEDLE');
        const api = treeApis.get('Дерево search-test');
        assert.equal(treeScrolls.at(-1).id, 'nested/deeper/needle.txt');
        assert.equal(api.isFiltered, false);
        assert.equal(api.isOpen('nested'), true);
        assert.equal(api.isOpen('nested/deeper'), true);
        assert.ok(api.scrollOffset > 1000);
        assert.ok(node(panel, 'nested/deeper/needle.txt').classList.contains('search-match'));
        assert.ok(node(panel, 'filler-79.txt'), 'unmatched siblings remain in the virtualized tree');
        assert.ok(panel.querySelectorAll('.tree-node').length < 50);
        await act(async () => { api.close('nested/deeper'); await settle(); });
        await searchKey(panel.querySelector('input[type="search"]'), 'Enter');
        assert.equal(api.isOpen('nested/deeper'), true, 'Enter revisits even the only result');
        assert.ok(node(panel, 'nested/deeper/needle.txt'));
        await act(async () => { api.close('nested/deeper'); await settle(); });
        await searchKey(panel.querySelector('input[type="search"]'), 'Escape');
        assert.equal(api.isOpen('nested/deeper'), false, 'manual closure during search is retained');
        assert.equal(api.isOpen('manual'), true, 'manual expansion before search is retained');
        assert.equal(panel.querySelector('.search-match'), null);
        assert.deepEqual(selected, []);
        assert.deepEqual(opened, []);
      } finally {
        await act(async () => { searchRoot.unmount(); });
        host.remove();
      }
    });
    await t.test('search closes on outside clicks without blocking normal tree clicks and removes its document listener on unmount', async () => {
      const { default: FileTree } = await import('../src/FileTree.jsx');
      const host = document.createElement('div'); document.body.append(host);
      const searchRoot = createRoot(host);
      const listeners = new Set();
      const originalAdd = document.addEventListener;
      const originalRemove = document.removeEventListener;
      document.addEventListener = function (type, listener, options) {
        if (type === 'click' && options === true) listeners.add(listener);
        return originalAdd.call(this, type, listener, options);
      };
      document.removeEventListener = function (type, listener, options) {
        if (type === 'click' && options === true) listeners.delete(listener);
        return originalRemove.call(this, type, listener, options);
      };
      const selected = []; const opened = []; const outsideClicks = [];
      try {
        await act(async () => { searchRoot.render(React.createElement('div', null,
          React.createElement(FileTree, { title: 'controls-test', data: [{ id: 'folder', name: 'folder', children: [
            { id: 'folder/one-file.txt', name: 'one-file.txt' }, { id: 'folder/two-file.txt', name: 'two-file.txt' },
          ] }], onSelect: (entry) => selected.push(entry.id), onOpen: (entry) => opened.push(entry.id), onRefresh() {}, loadState: { status: 'ready' } }),
          ...['editor', 'tab', 'other'].map((name) => React.createElement('button', { key: name, 'data-outside': name, onClick: () => outsideClicks.push(name) }, name)))); await settle(); });
        const panel = host.querySelector('.file-panel');
        const height = window.getComputedStyle(panel.querySelector('.panel-heading')).minHeight;
        await search(panel, 'file');
        const input = panel.querySelector('input[type="search"]');
        const icon = panel.querySelector('.tree-search-icon');
        assert.equal(icon.getAttribute('aria-hidden'), 'true');
        assert.equal(window.getComputedStyle(icon.querySelector('svg')).width, '14px');
        assert.equal(window.getComputedStyle(icon).color, 'var(--filter-icon)');
        assert.equal(window.getComputedStyle(input).paddingLeft, '23px');
        assert.equal(window.getComputedStyle(panel.querySelector('.panel-heading')).minHeight, height);
        for (const control of panel.querySelectorAll('.tree-search-nav')) {
          assert.equal(window.getComputedStyle(control).width, '18px');
          assert.equal(window.getComputedStyle(control).height, '20px');
          assert.equal(window.getComputedStyle(control).borderWidth, '0px');
        }
        await click(input); await click(icon);
        assert.equal(panel.querySelector('input[type="search"]'), input);
        assert.equal(listeners.size, 1);
        for (const name of ['editor', 'tab', 'other']) {
          await search(panel, 'file');
          await click(host.querySelector('[data-outside="' + name + '"]'));
          assert.equal(panel.querySelector('input[type="search"]'), null);
          assert.equal(panel.querySelector('.search-match'), null);
          assert.equal(listeners.size, 0);
          await act(async () => { panel.focus(); });
          await searchKey(panel, 'а', { ctrlKey: true, code: 'KeyF' });
          assert.equal(panel.querySelector('input[type="search"]').value, '', 'outside closure clears the query');
          assert.equal(panel.querySelector('.search-match'), null);
        }
        assert.deepEqual(outsideClicks, ['editor', 'tab', 'other']);
        assert.deepEqual(selected, []); assert.deepEqual(opened, []);
        await search(panel, 'file');
        await click(node(panel, 'folder/one-file.txt'));
        assert.equal(panel.querySelector('input[type="search"]'), null);
        assert.equal(selected.at(-1), 'folder/one-file.txt');
        assert.deepEqual(opened, []);
        await search(panel, 'file');
        await doubleClick(node(panel, 'folder/two-file.txt'));
        assert.equal(panel.querySelector('input[type="search"]'), null);
        assert.equal(selected.at(-1), 'folder/two-file.txt');
        assert.deepEqual(opened, ['folder/two-file.txt']);
        await search(panel, 'file');
        await click(node(panel, 'folder').querySelector('.disclosure'));
        assert.equal(panel.querySelector('input[type="search"]'), null, 'capture also handles tree buttons that stop propagation');
        await search(panel, 'file');
        assert.equal(listeners.size, 1);
      } finally {
        await act(async () => { searchRoot.unmount(); });
        document.addEventListener = originalAdd;
        document.removeEventListener = originalRemove;
        host.remove();
      }
      assert.equal(listeners.size, 0);
    });
    await t.test('JSON/XML linting is informational, updates on edits and stays with each cached document state', async () => {
      const { default: JsonEditor } = await import('../src/JsonEditor.jsx');
      const host = document.createElement('div'); document.body.append(host);
      const editorRoot = createRoot(host);
      const paths = ['good.json', 'broken.json', 'broken.xml', 'plain.txt', 'bom.json'];
      const saves = [];
      let reloadDocument, renameDocument;
      function ValidationEditor() {
        const [path, setPath] = React.useState(paths[0]);
        const [documents, setDocuments] = React.useState({
          'validation/good.json': { id: 1, saved: '{"value":1}', draft: '{"value":1}' },
          'validation/broken.json': { id: 2, saved: '{}', draft: '\n{"value": }' },
          'validation/broken.xml': { id: 3, saved: '<root/>', draft: '<root>\n<child>\n</root>' },
          'validation/plain.txt': { id: 4, saved: '', draft: '{ invalid XML <tag>' },
          'validation/bom.json': { id: 5, saved: '\ufeff{\r\n"value":1\r\n}', draft: '\ufeff{\r\n"value":1\r\n}', hasBom: true, lineSeparator: '\r\n' },
        });
        reloadDocument = (name, content) => setDocuments((previous) => ({ ...previous,
          ['validation/' + name]: { id: previous['validation/' + name].id + 100, saved: content, draft: content },
        }));
        renameDocument = (from, to) => {
          paths[paths.indexOf(from)] = to;
          setDocuments((previous) => {
            const next = { ...previous, ['validation/' + to]: previous['validation/' + from] };
            delete next['validation/' + from];
            return next;
          });
          setPath(to);
        };
        const doc = documents['validation/' + path];
        return React.createElement(JsonEditor, { root: 'validation', path, tabs: paths, documents,
          documentId: doc.id, validDocumentIds: new Set(Object.values(documents).map((entry) => entry.id)),
          value: doc.draft, dirty: doc.draft !== doc.saved, hasBom: doc.hasBom, lineSeparator: doc.lineSeparator ?? '\n',
          onSelectTab: setPath, onCloseTab() {},
          onChange: (draft) => setDocuments((previous) => ({ ...previous, ['validation/' + path]: { ...previous['validation/' + path], draft } })),
          onSave: (content) => { saves.push({ path, content }); setDocuments((previous) => ({ ...previous, ['validation/' + path]: { ...previous['validation/' + path], saved: content } })); } });
      }
      const panel = () => host.querySelector('.editor-panel');
      const tab = (name) => [...host.querySelectorAll('[role="tab"]')].find((item) => item.title === 'validation/' + name);
      const hasErrors = (name) => tab(name).closest('.editor-tab').classList.contains('has-errors');
      const markers = () => panel().querySelectorAll('.cm-gutter-lint .cm-lint-marker-error');
      try {
        await act(async () => { editorRoot.render(React.createElement(ValidationEditor)); await settle(); });
        assert.deepEqual(await lint(panel()), []);
        assert.equal(markers().length, 0);
        assert.equal(hasErrors('good.json'), false);
        assert.ok(panel().querySelector('.cm-gutter-lint'), 'the gutter reserves space even without errors');
        for (const valid of ['[]', 'null', '{"message":"Привет 😀","values":[1,true,null]}']) {
          await edit(panel(), valid);
          assert.deepEqual(await lint(panel()), []);
        }
        await click(tab('broken.json'));
        let diagnostics = await lint(panel());
        assert.equal(diagnostics.length, 1);
        assert.equal(diagnostics[0].severity, 'error');
        assert.match(diagnostics[0].message, /Ошибка JSON, строка 2, столбец/);
        assert.ok(panel().querySelector('.cm-lintRange-error, .cm-lintPoint-error'));
        assert.equal(markers().length, 1);
        assert.equal(hasErrors('broken.json'), true);
        assert.equal(tab('broken.json').getAttribute('aria-invalid'), 'true');
        assert.equal(hasErrors('good.json'), false);
        for (const invalid of ['{"a":1,}', '{"a":', '/*comment*/{}', '']) {
          await edit(panel(), invalid);
          assert.ok((await lint(panel())).length > 0);
        }
        await edit(panel(), '{"saveInvalid": }');
        await lint(panel());
        assert.equal(button(panel(), 'Сохранить').disabled, false);
        await click(button(panel(), 'Сохранить'));
        assert.deepEqual(saves.at(-1), { path: 'broken.json', content: '{"saveInvalid": }' });
        assert.equal(hasErrors('broken.json'), true, 'saving an invalid file does not hide its errors');
        assert.equal(tab('broken.json').querySelector('.tab-dirty').classList.contains('is-dirty'), false);
        await edit(panel(), '{\n  "first": ,\n  "second":\n}');
        assert.equal((await lint(panel())).length, 1, 'the existing JSON validator reports its first syntax error');
        // Exercise multiple diagnostics without adding another validator or parser.
        await act(async () => {
          const view = editor(panel());
          view.dispatch(setDiagnostics(view.state, [2, 3].map((number) => ({
            from: view.state.doc.line(number).from, to: view.state.doc.line(number).to,
            severity: 'error', message: 'Test error on line ' + number,
          }))));
          await settle();
        });
        assert.equal(diagnosticCount(editor(panel()).state), 2);
        // JSDOM gives all lines the same bounds; Chromium verifies separate gutter rows.
        assert.ok(markers().length > 0);
        assert.ok(panel().querySelector('.cm-lintRange-error'), 'native text underlining remains enabled');
        await click(tab('good.json'));
        assert.equal(hasErrors('broken.json'), true, 'inactive tabs retain their own diagnostics');
        assert.equal(hasErrors('good.json'), false);
        assert.equal(markers().length, 0, 'another file does not inherit gutter markers');
        await click(tab('broken.json'));
        assert.equal(diagnosticCount(editor(panel()).state), 2, 'cached editor state restores its diagnostics');
        assert.ok(markers().length > 0);
        await edit(panel(), '{"saveInvalid": }');
        assert.equal(markers().length, 0, 'editing clears stale diagnostics before revalidation');
        assert.equal(hasErrors('broken.json'), false);
        await lint(panel());
        await act(async () => { editor(panel()).dispatch({ selection: { anchor: 1, head: 5 } }); await settle(); });
        const jsonState = editor(panel()).state;
        await click(tab('broken.xml'));
        assert.equal(diagnosticCount(editor(panel()).state), 0, 'previous file diagnostics are cleared immediately');
        diagnostics = await lint(panel());
        assert.equal(diagnostics.length, 1);
        assert.match(diagnostics[0].message, /Ошибка XML, строка 3, столбец/);
        assert.equal(markers().length, 1);
        assert.equal(hasErrors('broken.xml'), true);
        assert.equal(hasErrors('broken.json'), true);
        for (const invalid of ['<root>', '<a><b></a>', '<r a="1" a="2"/>', '<r>&undefined;</r>', '<a/><b/>']) {
          await edit(panel(), invalid);
          assert.ok((await lint(panel())).length > 0);
        }
        await edit(panel(), '<still-open>'); await lint(panel());
        assert.equal(button(panel(), 'Сохранить').disabled, false);
        await click(button(panel(), 'Сохранить'));
        assert.deepEqual(saves.at(-1), { path: 'broken.xml', content: '<still-open>' });
        for (const valid of ['<root><child a="b"/></root>', '<n:root xmlns:n="urn:test"><![CDATA[<text>]]></n:root>', '<parsererror>ordinary element</parsererror>']) {
          await edit(panel(), valid);
          assert.deepEqual(await lint(panel()), []);
        }
        await edit(panel(), '<broken>'); await lint(panel());
        await edit(panel(), '<fixed/>');
        await act(async () => { await new Promise((resolve) => setTimeout(resolve, 350)); });
        assert.equal(diagnosticCount(editor(panel()).state), 0, 'idle linting removes corrected XML marks');
        assert.equal(panel().querySelector('.cm-lintRange-error, .cm-lintPoint-error'), null);
        assert.equal(markers().length, 0);
        assert.equal(hasErrors('broken.xml'), false);
        await click(tab('plain.txt'));
        assert.deepEqual(await lint(panel()), [], 'plain text is never validated');
        await click(tab('broken.json'));
        assertEditingState(editor(panel()).state, jsonState);
        assert.match((await lint(panel()))[0].message, /Ошибка JSON/);
        await edit(panel(), '{"fixed":true}');
        await act(async () => { await new Promise((resolve) => setTimeout(resolve, 350)); });
        assert.equal(diagnosticCount(editor(panel()).state), 0, 'idle linting removes corrected JSON marks');
        assert.equal(markers().length, 0);
        assert.equal(hasErrors('broken.json'), false);
        assert.equal(tab('broken.json').hasAttribute('aria-invalid'), false);
        await click(tab('bom.json'));
        assert.deepEqual(await lint(panel()), []);
        const view = editor(panel());
        await act(async () => { view.dispatch({ changes: { from: view.state.doc.toString().indexOf('1'), to: view.state.doc.toString().indexOf('1') + 1, insert: '2' } }); await settle(); });
        assert.deepEqual(await lint(panel()), []);
        await click(button(panel(), 'Сохранить'));
        assert.deepEqual(saves.at(-1), { path: 'bom.json', content: '\ufeff{\r\n"value":2\r\n}' });
        await click(tab('broken.json'));
        await edit(panel(), '{"broken": }'); await lint(panel());
        assert.equal(hasErrors('broken.json'), true);
        await click(tab('good.json'));
        await act(async () => { reloadDocument('broken.json', '{"fresh":true}'); await settle(); });
        assert.equal(hasErrors('broken.json'), false, 'replacing an inactive document invalidates its old diagnostics');
        await click(tab('broken.json'));
        assert.deepEqual(await lint(panel()), []);
        assert.equal(markers().length, 0);
        await edit(panel(), '<root/>'); await lint(panel());
        assert.equal(hasErrors('broken.json'), true);
        await act(async () => { renameDocument('broken.json', 'converted.xml'); await settle(); });
        assert.equal(hasErrors('converted.xml'), false, 'a format change drops old-format diagnostics');
        assert.deepEqual(await lint(panel()), []);
        await act(async () => { renameDocument('converted.xml', 'broken.json'); await settle(); });
        assert.match((await lint(panel()))[0].message, /Ошибка JSON/);
        assert.equal(hasErrors('broken.json'), true, 'restored states use the current validation format');
      } finally {
        await act(async () => { editorRoot.unmount(); });
        host.remove();
      }
    });
    await t.test('structural guides use multiline JSON objects and paired XML elements without changing native folding or editing state', async () => {
      const { EditorState } = await import('@codemirror/state');
      const { basicSetup } = await import('codemirror');
      const { json } = await import('@codemirror/lang-json');
      const { xml } = await import('@codemirror/lang-xml');
      const { forceParsing, foldCode, unfoldCode, foldedRanges } = await import('@codemirror/language');
      const { undo, redo } = await import('@codemirror/commands');
      const { structureGuides } = await import('../src/structureGuides.js');
      const originalRect = window.HTMLElement.prototype.getBoundingClientRect;
      const originalHeights = Object.fromEntries(['clientHeight', 'offsetHeight'].map((property) => [property, Object.getOwnPropertyDescriptor(window.HTMLElement.prototype, property)]));
      // The workspace mock gives every element the entire panel's height.
      // CodeMirror needs realistic per-line heights to measure visible blocks.
      window.HTMLElement.prototype.getBoundingClientRect = function () {
        const bounds = originalRect.call(this);
        return this.matches('.cm-line') ? new window.DOMRect(bounds.x, bounds.y, bounds.width, 20) : bounds;
      };
      for (const property of Object.keys(originalHeights)) Object.defineProperty(window.HTMLElement.prototype, property, {
        configurable: true, get() { return this.matches('.cm-line') ? 20 : originalHeights[property].get.call(this); },
      });
      const host = document.createElement('div'); document.body.append(host);
      const mounted = [];
      const makeView = async (doc, format, guides = true) => {
        let view;
        await act(async () => {
          view = new EditorView({ parent: host, state: EditorState.create({ doc, extensions: [basicSetup,
            EditorView.theme({ '.cm-line': { padding: '0 12px' }, '.cm-scroller': { fontFamily: 'monospace' } }),
            format === 'JSON' ? json() : format === 'XML' ? xml() : [], guides ? structureGuides(format) : [],
          ] }) });
          mounted.push(view); forceParsing(view, view.state.doc.length, 1000); await settle();
        });
        return view;
      };
      const entries = (view, format) => {
        const result = new Map();
        view.plugin(structureGuides(format)).decorations.between(0, view.state.doc.length, (from, to, value) => {
          assert.equal(from, to, 'line decorations do not replace text');
          assert.equal(value.spec.class, 'cm-structure-guides');
          assert.doesNotMatch(value.spec.attributes.style, /padding|margin|content|width/);
          result.set(view.state.doc.lineAt(from).number, value.spec.attributes.style);
        });
        return result;
      };
      const ranges = (view) => {
        const result = []; foldedRanges(view.state).between(0, view.state.doc.length, (from, to) => result.push([from, to])); return result;
      };
      const originalTheme = document.documentElement.getAttribute('data-theme');
      try {
        const source = '{\n  "nested": {\n    "value": 1\n  },\n  "single": {"x":2},\n  "array": [\n    1,\n    2\n  ]\n}';
        const view = await makeView(source, 'JSON');
        let guides = entries(view, 'JSON');
        assert.match(guides.get(3), /background-position:0ch 0,2ch 0/, JSON.stringify({ lines: [...guides.keys()], blocks: view.viewportLineBlocks.map((block) => view.state.doc.lineAt(block.from).number), ranges: view.visibleRanges }));
        assert.match(guides.get(4), /background-size:1px 100%,1px 50%/);
        for (const line of [5, 6, 7, 8, 9]) assert.match(guides.get(line), /background-position:0ch 0;/, 'single-line objects and arrays add no guide');
        assert.equal(guides.has(1), false);
        const state = view.state;
        await act(async () => { view.requestMeasure(); await settle(); });
        assertEditingState(view.state, state);
        const decorated = view.dom.querySelector('.cm-line.cm-structure-guides');
        assert.ok(decorated);
        assert.equal(window.getComputedStyle(decorated).paddingLeft, '12px');
        assert.equal(window.getComputedStyle(decorated).backgroundOrigin, 'content-box');
        assert.equal(window.getComputedStyle(decorated).backgroundRepeat, 'no-repeat');
        assert.equal(view.dom.querySelectorAll('.cm-structure-guides:not(.cm-line)').length, 0, 'guides add no DOM elements');
        for (const theme of ['light', 'dark']) {
          document.documentElement.setAttribute('data-theme', theme);
          assert.equal(window.getComputedStyle(decorated).getPropertyValue('--cm-structure-guide-color').replace(/\s/g, ''), 'color-mix(insrgb,var(--cm-gutter-text)35%,transparent)');
        }
        await act(async () => { view.dispatch({ changes: { from: view.state.doc.line(2).from, insert: '  ' } }); forceParsing(view, view.state.doc.length, 1000); await settle(); });
        assert.match(entries(view, 'JSON').get(3), /background-position:0ch 0,4ch 0/);
        await act(async () => { undo(view); forceParsing(view, view.state.doc.length, 1000); await settle(); });
        assert.equal(view.state.doc.toString(), source);
        assert.match(entries(view, 'JSON').get(3), /background-position:0ch 0,2ch 0/);
        await act(async () => { redo(view); undo(view); forceParsing(view, view.state.doc.length, 1000); await settle(); });
        const plain = await makeView(source, 'JSON', false);
        for (const line of [2, 6]) {
          for (const editorView of [view, plain]) await act(async () => {
            editorView.dispatch({ selection: { anchor: editorView.state.doc.line(line).from } });
            assert.equal(foldCode(editorView), true); await settle();
          });
          assert.deepEqual(ranges(view), ranges(plain));
          assert.ok(ranges(view).length > 0);
          assert.equal(view.state.doc.toString(), source);
          if (line === 2) {
            guides = entries(view, 'JSON');
            assert.equal(guides.has(3), false, 'folded content has no guide decorations');
            assert.equal(guides.has(4), false);
          }
          for (const editorView of [view, plain]) await act(async () => { assert.equal(unfoldCode(editorView), true); await settle(); });
          assert.deepEqual(ranges(view), []); assert.deepEqual(ranges(plain), []);
          assert.equal(undoDepth(view.state), undoDepth(plain.state));
        }
        const xmlView = await makeView('<root>\n\t<child>\n\t\ttext\n\t</child>\n\t<empty/>\n\t<inline>ok</inline>\n</root>', 'XML');
        guides = entries(xmlView, 'XML');
        assert.match(guides.get(3), /background-position:0ch 0,4ch 0/);
        for (const line of [5, 6]) assert.match(guides.get(line), /background-position:0ch 0;/);
        const single = await makeView('{"a": {"b":1}}', 'JSON');
        assert.equal(entries(single, 'JSON').size, 0);
        const array = await makeView('[\n  1,\n  2\n]', 'JSON');
        assert.equal(entries(array, 'JSON').size, 0);
        const text = await makeView(source, 'TEXT');
        assert.equal(text.dom.querySelector('.cm-structure-guides'), null);
      } finally {
        for (const view of mounted) view.destroy();
        host.remove();
        window.HTMLElement.prototype.getBoundingClientRect = originalRect;
        for (const [property, descriptor] of Object.entries(originalHeights)) Object.defineProperty(window.HTMLElement.prototype, property, descriptor);
        if (originalTheme === null) document.documentElement.removeAttribute('data-theme');
        else document.documentElement.setAttribute('data-theme', originalTheme);
      }
    });
    await t.test('structural guide decorations are limited to viewport lines even inside a large enclosing object', async () => {
      const { EditorState } = await import('@codemirror/state');
      const { json } = await import('@codemirror/lang-json');
      const { forceParsing } = await import('@codemirror/language');
      const { structureGuideDecorations } = await import('../src/structureGuides.js');
      const source = '{\n  "items": [\n' + Array.from({ length: 300 }, (_, index) => '    {\n      "value":' + index + '\n    }').join(',\n') + '\n  ]\n}';
      const host = document.createElement('div'); document.body.append(host);
      const view = new EditorView({ parent: host, state: EditorState.create({ doc: source, extensions: [json()] }) });
      try {
        await act(async () => { assert.equal(forceParsing(view, view.state.doc.length, 1000), true); await settle(); });
        const doc = view.state.doc;
        const first = 450, last = 460;
        const viewport = { state: view.state,
          visibleRanges: [{ from: doc.line(first).from, to: doc.line(last).to }],
          viewportLineBlocks: Array.from({ length: last - first + 1 }, (_, offset) => ({ from: doc.line(first + offset).from })),
        };
        let count = 0;
        structureGuideDecorations(viewport, 'JSON').between(0, doc.length, (from, to, value) => {
          assert.ok(from >= doc.line(first).from && from <= doc.line(last).from);
          assert.match(value.spec.attributes.style, /background-position:0ch 0/, 'the enclosing offscreen object still supplies a guide');
          count++;
        });
        assert.equal(count, last - first + 1);
        assert.ok(count < doc.lines / 50);
      } finally { view.destroy(); host.remove(); }
    });
    await act(async () => { root.render(React.createElement(React.StrictMode, null, React.createElement(App))); await settle(); });
    await t.test('tree menu buttons stay hidden when disabled and retain hover and focus visibility in both themes', () => {
      const row = document.createElement('div');
      row.className = 'tree-node';
      const menu = document.createElement('button');
      menu.className = 'node-menu-button icon-button';
      row.append(menu);
      document.body.append(row);
      const originalStyles = stylesheet.textContent;
      const originalTheme = document.documentElement.getAttribute('data-theme');
      // jsdom does not reliably simulate these browser states. Class selectors
      // exercise the same rules and preserve their CSS specificity.
      stylesheet.textContent = originalStyles.replaceAll(':hover', '.test-hover').replaceAll(':focus-within', '.test-focus-within');
      try {
        for (const theme of ['light', 'dark']) {
          document.documentElement.setAttribute('data-theme', theme);
          for (const disabled of [false, true]) {
            menu.disabled = disabled;
            assert.equal(window.getComputedStyle(menu).opacity, '0', theme + ': hidden outside hover/focus');
            for (const state of ['test-hover', 'test-focus-within']) {
              row.classList.add(state);
              assert.equal(window.getComputedStyle(menu).opacity, '1', theme + ': visible while ' + state);
              assert.equal(window.getComputedStyle(menu).color, 'var(--button-text)');
              row.classList.remove(state);
              assert.equal(window.getComputedStyle(menu).opacity, '0');
            }
          }
        }
      } finally {
        stylesheet.textContent = originalStyles;
        if (originalTheme === null) document.documentElement.removeAttribute('data-theme');
        else document.documentElement.setAttribute('data-theme', originalTheme);
        row.remove();
      }
    });
    await t.test('Ctrl/Cmd+F with Russian layout opens only the focused tree search and Escape restores the heading', async () => {
      for (const element of [tree(), responseTree()]) {
        assert.equal(element.querySelector('input[type="search"]'), null);
        const heading = element.querySelector('.panel-heading');
        const actions = heading.querySelector('.tree-heading-actions');
        const height = window.getComputedStyle(heading).height;
        await act(async () => { element.focus(); });
        const event = await searchKey(element, 'а', { code: 'KeyF', ...(element === tree() ? { ctrlKey: true } : { metaKey: true }) });
        const input = element.querySelector('input[type="search"]');
        assert.equal(event.defaultPrevented, true);
        assert.equal(document.activeElement, input);
        assert.equal(input.closest('.panel-heading'), heading);
        assert.equal(heading.querySelector('.tree-heading-actions'), actions);
        assert.equal(actions.querySelectorAll('button').length, 2);
        assert.equal(heading.querySelector(':scope > span'), null);
        assert.equal(window.getComputedStyle(heading).height, height);
        assert.equal((element === tree() ? responseTree() : tree()).querySelector('input[type="search"]'), null);
        await searchKey(input, 'Escape');
        assert.equal(element.querySelector('input[type="search"]'), null);
        assert.equal(document.activeElement, element);
        assert.equal(heading.querySelector(':scope > span').textContent, element === tree() ? 'scenarios/' : '__files/');
      }
    });
    await t.test('scenarios initial GET loads once in StrictMode, has no demo fallback and retries errors', async () => {
      assert.equal(scenarioCalls.length, 1);
      assert.equal(scenarioFileCalls.length, 0);
      assert.ok(tree().querySelector('[role="status"]'));
      assert.ok(node(tree(), 'from-petya') === null, 'node is absent');
      assert.equal(mappingPane().querySelector('.cm-editor'), null);
      await act(async () => { scenarioGate.resolve(); await settle(); });
      assert.match(tree().querySelector('[role="alert"]').textContent, /UNAVAILABLE/);
      assert.ok(node(tree(), 'from-petya') === null, 'node is absent');
      scenarioFault = null;
      scenarioGate = null;
      await click(tree().querySelector('.tree-load-state button'));
      assert.equal(scenarioCalls.length, 2);
      assert.ok(node(tree(), 'from-petya'));
      assert.ok(node(tree(), initialMapping) === null, 'node is absent');
    });
    const expandScenarios = async () => {
      let closed;
      while ((closed = tree().querySelector('button[aria-label^="Раскрыть "]'))) await click(closed);
    };
    await t.test('scenarios render all metadata and use backend flags instead of guessing from mappings names', async () => {
      scenarioEntries.push(
        { name: 'server-flag', type: 'directory', isScenario: true, children: [] },
        { name: 'server-group', type: 'directory', isScenario: false, children: [
          { name: 'mappings', type: 'directory', isScenario: false, children: [
            { name: 'deep', type: 'directory', isScenario: false, children: [{ name: 'note.txt', type: 'file' }] },
          ] },
        ] },
      );
      await click(tree().querySelector('.tree-refresh-button'));
      await browse(tree(), 'SERVER-');
      assert.ok(node(tree(), 'server-flag').querySelector('.scenario-icon'));
      assert.ok(node(tree(), 'server-group').querySelector('.scenario-icon') === null, 'node is absent');
      assert.ok(node(tree(), 'server-group/mappings/deep/note.txt'));
      const calls = scenarioCalls.length;
      await browse(tree(), '');
      await expandScenarios();
      await openNode(node(tree(), initialMapping));
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/' + initialMapping);
      assert.equal(editor(mappingPane()).state.readOnly, false);
      assert.ok(mappingPane().querySelector('.cm-editor'));
      assert.equal(button(mappingPane(), 'Сохранить').disabled, true);
      assert.equal(tree().querySelector('.tree-add-button').disabled, false);
      assert.ok(tree().querySelector('.node-menu-button'));
      await act(async () => {
        node(tree(), initialMapping).dispatchEvent(new window.MouseEvent('contextmenu', { bubbles: true, cancelable: true }));
        await settle();
      });
      const menu = document.querySelector('[role="menu"]');
      assert.ok(menu);
      assert.equal([...menu.querySelectorAll('[role="menuitem"]')].map((button) => button.textContent).join(','), 'Переименовать,Удалить');
      await act(async () => { document.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Escape', bubbles: true })); await settle(); });
      assert.equal(scenarioCalls.length, calls);
    });
    await t.test('scenario refresh closes search and preserves selected rows, expansion, viewport and scroll while loading', async () => {
      await browse(tree(), 'kasko');
      await openNode(node(tree(), initialMapping));
      const viewport = tree().querySelector('[role="tree"]');
      const scroller = viewport.firstElementChild;
      await act(async () => { scroller.scrollTop = 48; scroller.dispatchEvent(new window.Event('scroll')); await settle(); });
      const offset = scroller.scrollTop;
      scenarioGate = deferred();
      await click(tree().querySelector('.tree-refresh-button'));
      assert.ok(tree().querySelector('[role="status"]'));
      assert.ok(node(tree(), initialMapping).classList.contains('selected'));
      assert.equal(tree().querySelector('[role="tree"]'), viewport);
      assert.equal(tree().querySelector('input[type="search"]'), null);
      await act(async () => { scenarioGate.resolve(); await settle(); });
      scenarioGate = null;
      assert.equal(tree().querySelector('[role="tree"]'), viewport);
      assert.equal(scroller.scrollTop, offset);
      assert.ok(node(tree(), initialMapping).classList.contains('selected'));
      await browse(tree(), '');
      assert.ok(node(tree(), initialMapping));
    });
    await t.test('scenario refresh failures keep the loaded tree and selection until a successful retry', async () => {
      const viewport = tree().querySelector('[role="tree"]');
      for (const fault of [
        { status: 403, body: { error: { code: 'FORBIDDEN_PATH', message: 'Link rejected' } } },
        { network: true }, { invalidJson: true },
        { status: 200, body: { entries: [{ name: 'bad', type: 'directory', children: [] }] } },
      ]) {
        scenarioFault = fault;
        await click(tree().querySelector('.tree-refresh-button'));
        assert.ok(tree().querySelector('[role="alert"]'));
        assert.equal(tree().querySelector('[role="tree"]'), viewport);
        assert.ok(node(tree(), initialMapping).classList.contains('selected'));
        assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/' + initialMapping);
      }
      scenarioFault = null;
      await click(tree().querySelector('.tree-load-state button'));
      assert.equal(tree().querySelector('[role="alert"]'), null);
      assert.ok(node(tree(), initialMapping).classList.contains('selected'));
    });
    await t.test('empty scenarios show an explicit empty state and removed selections clear after successful GET', async () => {
      const previous = scenarioEntries;
      scenarioEntries = [];
      await click(tree().querySelector('.tree-refresh-button'));
      assert.match(tree().querySelector('.tree-empty').textContent, /Каталог пуст/);
      assert.equal(tree().querySelector('.selected'), null);
      assert.equal(mappingPane().querySelector('.editor-path').title, '');
      assert.equal(document.querySelector('input[role="switch"]').disabled, true);
      scenarioEntries = previous;
      await click(tree().querySelector('.tree-refresh-button'));
      await expandScenarios();
      await openNode(node(tree(), 'osago/success'));
      const count = scenarioCalls.length;
      await click(document.querySelector('input[role="switch"]'));
      assert.equal(scenarioCalls.length, count);
      await openNode(node(tree(), initialMapping));
      assert.equal(document.querySelector('.other-active-scenario .scenario-path').textContent, 'osago/success');
      assert.equal(lifecycleState.activeScenario, 'osago/success');
      assert.equal(lifecycleCalls.at(-1).action, 'activate');
      assert.ok(scenarioCalls.every(({ options }) => options.method === 'GET'));
    });
    await t.test('initial load performs one full-tree GET even in StrictMode and errors never use demo fallback', async () => {
      assert.ok(responseTree().querySelector('[role="status"]'));
      assert.ok(node(responseTree(), 'responses') === null, 'node is absent');
      assert.equal(responsePane().querySelector('.cm-editor'), null);
      assert.equal(apiCalls.length, 1);
      assert.equal(apiCalls[0].kind, 'dir');
      await act(async () => { rootGate.resolve(); await settle(); });
      assert.match(responseTree().querySelector('[role="alert"]').textContent, /UNAVAILABLE/);
      assert.ok(node(responseTree(), 'responses') === null, 'node is absent');
      gates.delete('dir:');
      rootUnavailable = false;
      await click(responseTree().querySelector('.tree-load-state button'));
      assert.ok(node(responseTree(), 'responses'));
      assert.ok(node(responseTree(), initialResponse) === null, 'node is absent');
      assert.equal(apiCalls.length, 2);
      assert.ok(apiCalls.every((call) => call.kind === 'dir' && call.path === ''));
    });
    await t.test('search finds a deep file in collapsed folders without filtering nodes or issuing HTTP requests', async () => {
      assert.equal(node(responseTree(), 'responses/deep'), null);
      const calls = apiCalls.length;
      await search(responseTree(), 'LIVE.XML');
      for (const path of ['responses', 'responses/deep', 'responses/deep/live.xml', 'templates']) assert.ok(node(responseTree(), path));
      assert.ok(node(responseTree(), 'responses/deep/live.xml').classList.contains('search-match'));
      assert.equal(apiCalls.length, calls);
      assert.equal(treeScrolls.at(-1).id, 'responses/deep/live.xml');
      await searchKey(responseTree().querySelector('input[type="search"]'), 'Escape');
      assert.equal(responseTree().querySelector('input[type="search"]'), null);
      assert.equal(responseTree().querySelector('.search-match'), null);
      assert.ok(node(responseTree(), 'responses/deep/live.xml'), 'search expansion is retained on closing');
      await openNode(node(responseTree(), 'responses/deep').querySelector('.disclosure'));
      await openNode(node(responseTree(), 'templates').querySelector('.disclosure'));
      assert.ok(node(responseTree(), initialResponse));
      assert.equal(node(responseTree(), 'responses/deep/live.xml'), null);
      assert.equal(apiCalls.length, calls);
      await openNode(node(responseTree(), initialResponse));
      assert.equal(editor(responsePane()).state.doc.toString(), demoDocuments[initialResponse]);
      assert.equal(apiCalls.filter((call) => call.kind === 'file').length, 1);
    });
    await t.test('full-tree refresh keeps existing rows, expansion, viewport and scroll position', async () => {
      const extraFiles = Array.from({ length: 20 }, (_, index) => ({ id: 'scroll-' + index + '.txt', name: 'scroll-' + index + '.txt' }));
      apiNodes.push(...extraFiles);
      await click(responseTree().querySelector('.tree-refresh-button'));
      const viewport = responseTree().querySelector('[role="tree"]');
      const scroller = viewport.firstElementChild;
      const rows = ['responses', 'templates', 'formats'].map((path) => node(responseTree(), path));
      const height = viewport.style.height;
      const view = editor(responsePane());
      await act(async () => {
        scroller.scrollTop = 24;
        scroller.dispatchEvent(new window.Event('scroll', { bubbles: true }));
        await settle();
      });
      const gate = deferred();
      gates.set('dir:', gate);
      const refresh = responseTree().querySelector('.tree-refresh-button');
      const refreshIcon = refresh.querySelector('svg');
      const iconWidth = window.getComputedStyle(refreshIcon).width;
      const buttonWidth = window.getComputedStyle(refresh).width;
      try {
        await click(refresh);
        assert.equal(refresh.querySelector('svg'), refreshIcon);
        assert.equal(refresh.textContent, '');
        assert.equal(refresh.disabled, true);
        assert.equal(refresh.getAttribute('aria-label'), 'Обновить дерево __files');
        assert.equal(refresh.classList.contains('is-loading'), false);
        await act(async () => { await new Promise((resolve) => setTimeout(resolve, 280)); });
        assert.equal(refresh.classList.contains('is-loading'), true);
        assert.equal(refresh.querySelector('svg'), refreshIcon);
        assert.equal(window.getComputedStyle(refreshIcon).width, iconWidth);
        assert.equal(window.getComputedStyle(refresh).width, buttonWidth);
        const status = responseTree().querySelector('.tree-load-state [role="status"]');
        assert.ok(status);
        // jsdom does not lay out flex children. The transient status must be out of flow.
        assert.equal(window.getComputedStyle(status).position, 'absolute');
        const calls = apiCalls.length;
        for (let i = 0; i < 2; i++) await openNode(node(responseTree(), 'formats').querySelector('.disclosure'));
        assert.equal(apiCalls.length, calls);
        const assertStable = () => {
          assert.equal(responseTree().querySelector('[role="tree"]'), viewport);
          assert.equal(viewport.firstElementChild, scroller);
          assert.equal(viewport.style.height, height);
          assert.equal(scroller.scrollTop, 24);
          for (const row of rows) assert.equal(node(responseTree(), row.title), row);
          assert.ok(node(responseTree(), initialResponse));
          assert.ok(node(responseTree(), 'templates/policy.json'));
          assert.ok(node(responseTree(), 'formats/result.xml') === null, 'node is absent');
          assert.equal(editor(responsePane()), view);
        };
        assertStable();
        await act(async () => { gate.resolve(); await settle(); });
        assert.equal(refresh.classList.contains('is-loading'), false);
        assert.equal(refresh.disabled, false);
        assert.equal(refresh.querySelector('svg'), refreshIcon);
        assertStable();
      } finally {
        gate.resolve();
        gates.delete('dir:');
        apiNodes.splice(apiNodes.length - extraFiles.length);
        await click(responseTree().querySelector('.tree-refresh-button'));
        await act(async () => {
          scroller.scrollTop = 0;
          scroller.dispatchEvent(new window.Event('scroll', { bubbles: true }));
          await settle();
        });
      }
    });
    await t.test('failed full-tree refresh preserves the loaded structure and editor until successful retry', async () => {
      const row = node(responseTree(), 'responses');
      const view = editor(responsePane());
      faults.set('dir:', { status: 403, body: { error: { code: 'ACCESS_DENIED', message: 'Nested directory denied' } } });
      await click(responseTree().querySelector('.tree-refresh-button'));
      assert.match(responseTree().querySelector('[role="alert"]').textContent, /ACCESS_DENIED/);
      assert.equal(node(responseTree(), 'responses'), row);
      assert.ok(node(responseTree(), initialResponse));
      assert.equal(editor(responsePane()), view);
      faults.delete('dir:');
      await click(responseTree().querySelector('.tree-load-state button'));
      assert.equal(responseTree().querySelector('[role="alert"]'), null);
      assert.equal(node(responseTree(), 'responses'), row);
    });
    await t.test('reload errors preserve the loaded document and the API error code', async () => {
      const view = editor(responsePane());
      for (const [status, code] of [[404, 'NOT_FOUND'], [413, 'FILE_TOO_LARGE'], [415, 'UNSUPPORTED_TEXT']]) {
        faults.set('file:' + initialResponse, { status, body: { error: { code, message: 'Read failed' } } });
        await click(responsePane().querySelector('.reload-actions button[aria-label]'));
        assert.equal(editor(responsePane()), view);
        assert.match(responsePane().querySelector('[role="alert"]').textContent, new RegExp(code));
        assert.equal(button(responsePane(), '\u0421\u043e\u0445\u0440\u0430\u043d\u0438\u0442\u044c').disabled, true);
      }
      faults.delete('file:' + initialResponse);
      await click(responsePane().querySelector('.editor-load-error button'));
      assert.equal(editor(responsePane()).state.doc.toString(), demoDocuments[initialResponse]);
    });
    await t.test('late file responses cannot replace a more recently selected file', async () => {
      const gate = deferred();
      gates.set('file:responses/auth.json', gate);
      await openNode(node(responseTree(), 'responses/auth.json'));
      assert.ok(responsePane().querySelector('[role="status"]'));
      assert.equal(responsePane().querySelector('.cm-editor'), null);
      await openNode(node(responseTree(), 'responses/tariff-error.json'));
      assert.equal(editor(responsePane()).state.doc.toString(), demoDocuments['responses/tariff-error.json']);
      await act(async () => { gate.resolve(); await settle(); });
      assert.equal(editor(responsePane()).state.doc.toString(), demoDocuments['responses/tariff-error.json']);
      gates.delete('file:responses/auth.json');
      await openNode(node(responseTree(), initialResponse));
    });
    await t.test('repeat reads show updated disk text without restoring stale CodeMirror state', async () => {
      const updated = '{\r\n  "fresh": true\r\n}\r\n';
      contents[initialResponse] = updated;
      const calls = apiCalls.length;
      await openNode(node(responseTree(), initialResponse));
      assert.equal(apiCalls.length, calls);
      assert.equal(editor(responsePane()).state.doc.toString(), demoDocuments[initialResponse]);
      await click(responsePane().querySelector('.reload-actions button[aria-label]'));
      assert.equal(editor(responsePane()).state.doc.toString(), updated.replaceAll('\r\n', '\n'));
      contents[initialResponse] = demoDocuments[initialResponse];
      await click(responsePane().querySelector('.reload-actions button[aria-label]'));
      assert.equal(editor(responsePane()).state.doc.toString(), demoDocuments[initialResponse]);
      assert.equal(undoDepth(editor(responsePane()).state), 0);
    });
    await t.test('response files enable editing, PUT and the existing structural menus', async () => {
      const original = editor(responsePane()).state.sliceDoc();
      const treeCalls = apiCalls.filter((call) => call.kind === 'dir').length;
      assert.equal(editor(responsePane()).state.readOnly, false);
      assert.equal(responsePane().querySelector('.cm-content').getAttribute('contenteditable'), 'true');
      await edit(responsePane(), 'editable server text');
      assert.ok(responsePane().querySelector('.save-button.is-dirty'));
      assert.equal(responseTree().querySelector('.tree-add-button').disabled, false);
      assert.ok(responseTree().querySelector('.node-menu-button'));
      await act(async () => {
        node(responseTree(), initialResponse).dispatchEvent(new window.MouseEvent('contextmenu', { bubbles: true, cancelable: true }));
        await settle();
      });
      assert.ok(document.querySelector('[role="menu"]'));
      await act(async () => { document.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Escape', bubbles: true })); await settle(); });
      await keypress(responsePane(), 's');
      assert.equal(contents[initialResponse], 'editable server text');
      assert.equal(apiCalls.filter((call) => call.kind === 'dir').length, treeCalls);
      assert.equal(responsePane().querySelector('.save-button.is-dirty'), null);
      assert.ok(undoDepth(editor(responsePane()).state) > 0);
      contents[initialResponse] = original;
      await click(responsePane().querySelector('.reload-actions button[aria-label]'));
    });
    await t.test('full-tree refresh discovers empty folders and expansion remains local', async () => {
      apiNodes.push({ id: 'empty-on-disk', name: 'empty-on-disk', children: [] });
      const before = editor(responsePane());
      await click(responseTree().querySelector('.tree-refresh-button'));
      assert.ok(node(responseTree(), 'empty-on-disk'));
      assert.equal(apiCalls.some((call) => call.path === 'empty-on-disk'), false);
      const calls = apiCalls.length;
      await openNode(node(responseTree(), 'empty-on-disk').querySelector('.disclosure'));
      assert.equal(apiCalls.length, calls);
      assert.ok(node(responseTree(), 'empty-on-disk').querySelector('.disclosure').classList.contains('is-open'));
      assert.equal(editor(responsePane()), before);
      apiNodes.splice(apiNodes.findIndex((node) => node.id === 'empty-on-disk'), 1);
      await click(responseTree().querySelector('.tree-refresh-button'));
      assert.ok(node(responseTree(), 'empty-on-disk') === null, 'node is absent');
    });
    await t.test('network and invalid-response failures stay visible until successful retry', async () => {
      for (const fault of [{ network: true }, { status: 200, invalidJson: true }, { status: 200, body: {} }]) {
        faults.set('file:' + initialResponse, fault);
        await click(responsePane().querySelector('.reload-actions button[aria-label]'));
        assert.ok(responsePane().querySelector('[role="alert"]'));
        assert.ok(editor(responsePane()));
      }
      faults.delete('file:' + initialResponse);
      await click(responsePane().querySelector('.editor-load-error button'));
      assert.equal(editor(responsePane()).state.doc.toString(), demoDocuments[initialResponse]);
    });
    const saveButton = () => button(responsePane(), 'Сохранить');
    const reloadButton = () => responsePane().querySelector('.reload-actions button[aria-label]');
    let allowReload = true;
    const reloadConfirmations = [];
    window.confirm = (message) => { reloadConfirmations.push(message); return allowReload; };
    const restoreResponse = async (path) => {
      await openNode(node(responseTree(), path));
      await click(reloadButton());
    };
    await t.test('PUT keeps newer edits dirty and blocks duplicate saves of the same file', async () => {
      await openNode(node(responseTree(), initialResponse));
      const original = contents[initialResponse];
      const gate = deferred();
      gates.set('save:' + initialResponse, gate);
      const calls = () => apiCalls.filter((call) => call.kind === 'save' && call.path === initialResponse);
      const before = calls().length;
      await edit(responsePane(), 'first snapshot');
      await click(saveButton());
      assert.equal(saveButton().disabled, true);
      assert.equal(reloadButton().disabled, true);
      assert.equal(editor(responsePane()).state.readOnly, false);
      assert.ok(responsePane().querySelector('.save-button.is-dirty'));
      await keypress(responsePane(), 's');
      await keypress(responsePane(), 's');
      assert.equal(calls().length, before + 1);
      await edit(responsePane(), 'newer local draft');
      const pendingState = editor(responsePane()).state;
      await openNode(node(responseTree(), 'responses/auth.json'));
      const otherOriginal = contents['responses/auth.json'];
      await edit(responsePane(), 'other file');
      await keypress(responsePane(), 's');
      assert.equal(contents['responses/auth.json'], 'other file');
      await openNode(node(responseTree(), initialResponse));
      assert.equal(editor(responsePane()).state.doc.toString(), pendingState.doc.toString());
      assert.equal(undoDepth(editor(responsePane()).state), undoDepth(pendingState));
      await act(async () => { gate.resolve(); await settle(); });
      gates.delete('save:' + initialResponse);
      assert.equal(contents[initialResponse], 'first snapshot');
      assert.equal(editor(responsePane()).state.doc.toString(), 'newer local draft');
      assert.ok(responsePane().querySelector('.save-button.is-dirty'));
      await click(historyButton(responsePane(), 'Undo'));
      assert.equal(editor(responsePane()).state.doc.toString(), 'first snapshot');
      assert.equal(responsePane().querySelector('.save-button.is-dirty'), null);
      await click(historyButton(responsePane(), 'Redo'));
      await keypress(responsePane(), 's');
      assert.equal(contents[initialResponse], 'newer local draft');
      assert.equal(responsePane().querySelector('.save-button.is-dirty'), null);
      assert.ok(undoDepth(editor(responsePane()).state) > 0);
      contents[initialResponse] = original;
      contents['responses/auth.json'] = otherOriginal;
      await restoreResponse('responses/auth.json');
      await restoreResponse(initialResponse);
    });
    await t.test('PUT failures preserve the draft, native history and close warning until retry succeeds', async () => {
      const original = contents[initialResponse];
      await edit(responsePane(), 'unsaved failure draft');
      const view = editor(responsePane());
      const depth = undoDepth(view.state);
      const warned = () => {
        const event = new window.Event('beforeunload', { cancelable: true });
        window.dispatchEvent(event);
        return event.defaultPrevented;
      };
      for (const fault of [
        { status: 403, body: { error: { code: 'ACCESS_DENIED', message: 'Write denied' } } },
        { status: 413, body: { error: { code: 'FILE_TOO_LARGE', message: 'Too large' } } },
        { status: 500, body: { error: { code: 'IO_ERROR', message: 'Write failed' } } },
        { network: true }, { status: 200, invalidJson: true }, { status: 200, body: { saved: false } },
      ]) {
        faults.set('save:' + initialResponse, fault);
        await click(saveButton());
        assert.ok(responsePane().querySelector('.editor-save-error[role="alert"]'));
        assert.equal(editor(responsePane()), view);
        assert.equal(view.state.doc.toString(), 'unsaved failure draft');
        assert.equal(undoDepth(view.state), depth);
        assert.ok(responsePane().querySelector('.save-button.is-dirty'));
        assert.equal(contents[initialResponse], original);
        assert.equal(warned(), true);
      }
      faults.delete('save:' + initialResponse);
      await keypress(responsePane(), 's');
      assert.equal(responsePane().querySelector('.editor-save-error'), null);
      assert.equal(responsePane().querySelector('.save-button.is-dirty'), null);
      assert.equal(undoDepth(editor(responsePane()).state), depth);
      assert.equal(warned(), false);
      contents[initialResponse] = original;
      await restoreResponse(initialResponse);
    });
    await t.test('cached documents keep drafts and undo redo through reselection and tree refresh', async () => {
      const original = contents[initialResponse];
      await edit(responsePane(), 'first draft');
      await edit(responsePane(), 'second draft');
      await click(historyButton(responsePane(), 'Undo'));
      const view = editor(responsePane());
      const depth = undoDepth(view.state);
      const redo = redoDepth(view.state);
      await act(async () => { view.dispatch({ selection: { anchor: 1, head: 3 } }); await settle(); });
      const reads = () => apiCalls.filter((call) => call.kind === 'file' && call.path === initialResponse).length;
      const before = reads();
      contents[initialResponse] = 'external update';
      await openNode(node(responseTree(), initialResponse));
      assert.equal(editor(responsePane()), view);
      for (let index = 0; index < 2; index++) await openNode(node(responseTree(), 'responses').querySelector('.disclosure'));
      await click(responseTree().querySelector('.tree-refresh-button'));
      assert.equal(editor(responsePane()), view);
      await openNode(node(responseTree(), 'responses/auth.json'));
      await openNode(node(responseTree(), initialResponse));
      assert.equal(reads(), before);
      assert.equal(editor(responsePane()).state.doc.toString(), 'first draft');
      assert.equal(undoDepth(editor(responsePane()).state), depth);
      assert.equal(redoDepth(editor(responsePane()).state), redo);
      assert.equal(editor(responsePane()).state.selection.main.anchor, 1);
      assert.equal(editor(responsePane()).state.selection.main.head, 3);
      await click(historyButton(responsePane(), 'Redo'));
      assert.equal(editor(responsePane()).state.doc.toString(), 'second draft');
      await click(historyButton(responsePane(), 'Undo'));
      contents[initialResponse] = original;
      await restoreResponse(initialResponse);
    });
    await t.test('explicit dirty reload asks before losing edits and a failed GET keeps native history', async () => {
      const original = contents[initialResponse];
      await edit(responsePane(), 'reload draft');
      const view = editor(responsePane());
      const depth = undoDepth(view.state);
      const calls = apiCalls.length;
      const confirmations = reloadConfirmations.length;
      allowReload = false;
      await click(reloadButton());
      assert.equal(apiCalls.length, calls);
      assert.equal(reloadConfirmations.length, confirmations + 1);
      assert.equal(editor(responsePane()), view);
      assert.equal(view.state.doc.toString(), 'reload draft');
      assert.equal(undoDepth(view.state), depth);
      allowReload = true;
      const gate = deferred();
      gates.set('file:' + initialResponse, gate);
      faults.set('file:' + initialResponse, { status: 404, body: { error: { code: 'NOT_FOUND', message: 'Deleted' } } });
      await click(reloadButton());
      assert.equal(editor(responsePane()), view);
      assert.equal(view.state.readOnly, true);
      await edit(responsePane(), 'must not overwrite during GET');
      assert.equal(view.state.doc.toString(), 'reload draft');
      await keypress(responsePane(), 's');
      await act(async () => { gate.resolve(); await settle(); });
      gates.delete('file:' + initialResponse);
      faults.delete('file:' + initialResponse);
      assert.equal(editor(responsePane()), view);
      assert.equal(view.state.readOnly, false);
      assert.equal(view.state.doc.toString(), 'reload draft');
      assert.equal(undoDepth(view.state), depth);
      assert.ok(responsePane().querySelector('.save-button.is-dirty'));
      assert.match(responsePane().querySelector('.editor-load-error').textContent, /NOT_FOUND/);
      contents[initialResponse] = 'fresh disk text';
      await click(responsePane().querySelector('.editor-load-error button'));
      assert.equal(editor(responsePane()).state.doc.toString(), 'fresh disk text');
      assert.equal(undoDepth(editor(responsePane()).state), 0);
      assert.equal(responsePane().querySelector('.save-button.is-dirty'), null);
      contents[initialResponse] = original;
      await restoreResponse(initialResponse);
    });
    await t.test('reloading one file does not reset another document history', async () => {
      await openNode(node(responseTree(), 'responses/auth.json'));
      await edit(responsePane(), 'auth history');
      const depth = undoDepth(editor(responsePane()).state);
      await openNode(node(responseTree(), initialResponse));
      await click(reloadButton());
      await openNode(node(responseTree(), 'responses/auth.json'));
      assert.equal(editor(responsePane()).state.doc.toString(), 'auth history');
      assert.equal(undoDepth(editor(responsePane()).state), depth);
      await click(historyButton(responsePane(), 'Undo'));
      assert.equal(responsePane().querySelector('.save-button.is-dirty'), null);
      await restoreResponse('responses/auth.json');
      await openNode(node(responseTree(), initialResponse));
    });
    await t.test('a disk deletion and directory refresh never destroy an open draft', async () => {
      const path = 'responses/auth.json';
      const parent = findNode(apiNodes, 'responses');
      const entry = parent.children.find((item) => item.id === path);
      const original = contents[path];
      await openNode(node(responseTree(), path));
      await edit(responsePane(), 'draft from deleted file');
      const view = editor(responsePane());
      const depth = undoDepth(view.state);
      delete contents[path];
      parent.children.splice(parent.children.indexOf(entry), 1);
      await click(responseTree().querySelector('.tree-refresh-button'));
      assert.ok(node(responseTree(), path) === null, 'node is absent');
      assert.equal(editor(responsePane()), view);
      await click(saveButton());
      assert.match(responsePane().querySelector('.editor-save-error').textContent, /NOT_FOUND/);
      assert.match(responsePane().querySelector('.editor-save-error').textContent, /скопируйте/);
      assert.equal(view.state.doc.toString(), 'draft from deleted file');
      assert.equal(undoDepth(view.state), depth);
      assert.equal(view.contentDOM.getAttribute('contenteditable'), 'true');
      assert.equal(Object.hasOwn(contents, path), false);
      contents[path] = original;
      parent.children.push(entry);
      await click(responseTree().querySelector('.tree-refresh-button'));
      await restoreResponse(path);
      await openNode(node(responseTree(), initialResponse));
    });
    await t.test('LF CRLF and UTF8 BOM survive edits, PUT and subsequent GET without normalization', async () => {
      await openNode(node(responseTree(), 'formats').querySelector('.disclosure'));
      const path = 'formats/result.xml';
      const original = contents[path];
      for (const text of ['<r>\nvalue\n</r>\n', '<r>\r\nvalue\r\n</r>\r\n', '\ufeff<r>\r\nvalue\r\n</r>\r\n', '\ufeff<r>\nvalue\n</r>\n']) {
        contents[path] = text;
        await restoreResponse(path);
        assert.equal(editor(responsePane()).state.sliceDoc(), text.replace(/^\ufeff/, ''));
        await act(async () => {
          editor(responsePane()).dispatch({ changes: { from: editor(responsePane()).state.doc.length, insert: '!' } });
          await settle();
        });
        await click(saveButton());
        assert.equal(contents[path], text + '!');
        assert.equal(apiCalls.filter((call) => call.kind === 'save').at(-1).content, text + '!');
        await click(reloadButton());
        assert.equal(editor(responsePane()).state.sliceDoc(), text.replace(/^\ufeff/, '') + '!');
        if (text.startsWith('\ufeff')) {
          await edit(responsePane(), 'replacement text');
          await keypress(responsePane(), 's');
          assert.equal(contents[path], '\ufeffreplacement text');
        }
      }
      contents[path] = original;
      await restoreResponse(path);
      await openNode(node(responseTree(), 'formats').querySelector('.disclosure'));
      await openNode(node(responseTree(), initialResponse));
    });
    await t.test('mixed line endings show an explicit normalization warning', async () => {
      await openNode(node(responseTree(), 'formats').querySelector('.disclosure'));
      const path = 'formats/notes.txt';
      const original = contents[path];
      contents[path] = 'first\r\nsecond\nthird\r';
      await restoreResponse(path);
      assert.match(responsePane().querySelector('.editor-format-warning').textContent, /CRLF/);
      const calls = apiCalls.length;
      await keypress(responsePane(), 's');
      assert.equal(apiCalls.length, calls);
      assert.equal(contents[path], 'first\r\nsecond\nthird\r');
      await act(async () => {
        editor(responsePane()).dispatch({ changes: { from: editor(responsePane()).state.doc.length, insert: '!' } });
        await settle();
      });
      await keypress(responsePane(), 's');
      assert.equal(contents[path], 'first\r\nsecond\r\nthird\r\n!');
      contents[path] = original;
      await restoreResponse(path);
      await openNode(node(responseTree(), 'formats').querySelector('.disclosure'));
      await openNode(node(responseTree(), initialResponse));
    });
    await t.test('empty text is saved through PUT rather than treated as a missing document', async () => {
      const original = contents[initialResponse];
      await edit(responsePane(), '');
      await keypress(responsePane(), 's');
      assert.equal(contents[initialResponse], '');
      assert.equal(responsePane().querySelector('.save-button.is-dirty'), null);
      contents[initialResponse] = original;
      await restoreResponse(initialResponse);
    });
    await t.test('three columns, paired rows, full-height inspector and three accessible separators', () => {
      for (const id of ['scenarios', 'responses', 'mapping-editor', 'response-editor', 'inspector']) assert.ok(document.querySelector('#' + id + '[data-cell]'));
      assert.equal(document.querySelectorAll('.cm-editor').length, 2);
      assert.equal(document.querySelectorAll('[role="separator"]').length, 3);
      const footer = document.querySelector('.app-footer');
      assert.equal(document.querySelectorAll('.app-footer').length, 1);
      assert.equal(footer.closest('[data-cell]').id, 'responses');
      assert.equal(footer.previousElementSibling, responseTree());
      assert.equal(window.getComputedStyle(footer.parentElement).flexDirection, 'column');
      assert.equal(window.getComputedStyle(footer).flexWrap, 'wrap');
      assert.ok(footer.querySelector('[role="status"]'));
      assert.match(footer.textContent, /Ctrl\+S — сохранить/);
      assert.equal(document.querySelector('.app > .app-footer'), null);
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/' + initialMapping);
      assert.equal(editor(responsePane()).state.doc.toString(), demoDocuments[initialResponse]);
      assert.equal(document.querySelectorAll('[draggable="true"]').length, 0);
      const get = (id) => rect(document.getElementById(id));
      assert.equal(get('scenarios').height, get('mapping-editor').height);
      assert.equal(get('responses').top, get('response-editor').top);
      assert.equal(get('scenarios').width, get('responses').width);
      assert.equal(get('mapping-editor').left, get('response-editor').left);
      assert.equal(get('inspector').top, 0);
      assert.equal(get('inspector').height, mockHeight);
      for (const [id, proportion] of [['scenarios', .17], ['mapping-editor', .50], ['inspector', .33]]) {
        assert.ok(Math.abs(get(id).width / (mockWidth - 10) - proportion) < .001);
      }
      assert.ok(Math.abs(get('scenarios').height / (mockHeight - 6) - .63) < .001);
    });
    await t.test('editor headers keep shared controls and scrollable tabs in one compact row', () => {
      for (const [element, path] of [
        [mappingPane(), 'scenarios/' + initialMapping],
        [responsePane(), '__files/' + initialResponse],
      ]) {
        const heading = element.querySelector('.editor-heading');
        const [historyActions, saveControl, tabs, reloadActions] = heading.children;
        const icon = tabs.querySelector('.is-active .json-icon');
        const pathLabel = tabs.querySelector('.editor-path');
        assert.equal(heading.children.length, 4);
        assert.equal(tabs.getAttribute('role'), 'tablist');
        assert.equal(window.getComputedStyle(tabs).overflowX, 'auto');
        assert.equal(heading.querySelectorAll('[aria-label="Сохранить"]').length, 1);
        assert.ok(historyActions.classList.contains('history-actions'));
        assert.ok(saveControl.classList.contains('save-button'));
        assert.equal(saveControl.getAttribute('aria-label'), 'Сохранить');
        assert.ok(saveControl.querySelector('svg'));
        assert.equal(saveControl.textContent.trim(), '');
        assert.equal(heading.querySelector('.dirty-dot'), null);
        assert.ok(icon.classList.contains('json-icon'));
        assert.ok(pathLabel.classList.contains('editor-path'));
        assert.ok(reloadActions.classList.contains('reload-actions'));
        assert.ok(reloadActions.querySelector('button[aria-label="Перечитать файл"] svg'));
        assert.equal(pathLabel.textContent.trim(), path);
        assert.equal(pathLabel.title, path);
        assert.equal(pathLabel.dir, 'rtl');
        assert.equal(pathLabel.querySelector('bdi').dir, 'ltr');
        assert.equal(heading.querySelector('strong'), null);
        assert.equal(window.getComputedStyle(heading).height, '33px');
        assert.equal(window.getComputedStyle(heading).flexDirection, 'row');
        assert.equal(window.getComputedStyle(heading).alignItems, 'center');
        assert.equal(window.getComputedStyle(pathLabel).fontSize, '14px');
        assert.equal(window.getComputedStyle(icon).fontSize, '13px');
        assert.equal(window.getComputedStyle(pathLabel).textOverflow, 'ellipsis');
        assert.equal(window.getComputedStyle(pathLabel).overflow, 'hidden');
        for (const controls of [historyActions, reloadActions, ...heading.querySelectorAll('button:not([role="tab"])')]) {
          assert.equal(window.getComputedStyle(controls).flexShrink, '0');
        }
        for (const name of ['Undo', 'Redo']) {
          const control = historyButton(element, name);
          assert.ok(control.title);
          assert.equal(control.disabled, true);
        }
        assert.match(saveControl.title, /Ctrl\+S/);
      }
    });
    const layoutBounds = () => Object.fromEntries(['scenarios', 'responses', 'mapping-editor', 'response-editor', 'inspector']
      .map((id) => [id, rect(document.getElementById(id))]));
    const assertAligned = () => {
      const b = layoutBounds();
      assert.equal(b.scenarios.height, b['mapping-editor'].height);
      assert.equal(b.responses.top, b['response-editor'].top);
      assert.equal(b.responses.height, b['response-editor'].height);
      assert.equal(b.scenarios.width, b.responses.width);
      assert.ok(Math.abs(b.inspector.height - mockHeight) < .001);
      assert.ok(Math.abs(b.inspector.right - mockWidth) < .001);
      assert.ok(b.scenarios.width >= 179.9);
      assert.ok(b['mapping-editor'].width >= 319.9);
      assert.ok(b.inspector.width >= 279.9);
      assert.ok(b.scenarios.height >= 139.9);
      assert.ok(b.responses.height >= 139.9);
    };
    await t.test('both column separators and the shared row separator resize with the keyboard', async () => {
      for (const [selector, id, dimension, key] of [
        ['.resize-trees', 'scenarios', 'width', 'ArrowRight'],
        ['.resize-inspector', 'inspector', 'width', 'ArrowLeft'],
        ['.resize-editors', 'mapping-editor', 'height', 'ArrowDown'],
      ]) {
        const before = layoutBounds()[id][dimension];
        await act(async () => {
          document.querySelector(selector).dispatchEvent(new window.KeyboardEvent('keydown', {
            key, bubbles: true, cancelable: true,
          }));
          for (const observer of [...observers]) observer.emit();
          await settle();
        });
        assert.ok(layoutBounds()[id][dimension] > before, id + ' changes its size');
        assertAligned();
      }
    });
    const drag = async (selector, dx, dy) => {
      const handle = document.querySelector(selector);
      const b = rect(handle);
      const x = b.left + b.width / 2;
      const y = b.top + b.height / 2;
      const pointer = (type, clientX, clientY, buttons) => {
        const event = new window.MouseEvent(type, { bubbles: true, cancelable: true, clientX, clientY, buttons });
        Object.defineProperties(event, { pointerId: { value: 1 }, pointerType: { value: 'mouse' }, isPrimary: { value: true } });
        handle.dispatchEvent(event);
      };
      await act(async () => {
        pointer('pointerdown', x, y, 1);
        pointer('pointermove', x + dx, y + dy, 1);
        pointer('pointerup', x + dx, y + dy, 0);
        for (const observer of [...observers]) observer.emit();
        await settle();
      });
    };
    await t.test('dragging all workspace boundaries keeps row alignment and mounted editor/tree state', async () => {
      const top = mappingPane().querySelector('.editor-host');
      const bottom = editor(responsePane());
      const treeElement = tree();
      const responseTreeElement = responseTree();
      await browse(tree(), 'kasko');
      await browse(responseTree(), 'responses');
      for (const [selector, id, dimension, dx, dy] of [
        ['.resize-trees', 'scenarios', 'width', 35, 0],
        ['.resize-inspector', 'inspector', 'width', -30, 0],
        ['.resize-editors', 'mapping-editor', 'height', 0, 40],
      ]) {
        const before = layoutBounds()[id][dimension];
        await drag(selector, dx, dy);
        assert.ok(layoutBounds()[id][dimension] > before, selector + ' responds to pointer dragging');
        assertAligned();
      }
      assert.equal(mappingPane().querySelector('.editor-host'), top);
      assert.equal(editor(responsePane()), bottom);
      assert.equal(tree(), treeElement);
      assert.equal(responseTree(), responseTreeElement);
      assert.equal(tree().querySelector('input').value, 'kasko');
      assert.equal(responseTree().querySelector('input').value, 'responses');
      assert.ok(node(tree(), initialMapping));
      assert.ok(node(responseTree(), initialResponse));
      await browse(tree(), '');
      await browse(responseTree(), '');
    });
    await t.test('dragging beyond workspace edges respects minimum column and row sizes', async () => {
      for (const [selector, dx, dy] of [
        ['.resize-trees', -2000, 0], ['.resize-trees', 2000, 0],
        ['.resize-inspector', 2000, 0], ['.resize-inspector', -2000, 0],
        ['.resize-editors', 0, -2000], ['.resize-editors', 0, 2000],
      ]) {
        await drag(selector, dx, dy);
        assertAligned();
      }
    });
    // Restore the normal viewport before tests that inspect virtualized tree rows.
    await drag('.resize-trees', (mockWidth - 10) * .17 - layoutBounds().scenarios.width, 0);
    await drag('.resize-inspector', layoutBounds().inspector.width - (mockWidth - 10) * .33, 0);
    await drag('.resize-editors', 0, (mockHeight - 6) * .63 - layoutBounds().scenarios.height);
    assertAligned();
    await t.test('Ctrl+F in CodeMirror opens its own search and is not intercepted by either file tree', async () => {
      for (const panel of [tree(), responseTree()]) {
        const input = panel.querySelector('input[type="search"]');
        if (input) await searchKey(input, 'Escape');
      }
      for (const panel of [mappingPane(), responsePane()]) {
        await act(async () => { editor(panel).focus(); });
        await searchKey(panel.querySelector('.cm-content'), 'f', { ctrlKey: true });
        const input = panel.querySelector('.cm-search input');
        assert.ok(input, 'CodeMirror retains its native search');
        assert.equal(tree().querySelector('input[type="search"]'), null);
        assert.equal(responseTree().querySelector('input[type="search"]'), null);
        await searchKey(input, 'Escape');
      }
    });
    await t.test('tree search cycles matching names independently without changing selections, tabs or editor history', async () => {
      const top = editor(mappingPane()); const topState = top.state;
      const bottom = editor(responsePane()); const bottomState = bottom.state;
      const selected = [...tree().querySelectorAll('.tree-node.selected')].map((row) => row.title);
      const scenario = document.querySelector('.scenario-status').outerHTML;
      const tabs = [...document.querySelectorAll('.editor-tabs')].map((strip) => strip.outerHTML);
      const writes = lifecycleCalls.filter(({ options }) => options.method === 'POST').length;
      await search(tree(), 'KaSkO');
      const input = tree().querySelector('input[type="search"]');
      assert.equal(tree().querySelector('.search-match').title, 'from-petya/kasko-success');
      const previous = button(tree(), 'Предыдущее совпадение');
      const next = button(tree(), 'Следующее совпадение');
      assert.equal(previous.disabled, false); assert.equal(next.disabled, false);
      assert.ok(previous.querySelector('svg')); assert.ok(next.querySelector('svg'));
      for (const [control, path] of [[previous, 'from-petya/kasko-error'], [next, 'from-petya/kasko-success'], [next, 'from-petya/kasko-error'], [previous, 'from-petya/kasko-success']]) {
        await click(control);
        assert.equal(tree().querySelector('.search-match').title, path);
        assert.equal(tree().querySelector('input[type="search"]'), input);
        assert.equal(document.activeElement, input);
      }
      await searchKey(input, 'Enter');
      assert.equal(tree().querySelector('.search-match').title, 'from-petya/kasko-error');
      await searchKey(input, 'Enter');
      assert.equal(tree().querySelector('.search-match').title, 'from-petya/kasko-success');
      await searchKey(input, 'Enter', { shiftKey: true });
      assert.equal(tree().querySelector('.search-match').title, 'from-petya/kasko-error');
      assert.ok(node(tree(), 'osago'), 'unmatched directories are still present');
      await search(responseTree(), 'RESPONSES');
      assert.equal(responseTree().querySelector('.search-match').title, 'responses');
      assert.equal(input.value, 'KaSkO');
      assert.equal(tree().querySelector('.search-match').title, 'from-petya/kasko-error');
      assert.deepEqual([...tree().querySelectorAll('.tree-node.selected')].map((row) => row.title), selected);
      assert.equal(document.querySelector('.scenario-status').outerHTML, scenario);
      assert.deepEqual([...document.querySelectorAll('.editor-tabs')].map((strip) => strip.outerHTML), tabs);
      assert.equal(editor(mappingPane()), top); assertEditingState(top.state, topState);
      assert.equal(editor(responsePane()), bottom); assertEditingState(bottom.state, bottomState);
      assert.equal(lifecycleCalls.filter(({ options }) => options.method === 'POST').length, writes);
      for (const element of [tree(), responseTree()]) await searchKey(element.querySelector('input[type="search"]'), 'Escape');
    });
    await t.test('clicking the actual editor, file tab or footer closes search without changing the tree selection', async () => {
      const selection = () => [...tree().querySelectorAll('.tree-node.selected')].map((row) => row.title);
      const originalSelection = selection();
      const tabs = [...document.querySelectorAll('.editor-tabs')].map((strip) => strip.outerHTML);
      for (const target of [mappingPane().querySelector('.cm-content'), mappingPane().querySelector('[role="tab"][aria-selected="true"]'), document.querySelector('.app-footer')]) {
        await search(tree(), 'kasko');
        await click(target);
        assert.equal(tree().querySelector('input[type="search"]'), null);
        assert.equal(tree().querySelector('.search-match'), null);
        assert.deepEqual(selection(), originalSelection);
        assert.deepEqual([...document.querySelectorAll('.editor-tabs')].map((strip) => strip.outerHTML), tabs);
      }
    });
    await t.test('no-match search keeps the complete tree, shows a small status and Escape preserves manual expansion', async () => {
      for (const element of [tree(), responseTree()]) {
        const rows = [...element.querySelectorAll('.tree-node')].map((row) => row.title);
        await search(element, 'not-present');
        assert.deepEqual([...element.querySelectorAll('.tree-node')].map((row) => row.title), rows);
        assert.equal(element.querySelector('.tree-search-status').textContent, 'Нет совпадений');
        assert.equal(button(element, 'Предыдущее совпадение').disabled, true);
        assert.equal(button(element, 'Следующее совпадение').disabled, true);
        await searchKey(element.querySelector('input[type="search"]'), 'Enter');
        assert.equal(element.querySelector('.search-match'), null);
        await searchKey(element.querySelector('input[type="search"]'), 'Escape');
        assert.equal(element.querySelector('input[type="search"]'), null);
        assert.equal(element.querySelector('.tree-search-status'), null);
        assert.deepEqual([...element.querySelectorAll('.tree-node')].map((row) => row.title), rows);
        assert.equal(element.querySelector('.panel-heading > span').textContent, element === tree() ? 'scenarios/' : '__files/');
      }
    });
    await t.test('directory row and name clicks only select, while disclosure buttons toggle', async () => {
      for (const [element, path, child] of [
        [tree(), 'from-petya/kasko-error', 'from-petya/kasko-error/mappings/tariff.json'],
        [responseTree(), 'responses', initialResponse],
      ]) {
        const topValue = mappingPane().querySelector('.editor-path').title;
        const bottomValue = editor(responsePane()).state.doc.toString();
        await openNode(node(element, path));
        assert.ok(node(element, path).classList.contains('selected'));
        assert.ok(node(element, child));
        await openNode(node(element, path).querySelector('.node-name'));
        assert.ok(node(element, child));
        await openNode(node(element, path).querySelector('button.disclosure'));
        assert.ok(node(element, child) === null, 'node is absent');
        await openNode(node(element, path));
        await openNode(node(element, path).querySelector('.node-name'));
        assert.ok(node(element, child) === null, 'node is absent');
        await openNode(node(element, path).querySelector('button.disclosure'));
        assert.ok(node(element, child));
        assert.equal(mappingPane().querySelector('.editor-path').title, topValue);
        assert.equal(editor(responsePane()).state.doc.toString(), bottomValue);
      }
      await openNode(node(tree(), initialMapping));
    });
    await t.test('native keyboard navigation still collapses and expands directories', async () => {
      for (const [element, path, child] of [
        [tree(), 'from-petya', initialMapping],
        [responseTree(), 'responses', initialResponse],
      ]) {
        await openNode(node(element, path));
        const keyboard = async (key) => act(async () => {
          node(element, path).dispatchEvent(new window.KeyboardEvent('keydown', {
            key, bubbles: true, cancelable: true,
          }));
          await settle();
        });
        await keyboard('ArrowLeft');
        assert.ok(node(element, child) === null, 'node is absent');
        await keyboard('ArrowRight');
        assert.ok(node(element, child));
      }
      await openNode(node(tree(), initialMapping));
    });
    await t.test('closing search preserves a manually collapsed match rather than restoring a filtered expansion state', async () => {
      const path = 'from-petya/kasko-error';
      const child = path + '/mappings/tariff.json';
      await openNode(node(tree(), path).querySelector('button.disclosure'));
      assert.equal(node(tree(), child), null);
      await search(tree(), 'kasko-error');
      assert.ok(node(tree(), path).classList.contains('search-match'));
      assert.equal(node(tree(), child), null, 'matching a directory does not open the directory itself');
      await searchKey(tree().querySelector('input[type="search"]'), 'Escape');
      assert.equal(node(tree(), child), null);
      await openNode(node(tree(), path).querySelector('button.disclosure'));
      assert.ok(node(tree(), child));
    });
    await t.test('folders, scenarios and JSON files use aligned SVG icons with activity beside the name', () => {
      for (const [element, path] of [[tree(), 'from-petya'], [responseTree(), 'responses']]) {
        const row = node(element, path);
        assert.ok(row.querySelector('.node-icon svg'));
        assert.equal(row.querySelector('.scenario-icon'), null);
        assert.ok(row.querySelector('button.disclosure svg'));
        assert.equal(window.getComputedStyle(row).fontSize, '14px');
      }
      const active = node(tree(), 'osago/success');
      assert.ok(active.querySelector('.scenario-icon svg'));
      const name = active.querySelector('.scenario-name');
      assert.ok(name.nextElementSibling.classList.contains('active-dot'));
      assert.equal(window.getComputedStyle(name.nextElementSibling).marginLeft, '2px');
      assert.ok(node(tree(), initialMapping).querySelector('.node-icon svg'));
      assert.ok(node(responseTree(), initialResponse).querySelector('.node-icon svg'));
    });
    await t.test('response selection opens the lower editor without changing scenario context', async () => {
      await openNode(node(tree(), initialMapping));
      await openNode(node(responseTree(), 'responses/auth.json'));
      assert.equal(editor(responsePane()).state.doc.toString(), demoDocuments['responses/auth.json']);
      assert.equal(document.querySelector('.scenario-path').textContent, 'from-petya/kasko-success');
    });
    await t.test('native Undo and Redo update both buttons and work with keyboard shortcuts', async () => {
      for (const element of [responsePane()]) {
        const original = editor(element).state.doc.toString();
        const changed = ' ' + original;
        assert.equal(historyButton(element, 'Undo').disabled, true);
        assert.equal(historyButton(element, 'Redo').disabled, true);
        await edit(element, changed);
        assert.equal(historyButton(element, 'Undo').disabled, false);
        assert.equal(historyButton(element, 'Redo').disabled, true);
        await click(historyButton(element, 'Undo'));
        assert.equal(editor(element).state.doc.toString(), original);
        assert.equal(historyButton(element, 'Undo').disabled, true);
        assert.equal(historyButton(element, 'Redo').disabled, false);
        assert.equal(element.querySelector('.save-button.is-dirty'), null);
        await click(historyButton(element, 'Redo'));
        assert.equal(editor(element).state.doc.toString(), changed);
        assert.equal(historyButton(element, 'Redo').disabled, true);
        assert.ok(element.querySelector('.save-button.is-dirty'));
        await keypress(element, 'z');
        assert.equal(editor(element).state.doc.toString(), original);
        await keypress(element, 'y');
        assert.equal(editor(element).state.doc.toString(), changed);
        await keypress(element, 'z');
        assert.equal(editor(element).state.doc.toString(), original);
      }
    });
    await t.test('each file restores its own native undo, redo, cursor and selection state', async () => {
      for (const [fileTree, element, paths] of [
        [responseTree(), responsePane(), [initialResponse, 'responses/auth.json', 'responses/tariff-error.json']],
      ]) {
        const snapshots = new Map();
        for (const path of paths) {
          await openNode(node(fileTree, path));
          const original = editor(element).state.doc.toString();
          const first = JSON.stringify({ file: path, step: 1 }, null, 2);
          const second = JSON.stringify({ file: path, step: 2 }, null, 2);
          await edit(element, first);
          await edit(element, second);
          await click(historyButton(element, 'Undo'));
          await act(async () => {
            editor(element).dispatch({ selection: { anchor: 2, head: 8 } });
            await settle();
          });
          snapshots.set(path, {
            original, first, second,
            undo: undoDepth(editor(element).state),
            redo: redoDepth(editor(element).state),
          });
          assert.ok(snapshots.get(path).undo > 0);
          assert.ok(snapshots.get(path).redo > 0);
        }
        for (const path of paths) {
          await openNode(node(fileTree, path));
          const snapshot = snapshots.get(path);
          const view = editor(element);
          assert.equal(view.state.doc.toString(), snapshot.first);
          assert.equal(view.state.selection.main.anchor, 2);
          assert.equal(view.state.selection.main.head, 8);
          assert.equal(undoDepth(view.state), snapshot.undo);
          assert.equal(redoDepth(view.state), snapshot.redo);
          assert.equal(historyButton(element, 'Undo').disabled, false);
          assert.equal(historyButton(element, 'Redo').disabled, false);
          assert.ok(element.querySelector('.save-button.is-dirty'));
          await click(historyButton(element, 'Redo'));
          assert.equal(editor(element).state.doc.toString(), snapshot.second);
          await click(historyButton(element, 'Undo'));
          await click(historyButton(element, 'Undo'));
          assert.equal(editor(element).state.doc.toString(), snapshot.original);
          assert.equal(element.querySelector('.save-button.is-dirty'), null);
        }
      }
      await openNode(node(tree(), initialMapping));
      await openNode(node(responseTree(), 'responses/auth.json'));
    });
    await t.test('selection remains visible across active lines in both focus states and themes, including native selection', () => {
      const sample = responsePane().querySelector('.cm-editor').cloneNode(false);
      const originalTheme = document.documentElement.getAttribute('data-theme');
      const scroller = document.createElement('div'); scroller.className = 'cm-scroller';
      const content = document.createElement('div'); content.className = 'cm-content';
      const line = document.createElement('div'); line.className = 'cm-line cm-activeLine'; line.textContent = 'selected text';
      content.append(line);
      const layer = document.createElement('div'); layer.className = 'cm-selectionLayer';
      const selection = document.createElement('div'); selection.className = 'cm-selectionBackground';
      layer.append(selection); scroller.append(content, layer); sample.append(scroller); document.body.append(sample);
      try {
        for (const [theme, unfocused, focused] of [['light', '#c7d7ed', '#aacbff'], ['dark', '#29364D', '#2E436E']]) {
          document.documentElement.setAttribute('data-theme', theme);
          const palette = window.getComputedStyle(document.documentElement);
          assert.equal(palette.getPropertyValue('--cm-selection-bg').trim(), unfocused);
          assert.equal(palette.getPropertyValue('--cm-selection-focused-bg').trim(), focused);
          for (const focus of [false, true]) {
            sample.classList.toggle('cm-focused', focus);
            assert.equal(window.getComputedStyle(selection).backgroundColor, focus ? 'var(--cm-selection-focused-bg)' : 'var(--cm-selection-bg)');
            assert.equal(window.getComputedStyle(line).backgroundColor, 'rgba(0, 0, 0, 0)', 'active-line fill cannot cover the selection layer');
            const rules = [...stylesheet.sheet.cssRules].filter((rule) => rule.selectorText?.includes('.cm-content::selection')
              && rule.selectorText.includes('.cm-focused') === focus);
            assert.equal(rules.length, 1);
            assert.ok(rules[0].selectorText.includes('.cm-content ::selection'));
            assert.equal(rules[0].style.getPropertyPriority('background-color'), 'important', 'override CodeMirror native-selection transparency');
            assert.equal(rules[0].style.getPropertyValue('color'), 'inherit', 'selection does not hide syntax text colors');
          }
        }
        selection.remove();
        assert.equal(window.getComputedStyle(line).backgroundColor, 'var(--cm-current-line-bg)', 'ordinary active-line highlighting is preserved');
      } finally {
        sample.remove();
        if (originalTheme === null) document.documentElement.removeAttribute('data-theme');
        else document.documentElement.setAttribute('data-theme', originalTheme);
      }
    });
    await t.test('Ctrl+S on a clean response does not send an unnecessary PUT', async () => {
      const before = apiCalls.length;
      const original = editor(responsePane()).state.doc.toString();
      await keypress(responsePane(), 's');
      assert.equal(apiCalls.length, before);
      assert.equal(editor(responsePane()).state.doc.toString(), original);
      assert.equal(responsePane().querySelector('.save-button.is-dirty'), null);
    });
    const httpJournal = () => pane('HTTP-журнал');
    const details = () => pane('Подробности HTTP-обращения');
    const requestRow = (index) => document.querySelector('[data-request-id="' + demoRequests[index].id + '"]');
    const detailTab = (name) => document.getElementById('journal-tab-' + name);
    const jsonView = () => editor(details());
    const scenarioBeforeJournal = document.querySelector('.scenario-status');
    const scenarioMarkupBeforeJournal = scenarioBeforeJournal.outerHTML;
    const topBeforeJournal = mappingPane().querySelector('.editor-host');
    const bottomBeforeJournal = editor(responsePane());
    await t.test('selecting a request opens its complete JSON below the independently scrollable list', async () => {
      assert.equal(details(), null);
      assert.equal(Number(document.getElementById('journal-list').style.flexGrow), 100);
      await click(requestRow(0));
      assert.ok(details());
      assert.equal(requestRow(0).getAttribute('aria-selected'), 'true');
      assert.ok(requestRow(0).classList.contains('is-selected'));
      assert.equal(detailTab('request').getAttribute('aria-selected'), 'true');
      assert.deepEqual(JSON.parse(jsonView().state.doc.toString()), demoRequests[0].request);
      assert.equal(Number(document.getElementById('journal-list').style.flexGrow), 50);
      assert.equal(Number(document.getElementById('journal-details').style.flexGrow), 50);
      assert.ok(document.getElementById('resize-journal'));
      assert.equal(details().querySelector('[role="tabpanel"]').getAttribute('aria-labelledby'), 'journal-tab-request');
      assert.equal(document.querySelector('.scenario-status'), scenarioBeforeJournal);
      assert.equal(scenarioBeforeJournal.outerHTML, scenarioMarkupBeforeJournal);
      assert.equal(mappingPane().querySelector('.editor-host'), topBeforeJournal);
      assert.equal(editor(responsePane()), bottomBeforeJournal);
    });
    await t.test('request and response tabs retain their selection when another record is chosen', async () => {
      await click(detailTab('response'));
      assert.deepEqual(JSON.parse(jsonView().state.doc.toString()), demoRequests[0].response);
      assert.ok(jsonView().state.doc.lines > 1000);
      await click(requestRow(1));
      assert.equal(detailTab('response').getAttribute('aria-selected'), 'true');
      assert.deepEqual(JSON.parse(jsonView().state.doc.toString()), demoRequests[1].response);
      assert.equal(requestRow(0).getAttribute('aria-selected'), 'false');
      assert.equal(requestRow(1).getAttribute('aria-selected'), 'true');
      await act(async () => {
        detailTab('response').dispatchEvent(new window.KeyboardEvent('keydown', {
          key: 'ArrowLeft', bubbles: true, cancelable: true,
        }));
        await settle();
      });
      assert.equal(document.activeElement, detailTab('request'));
      assert.equal(detailTab('request').getAttribute('aria-selected'), 'true');
      assert.deepEqual(JSON.parse(jsonView().state.doc.toString()), demoRequests[1].request);
      await act(async () => {
        requestRow(0).dispatchEvent(new window.KeyboardEvent('keydown', {
          key: 'Enter', bubbles: true, cancelable: true,
        }));
        await settle();
      });
      assert.equal(detailTab('request').getAttribute('aria-selected'), 'true');
      assert.deepEqual(JSON.parse(jsonView().state.doc.toString()), demoRequests[0].request);
      await click(detailTab('response'));
    });
    await t.test('the JSON viewer is read-only while text selection and copying remain available', async () => {
      const view = jsonView();
      const original = view.state.doc.toString();
      assert.equal(view.state.readOnly, true);
      assert.equal(view.state.facet(EditorView.editable), false);
      assert.equal(view.contentDOM.getAttribute('contenteditable'), 'false');
      assert.equal(view.contentDOM.getAttribute('aria-readonly'), 'true');
      assert.equal(view.contentDOM.tabIndex, 0);
      assert.equal(details().querySelector('.reload-actions'), null);
      assert.equal(details().querySelector('.history-actions'), null);
      let copied = '';
      await act(async () => {
        view.dispatch({ selection: { anchor: 0, head: 80 } });
        view.focus();
        const copy = new window.Event('copy', { bubbles: true, cancelable: true });
        Object.defineProperty(copy, 'clipboardData', {
          value: { clearData() {}, setData(type, text) { if (type === 'text/plain') copied = text; } },
        });
        view.contentDOM.dispatchEvent(copy);
        const { deleteCharBackward } = await import('@codemirror/commands');
        assert.equal(deleteCharBackward(view), false);
        view.contentDOM.dispatchEvent(new window.InputEvent('beforeinput', {
          inputType: 'insertText', data: 'not allowed', bubbles: true, cancelable: true,
        }));
        await settle();
      });
      assert.equal(view.state.selection.main.from, 0);
      assert.equal(view.state.selection.main.to, 80);
      assert.equal(copied, original.slice(0, 80));
      assert.equal(view.state.doc.toString(), original);
    });
    await t.test('list scrolling and JSON scrolling use separate containers', async () => {
      const list = httpJournal().querySelector('.journal-scroll');
      const scroller = jsonView().scrollDOM;
      assert.equal(window.getComputedStyle(list).overflow, 'auto');
      assert.equal(window.getComputedStyle(scroller).overflow, 'auto');
      const jsonScroll = scroller.scrollTop;
      await act(async () => {
        list.scrollTop = 60;
        list.dispatchEvent(new window.Event('scroll'));
        await settle();
      });
      assert.equal(scroller.scrollTop, jsonScroll);
      await act(async () => {
        scroller.scrollTop = 240;
        scroller.dispatchEvent(new window.Event('scroll'));
        await settle();
      });
      assert.equal(list.scrollTop, 60);
      assert.equal(scroller.scrollTop, 240);
    });
    await t.test('journal heights and inspector width can be resized without changing scenario controls or editors', async () => {
      const view = jsonView();
      const value = view.state.doc.toString();
      const listPanel = document.getElementById('journal-list');
      const detailsPanel = document.getElementById('journal-details');
      const beforeHeight = Number(listPanel.style.flexGrow);
      const inspector = document.getElementById('inspector');
      const beforeWidth = rect(inspector).width;
      await act(async () => {
        document.getElementById('resize-journal').dispatchEvent(new window.KeyboardEvent('keydown', {
          key: 'ArrowDown', bubbles: true, cancelable: true,
        }));
        await settle();
      });
      assert.ok(Number(listPanel.style.flexGrow) > beforeHeight);
      assert.ok(Number(detailsPanel.style.flexGrow) < 50);
      await act(async () => {
        document.querySelector('.resize-inspector').dispatchEvent(new window.KeyboardEvent('keydown', {
          key: 'ArrowLeft', bubbles: true, cancelable: true,
        }));
        for (const observer of [...observers]) observer.emit();
        await settle();
      });
      assert.notEqual(rect(inspector).width, beforeWidth);
      for (const width of [900, 1800, 1360]) {
        await act(async () => {
          mockWidth = width;
          for (const observer of [...observers]) observer.emit();
          window.dispatchEvent(new window.Event('resize'));
          await settle();
        });
      }
      assert.equal(jsonView(), view);
      assert.equal(view.state.doc.toString(), value);
      assert.equal(scenarioBeforeJournal.outerHTML, scenarioMarkupBeforeJournal);
      assert.equal(mappingPane().querySelector('.editor-host'), topBeforeJournal);
      assert.equal(editor(responsePane()), bottomBeforeJournal);
      const resizedLayout = listPanel.style.cssText;
      await click(requestRow(2));
      assert.equal(listPanel.style.cssText, resizedLayout);
      assert.equal(detailTab('response').getAttribute('aria-selected'), 'true');
      assert.deepEqual(JSON.parse(jsonView().state.doc.toString()), demoRequests[2].response);
    });
    await t.test('CSS themes cover both file editors and journal details without replacing native editor state', async () => {
      const root = document.documentElement;
      const views = [editor(mappingPane()), editor(responsePane()), jsonView()];
      const states = views.map(view => view.state);
      const previous = root.getAttribute('data-theme');
      assert.match(readFileSync(new URL('../index.html', import.meta.url), 'utf8'), /<html[^>]*data-theme="dark"/);
      try {
        for (const [theme, background, text, key, string, number, atom] of [
          ['light', '#f7f9fc', '#2b3442', '#00c', '#a11', '#164', '#219'],
          ['dark', '#191A1C', '#C3C5CB', '#C77DBB', '#6AAB73', '#6897BB', '#CC7832'],
        ]) {
          await act(async () => { root.dataset.theme = theme; await settle(); });
          const palette = window.getComputedStyle(root);
          for (const [name, expected] of [['--app-bg', background], ['--text-primary', text],
            ['--cm-json-key', key], ['--cm-json-string', string], ['--cm-json-number', number], ['--cm-json-atom', atom]]) {
            assert.equal(palette.getPropertyValue(name).trim(), expected);
          }
          assert.equal(palette.getPropertyValue('--cm-json-null').trim(), theme === 'dark' ? '#CC7832' : '#708');
          for (let i = 0; i < views.length; i++) {
            assertEditingState(views[i].state, states[i]);
            assert.equal(EditorView.findFromDOM(views[i].contentDOM), views[i]);
            assert.equal(window.getComputedStyle(views[i].dom).backgroundColor, 'var(--cm-bg)');
            assert.equal(window.getComputedStyle(views[i].dom.querySelector('.cm-gutters')).color, 'var(--cm-gutter-text)');
          }
          for (const [selector, property, variable] of [
            ['.file-panel', 'backgroundColor', '--tree-bg'],
            ['.inspector', 'backgroundColor', '--journal-bg'],
            ['.request-details-heading', 'backgroundColor', '--journal-details-heading-bg'],
            ['.app-bar', 'backgroundColor', '--app-bar-bg'],
          ]) assert.equal(window.getComputedStyle(document.querySelector(selector))[property], 'var(' + variable + ')');
        }
      } finally {
        if (previous === null) root.removeAttribute('data-theme'); else root.setAttribute('data-theme', previous);
      }
    });
    await t.test('JSON keys, strings, numbers, boolean and null use CSS token colors', async () => {
      const { EditorState } = await import('@codemirror/state');
      const { json } = await import('@codemirror/lang-json');
      const { editorHighlighting } = await import('../src/editorHighlighting.js');
      const host = document.createElement('div');
      document.body.append(host);
      const view = new EditorView({ parent: host, state: EditorState.create({
        doc: '{"key":"text","n":42,"b":true,"none":null}', extensions: [json(), editorHighlighting],
      }) });
      try {
        for (const [selector, value, color] of [
          ['.tok-propertyName', '"key"', '--cm-json-key'], ['.tok-string', '"text"', '--cm-json-string'],
          ['.tok-number', '42', '--cm-json-number'], ['.tok-bool', 'true', '--cm-json-atom'], ['.tok-null', 'null', '--cm-json-null'],
        ]) {
          const token = view.dom.querySelector(selector);
          assert.ok(token, 'missing token: ' + selector);
          assert.equal(token.textContent, value);
          assert.equal(window.getComputedStyle(token).color, 'var(' + color + ')');
        }
      } finally { view.destroy(); host.remove(); }
    });
    const viewerBeforeScenarioControls = jsonView();

    const scenarioSwitch = () => document.querySelector('input[role="switch"]');
    const openedRow = () => document.querySelector('.scenario-status > .scenario-row');
    const otherActive = () => document.querySelector('.other-active-scenario');
    const journal = document.querySelector('.journal-scroll');
    const journalMarkup = journal.outerHTML;
    const journalUnchanged = () => {
      assert.equal(document.querySelector('.journal-scroll'), journal);
      assert.deepEqual([...journal.querySelectorAll('[data-request-id]')].map(row => row.dataset.requestId),
        demoRequests.map(row => row.id));
    };
    await t.test('an inactive opened scenario has an accessible switch and a compact other-active row', async () => {
      await openNode(node(tree(), initialMapping));
      const control = scenarioSwitch();
      assert.equal(control.type, 'checkbox');
      assert.equal(control.getAttribute('aria-label'), 'Активность открытого сценария');
      assert.equal(control.getAttribute('aria-checked'), 'false');
      assert.equal(control.checked, false);
      assert.equal(control.disabled, false);
      assert.equal(control.tabIndex, 0);
      await act(async () => { control.focus(); await settle(); });
      assert.equal(document.activeElement, control);
      const bar = document.querySelector('.scenario-status');
      assert.equal(bar, document.querySelector('.app > header'));
      assert.equal(bar.getAttribute('aria-label'), 'Управление сценарием');
      assert.equal(bar.querySelector('h1, h2, .brand-mark'), null);
      const folder = bar.querySelector('.scenario-folder');
      assert.ok(folder.querySelector('svg'));
      assert.equal(folder.getAttribute('aria-hidden'), 'true');
      assert.equal(window.getComputedStyle(folder).position, 'absolute');
      assert.equal(window.getComputedStyle(folder).left, '0px');
      assert.equal(window.getComputedStyle(folder).width, '16px');
      assert.equal(window.getComputedStyle(folder).pointerEvents, 'none');
      assert.equal(folder.closest('button, a'), null);
      assert.equal(bar.querySelectorAll('.scenario-folder').length, 1);
      const scenarioPath = openedRow().querySelector('.scenario-path');
      assert.equal(window.getComputedStyle(scenarioPath).width, '285px');
      assert.equal(window.getComputedStyle(scenarioPath).maxWidth, '285px');
      assert.equal(window.getComputedStyle(scenarioPath).paddingLeft, '22px');
      assert.equal(folder.parentElement, scenarioPath);
      assert.equal(folder.nextElementSibling, scenarioPath.querySelector('bdi'));
      assert.equal(window.getComputedStyle(scenarioPath).textAlign, 'right');
      assert.equal(window.getComputedStyle(scenarioPath).flexShrink, '0');
      assert.equal(window.getComputedStyle(scenarioPath).fontSize, '14px');
      assert.equal(scenarioPath.nextElementSibling, control.closest('label'));
      assert.equal(window.getComputedStyle(bar).height, '44px');
      assert.equal(window.getComputedStyle(bar).flexWrap, 'nowrap');
      assert.doesNotMatch(bar.textContent, /Активен в WireMock|Активного сценария нет/);
      const inspector = document.querySelector('.inspector');
      assert.equal(inspector.children.length, 1);
      assert.ok(inspector.firstElementChild.classList.contains('http-journal'));
      assert.equal(inspector.querySelector('.scenario-status'), null);
      assert.equal(window.getComputedStyle(otherActive()).marginLeft, '22px');
      assert.equal(openedRow().classList.contains('is-active'), false);
      assert.equal(openedRow().querySelector('.active-dot'), null);
      assert.equal(otherActive().querySelector('.scenario-path').textContent, 'osago/success');
      assert.ok(otherActive().querySelector('.active-dot'));
      assert.equal(otherActive().classList.contains('is-active'), true);
      const navigate = otherActive().querySelector('.go-to-active');
      assert.equal(navigate.title, 'Перейти к активному');
      assert.equal(navigate.getAttribute('aria-label'), 'Перейти к активному');
      assert.ok(navigate.querySelector('svg'));
      assert.ok(button(otherActive(), 'Стоп'));
      const track = document.querySelector('.switch-track');
      assert.equal(window.getComputedStyle(track).width, '40px');
      assert.equal(window.getComputedStyle(track).height, '24px');
      for (const path of document.querySelectorAll('.scenario-status .scenario-path')) {
        assert.equal(path.dir, 'rtl');
        assert.equal(path.title, path.textContent);
        assert.equal(path.querySelector('bdi').dir, 'ltr');
        assert.equal(window.getComputedStyle(path).textOverflow, 'ellipsis');
        assert.equal(window.getComputedStyle(path).whiteSpace, 'nowrap');
        assert.equal(parseFloat(window.getComputedStyle(path).minWidth), 0);
      }
      for (const button of otherActive().querySelectorAll('button')) {
        assert.equal(window.getComputedStyle(button).flexShrink, '0');
      }
      journalUnchanged();
    });
    await t.test('the opened switch replaces the other active scenario and switches off to null', async () => {
      const activeBackground = window.getComputedStyle(otherActive()).backgroundColor;
      await click(scenarioSwitch());
      assert.equal(scenarioSwitch().checked, true);
      assert.equal(scenarioSwitch().getAttribute('aria-checked'), 'true');
      assert.equal(document.querySelector('.scenario-path').textContent, 'from-petya/kasko-success');
      assert.equal(openedRow().classList.contains('is-active'), true);
      assert.equal(openedRow().querySelector('.active-dot'), null);
      assert.equal(window.getComputedStyle(openedRow()).backgroundColor, activeBackground);
      assert.ok(node(tree(), 'from-petya/kasko-success').querySelector('.active-dot'));
      assert.ok(node(tree(), 'osago/success').querySelector('.active-dot') === null, 'node is absent');
      assert.equal(otherActive(), null);
      assert.equal(document.querySelector('.go-to-active'), null);
      await click(scenarioSwitch());
      assert.equal(scenarioSwitch().checked, false);
      assert.equal(scenarioSwitch().getAttribute('aria-checked'), 'false');
      assert.equal(openedRow().classList.contains('is-active'), false);
      assert.equal(openedRow().querySelector('.active-dot'), null);
      assert.equal(otherActive(), null);
      assert.equal(document.querySelectorAll('.scenario-status .scenario-row').length, 1);
      assert.equal(document.querySelectorAll('.scenario-status [role="separator"], .scenario-status hr').length, 0);
      assert.equal(tree().querySelectorAll('.tree-node .active-dot').length, 0);
      journalUnchanged();
    });
    await t.test('Stop deactivates only the other scenario and keeps the opened scenario', async () => {
      await openNode(node(tree(), 'osago/success'));
      await click(scenarioSwitch());
      await openNode(node(tree(), initialMapping));
      assert.equal(scenarioSwitch().checked, false);
      assert.equal(otherActive().querySelector('.scenario-path').textContent, 'osago/success');
      await click(button(otherActive(), 'Стоп'));
      assert.equal(document.querySelector('.scenario-path').textContent, 'from-petya/kasko-success');
      assert.equal(scenarioSwitch().checked, false);
      assert.equal(otherActive(), null);
      assert.equal(tree().querySelectorAll('.tree-node .active-dot').length, 0);
      journalUnchanged();
    });
    await t.test('navigation closes search and reveals the active scenario without deactivating it', async () => {
      await openNode(node(tree(), 'osago/success'));
      await click(scenarioSwitch());
      await openNode(node(tree(), initialMapping));
      await browse(tree(), 'login');
      await click(document.querySelector('.go-to-active'));
      assert.equal(tree().querySelector('input[type="search"]'), null);
      assert.equal(document.querySelector('.scenario-path').textContent, 'osago/success');
      assert.ok(node(tree(), 'osago/success').classList.contains('selected'));
      assert.ok(node(tree(), 'osago/success').querySelector('.active-dot'));
      assert.equal(scenarioSwitch().checked, true);
      assert.equal(otherActive(), null);
      journalUnchanged();
    });
    await t.test('no opened scenario disables the switch while the other active scenario can still be stopped', async () => {
      await reveal(tree(), 'from-petya', 'start');
      await openNode(node(tree(), 'from-petya'));
      assert.equal(document.querySelector('.scenario-path').textContent, 'Сценарий не выбран');
      assert.equal(window.getComputedStyle(openedRow().querySelector('.scenario-path')).width, '285px');
      assert.equal(window.getComputedStyle(openedRow().querySelector('.scenario-path')).textAlign, 'right');
      assert.equal(scenarioSwitch().disabled, true);
      assert.equal(scenarioSwitch().checked, false);
      assert.equal(otherActive().querySelector('.scenario-path').textContent, 'osago/success');
      await click(scenarioSwitch());
      assert.equal(scenarioSwitch().checked, false);
      assert.ok(otherActive());
      const stop = button(otherActive(), 'Стоп');
      const stopColor = window.getComputedStyle(stop).color;
      const switchOpacity = window.getComputedStyle(scenarioSwitch().nextElementSibling).opacity;
      const row = otherActive();
      const gate = deferred(); lifecycleGates.set('stop', gate);
      try {
        await click(stop);
        assert.equal(stop.disabled, true);
        assert.equal(otherActive(), row, 'the active block stays mounted while stopping');
        assert.equal(document.querySelector('.scenario-status').getAttribute('data-busy'), 'true');
        assert.equal(window.getComputedStyle(stop).opacity, '1');
        assert.equal(window.getComputedStyle(stop).color, stopColor);
        assert.equal(window.getComputedStyle(scenarioSwitch().nextElementSibling).opacity, switchOpacity);
      } finally {
        await act(async () => { gate.resolve(); await settle(); });
        lifecycleGates.delete('stop');
      }
      assert.equal(document.querySelector('.scenario-status').getAttribute('data-busy'), 'false');
      assert.equal(otherActive(), null);
      assert.equal(scenarioSwitch().disabled, true);
      assert.equal(tree().querySelectorAll('.tree-node .active-dot').length, 0);
      await openNode(node(tree(), initialMapping));
      assert.equal(scenarioSwitch().disabled, false);
      assert.equal(scenarioSwitch().checked, false);
      await click(scenarioSwitch());
      assert.equal(scenarioSwitch().checked, true);
      assert.equal(otherActive(), null);
      journalUnchanged();
    });

    await t.test('changing scenario discards old details and closing a new selection restores the full list height', async () => {
      assert.equal(details(), null);
      assert.equal(viewerBeforeScenarioControls.dom.isConnected, false);
      await click(requestRow(0));
      assert.notEqual(jsonView(), viewerBeforeScenarioControls);
      const list = httpJournal().querySelector('.journal-scroll');
      await click(details().querySelector('.close-details'));
      assert.equal(details(), null);
      assert.equal(document.getElementById('journal-details'), null);
      assert.equal(document.getElementById('resize-journal'), null);
      assert.equal(Number(document.getElementById('journal-list').style.flexGrow), 100);
      assert.equal(httpJournal().querySelector('.journal-scroll'), list);
      assert.equal(httpJournal().querySelector('[aria-selected="true"]'), null);
      assert.equal(document.querySelectorAll('.cm-editor').length, 2);
      assert.equal(viewerBeforeScenarioControls.dom.isConnected, false);
      assert.equal(document.querySelector('.scenario-status'), scenarioBeforeJournal);
    });

    await t.test('repeated resize notifications keep both editor instances and documents intact', async () => {
      const top = mappingPane().querySelector('.editor-host');
      const bottom = editor(responsePane());
      const topValue = top.textContent;
      const bottomValue = bottom.state.doc.toString();
      for (const [width, height] of [[1000, 550], [1800, 1000], [900, 450], [1360, 760]]) {
        await act(async () => {
          mockWidth = width;
          mockHeight = height;
          for (const observer of [...observers]) observer.emit();
          window.dispatchEvent(new window.Event('resize'));
          await settle();
        });
        // A real ResizeObserver also reports child geometry after Grid commits.
        await act(async () => {
          for (const observer of [...observers]) observer.emit();
          await settle();
        });
        assertAligned();
        for (const element of [tree(), responseTree()]) {
          const viewport = element.querySelector('[role="tree"]');
          const measured = rect(element.querySelector('.tree-container'));
          assert.equal(parseFloat(viewport.style.width), Math.floor(measured.width));
          assert.equal(parseFloat(viewport.style.height), Math.floor(measured.height));
        }
        assert.equal(mappingPane().querySelector('.editor-host'), top);
        assert.equal(editor(responsePane()), bottom);
      }
      assertAligned();
      assert.equal(mappingPane().querySelector('.editor-host'), top);
      assert.equal(editor(responsePane()), bottom);
      assert.equal(top.textContent, topValue);
      assert.equal(bottom.state.doc.toString(), bottomValue);
      assert.ok(mappingPane().querySelector('.cm-editor'));
      assert.equal(button(mappingPane(), 'Сохранить').disabled, true);
    });
    const fillName = async (input, value) => act(async () => {
      assert.ok(input);
      Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set.call(input, value);
      input.dispatchEvent(new window.Event('input', { bubbles: true }));
      await settle();
    });
    const openActions = async (element, path = null, rightClick = false) => {
      if (!path) return click(element.querySelector('.tree-add-button'));
      if (!rightClick) return click(node(element, path)?.querySelector('.node-menu-button'));
      await act(async () => {
        node(element, path).dispatchEvent(new window.MouseEvent('contextmenu', {
          bubbles: true, cancelable: true, clientX: 30, clientY: 120,
        }));
        await settle();
      });
    };
    const action = (name) => [...document.querySelectorAll('[role="menuitem"]')].find((item) => item.textContent === name);
    const createUI = async (element, parent, type, name) => {
      await openActions(element, parent);
      await click(action({ folder: 'Создать папку', file: 'Создать файл', scenario: 'Создать сценарий' }[type]));
      await fillName(element.querySelector('[aria-label="Имя нового элемента"]'), name);
      await click(element.querySelector('[aria-label="Подтвердить создание"]'));
      const rootName = element.getAttribute('aria-label').slice('Дерево '.length);
      const confirm = window.confirm;
      window.confirm = () => true;
      try {
        for (const tab of pane('Редактор ' + rootName).querySelectorAll('.editor-tab:not(.is-active) .tab-close')) await click(tab);
      } finally { window.confirm = confirm; }
    };
    const renameUI = async (element, path, name) => {
      await openActions(element, path, true);
      await click(action('Переименовать'));
      const input = element.querySelector('[aria-label="Новое имя"]');
      await fillName(input, name);
      await act(async () => {
        input.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
        await settle();
      });
    };
    let allowDelete = true;
    const confirmations = [];
    window.confirm = (message) => { confirmations.push(message); return allowDelete; };
    const deleteUI = async (element, path) => {
      await openActions(element, path);
      await click(action('Удалить'));
    };
    const journalBeforeCrud = httpJournal().outerHTML;
    const { language } = await import('@codemirror/language');

    await t.test('API XML and text files keep their existing language modes while editable', async () => {
      await openNode(node(responseTree(), 'formats').querySelector('.disclosure'));
      for (const [path, name] of [['formats/result.xml', 'xml'], ['formats/notes.txt', null]]) {
        await openNode(node(responseTree(), path));
        assert.equal(editor(responsePane()).state.doc.toString(), contents[path].replaceAll('\r\n', '\n'));
        assert.equal(editor(responsePane()).state.facet(language)?.name ?? null, name);
        assert.equal(editor(responsePane()).state.readOnly, false);
      }
      await openNode(node(responseTree(), 'responses/auth.json'));
    });


    await t.test('response CRUD creates empty files and directories at root and in nested parents', async () => {
      const initialReads = apiCalls.filter((call) => call.kind === 'file').length;
      const initialTrees = apiCalls.filter((call) => call.kind === 'dir').length;
      await createUI(responseTree(), null, 'file', 'crud-root.json');
      assert.equal(contents['crud-root.json'], '');
      assert.equal(editor(responsePane()).state.doc.toString(), '');
      assert.equal(responsePane().querySelector('.editor-path').textContent, '__files/crud-root.json');
      await createUI(responseTree(), null, 'folder', 'crud-folder');
      await createUI(responseTree(), 'crud-folder', 'folder', 'deep');
      await createUI(responseTree(), 'crud-folder/deep', 'file', 'note.xml');
      assert.ok(node(responseTree(), 'crud-folder/deep/note.xml'));
      assert.equal(editor(responsePane()).state.doc.toString(), '');
      assert.equal(apiCalls.filter((call) => call.kind === 'file').length, initialReads + 2);
      assert.equal(apiCalls.filter((call) => call.kind === 'dir').length, initialTrees + 4);
      assert.deepEqual(apiCalls.filter((call) => call.kind === 'create').slice(-4).map((call) => call.payload.type), ['file', 'directory', 'directory', 'file']);
    });
    await t.test('POST errors retain the entered name and form for a successful retry', async () => {
      faults.set('create:crud-conflict.json', { status: 409, body: { error: { code: 'ALREADY_EXISTS', message: 'Name already exists' } } });
      await createUI(responseTree(), null, 'file', 'crud-conflict.json');
      assert.equal(responseTree().querySelector('[aria-label="Имя нового элемента"]').value, 'crud-conflict.json');
      assert.match(responseTree().querySelector('.tree-error').textContent, /ALREADY_EXISTS/);
      assert.ok(node(responseTree(), 'crud-conflict.json') === null, 'node is absent');
      faults.delete('create:crud-conflict.json');
      await click(responseTree().querySelector('[aria-label="Подтвердить создание"]'));
      assert.ok(node(responseTree(), 'crud-conflict.json'));
      assert.equal(responseTree().querySelector('.tree-create-form'), null);
    });
    await t.test('renaming a response file preserves dirty text, undo/redo, selection and PUT uses the new path', async () => {
      await openNode(node(responseTree(), 'crud-root.json'));
      await edit(responsePane(), 'first draft');
      await edit(responsePane(), 'second draft');
      await click(historyButton(responsePane(), 'Undo'));
      await act(async () => { editor(responsePane()).dispatch({ selection: { anchor: 1, head: 4 } }); await settle(); });
      const before = editor(responsePane()).state;
      const reads = apiCalls.filter((call) => call.kind === 'file').length;
      await renameUI(responseTree(), 'crud-root.json', 'crud-renamed.txt');
      const after = editor(responsePane()).state;
      assert.equal(after.doc.toString(), 'first draft');
      assert.equal(undoDepth(after), undoDepth(before));
      assert.equal(redoDepth(after), redoDepth(before));
      assert.deepEqual(after.selection.toJSON(), before.selection.toJSON());
      assert.ok(responsePane().querySelector('.save-button.is-dirty'));
      assert.equal(responsePane().querySelector('.editor-path').textContent, '__files/crud-renamed.txt');
      assert.equal(responsePane().querySelector('.cm-content').getAttribute('aria-label'), 'TEXT __files/crud-renamed.txt');
      assert.equal(apiCalls.filter((call) => call.kind === 'file').length, reads);
      await click(historyButton(responsePane(), 'Redo'));
      assert.equal(editor(responsePane()).state.doc.toString(), 'second draft');
      await keypress(responsePane(), 's');
      assert.equal(apiCalls.filter((call) => call.kind === 'save').at(-1).path, 'crud-renamed.txt');
      assert.equal(contents['crud-renamed.txt'], 'second draft');
      assert.ok(node(responseTree(), 'crud-root.json') === null, 'node is absent');
    });
    await t.test('folder rename migrates current and cached documents at slash boundaries and keeps expansion', async () => {
      await createUI(responseTree(), 'crud-folder/deep', 'file', 'cached.txt');
      await edit(responsePane(), 'cached nested draft');
      const cachedDepth = undoDepth(editor(responsePane()).state);
      await createUI(responseTree(), null, 'folder', 'crud-folder-extra');
      await createUI(responseTree(), 'crud-folder-extra', 'file', 'neighbor.txt');
      await edit(responsePane(), 'neighbor draft');
      const neighborDepth = undoDepth(editor(responsePane()).state);
      await openNode(node(responseTree(), 'crud-folder/deep/note.xml'));
      await edit(responsePane(), 'nested first');
      await edit(responsePane(), 'nested second');
      await click(historyButton(responsePane(), 'Undo'));
      const before = editor(responsePane()).state;
      const reads = apiCalls.filter((call) => call.kind === 'file').length;
      await renameUI(responseTree(), 'crud-folder', 'crud-moved');
      assert.ok(node(responseTree(), 'crud-moved/deep/note.xml'));
      assert.ok(node(responseTree(), 'crud-folder') === null, 'node is absent');
      assert.equal(responsePane().querySelector('.editor-path').textContent, '__files/crud-moved/deep/note.xml');
      assert.equal(editor(responsePane()).state.doc.toString(), 'nested first');
      assert.equal(undoDepth(editor(responsePane()).state), undoDepth(before));
      assert.equal(redoDepth(editor(responsePane()).state), redoDepth(before));
      await openNode(node(responseTree(), 'crud-folder-extra/neighbor.txt'));
      assert.equal(editor(responsePane()).state.doc.toString(), 'neighbor draft');
      assert.equal(undoDepth(editor(responsePane()).state), neighborDepth);
      await openNode(node(responseTree(), 'crud-moved/deep/cached.txt'));
      assert.equal(editor(responsePane()).state.doc.toString(), 'cached nested draft');
      assert.equal(undoDepth(editor(responsePane()).state), cachedDepth);
      await keypress(responsePane(), 's');
      assert.equal(apiCalls.filter((call) => call.kind === 'save').at(-1).path, 'crud-moved/deep/cached.txt');
      await openNode(node(responseTree(), 'crud-moved/deep/note.xml'));
      assert.equal(editor(responsePane()).state.doc.toString(), 'nested first');
      assert.equal(apiCalls.filter((call) => call.kind === 'file').length, reads);
      await click(historyButton(responsePane(), 'Redo'));
      assert.equal(editor(responsePane()).state.doc.toString(), 'nested second');
      await keypress(responsePane(), 's');
      assert.equal(apiCalls.filter((call) => call.kind === 'save').at(-1).path, 'crud-moved/deep/note.xml');
    });
    await t.test('renaming a collapsed folder keeps it collapsed while updating its open editor', async () => {
      await openNode(node(responseTree(), 'crud-moved').querySelector('.disclosure'));
      assert.ok(node(responseTree(), 'crud-moved/deep/note.xml') === null, 'node is absent');
      await renameUI(responseTree(), 'crud-moved', 'crud-closed');
      assert.ok(node(responseTree(), 'crud-closed/deep/note.xml') === null, 'node is absent');
      assert.equal(responsePane().querySelector('.editor-path').textContent, '__files/crud-closed/deep/note.xml');
      await openNode(node(responseTree(), 'crud-closed').querySelector('.disclosure'));
      assert.ok(node(responseTree(), 'crud-closed/deep/note.xml'));
    });
    await t.test('slow metadata refresh keeps the old response snapshot until the confirmed rename GET succeeds', async () => {
      assert.ok(node(responseTree(), 'crud-closed/deep/note.xml'));
      const element = responseTree().querySelector('.tree-container');
      const gate = deferred();
      gates.set('dir:', gate);
      try {
        await renameUI(responseTree(), 'crud-closed', 'crud-expanded');
        assert.equal(responseTree().querySelector('.tree-container'), element);
        assert.ok(responseTree().querySelector('[aria-label="Новое имя"]'));
        assert.ok(node(responseTree(), 'crud-closed/deep/note.xml'));
        assert.ok(node(responseTree(), 'crud-expanded') === null);
      } finally {
        await act(async () => { gate.resolve(); await settle(); });
        gates.delete('dir:');
      }
      assert.equal(responseTree().querySelector('.tree-container'), element);
      assert.ok(node(responseTree(), 'crud-expanded/deep/note.xml'));
    });
    await t.test('create and rename close search while preserving their normal file operations', async () => {
      await browse(responseTree(), 'crud-filter');
      await createUI(responseTree(), null, 'file', 'crud-filter-old.txt');
      assert.equal(responseTree().querySelector('input[type="search"]'), null);
      await renameUI(responseTree(), 'crud-filter-old.txt', 'crud-other-name.txt');
      assert.equal(responseTree().querySelector('input[type="search"]'), null);
      assert.ok(node(responseTree(), 'crud-filter-old.txt') === null, 'node is absent');
      assert.equal(responsePane().querySelector('.editor-path').textContent, '__files/crud-other-name.txt');
      await browse(responseTree(), 'crud-other-name');
      assert.ok(node(responseTree(), 'crud-other-name.txt'));
    });
    await t.test('PATCH 409 keeps the editor state and entered new name until retry', async () => {
      await openNode(node(responseTree(), 'crud-other-name.txt'));
      await edit(responsePane(), 'draft through conflict');
      const state = editor(responsePane()).state;
      faults.set('rename:crud-other-name.txt', { status: 409, body: { error: { code: 'ALREADY_EXISTS', message: 'Name already exists' } } });
      await renameUI(responseTree(), 'crud-other-name.txt', 'crud-after-conflict.txt');
      assert.equal(responseTree().querySelector('[aria-label="Новое имя"]').value, 'crud-after-conflict.txt');
      assert.match(responseTree().querySelector('.tree-error').textContent, /ALREADY_EXISTS/);
      assert.match(responseTree().querySelector('.tree-operation-warning').textContent, /bodyFileName/);
      assert.equal(editor(responsePane()).state.doc.toString(), state.doc.toString());
      assert.equal(undoDepth(editor(responsePane()).state), undoDepth(state));
      faults.delete('rename:crud-other-name.txt');
      const input = responseTree().querySelector('[aria-label="Новое имя"]');
      await act(async () => { input.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Enter', bubbles: true })); await settle(); });
      assert.ok(node(responseTree(), 'crud-after-conflict.txt'), 'search does not hide a renamed selection');
      assert.equal(responseTree().querySelector('[aria-label="Новое имя"]'), null);
      await browse(responseTree(), 'crud-after-conflict');
      assert.ok(node(responseTree(), 'crud-after-conflict.txt').classList.contains('selected'));
    });
    await t.test('cancelled deletion sends no DELETE and keeps dirty text and history', async () => {
      allowDelete = false;
      const state = editor(responsePane()).state;
      const deletes = apiCalls.filter((call) => call.kind === 'delete').length;
      await deleteUI(responseTree(), 'crud-after-conflict.txt');
      assert.equal(apiCalls.filter((call) => call.kind === 'delete').length, deletes);
      assert.match(confirmations.at(-1), /несохранённые изменения/);
      assert.match(confirmations.at(-1), /bodyFileName/);
      assert.ok(node(responseTree(), 'crud-after-conflict.txt'));
      assert.equal(editor(responsePane()).state.doc.toString(), state.doc.toString());
      assert.equal(undoDepth(editor(responsePane()).state), undoDepth(state));
      allowDelete = true;
    });
    await t.test('DELETE failure preserves drafts; successful retry closes the editor and drops old history', async () => {
      faults.set('delete:crud-after-conflict.txt', { status: 500, body: { error: { code: 'IO_ERROR', message: 'Delete failed' } } });
      const state = editor(responsePane()).state;
      await deleteUI(responseTree(), 'crud-after-conflict.txt');
      assert.match(responseTree().querySelector('.tree-error').textContent, /IO_ERROR/);
      assert.ok(node(responseTree(), 'crud-after-conflict.txt'));
      assert.equal(editor(responsePane()).state.doc.toString(), state.doc.toString());
      assert.equal(undoDepth(editor(responsePane()).state), undoDepth(state));
      faults.delete('delete:crud-after-conflict.txt');
      await deleteUI(responseTree(), 'crud-after-conflict.txt');
      assert.ok(node(responseTree(), 'crud-after-conflict.txt') === null, 'node is absent');
      assert.equal(responsePane().querySelector('.cm-editor'), null);
      assert.equal(responsePane().querySelector('.editor-path').title, '');
      assert.equal(button(responsePane(), 'Сохранить').disabled, true);
      await createUI(responseTree(), null, 'file', 'crud-after-conflict.txt');
      assert.equal(editor(responsePane()).state.doc.toString(), '');
      assert.equal(undoDepth(editor(responsePane()).state), 0);
      assert.equal(redoDepth(editor(responsePane()).state), 0);
    });
    await t.test('nonempty folder deletion warns about all dirty drafts and preserves a neighboring document', async () => {
      await createUI(responseTree(), null, 'folder', 'crud-delete');
      for (const name of ['a.txt', 'b.txt']) {
        await createUI(responseTree(), 'crud-delete', 'file', name);
        await edit(responsePane(), 'draft ' + name);
      }
      const deletes = apiCalls.filter((call) => call.kind === 'delete').length;
      allowDelete = false;
      await deleteUI(responseTree(), 'crud-delete');
      assert.equal(apiCalls.filter((call) => call.kind === 'delete').length, deletes);
      assert.ok(node(responseTree(), 'crud-delete/a.txt'));
      assert.equal(editor(responsePane()).state.doc.toString(), 'draft b.txt');
      allowDelete = true;
      faults.set('delete:crud-delete', { status: 500, body: { error: { code: 'IO_ERROR', message: 'Deletion interrupted' } } });
      await deleteUI(responseTree(), 'crud-delete');
      assert.match(responseTree().querySelector('.tree-load-state [role="alert"]').textContent, /частично/);
      assert.ok(node(responseTree(), 'crud-delete/a.txt'));
      assert.equal(editor(responsePane()).state.doc.toString(), 'draft b.txt');
      faults.delete('delete:crud-delete');
      await deleteUI(responseTree(), 'crud-delete');
      assert.match(confirmations.at(-1), /все вложенные элементы/);
      assert.match(confirmations.at(-1), /без возможности восстановления/);
      assert.match(confirmations.at(-1), /в 2 файлах/);
      assert.ok(node(responseTree(), 'crud-delete') === null, 'node is absent');
      assert.equal(responsePane().querySelector('.cm-editor'), null);
      await openNode(node(responseTree(), 'crud-folder-extra/neighbor.txt'));
      assert.equal(editor(responsePane()).state.doc.toString(), 'neighbor draft');
      assert.ok(undoDepth(editor(responsePane()).state) > 0);
    });
    await t.test('confirmed response POST PATCH DELETE with failed GET keep old snapshots and retry only GET', async () => {
      faults.set('dir:', { network: true });
      const selected = responsePane().querySelector('.editor-path').title;
      await createUI(responseTree(), null, 'file', 'crud-refresh.txt');
      assert.ok(responseTree().querySelector('.tree-create-form') === null);
      assert.ok(node(responseTree(), 'crud-refresh.txt') === null);
      assert.equal(responsePane().querySelector('.editor-path').title, selected);
      assert.match(responseTree().querySelector('.tree-load-state [role="alert"]').textContent, /создан на сервере.*только загрузку дерева/);
      assert.equal(responseTree().querySelector('.tree-add-button').disabled, true);
      const posts = apiCalls.filter((call) => call.kind === 'create').length;
      faults.delete('dir:');
      await click(responseTree().querySelector('.tree-load-state button'));
      assert.equal(apiCalls.filter((call) => call.kind === 'create').length, posts);
      assert.ok(node(responseTree(), 'crud-refresh.txt'));
      faults.set('dir:', { network: true });
      await edit(responsePane(), 'draft across rename refresh failure');
      const state = editor(responsePane()).state;
      await renameUI(responseTree(), 'crud-refresh.txt', 'crud-refresh-renamed.txt');
      assert.ok(responseTree().querySelector('[aria-label="Новое имя"]') === null);
      assert.equal(responsePane().querySelector('.editor-path').textContent, '__files/crud-refresh.txt');
      assert.equal(editor(responsePane()).state.doc.toString(), state.doc.toString());
      assert.match(responseTree().querySelector('.tree-load-state [role="alert"]').textContent, /Переименование.*выполнено на сервере/);
      const renames = apiCalls.filter((call) => call.kind === 'rename').length;
      faults.delete('dir:');
      await click(responseTree().querySelector('.tree-load-state button'));
      assert.equal(apiCalls.filter((call) => call.kind === 'rename').length, renames);
      assert.equal(responsePane().querySelector('.editor-path').textContent, '__files/crud-refresh-renamed.txt');
      assert.equal(undoDepth(editor(responsePane()).state), undoDepth(state));
      faults.set('dir:', { network: true });
      await deleteUI(responseTree(), 'crud-refresh-renamed.txt');
      assert.ok(node(responseTree(), 'crud-refresh-renamed.txt'));
      assert.ok(responsePane().querySelector('.cm-editor'));
      assert.match(responseTree().querySelector('.tree-load-state [role="alert"]').textContent, /Удаление.*выполнено на сервере/);
      const deletes = apiCalls.filter((call) => call.kind === 'delete').length;
      faults.delete('dir:');
      await click(responseTree().querySelector('.tree-load-state button'));
      assert.equal(apiCalls.filter((call) => call.kind === 'delete').length, deletes);
      assert.ok(node(responseTree(), 'crud-refresh-renamed.txt') === null);
      assert.equal(responsePane().querySelector('.editor-path').title, selected, 'deleting the active tab returns to the surviving tab');
      assert.ok(responsePane().querySelector('.cm-editor'));
      assert.ok(responseTree().querySelector('.tree-load-state [role="alert"]') === null);
    });
    await t.test('PUT blocks structural actions until completion, and pending PATCH blocks editor PUT and repeated operations', async () => {
      await openNode(node(responseTree(), 'crud-renamed.txt'));
      await edit(responsePane(), 'snapshot before rename');
      const saveGate = deferred();
      gates.set('save:crud-renamed.txt', saveGate);
      await keypress(responsePane(), 's');
      assert.equal(responseTree().querySelector('.tree-add-button').disabled, true);
      assert.equal(node(responseTree(), 'crud-renamed.txt').querySelector('.node-menu-button').disabled, true);
      const writes = apiCalls.filter((call) => call.kind === 'rename' || call.kind === 'delete').length;
      await openNode(node(responseTree(), 'crud-renamed.txt').querySelector('.node-menu-button'));
      assert.equal(apiCalls.filter((call) => call.kind === 'rename' || call.kind === 'delete').length, writes);
      await act(async () => { saveGate.resolve(); await settle(); });
      gates.delete('save:crud-renamed.txt');
      await edit(responsePane(), 'draft during rename');
      const renameGate = deferred();
      gates.set('rename:crud-renamed.txt', renameGate);
      await renameUI(responseTree(), 'crud-renamed.txt', 'crud-pending.txt');
      assert.equal(responseTree().querySelector('[aria-label="Новое имя"]').disabled, true);
      assert.equal(editor(responsePane()).state.readOnly, true);
      const saves = apiCalls.filter((call) => call.kind === 'save').length;
      await keypress(responsePane(), 's');
      assert.equal(apiCalls.filter((call) => call.kind === 'save').length, saves);
      await act(async () => { renameGate.resolve(); await settle(); });
      gates.delete('rename:crud-renamed.txt');
      assert.equal(editor(responsePane()).state.doc.toString(), 'draft during rename');
      assert.equal(editor(responsePane()).state.readOnly, false);
      await keypress(responsePane(), 's');
      assert.equal(apiCalls.filter((call) => call.kind === 'save').at(-1).path, 'crud-pending.txt');
    });
    await t.test('a late aborted GET cannot reopen a deleted file or return a renamed file to its old path', async () => {
      for (const method of ['delete', 'rename']) {
        const path = 'crud-late-' + method + '.txt';
        apiNodes.push({ id: path, name: path });
        contents[path] = 'late disk text';
        await click(responseTree().querySelector('.tree-refresh-button'));
        const gate = deferred();
        gates.set('file:' + path, gate);
        await openNode(node(responseTree(), path));
        assert.equal(responseTree().querySelector('.tree-add-button').disabled, true);
        await openNode(node(responseTree(), 'crud-folder-extra/neighbor.txt'));
        assert.equal(apiCalls.filter((call) => call.kind === 'file' && call.path === path).at(-1).signal.aborted, true);
        if (method === 'delete') await deleteUI(responseTree(), path);
        else await renameUI(responseTree(), path, 'crud-late-moved.txt');
        await act(async () => { gate.resolve(); await settle(); });
        gates.delete('file:' + path);
        assert.equal(responsePane().querySelector('.editor-path').textContent, '__files/crud-folder-extra/neighbor.txt');
        assert.equal(editor(responsePane()).state.doc.toString(), 'neighbor draft');
        assert.ok(node(responseTree(), path) === null, 'node is absent');
      }
    });

    await t.test('scenario refreshes leave response drafts, history and selection intact and send no scenario writes', async () => {
      const bottom = editor(responsePane());
      await edit(responsePane(), 'response draft survives scenario refresh');
      const state = bottom.state;
      const selected = responsePane().querySelector('.editor-path').title;
      const responseCalls = apiCalls.length;
      for (const fault of [null, { network: true }, null]) {
        scenarioFault = fault;
        await click(tree().querySelector('.tree-refresh-button'));
        assert.equal(editor(responsePane()), bottom);
        assertEditingState(bottom.state, state);
        assert.equal(responsePane().querySelector('.editor-path').title, selected);
        assert.ok(responsePane().querySelector('.save-button.is-dirty'));
        assert.equal(apiCalls.length, responseCalls);
      }
      await keypress(responsePane(), 's');
      assert.equal(apiCalls.at(-1).kind, 'save');
      assert.ok(apiCalls.every((call) => call.url.startsWith('/__zeta/api/files/responses')));
      assert.ok(scenarioCalls.every(({ url, options }) => url === '/__zeta/api/files/scenarios' && options.method === 'GET'));
    });

    const scenarioPosts = () => scenarioCalls.filter(({ options }) => options.method === 'POST');
    const scenarioGets = () => scenarioCalls.filter(({ options }) => options.method === 'GET');
    await t.test('scenario creation supports root groups, root and deep scenarios, arbitrary files and auxiliary folders', async () => {
      await browse(tree(), 'ui-');
      const bottom = editor(responsePane());
      const bottomState = bottom.state;
      const responseCalls = apiCalls.length;
      for (const [parent, type, name] of [
        [null, 'folder', 'ui-create'], [null, 'scenario', 'ui-root'], [null, 'file', 'ui-root.txt'],
        ['ui-create', 'folder', 'deep'], ['ui-create/deep', 'scenario', 'flow'],
        ['ui-create', 'file', 'group.xml'], ['ui-create/deep/flow', 'file', 'readme.txt'],
        ['ui-create/deep/flow', 'folder', 'aux'], ['ui-create/deep/flow/aux', 'file', 'settings.xml'],
        ['ui-create/deep/flow/mappings', 'folder', 'auth'], ['ui-create/deep/flow/mappings/auth', 'file', 'calc.json'],
      ]) {
        const posts = scenarioPosts().length;
        const gets = scenarioGets().length;
        await createUI(tree(), parent, type, name);
        const path = parent ? parent + '/' + name : name;
        assert.equal(scenarioPosts().length, posts + 1);
        assert.equal(scenarioGets().length, gets + 1);
        assert.deepEqual(JSON.parse(scenarioPosts().at(-1).options.body), { path, type: type === 'folder' ? 'directory' : type });
        assert.ok(node(tree(), path).classList.contains('selected'), path + ' selected after GET');
        assert.equal(tree().querySelector('.tree-create-form'), null);
        if (type === 'scenario') {
          assert.ok(node(tree(), path).querySelector('.scenario-icon'));
          await click(node(tree(), path).querySelector('.disclosure'));
          assert.ok(node(tree(), path + '/mappings'));
        }
      }
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/ui-create/deep/flow/mappings/auth/calc.json');
      assert.ok(mappingPane().querySelector('.cm-editor'));
      assert.equal(button(mappingPane(), 'Сохранить').disabled, true);
      assert.equal(editor(mappingPane()).state.readOnly, false);
      assert.equal(apiCalls.length, responseCalls);
      assert.equal(editor(responsePane()), bottom);
      assertEditingState(bottom.state, bottomState);
      await openActions(tree(), 'ui-create/deep/flow/aux');
      assert.ok(action('Создать файл'));
      assert.ok(action('Создать папку'));
      assert.equal(action('Создать сценарий'), undefined);
      assert.ok(action('Переименовать'));
      assert.ok(action('Удалить'));
      await act(async () => { document.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Escape', bubbles: true })); await settle(); });
    });
    await t.test('creating mappings promotes a group only after the full backend tree is refreshed', async () => {
      await createUI(tree(), null, 'folder', 'ui-promote');
      assert.ok(node(tree(), 'ui-promote').querySelector('.scenario-icon') === null, 'node is absent');
      scenarioGate = deferred();
      await createUI(tree(), 'ui-promote', 'folder', 'mappings');
      assert.ok(node(tree(), 'ui-promote/mappings') === null, 'node is absent');
      assert.ok(node(tree(), 'ui-promote').querySelector('.scenario-icon') === null, 'node is absent');
      assert.equal(tree().querySelector('.tree-add-button').disabled, true);
      await act(async () => { scenarioGate.resolve(); await settle(); });
      scenarioGate = null;
      assert.ok(node(tree(), 'ui-promote').querySelector('.scenario-icon'));
      assert.ok(node(tree(), 'ui-promote/mappings').classList.contains('selected'));
      assert.equal(action('Переименовать'), undefined);
    });
    await t.test('scenario POST 400 and 409 keep the original tree, typed name and form without fake entries', async () => {
      const path = 'ui-create/deep/flow/aux/mappings';
      scenarioPostFaults.set(path, { status: 400, code: 'INVALID_PATH' });
      let gets = scenarioGets().length;
      await createUI(tree(), 'ui-create/deep/flow/aux', 'folder', 'mappings');
      assert.match(tree().querySelector('.tree-error').textContent, /INVALID_PATH/);
      assert.equal(tree().querySelector('[aria-label="Имя нового элемента"]').value, 'mappings');
      assert.ok(node(tree(), path) === null, 'node is absent');
      assert.equal(scenarioGets().length, gets);
      await click(tree().querySelector('[aria-label="Отменить создание"]'));
      await createUI(tree(), null, 'folder', 'mappings');
      assert.match(tree().querySelector('.tree-error').textContent, /INVALID_PATH/);
      assert.ok(node(tree(), 'mappings') === null, 'node is absent');
      assert.equal(scenarioGets().length, gets);
      await click(tree().querySelector('[aria-label="Отменить создание"]'));
      await createUI(tree(), null, 'folder', 'ui-create');
      assert.match(tree().querySelector('.tree-error').textContent, /ALREADY_EXISTS/);
      assert.match(tree().querySelector('.tree-error').textContent, /Имя уже занято/);
      assert.equal(tree().querySelector('[aria-label="Имя нового элемента"]').value, 'ui-create');
      assert.equal(scenarioGets().length, gets);
      await fillName(tree().querySelector('[aria-label="Имя нового элемента"]'), 'ui-retried');
      await click(tree().querySelector('[aria-label="Подтвердить создание"]'));
      assert.ok(node(tree(), 'ui-retried').classList.contains('selected'));
      assert.equal(tree().querySelector('.tree-error'), null);
    });
    await t.test('a confirmed scenario POST with failed GET retries only GET and selects the created file after recovery', async () => {
      await openNode(node(tree(), 'ui-root.txt'));
      const previousPath = mappingPane().querySelector('.editor-path').title;
      const posts = scenarioPosts().length;
      scenarioFault = { status: 503, body: { error: { code: 'UNAVAILABLE', message: 'Refresh failed' } } };
      await createUI(tree(), null, 'file', 'ui-confirmed.json');
      assert.equal(scenarioPosts().length, posts + 1);
      assert.match(tree().querySelector('.tree-load-state [role="alert"]').textContent, /создан на сервере.*только загрузку дерева/);
      assert.equal(tree().querySelector('.tree-create-form'), null);
      assert.ok(node(tree(), 'ui-confirmed.json') === null, 'node is absent');
      assert.equal(mappingPane().querySelector('.editor-path').title, previousPath);
      assert.equal(tree().querySelector('.tree-add-button').disabled, true);
      await click(tree().querySelector('.tree-load-state button'));
      assert.equal(scenarioPosts().length, posts + 1);
      assert.match(tree().querySelector('.tree-load-state [role="alert"]').textContent, /создан на сервере/);
      scenarioFault = null;
      await click(tree().querySelector('.tree-load-state button'));
      assert.equal(scenarioPosts().length, posts + 1);
      assert.ok(node(tree(), 'ui-confirmed.json').classList.contains('selected'));
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/ui-confirmed.json');
      assert.ok(mappingPane().querySelector('.cm-editor'));
      assert.equal(tree().querySelector('.tree-load-state [role="alert"]'), null);
      assert.equal(tree().querySelector('.tree-add-button').disabled, false);
    });
    await t.test('pending POST and GET block duplicate scenario actions while responses remain independent', async () => {
      const postGate = deferred();
      scenarioPostGates.set('ui-pending', postGate);
      const posts = scenarioPosts().length;
      const selected = tree().querySelector('.selected')?.title;
      await createUI(tree(), null, 'folder', 'ui-pending');
      assert.equal(scenarioPosts().length, posts + 1);
      assert.ok(node(tree(), 'ui-pending') === null, 'node is absent');
      const form = tree().querySelector('.tree-create-form');
      await act(async () => {
        form.dispatchEvent(new window.Event('submit', { bubbles: true, cancelable: true }));
        form.dispatchEvent(new window.Event('submit', { bubbles: true, cancelable: true }));
        await settle();
      });
      assert.equal(scenarioPosts().length, posts + 1);
      assert.equal(tree().querySelector('.tree-add-button').disabled, true);
      assert.equal(tree().querySelector('.tree-refresh-button').disabled, true);
      assert.ok([...tree().querySelectorAll('.node-menu-button')].every((button) => button.disabled));
      await browse(responseTree(), 'ui-independent');
      await createUI(responseTree(), null, 'file', 'ui-independent.txt');
      await edit(responsePane(), 'independent draft');
      const bottom = editor(responsePane());
      assert.equal(form.querySelector('[aria-label="Имя нового элемента"]').value, 'ui-pending');
      assert.equal(scenarioPosts().length, posts + 1);
      scenarioGate = deferred();
      await act(async () => { postGate.resolve(); await settle(); });
      scenarioPostGates.delete('ui-pending');
      assert.ok(node(tree(), 'ui-pending') === null, 'node is absent');
      assert.equal(tree().querySelector('.selected')?.title, selected);
      assert.equal(tree().querySelector('.tree-add-button').disabled, true);
      await keypress(responsePane(), 's');
      assert.equal(apiCalls.at(-1).kind, 'save');
      await act(async () => { scenarioGate.resolve(); await settle(); });
      scenarioGate = null;
      assert.ok(node(tree(), 'ui-pending').classList.contains('selected'));
      assert.equal(editor(responsePane()), bottom);
      assert.equal(bottom.state.doc.toString(), 'independent draft');
      const scenarioViewport = tree().querySelector('[role="tree"]');
      const scenarioPath = tree().querySelector('.selected').title;
      await renameUI(responseTree(), 'ui-independent.txt', 'ui-independent-v2.txt');
      assert.equal(tree().querySelector('[role="tree"]'), scenarioViewport);
      assert.equal(tree().querySelector('.selected').title, scenarioPath);
      assert.equal(tree().querySelector('input[type="search"]'), null);
      await browse(responseTree(), '');
    });
    await t.test('scenario creation explicitly reveals the new object while preserving the mounted tree and other expansion', async () => {
      await browse(tree(), '');
      const viewport = tree().querySelector('[role="tree"]');
      const scroller = viewport.firstElementChild;
      await act(async () => { scroller.scrollTop = 0; scroller.dispatchEvent(new window.Event('scroll')); await settle(); });
      const group = node(tree(), 'from-petya');
      assert.ok(group);
      if (group.querySelector('.disclosure').getAttribute('aria-label').startsWith('Раскрыть')) await click(group.querySelector('.disclosure'));
      await act(async () => { scroller.scrollTop = 48; scroller.dispatchEvent(new window.Event('scroll')); await settle(); });
      const offset = scroller.scrollTop;
      await createUI(tree(), null, 'file', 'ui-scroll.json');
      assert.equal(tree().querySelector('[role="tree"]'), viewport);
      assert.ok(scroller.scrollTop > offset, 'creation scrolls to the new object');
      assert.ok(node(tree(), 'ui-scroll.json').classList.contains('selected'));
      await act(async () => { scroller.scrollTop = 0; scroller.dispatchEvent(new window.Event('scroll')); await settle(); });
      assert.ok(node(tree(), 'from-petya/kasko-success'), 'other expanded parent is retained');
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/ui-scroll.json');
      assert.ok(scenarioCalls.every(({ options }) => ['GET', 'POST'].includes(options.method)));
      assert.ok(apiCalls.every((call) => call.url.startsWith('/__zeta/api/files/responses')));
    });

    // Keep the creation fixtures visible for the rename cases; the viewport test
    // below restores the normal height and exercises actual virtualized scrolling.
    await act(async () => {
      mockHeight = 2000;
      for (const observer of [...observers]) observer.emit();
      window.dispatchEvent(new window.Event('resize'));
      await settle();
    });
    const scenarioPatches = () => scenarioCalls.filter(({ options }) => options.method === 'PATCH');
    await t.test('scenario PATCH renames files, nested folders, scenarios and groups while remapping a selected descendant', async () => {
      await browse(tree(), 'ui-');
      await act(async () => { for (const observer of [...observers]) observer.emit(); await settle(); });
      await act(async () => {
        const scroller = tree().querySelector('[role="tree"]').firstElementChild;
        scroller.scrollTop = 0;
        scroller.dispatchEvent(new window.Event('scroll'));
        await settle();
      });
      assert.ok(node(tree(), 'ui-create'), 'creation fixture exists: ' + [...tree().querySelectorAll('.tree-node')].map((row) => row.title).join(', '));
      await createUI(tree(), 'ui-create', 'scenario', 'second');
      const bottom = editor(responsePane());
      const bottomState = bottom.state;
      const responseCalls = apiCalls.length;
      await openNode(node(tree(), 'ui-root.txt'));
      for (const [path, name, selected] of [
        ['ui-root.txt', 'ui-renamed.txt', 'ui-renamed.txt'],
        ['ui-create/deep/flow/mappings/auth', 'v2', 'ui-create/deep/flow/mappings/v2/calc.json'],
        ['ui-create/deep/flow', 'flow-v2', 'ui-create/deep/flow-v2/mappings/v2/calc.json'],
        ['ui-create', 'ui-renamed-group', 'ui-renamed-group/deep/flow-v2/mappings/v2/calc.json'],
        ['ui-root', 'ui-root-v2', 'ui-renamed-group/deep/flow-v2/mappings/v2/calc.json'],
      ]) {
        if (path.endsWith('/auth')) await openNode(node(tree(), path + '/calc.json'));
        const patches = scenarioPatches().length;
        const gets = scenarioGets().length;
        await renameUI(tree(), path, name);
        assert.equal(scenarioPatches().length, patches + 1);
        assert.equal(scenarioGets().length, gets + 1);
        assert.deepEqual(JSON.parse(scenarioPatches().at(-1).options.body), { path, newName: name });
        assert.ok(node(tree(), path) === null, 'node is absent');
        assert.ok(node(tree(), selected).classList.contains('selected'));
        assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/' + selected);
        assert.ok(mappingPane().querySelector('.cm-editor'));
      }
      assert.ok(node(tree(), 'ui-renamed-group/second').querySelector('.scenario-icon'));
      assert.ok(node(tree(), 'ui-renamed-group/deep/flow-v2').querySelector('.scenario-icon'));
      assert.ok(editor(responsePane()) === bottom, 'scenario operations preserve the response EditorView');
      assertEditingState(bottom.state, bottomState);
      assert.equal(apiCalls.length, responseCalls);
      await openActions(tree(), 'ui-renamed-group/deep/flow-v2/mappings');
      assert.equal(action('Переименовать'), undefined);
      assert.equal(action('Удалить'), undefined);
      assert.ok(action('Создать файл'));
      await act(async () => { document.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Escape', bubbles: true })); await settle(); });
    });
    await t.test('renaming a plain folder to mappings uses refreshed backend flags to promote the parent', async () => {
      await createUI(tree(), null, 'folder', 'ui-rename-promote');
      await createUI(tree(), 'ui-rename-promote', 'folder', 'plain');
      scenarioGate = deferred();
      await renameUI(tree(), 'ui-rename-promote/plain', 'mappings');
      assert.ok(node(tree(), 'ui-rename-promote/plain'));
      assert.ok(node(tree(), 'ui-rename-promote/mappings') === null, 'node is absent');
      assert.ok(node(tree(), 'ui-rename-promote').querySelector('.scenario-icon') === null, 'node is absent');
      await act(async () => { scenarioGate.resolve(); await settle(); });
      scenarioGate = null;
      assert.ok(node(tree(), 'ui-rename-promote').querySelector('.scenario-icon'));
      assert.ok(node(tree(), 'ui-rename-promote/mappings').classList.contains('selected'));
    });
    await t.test('PATCH 400 and 409 preserve typed names, selection, old metadata and demo activity', async () => {
      await openNode(node(tree(), 'ui-root-v2'));
      await click(scenarioSwitch());
      assert.equal(scenarioSwitch().checked, true);
      let gets = scenarioGets().length;
      await renameUI(tree(), 'ui-root-v2', 'mappings');
      assert.match(tree().querySelector('.tree-error').textContent, /INVALID_PATH/);
      assert.equal(tree().querySelector('[aria-label="Новое имя"]').value, 'mappings');
      assert.ok(node(tree(), 'ui-root-v2'));
      assert.equal(scenarioSwitch().checked, true);
      assert.equal(scenarioGets().length, gets);
      const cancelRename = async () => act(async () => {
        tree().querySelector('[aria-label="Новое имя"]').dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
        await settle();
      });
      await cancelRename();
      const aux = 'ui-renamed-group/deep/flow-v2/mappings/v2';
      scenarioPatchFaults.set(aux, { status: 400, code: 'INVALID_PATH' });
      await renameUI(tree(), aux, 'mappings');
      assert.match(tree().querySelector('.tree-error').textContent, /INVALID_PATH/);
      assert.ok(node(tree(), aux));
      assert.equal(scenarioGets().length, gets);
      await cancelRename();
      await renameUI(tree(), 'ui-renamed.txt', 'ui-root-v2');
      assert.match(tree().querySelector('.tree-error').textContent, /ALREADY_EXISTS/);
      assert.equal(tree().querySelector('[aria-label="Новое имя"]').value, 'ui-root-v2');
      assert.ok(node(tree(), 'ui-renamed.txt'));
      assert.equal(scenarioGets().length, gets);
      await cancelRename();
      assert.equal(scenarioSwitch().checked, true);
    });
    await t.test('confirmed PATCH with failed GET keeps old paths until recovery and resets affected demo activity immediately', async () => {
      await createUI(tree(), 'ui-root-v2', 'file', 'note.txt');
      const selected = 'ui-root-v2/note.txt';
      await openNode(node(tree(), selected));
      const patches = scenarioPatches().length;
      scenarioFault = { status: 503, body: { error: { code: 'UNAVAILABLE', message: 'Refresh failed' } } };
      await renameUI(tree(), 'ui-root-v2', 'ui-root-v3');
      assert.equal(scenarioPatches().length, patches + 1);
      assert.match(tree().querySelector('.tree-load-state [role="alert"]').textContent, /Переименование.*выполнено на сервере.*только загрузку дерева/);
      assert.equal(tree().querySelector('[aria-label="Новое имя"]'), null);
      assert.ok(node(tree(), selected).classList.contains('selected'));
      assert.ok(node(tree(), 'ui-root-v3') === null, 'node is absent');
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/' + selected);
      assert.equal(tree().querySelector('.tree-add-button').disabled, true);
      assert.equal(scenarioSwitch().checked, false);
      assert.equal(otherActive(), null);
      await click(tree().querySelector('.tree-load-state button'));
      assert.equal(scenarioPatches().length, patches + 1);
      scenarioFault = null;
      await click(tree().querySelector('.tree-load-state button'));
      assert.equal(scenarioPatches().length, patches + 1);
      assert.ok(node(tree(), 'ui-root-v3/note.txt').classList.contains('selected'));
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/ui-root-v3/note.txt');
      assert.equal(tree().querySelector('.tree-load-state [role="alert"]'), null);
      assert.equal(tree().querySelector('.tree-add-button').disabled, false);
    });
    await t.test('pending PATCH and its GET block duplicate PATCH and POST but leave response CRUD and unrelated demo activity alone', async () => {
      await openNode(node(tree(), 'ui-root-v3'));
      await click(scenarioSwitch());
      await openNode(node(tree(), 'ui-renamed.txt'));
      const patchGate = deferred();
      scenarioPatchGates.set('ui-renamed.txt', patchGate);
      const patches = scenarioPatches().length;
      const posts = scenarioPosts().length;
      await renameUI(tree(), 'ui-renamed.txt', 'ui-independent-rename.txt');
      const input = tree().querySelector('[aria-label="Новое имя"]');
      assert.equal(input.disabled, true);
      await act(async () => {
        input.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
        input.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Enter', bubbles: true, cancelable: true }));
        await settle();
      });
      assert.equal(scenarioPatches().length, patches + 1);
      assert.equal(scenarioPosts().length, posts);
      assert.equal(tree().querySelector('.tree-add-button').disabled, true);
      assert.equal(tree().querySelector('.tree-refresh-button').disabled, true);
      await browse(responseTree(), 'ui-independent');
      await openNode(node(responseTree(), 'ui-independent-v2.txt'));
      await edit(responsePane(), 'response remains independent from PATCH');
      await renameUI(responseTree(), 'ui-independent-v2.txt', 'ui-independent-v3.txt');
      const bottom = editor(responsePane());
      const bottomState = bottom.state;
      assert.equal(tree().querySelector('[aria-label="Новое имя"]').value, 'ui-independent-rename.txt');
      assert.equal(scenarioPatches().length, patches + 1);
      scenarioGate = deferred();
      await act(async () => { patchGate.resolve(); await settle(); });
      scenarioPatchGates.delete('ui-renamed.txt');
      assert.equal(tree().querySelector('.tree-add-button').disabled, true);
      assert.ok(node(tree(), 'ui-renamed.txt'));
      assert.equal(otherActive().querySelector('.scenario-path').textContent, 'ui-root-v3');
      await act(async () => { scenarioGate.resolve(); await settle(); });
      scenarioGate = null;
      assert.ok(node(tree(), 'ui-independent-rename.txt').classList.contains('selected'));
      assert.equal(otherActive().querySelector('.scenario-path').textContent, 'ui-root-v3');
      assert.ok(editor(responsePane()) === bottom, 'scenario operations preserve the response EditorView');
      assertEditingState(bottom.state, bottomState);
      await keypress(responsePane(), 's');
      assert.equal(apiCalls.at(-1).path, 'ui-independent-v3.txt');
      await browse(responseTree(), '');
    });
    await t.test('scenario rename remaps expanded and collapsed descendants and restores scroll without remounting the tree', async () => {
      await act(async () => {
        mockHeight = 760;
        for (const observer of [...observers]) observer.emit();
        window.dispatchEvent(new window.Event('resize'));
        await settle();
      });
      await act(async () => { for (const observer of [...observers]) observer.emit(); await settle(); });
      await browse(tree(), '');
      const viewport = tree().querySelector('[role="tree"]');
      const scroller = viewport.firstElementChild;
      await act(async () => { scroller.scrollTop = 0; scroller.dispatchEvent(new window.Event('scroll')); await settle(); });
      const source = node(tree(), 'from-petya');
      if (source.querySelector('.disclosure').getAttribute('aria-label').startsWith('Раскрыть')) await click(source.querySelector('.disclosure'));
      await openNode(node(tree(), initialMapping));
      const auth = node(tree(), 'from-petya/kasko-success/mappings/auth');
      if (auth.querySelector('.disclosure').getAttribute('aria-label').startsWith('Свернуть')) await click(auth.querySelector('.disclosure'));
      await act(async () => { scroller.scrollTop = 24; scroller.dispatchEvent(new window.Event('scroll')); await settle(); });
      await renameUI(tree(), 'from-petya', 'from-petya-v2');
      assert.equal(tree().querySelector('[role="tree"]'), viewport);
      assert.equal(scroller.scrollTop, 24);
      assert.ok(node(tree(), 'from-petya-v2/kasko-success/mappings/tariff.json'));
      assert.ok(node(tree(), 'from-petya-v2/kasko-success/mappings/auth/login.json') === null, 'node is absent');
      assert.equal(node(tree(), 'from-petya-v2/kasko-success/mappings/auth').querySelector('.disclosure').getAttribute('aria-label'), 'Раскрыть auth');
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/from-petya-v2/kasko-success/mappings/tariff.json');
      await act(async () => { scroller.scrollTop = 0; scroller.dispatchEvent(new window.Event('scroll')); await settle(); });
      await openNode(node(tree(), 'from-petya-v2').querySelector('.disclosure'));
      assert.equal(node(tree(), 'from-petya-v2').querySelector('.disclosure').getAttribute('aria-label'), 'Раскрыть from-petya-v2');
      await renameUI(tree(), 'from-petya-v2', 'from-petya-v3');
      await act(async () => { await settle(); });
      assert.equal(node(tree(), 'from-petya-v3').querySelector('.disclosure').getAttribute('aria-label'), 'Раскрыть from-petya-v3');
      assert.ok(node(tree(), 'from-petya-v3/kasko-success') === null, 'node is absent');
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/from-petya-v3/kasko-success/mappings/tariff.json');
    });
    await t.test('renaming an active scenario parent updates journal selection and stops runtime without scenario content writes', async () => {
      await browse(tree(), 'ui-renamed-group');
      const selected = 'ui-renamed-group/deep/flow-v2/mappings/v2/calc.json';
      await openNode(node(tree(), selected));
      await click(scenarioSwitch());
      assert.equal(scenarioSwitch().checked, true);
      const beforeJournal = httpJournal().outerHTML;
      await renameUI(tree(), 'ui-renamed-group', 'ui-final-group');
      assert.equal(tree().querySelector('input[type="search"]'), null);
      assert.equal(tree().querySelector('.tree-search-status'), null);
      assert.equal(scenarioSwitch().checked, false);
      assert.equal(otherActive(), null);
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/ui-final-group/deep/flow-v2/mappings/v2/calc.json');
      await browse(tree(), '');
      await browse(tree(), 'ui-final-group');
      assert.ok(node(tree(), 'ui-final-group/deep/flow-v2/mappings/v2/calc.json').classList.contains('selected'));
      assert.equal(httpJournal().querySelector('select').value, 'ui-final-group/deep/flow-v2');
      assert.ok(mappingPane().querySelector('.cm-editor'));
      assert.ok(scenarioCalls.every(({ options }) => ['GET', 'POST', 'PATCH'].includes(options.method)));
      assert.ok(apiCalls.every((call) => call.url.startsWith('/__zeta/api/files/responses')));
    });

    await act(async () => {
      mockHeight = 2000;
      for (const observer of [...observers]) observer.emit();
      await settle();
    });
    await act(async () => { for (const observer of [...observers]) observer.emit(); await settle(); });
    const scenarioDeletes = () => scenarioCalls.filter(({ options }) => options.method === 'DELETE');
    const entryFile = (name) => ({ name, type: 'file' });
    const entryDir = (name, children = [], isScenario = false) => ({ name, type: 'directory', isScenario, children });
    const entryScenario = (name) => entryDir(name, [entryDir('mappings', [entryFile('stub.json')]), entryFile('readme.txt')], true);
    const deleteFixture = async (name, children) => {
      scenarioEntries.push(entryDir(name, children));
      await click(tree().querySelector('.tree-refresh-button'));
      await browse(tree(), name);
    };
    await t.test('scenario DELETE confirmation can be cancelled and protects only service mappings directories', async () => {
      await deleteFixture('ui-delete-confirm', [entryScenario('flow'), entryFile('mappings')]);
      await openNode(node(tree(), 'ui-delete-confirm/flow/mappings/stub.json'));
      await click(scenarioSwitch());
      const before = scenarioCalls.length;
      allowDelete = false;
      await deleteUI(tree(), 'ui-delete-confirm');
      assert.match(confirmations.at(-1), /непустой.*рекурсивно/);
      assert.match(confirmations.at(-1), /без возможности восстановления/);
      assert.equal(scenarioCalls.length, before);
      assert.equal(scenarioSwitch().checked, true);
      assert.ok(node(tree(), 'ui-delete-confirm/flow/mappings/stub.json').classList.contains('selected'));
      allowDelete = true;
      await openActions(tree(), 'ui-delete-confirm/flow/mappings');
      assert.equal(action('Удалить'), undefined);
      await deleteUI(tree(), 'ui-delete-confirm/mappings');
      assert.ok((node(tree(), 'ui-delete-confirm/mappings')) === null, 'expected absent UI element');
      assert.equal(scenarioSwitch().checked, true);
      assert.ok(node(tree(), 'ui-delete-confirm/flow/mappings'));
    });
    await t.test('DELETE removes a selected scenario file only after GET and preserves neighboring selection and demo activity', async () => {
      const file = 'ui-delete-confirm/flow/mappings/stub.json';
      const bottom = editor(responsePane());
      const state = bottom.state;
      const responses = apiCalls.length;
      const viewport = tree().querySelector('[role="tree"]');
      scenarioGate = deferred();
      const gets = scenarioGets().length;
      await deleteUI(tree(), file);
      assert.equal(scenarioGets().length, gets + 1);
      assert.ok(node(tree(), file).classList.contains('selected'));
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/' + file);
      assert.equal(scenarioSwitch().checked, true);
      await act(async () => { scenarioGate.resolve(); await settle(); });
      scenarioGate = null;
      assert.ok((node(tree(), file)) === null, 'expected absent UI element');
      assert.ok((tree().querySelector('.tree-node.selected')) === null, 'expected absent UI element');
      assert.equal(mappingPane().querySelector('.editor-path').title, '');
      assert.equal(otherActive().querySelector('.scenario-path').textContent, 'ui-delete-confirm/flow');
      await openNode(node(tree(), 'ui-delete-confirm/flow/readme.txt'));
      await deleteUI(tree(), 'ui-delete-confirm/flow');
      assert.equal(mappingPane().querySelector('.editor-path').title, '');
      assert.ok((otherActive()) === null, 'expected absent UI element');
      assert.equal(scenarioSwitch().checked, false);
      assert.ok(tree().querySelector('[role="tree"]') === viewport, 'tree stays mounted');
      assert.ok(editor(responsePane()) === bottom, 'DELETE keeps response EditorView');
      assertEditingState(bottom.state, state);
      assert.equal(apiCalls.length, responses);
    });
    await t.test('DELETE handles empty and nonempty auxiliary folders and a group containing several scenarios', async () => {
      const flow = entryScenario('a');
      flow.children.push(entryDir('empty'), entryDir('aux', [entryDir('deep', [entryFile('note.xml')])]));
      flow.children[0].children.push(entryDir('nested', [entryFile('extra.json')]));
      await deleteFixture('ui-delete-recursive', [flow, entryScenario('b'), entryDir('empty'),
        entryDir('aux', [entryDir('deep', [entryFile('note.xml')])]), entryFile('neighbor.txt')]);
      await openNode(node(tree(), 'ui-delete-recursive/neighbor.txt'));
      for (const path of ['ui-delete-recursive/empty', 'ui-delete-recursive/aux',
        'ui-delete-recursive/a/empty', 'ui-delete-recursive/a/aux', 'ui-delete-recursive/a/mappings/nested']) {
        await deleteUI(tree(), path);
        assert.ok((node(tree(), path)) === null, 'expected absent UI element');
        assert.ok(node(tree(), 'ui-delete-recursive/neighbor.txt').classList.contains('selected'));
        assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/ui-delete-recursive/neighbor.txt');
      }
      assert.match(confirmations.at(-1), /непустой.*рекурсивно/);
      await openNode(node(tree(), 'ui-delete-recursive/b/mappings/stub.json'));
      await click(scenarioSwitch());
      await deleteUI(tree(), 'ui-delete-recursive');
      assert.ok((node(tree(), 'ui-delete-recursive')) === null, 'expected absent UI element');
      assert.equal(mappingPane().querySelector('.editor-path').title, '');
      assert.ok((otherActive()) === null, 'expected absent UI element');
      assert.equal(scenarioSwitch().checked, false);
      await browse(tree(), 'ui-delete-confirm');
      assert.ok(node(tree(), 'ui-delete-confirm'));
    });
    await t.test('confirmed DELETE plus failed GET locks all scenario mutations and retries only GET', async () => {
      await deleteFixture('ui-delete-recovery', [entryScenario('a'), entryScenario('a-extra')]);
      const selected = 'ui-delete-recovery/a/mappings/stub.json';
      await openNode(node(tree(), selected));
      await click(scenarioSwitch());
      scenarioFault = { network: true };
      const deletes = scenarioDeletes().length;
      await deleteUI(tree(), 'ui-delete-recovery/a');
      assert.equal(scenarioDeletes().length, deletes + 1);
      assert.ok(node(tree(), selected).classList.contains('selected'));
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/' + selected);
      assert.match(tree().querySelector('.tree-load-state [role="alert"]').textContent, /Удаление.*выполнено на сервере.*только загрузку дерева/);
      assert.equal(scenarioSwitch().checked, false);
      assert.ok((otherActive()) === null, 'expected absent UI element');
      assert.equal(tree().querySelector('.tree-add-button').disabled, true);
      assert.equal(node(tree(), 'ui-delete-recovery/a-extra').querySelector('.node-menu-button').disabled, true);
      const writes = scenarioCalls.filter(({ options }) => options.method !== 'GET').length;
      await click(tree().querySelector('.tree-add-button'));
      await openNode(node(tree(), 'ui-delete-recovery/a-extra').querySelector('.node-menu-button'));
      assert.ok((document.querySelector('[role="menu"]')) === null, 'expected absent UI element');
      await click(tree().querySelector('.tree-load-state button'));
      assert.equal(scenarioDeletes().length, deletes + 1);
      scenarioFault = null;
      await click(tree().querySelector('.tree-load-state button'));
      assert.equal(scenarioCalls.filter(({ options }) => options.method !== 'GET').length, writes);
      assert.ok((node(tree(), 'ui-delete-recovery/a')) === null, 'expected absent UI element');
      assert.ok(node(tree(), 'ui-delete-recovery/a-extra'));
      assert.equal(mappingPane().querySelector('.editor-path').title, '');
      assert.equal(tree().querySelector('.tree-add-button').disabled, false);
      assert.ok((tree().querySelector('.tree-load-state [role="alert"]')) === null, 'expected absent UI element');
    });
    await t.test('DELETE 400/403/404 errors each trigger independent GET and retain actual surviving objects', async () => {
      await deleteFixture('ui-delete-errors', [entryScenario('flow'), entryFile('keep.txt')]);
      await openNode(node(tree(), 'ui-delete-errors/flow'));
      await click(scenarioSwitch());
      await openNode(node(tree(), 'ui-delete-errors/keep.txt'));
      for (const [status, code] of [[400, 'INVALID_PATH'], [403, 'ACCESS_DENIED'], [404, 'NOT_FOUND']]) {
        scenarioDeleteFaults.set('ui-delete-errors/keep.txt', { status, code });
        const gets = scenarioGets().length;
        const deletes = scenarioDeletes().length;
        await deleteUI(tree(), 'ui-delete-errors/keep.txt');
        assert.equal(scenarioGets().length, gets + 1);
        assert.equal(scenarioDeletes().length, deletes + 1);
        assert.match(tree().querySelector('.tree-load-state [role="alert"]').textContent, new RegExp(code + '.*частично.*Дерево обновлено'));
        assert.ok(node(tree(), 'ui-delete-errors/keep.txt').classList.contains('selected'));
        assert.equal(otherActive().querySelector('.scenario-path').textContent, 'ui-delete-errors/flow');
        assert.equal(tree().querySelector('.tree-add-button').disabled, false);
      }
      scenarioDeleteFaults.delete('ui-delete-errors/keep.txt');
    });
    await t.test('partial DELETE failure reconciles missing descendants and activity without automatically repeating DELETE', async () => {
      await deleteFixture('ui-delete-partial', [entryScenario('flow'), entryScenario('neighbor')]);
      await openNode(node(tree(), 'ui-delete-partial/flow/mappings/stub.json'));
      await click(scenarioSwitch());
      scenarioDeleteFaults.set('ui-delete-partial', { status: 500, code: 'IO_ERROR', mutate: (entry) => entry.children.splice(0, 1),
        body: { deleted: false, deletionStarted: true, state: { activeScenario: null, cleanupRequired: false }, error: { code: 'IO_ERROR', message: 'Partial filesystem deletion' } } });
      const deletes = scenarioDeletes().length;
      await deleteUI(tree(), 'ui-delete-partial');
      assert.equal(scenarioDeletes().length, deletes + 1);
      assert.ok((node(tree(), 'ui-delete-partial/flow')) === null, 'expected absent UI element');
      assert.ok(node(tree(), 'ui-delete-partial/neighbor'));
      assert.equal(mappingPane().querySelector('.editor-path').title, '');
      assert.ok((otherActive()) === null, 'expected absent UI element');
      assert.match(tree().querySelector('.tree-load-state [role="alert"]').textContent, /IO_ERROR.*частично.*фактическому/);
      await click(tree().querySelector('.tree-load-state button'));
      assert.equal(scenarioDeletes().length, deletes + 1);
      scenarioDeleteFaults.delete('ui-delete-partial');
    });
    await t.test('failed DELETE and failed GET retain a stale snapshot and block mutations until GET recovers', async () => {
      await deleteFixture('ui-delete-stale', [entryDir('deep', [entryFile('gone.txt'), entryFile('stay.txt')]), entryScenario('flow')]);
      const file = 'ui-delete-stale/deep/gone.txt';
      await openNode(node(tree(), file));
      scenarioDeleteFaults.set('ui-delete-stale/deep', { network: true, mutate: (entry) => entry.children.shift() });
      scenarioFault = { network: true };
      const deletes = scenarioDeletes().length;
      scenarioGate = deferred();
      await deleteUI(tree(), 'ui-delete-stale/deep');
      assert.match(tree().querySelector('.tree-load-state [role="alert"]').textContent, /частично.*Обновление дерева/);
      assert.equal(tree().querySelector('.tree-add-button').disabled, true);
      await act(async () => { scenarioGate.resolve(); await settle(); });
      scenarioGate = null;
      assert.ok(node(tree(), file).classList.contains('selected'));
      assert.match(tree().querySelector('.tree-load-state [role="alert"]').textContent, /частично.*снимок дерева может быть неактуален.*только загрузку дерева/);
      assert.equal(tree().querySelector('.tree-add-button').disabled, true);
      await click(tree().querySelector('.tree-load-state button'));
      assert.equal(scenarioDeletes().length, deletes + 1);
      scenarioFault = null;
      await click(tree().querySelector('.tree-load-state button'));
      assert.equal(scenarioDeletes().length, deletes + 1);
      assert.ok((node(tree(), file)) === null, 'expected absent UI element');
      assert.ok(node(tree(), 'ui-delete-stale/deep/stay.txt'));
      assert.equal(mappingPane().querySelector('.editor-path').title, '');
      assert.equal(tree().querySelector('.tree-add-button').disabled, false);
      scenarioDeleteFaults.delete('ui-delete-stale/deep');
    });
    await t.test('pending DELETE and GET block duplicate writes while response CRUD, drafts and history stay independent', async () => {
      await deleteFixture('ui-delete-pending', [entryScenario('flow'), entryFile('remove.txt')]);
      await openNode(node(tree(), 'ui-delete-pending/flow'));
      await click(scenarioSwitch());
      const gate = deferred();
      scenarioDeleteGates.set('ui-delete-pending/remove.txt', gate);
      const writes = scenarioCalls.filter(({ options }) => options.method !== 'GET').length;
      await deleteUI(tree(), 'ui-delete-pending/remove.txt');
      assert.equal(tree().querySelector('.tree-add-button').disabled, true);
      assert.equal(tree().querySelector('.tree-refresh-button').disabled, true);
      await openNode(node(tree(), 'ui-delete-pending/remove.txt').querySelector('.node-menu-button'));
      assert.ok((document.querySelector('[role="menu"]')) === null, 'expected absent UI element');
      assert.equal(scenarioCalls.filter(({ options }) => options.method !== 'GET').length, writes + 1);
      await browse(responseTree(), 'ui-delete-independent');
      await createUI(responseTree(), null, 'file', 'ui-delete-independent.txt');
      await edit(responsePane(), 'first independent draft');
      await edit(responsePane(), 'second independent draft');
      await click(historyButton(responsePane(), 'Undo'));
      await renameUI(responseTree(), 'ui-delete-independent.txt', 'ui-delete-independent-v2.txt');
      const bottom = editor(responsePane());
      const state = bottom.state;
      scenarioGate = deferred();
      await act(async () => { gate.resolve(); await settle(); });
      scenarioDeleteGates.delete('ui-delete-pending/remove.txt');
      assert.ok(node(tree(), 'ui-delete-pending/remove.txt'));
      assert.equal(tree().querySelector('.tree-add-button').disabled, true);
      assert.equal(scenarioSwitch().checked, true);
      await act(async () => { scenarioGate.resolve(); await settle(); });
      scenarioGate = null;
      assert.ok((node(tree(), 'ui-delete-pending/remove.txt')) === null, 'expected absent UI element');
      assert.equal(scenarioSwitch().checked, true);
      assert.ok(node(tree(), 'ui-delete-pending/flow').classList.contains('selected'));
      assert.ok(editor(responsePane()) === bottom, 'DELETE preserves response EditorView');
      assertEditingState(bottom.state, state);
      await click(historyButton(responsePane(), 'Redo'));
      assert.equal(editor(responsePane()).state.doc.toString(), 'second independent draft');
      await keypress(responsePane(), 's');
      assert.equal(apiCalls.at(-1).path, 'ui-delete-independent-v2.txt');
      await deleteUI(responseTree(), 'ui-delete-independent-v2.txt');
      assert.ok((node(responseTree(), 'ui-delete-independent-v2.txt')) === null, 'expected absent UI element');
      await browse(responseTree(), '');
    });
    await t.test('DELETE closes search and preserves expansion, collapsed folders and scroll without remounting the scenario tree', async () => {
      await act(async () => {
        mockHeight = 760;
        for (const observer of [...observers]) observer.emit();
        await settle();
      });
      await act(async () => { for (const observer of [...observers]) observer.emit(); await settle(); });
      await deleteFixture('ui-delete-view', [entryDir('open', [entryFile('keep.txt')]), entryDir('closed', [entryFile('hidden.txt')]),
        ...Array.from({ length: 30 }, (_, i) => entryFile('f' + i + '.txt'))]);
      await openNode(node(tree(), 'ui-delete-view/closed').querySelector('.disclosure'));
      // Prepare the explicit expansion and viewport before testing metadata restoration.
      await browse(tree(), '');
      const viewport = tree().querySelector('[role="tree"]');
      const scroller = viewport.firstElementChild;
      await act(async () => { scroller.scrollTop = 0; scroller.dispatchEvent(new window.Event('scroll')); await settle(); });
      await browse(tree(), 'ui-delete-view');
      await openNode(node(tree(), 'ui-delete-view/open/keep.txt'));
      await reveal(tree(), 'ui-delete-view/f0.txt', 'start');
      const savedOffset = scroller.scrollTop;
      await deleteUI(tree(), 'ui-delete-view/f0.txt');
      assert.equal(tree().querySelector('input[type="search"]'), null);
      assert.ok(tree().querySelector('[role="tree"]') === viewport, 'tree stays mounted');
      assert.equal(scroller.scrollTop, savedOffset);
      await browse(tree(), '');
      assert.equal(scroller.scrollTop, 0, 'the fixture explicitly returns to the start of the tree');
      await browse(tree(), 'ui-delete-view');
      assert.ok(node(tree(), 'ui-delete-view/open/keep.txt'));
      assert.ok((node(tree(), 'ui-delete-view/f0.txt')) === null, 'expected absent UI element');
      await browse(tree(), '');
      await act(async () => { scroller.scrollTop = 24; scroller.dispatchEvent(new window.Event('scroll')); await settle(); });
      assert.equal(node(tree(), 'from-petya-v3').querySelector('.disclosure').getAttribute('aria-label'), 'Раскрыть from-petya-v3');
      await deleteUI(tree(), 'osago');
      assert.equal(scroller.scrollTop, 24);
      assert.equal(node(tree(), 'from-petya-v3').querySelector('.disclosure').getAttribute('aria-label'), 'Раскрыть from-petya-v3');
      assert.ok(node(tree(), 'from-petya-v3/kasko-success') === null, 'closed neighboring folder remains closed');
      await browse(tree(), 'ui-delete-view');

      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/ui-delete-view/open/keep.txt');
      assert.ok(scenarioCalls.every(({ options }) => ['GET', 'POST', 'PATCH', 'DELETE'].includes(options.method)));
      assert.ok(mappingPane().querySelector('.cm-editor'));
      assert.deepEqual([...httpJournal().querySelectorAll('[data-request-id]')].map(row => row.dataset.requestId),
        demoRequests.map(row => row.id));
    });

    const readRoot = 'ui-read-content';
    const readPath = (name) => readRoot + '/' + name;
    const scenarioReadCalls = (name) => scenarioFileCalls.filter(({ path }) => path === readPath(name));
    const reloadScenario = () => click(mappingPane().querySelector('[aria-label="Перечитать файл"]'));
    await t.test('scenario metadata GET and directory selection do not eagerly read files; JSON/XML/text/empty files use the shared editable CodeMirror', async () => {
      await act(async () => {
        mockHeight = 2000;
        for (const observer of [...observers]) observer.emit();
        await settle();
      });
      await act(async () => { for (const observer of [...observers]) observer.emit(); await settle(); });
      const texts = { 'data.json': '{"message":"Привет 世界"}\n', 'body.xml': '\ufeff<r>Привет</r>\r\n',
        'note.txt': 'строка 1\rстрока 2\r', 'empty.json': '', 'arbitrary.config': 'plain text',
        'mixed.txt': 'first\r\nsecond\nthird\r' };
      const reads = scenarioFileCalls.length;
      await deleteFixture(readRoot, Object.keys(texts).map(entryFile));
      Object.assign(scenarioContents, Object.fromEntries(Object.entries(texts).map(([name, text]) => [readPath(name), text])));
      await openNode(node(tree(), readRoot));
      assert.equal(scenarioFileCalls.length, reads, 'tree metadata and directories do not request file bytes');
      for (const [name, content] of Object.entries(texts)) {
        await openNode(node(tree(), readPath(name)));
        const view = editor(mappingPane());
        assert.equal(view.state.doc.toString(), content.replace(/^\ufeff/, '').replace(/\r\n|\r/g, '\n'));
        assert.equal(view.state.readOnly, false);
        assert.equal(view.state.facet(language)?.name ?? null, name.endsWith('.json') ? 'json' : name.endsWith('.xml') ? 'xml' : null);
        assert.equal(view.contentDOM.getAttribute('contenteditable'), 'true');
        assert.equal(view.contentDOM.getAttribute('aria-readonly'), null);
        assert.equal(scenarioReadCalls(name).length, 1);
        await keypress(mappingPane(), 's');
        assert.equal(button(mappingPane(), 'Сохранить').disabled, true);
        assert.ok(mappingPane().querySelector('.save-button.is-dirty') === null, 'unmodified files have no dirty drafts');
      }
      await openNode(node(tree(), readPath('body.xml')));
      assert.equal(editor(mappingPane()).state.lineBreak, '\r\n');
      assert.equal(editor(mappingPane()).state.sliceDoc(), '<r>Привет</r>\r\n');
      await openNode(node(tree(), readPath('mixed.txt')));
      assert.match(mappingPane().querySelector('.editor-format-warning').textContent, /[Сс]мешанные переводы строк/);
      assert.ok(scenarioFileCalls.every(({ options }) => options.method === 'GET'));
    });
    await t.test('scenario cached text and editor selection survive switching without extra GET or unsaved drafts', async () => {
      await openNode(node(tree(), readPath('data.json')));
      await act(async () => { editor(mappingPane()).dispatch({ selection: { anchor: 2, head: 9 } }); await settle(); });
      const state = editor(mappingPane()).state;
      const reads = scenarioFileCalls.length;
      await openNode(node(tree(), readPath('note.txt')));
      await openNode(node(tree(), readPath('data.json')));
      assert.equal(scenarioFileCalls.length, reads);
      assert.deepEqual(editor(mappingPane()).state.selection.toJSON(), state.selection.toJSON());
      assert.equal(editor(mappingPane()).state.doc.toString(), state.doc.toString());
      assert.equal(undoDepth(editor(mappingPane()).state), 0);
      assert.equal(redoDepth(editor(mappingPane()).state), 0);
      assert.ok(mappingPane().querySelector('.save-button.is-dirty') === null);
      const view = editor(mappingPane());
      await click(tree().querySelector('.tree-refresh-button'));
      assert.equal(scenarioFileCalls.length, reads);
      assert.ok(editor(mappingPane()) === view, 'metadata refresh retains a surviving cached editor');
    });
    await t.test('scenario file GET errors are retryable and explicit reload replaces cached bytes while failed reload preserves readable text', async () => {
      const entry = scenarioEntries.find((item) => item.name === readRoot);
      entry.children.push(entryFile('error.txt'));
      scenarioContents[readPath('error.txt')] = 'recovered text';
      await click(tree().querySelector('.tree-refresh-button'));
      scenarioFileFaults.set(readPath('error.txt'), { status: 404, code: 'NOT_FOUND' });
      await openNode(node(tree(), readPath('error.txt')));
      assert.match(mappingPane().querySelector('.editor-load-error').textContent, /NOT_FOUND/);
      assert.ok(mappingPane().querySelector('.cm-editor') === null, 'failed first read cannot show another file');
      scenarioFileFaults.delete(readPath('error.txt'));
      await click(button(mappingPane(), 'Повторить чтение'));
      assert.equal(editor(mappingPane()).state.doc.toString(), 'recovered text');
      for (const fault of [{ status: 403, code: 'ACCESS_DENIED' }, { network: true }, { invalidJson: true }]) {
        scenarioFileFaults.set(readPath('error.txt'), fault);
        await reloadScenario();
        assert.ok(mappingPane().querySelector('.editor-load-error'));
        assert.equal(editor(mappingPane()).state.doc.toString(), 'recovered text');
      }
      scenarioFileFaults.delete(readPath('error.txt'));
      scenarioContents[readPath('error.txt')] = '\ufeffновый текст\r\n';
      const gate = deferred();
      scenarioFileGates.set(readPath('error.txt'), gate);
      await reloadScenario();
      assert.equal(editor(mappingPane()).state.readOnly, true);
      assert.equal(editor(mappingPane()).state.doc.toString(), 'recovered text');
      assert.equal(mappingPane().querySelector('[aria-label="Перечитать файл"]').disabled, true);
      await act(async () => { gate.resolve(); await settle(); });
      scenarioFileGates.delete(readPath('error.txt'));
      assert.equal(editor(mappingPane()).state.doc.toString(), 'новый текст\n');
      assert.equal(editor(mappingPane()).state.readOnly, false);
      assert.ok(mappingPane().querySelector('.editor-load-error') === null);
    });
    await t.test('switching scenario files aborts the pending read and ignores late success and error results', async () => {
      const entry = scenarioEntries.find((item) => item.name === readRoot);
      entry.children.push(entryFile('slow.txt'), entryFile('slow-error.txt'));
      await click(tree().querySelector('.tree-refresh-button'));
      for (const name of ['slow.txt', 'slow-error.txt']) {
        const gate = deferred();
        scenarioFileGates.set(readPath(name), gate);
        if (name.includes('error')) scenarioFileFaults.set(readPath(name), { status: 500, code: 'IO_ERROR' });
        await openNode(node(tree(), readPath(name)));
        assert.match(mappingPane().querySelector('.empty-editor').textContent, /Загрузка файла/);
        assert.ok(mappingPane().querySelector('.cm-editor') === null);
        await openNode(node(tree(), readPath(name)));
        assert.equal(scenarioReadCalls(name).length, 1, 'same pending selection does not duplicate GET');
        await openNode(node(tree(), readPath('data.json')));
        assert.equal(scenarioReadCalls(name).at(-1).options.signal.aborted, true);
        const view = editor(mappingPane());
        await act(async () => { gate.resolve(); await settle(); });
        scenarioFileGates.delete(readPath(name));
        scenarioFileFaults.delete(readPath(name));
        assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/' + readPath('data.json'));
        assert.ok(editor(mappingPane()) === view, 'late request cannot replace the selected editor');
        assert.ok(mappingPane().querySelector('.editor-load-error') === null);
      }
    });
    await t.test('successful scenario tree refresh aborts a removed pending file and evicts cached files absent from the snapshot', async () => {
      const entry = scenarioEntries.find((item) => item.name === readRoot);
      entry.children.push(entryFile('removed.txt'));
      scenarioContents[readPath('removed.txt')] = 'late deleted bytes';
      await click(tree().querySelector('.tree-refresh-button'));
      const gate = deferred();
      scenarioFileGates.set(readPath('removed.txt'), gate);
      await openNode(node(tree(), readPath('removed.txt')));
      entry.children = entry.children.filter((item) => item.name !== 'removed.txt');
      await click(tree().querySelector('.tree-refresh-button'));
      assert.equal(scenarioReadCalls('removed.txt').at(-1).options.signal.aborted, true);
      assert.equal(mappingPane().querySelector('.editor-path').title, '');
      await act(async () => { gate.resolve(); await settle(); });
      scenarioFileGates.delete(readPath('removed.txt'));
      assert.ok(mappingPane().querySelector('.cm-editor') === null);
      entry.children.push(entryFile('removed.txt'));
      scenarioContents[readPath('removed.txt')] = 'fresh recreated bytes';
      await click(tree().querySelector('.tree-refresh-button'));
      await openNode(node(tree(), readPath('removed.txt')));
      assert.equal(editor(mappingPane()).state.doc.toString(), 'fresh recreated bytes');
      entry.children = entry.children.filter((item) => item.name !== 'removed.txt');
      await click(tree().querySelector('.tree-refresh-button'));
      entry.children.push(entryFile('removed.txt'));
      scenarioContents[readPath('removed.txt')] = 'second recreation';
      await click(tree().querySelector('.tree-refresh-button'));
      await openNode(node(tree(), readPath('removed.txt')));
      assert.equal(editor(mappingPane()).state.doc.toString(), 'second recreation');
      assert.equal(scenarioReadCalls('removed.txt').length, 3);
    });
    await t.test('scenario PATCH preserves cached documents and selected state after GET without another file read', async () => {
      await openNode(node(tree(), readPath('removed.txt')));
      const content = editor(mappingPane()).state.doc.toString();
      const reads = scenarioFileCalls.length;
      await renameUI(tree(), readPath('removed.txt'), 'renamed.txt');
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/' + readPath('renamed.txt'));
      assert.equal(editor(mappingPane()).state.doc.toString(), content);
      await renameUI(tree(), readRoot, 'ui-read-moved');
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/ui-read-moved/renamed.txt');
      assert.equal(editor(mappingPane()).state.doc.toString(), content);
      assert.equal(scenarioFileCalls.length, reads);
      await browse(tree(), 'ui-read-moved');
    });
    await t.test('external scenario rename detected by tree GET clears old content and loads the new file only when selected', async () => {
      const entry = scenarioEntries.find((item) => item.name === 'ui-read-moved');
      entry.children.find((item) => item.name === 'renamed.txt').name = 'external.txt';
      scenarioContents['ui-read-moved/external.txt'] = 'external rename bytes';
      const reads = scenarioFileCalls.length;
      await click(tree().querySelector('.tree-refresh-button'));
      assert.equal(mappingPane().querySelector('.editor-path').title, '');
      assert.ok(mappingPane().querySelector('.cm-editor') === null);
      assert.equal(scenarioFileCalls.length, reads);
      await openNode(node(tree(), 'ui-read-moved/external.txt'));
      assert.equal(editor(mappingPane()).state.doc.toString(), 'external rename bytes');
      const cachedView = editor(mappingPane());
      scenarioFault = { network: true };
      await click(tree().querySelector('.tree-refresh-button'));
      assert.ok(editor(mappingPane()) === cachedView, 'failed metadata refresh retains the known document');
      scenarioFault = null;
      await click(tree().querySelector('.tree-load-state button'));
    });
    await t.test('scenario content reads, retries and switching preserve response EditorView, draft, native history and selection', async () => {
      await browse(responseTree(), 'crud-folder-extra');
      await openNode(node(responseTree(), 'crud-folder-extra/neighbor.txt'));
      await edit(responsePane(), 'independent first');
      await edit(responsePane(), 'independent second');
      await click(historyButton(responsePane(), 'Undo'));
      await act(async () => { editor(responsePane()).dispatch({ selection: { anchor: 1, head: 5 } }); await settle(); });
      const bottom = editor(responsePane());
      const state = bottom.state;
      const responses = apiCalls.length;
      const beforeJournal = httpJournal().outerHTML;
      const gate = deferred();
      scenarioFileGates.set('ui-read-moved/external.txt', gate);
      await reloadScenario();
      assert.equal(editor(responsePane()).state.readOnly, false);
      assert.ok(responsePane().querySelector('.save-button.is-dirty'));
      await act(async () => { gate.resolve(); await settle(); });
      scenarioFileGates.delete('ui-read-moved/external.txt');
      await openNode(node(tree(), 'ui-read-moved/data.json'));
      await openNode(node(tree(), 'ui-read-moved/external.txt'));
      assert.ok(editor(responsePane()) === bottom, 'upper editor requests preserve response EditorView');
      assertEditingState(bottom.state, state);
      assert.equal(apiCalls.length, responses);
      assert.equal(httpJournal().outerHTML, beforeJournal);
      await click(historyButton(responsePane(), 'Redo'));
      assert.equal(editor(responsePane()).state.doc.toString(), 'independent second');
      await keypress(responsePane(), 's');
      assert.equal(apiCalls.at(-1).kind, 'save');
      assert.equal(apiCalls.at(-1).path, 'crud-folder-extra/neighbor.txt');
      await browse(responseTree(), '');
      assert.ok(scenarioFileCalls.every(({ options }) => options.method === 'GET'));
      assert.ok(scenarioCalls.every(({ options }) => ['GET', 'POST', 'PATCH', 'DELETE'].includes(options.method)));
    });

    const saveRoot = 'ui-save';
    const savePath = (name) => saveRoot + '/' + name;
    const putsFor = (name) => scenarioPutCalls.filter(({ path }) => path === savePath(name));
    const saveTop = () => click(button(mappingPane(), 'Сохранить'));
    const assertHistory = (state) => {
      const actual = editor(mappingPane()).state;
      assert.equal(undoDepth(actual), undoDepth(state));
      assert.equal(redoDepth(actual), redoDepth(state));
      assert.deepEqual(actual.selection.toJSON(), state.selection.toJSON());
      assert.equal(actual.doc.toString(), state.doc.toString());
    };
    await t.test('scenario files of all extensions and empty files edit and save literal text without reloading the tree', async () => {
      await deleteFixture(saveRoot, [entryFile('data.json'), entryFile('body.xml'), entryFile('note.txt'), entryFile('empty.json'),
        entryFile('any.config'), entryDir('folder', [entryFile('a.json'), entryFile('b.txt')]),
        entryDir('folder-extra', [entryFile('neighbor.txt')]), entryFile('external.txt')]);
      const gets = scenarioGets().length;
      for (const [name, text] of [['data.json', '{invalid JSON'], ['body.xml', '<unclosed'], ['note.txt', 'Привет 世界 🚀'],
        ['empty.json', 'first nonempty'], ['any.config', 'arbitrary text']]) {
        await openNode(node(tree(), savePath(name)));
        assert.equal(editor(mappingPane()).state.readOnly, false);
        await edit(mappingPane(), text);
        if (name === 'data.json' || name === 'body.xml') {
          assert.ok((await lint(mappingPane())).length > 0, 'invalid JSON/XML is marked but remains saveable');
        }
        assert.ok(mappingPane().querySelector('.save-button.is-dirty'));
        assert.equal(button(mappingPane(), 'Сохранить').disabled, false);
        await saveTop();
        assert.equal(putsFor(name).at(-1).content, text);
        assert.equal(scenarioContents[savePath(name)], text);
        assert.ok(mappingPane().querySelector('.save-button.is-dirty') === null);
      }
      await openNode(node(tree(), savePath('empty.json')));
      await edit(mappingPane(), '');
      await keypress(mappingPane(), 's');
      assert.equal(putsFor('empty.json').at(-1).content, '');
      assert.equal(editor(mappingPane()).state.doc.toString(), '');
      assert.equal(scenarioGets().length, gets, 'PUT does not load tree metadata');
      const puts = scenarioPutCalls.length;
      await keypress(mappingPane(), 's');
      assert.equal(scenarioPutCalls.length, puts, 'clean document is not saved again');
      assert.equal(document.querySelector('.lifecycle-progress'), null, 'quick saves do not leave a spinner');
      const refresh = tree().querySelector('.tree-refresh-button');
      const icon = refresh.querySelector('svg');
      await click(refresh);
      assert.equal(scenarioGets().length, gets + 1, 'tree refresh after saving still reads the server');
      assert.equal(editor(mappingPane()).state.doc.toString(), '');
      assert.equal(refresh.querySelector('svg'), icon);
      assert.equal(refresh.classList.contains('is-loading'), false);
      assert.equal(refresh.disabled, false);
    });
    await t.test('saving a file without an opened scenario keeps the disabled switch dim before, during and after PUT', async () => {
      const path = savePath('data.json');
      const content = 'saved without an opened scenario';
      await openNode(node(tree(), path));
      await edit(mappingPane(), content);
      await openNode(node(tree(), saveRoot));
      const bar = document.querySelector('.scenario-status');
      const track = scenarioSwitch().nextElementSibling;
      const opacity = window.getComputedStyle(track).opacity;
      const assertInactiveSwitch = () => {
        assert.equal(openedRow().querySelector('.scenario-path').textContent, 'Сценарий не выбран');
        assert.equal(scenarioSwitch().disabled, true);
        assert.equal(scenarioSwitch().checked, false);
        assert.equal(scenarioSwitch().nextElementSibling, track);
        assert.equal(window.getComputedStyle(track).opacity, opacity);
      };
      assert.notEqual(opacity, '1');
      assert.equal(bar.getAttribute('data-busy'), 'false');
      assertInactiveSwitch();
      const gate = deferred(); scenarioPutGates.set(path, gate);
      const puts = putsFor('data.json').length;
      try {
        await saveTop();
        assert.equal(putsFor('data.json').length, puts + 1);
        assert.equal(bar.getAttribute('data-busy'), 'true');
        assertInactiveSwitch();
      } finally {
        await act(async () => { gate.resolve(); await settle(); });
        scenarioPutGates.delete(path);
      }
      assert.equal(scenarioContents[path], content);
      assert.equal(bar.getAttribute('data-busy'), 'false');
      assertInactiveSwitch();
    });
    await t.test('scenario drafts, native undo redo, cursor and selection survive switching and saving', async () => {
      await openNode(node(tree(), savePath('data.json')));
      await edit(mappingPane(), 'first draft');
      await edit(mappingPane(), 'second draft');
      await click(historyButton(mappingPane(), 'Undo'));
      await act(async () => { editor(mappingPane()).dispatch({ selection: { anchor: 1, head: 5 } }); await settle(); });
      const state = editor(mappingPane()).state;
      const reads = scenarioFileCalls.length;
      await openNode(node(tree(), savePath('body.xml')));
      await edit(mappingPane(), '<draft/>');
      await openNode(node(tree(), savePath('data.json')));
      assertHistory(state);
      assert.equal(scenarioFileCalls.length, reads);
      assert.ok(mappingPane().querySelector('.save-button.is-dirty'));
      await keypress(mappingPane(), 's');
      assertHistory(state);
      await click(historyButton(mappingPane(), 'Redo'));
      assert.equal(editor(mappingPane()).state.doc.toString(), 'second draft');
      assert.ok(mappingPane().querySelector('.save-button.is-dirty'));
      await saveTop();
    });
    await t.test('scenario PUT saves its snapshot once while newer edits and another selected document remain independent', async () => {
      await edit(mappingPane(), 'snapshot');
      const gate = deferred();
      scenarioPutGates.set(savePath('data.json'), gate);
      const puts = putsFor('data.json').length;
      await keypress(mappingPane(), 's');
      assert.equal(tree().querySelector('.tree-add-button').disabled, true);
      assert.equal(node(tree(), savePath('data.json')).querySelector('.node-menu-button').disabled, true);
      await edit(mappingPane(), 'newer draft during PUT');
      await keypress(mappingPane(), 's');
      await keypress(mappingPane(), 's');
      assert.equal(putsFor('data.json').length, puts + 1);
      assert.equal(button(mappingPane(), 'Сохранить').disabled, true);
      assert.equal(mappingPane().querySelector('[aria-label="Перечитать файл"]').disabled, true);
      await openNode(node(tree(), savePath('note.txt')));
      await edit(mappingPane(), 'other document');
      await saveTop();
      const other = editor(mappingPane());
      const otherState = other.state;
      await act(async () => { gate.resolve(); await settle(); });
      scenarioPutGates.delete(savePath('data.json'));
      assert.ok(editor(mappingPane()) === other, 'late PUT must not replace selected editor');
      assertEditingState(other.state, otherState);
      assert.equal(scenarioContents[savePath('data.json')], 'snapshot');
      await openNode(node(tree(), savePath('data.json')));
      assert.equal(editor(mappingPane()).state.doc.toString(), 'newer draft during PUT');
      assert.ok(mappingPane().querySelector('.save-button.is-dirty'));
      await saveTop();
      assert.equal(scenarioContents[savePath('data.json')], 'newer draft during PUT');
      assert.equal(tree().querySelector('.tree-add-button').disabled, false);
    });
    await t.test('scenario PUT errors preserve draft, selection and history until an explicit retry succeeds', async () => {
      await edit(mappingPane(), 'draft retained after errors');
      await act(async () => { editor(mappingPane()).dispatch({ selection: { anchor: 1, head: 6 } }); await settle(); });
      const state = editor(mappingPane()).state;
      for (const fault of [{ status: 400, code: 'INVALID_PATH' }, { status: 403, code: 'ACCESS_DENIED' },
        { status: 404, code: 'NOT_FOUND' }, { status: 413, code: 'FILE_TOO_LARGE' },
        { status: 415, code: 'UNSUPPORTED_TEXT' }, { status: 500, code: 'IO_ERROR' }, { network: true }]) {
        scenarioPutFaults.set(savePath('data.json'), fault);
        const puts = scenarioPutCalls.length;
        await saveTop();
        assert.equal(scenarioPutCalls.length, puts + 1);
        assert.ok(mappingPane().querySelector('.editor-save-error'));
        if (fault.code) assert.match(mappingPane().querySelector('.editor-save-error').textContent, new RegExp(fault.code));
        assertHistory(state);
        assert.ok(mappingPane().querySelector('.save-button.is-dirty'));
        assert.equal(button(mappingPane(), 'Сохранить').disabled, false);
      }
      scenarioPutFaults.delete(savePath('data.json'));
      await saveTop();
      assert.ok(mappingPane().querySelector('.editor-save-error') === null);
      assert.ok(mappingPane().querySelector('.save-button.is-dirty') === null);
      assertHistory(state);
    });
    await t.test('scenario reload requires confirmation for dirty text and blocks editing until its fresh GET completes', async () => {
      await edit(mappingPane(), 'unsaved before reload');
      const state = editor(mappingPane()).state;
      const reads = scenarioFileCalls.length;
      allowDelete = false;
      await reloadScenario();
      assert.match(confirmations.at(-1), /Несохранённые изменения будут потеряны/);
      assert.equal(scenarioFileCalls.length, reads);
      assertHistory(state);
      allowDelete = true;
      const gate = deferred();
      scenarioFileGates.set(savePath('data.json'), gate);
      scenarioContents[savePath('data.json')] = 'fresh disk text';
      await reloadScenario();
      assert.equal(editor(mappingPane()).state.readOnly, true);
      await edit(mappingPane(), 'blocked while loading');
      assert.equal(editor(mappingPane()).state.doc.toString(), state.doc.toString());
      await act(async () => { gate.resolve(); await settle(); });
      scenarioFileGates.delete(savePath('data.json'));
      assert.equal(editor(mappingPane()).state.doc.toString(), 'fresh disk text');
      assert.equal(editor(mappingPane()).state.readOnly, false);
      assert.equal(undoDepth(editor(mappingPane()).state), 0);
      assert.equal(redoDepth(editor(mappingPane()).state), 0);
      assert.ok(mappingPane().querySelector('.save-button.is-dirty') === null);
    });
    await t.test('scenario edits and PUT preserve BOM Unicode LF CRLF CR and normalize mixed separators by the response editor rules', async () => {
      const fixture = scenarioEntries.find((entry) => entry.name === saveRoot);
      const cases = [['lf.txt', 'old\n', '\n', false], ['crlf.xml', '<old/>\r\n', '\r\n', false],
        ['cr.txt', 'old\r', '\r', false], ['bom.json', '\ufeff{}\r\n', '\r\n', true],
        ['mixed.txt', 'a\r\nb\nc\r', '\r\n', false]];
      for (const [name, original] of cases) { fixture.children.push(entryFile(name)); scenarioContents[savePath(name)] = original; }
      await click(tree().querySelector('.tree-refresh-button'));
      for (const [name, original, separator, bom] of cases) {
        await openNode(node(tree(), savePath(name)));
        if (name === 'mixed.txt') assert.match(mappingPane().querySelector('.editor-format-warning').textContent, /Смешанные переводы строк/);
        const before = scenarioPutCalls.length;
        await keypress(mappingPane(), 's');
        assert.equal(scenarioPutCalls.length, before);
        assert.equal(scenarioContents[savePath(name)], original);
        await edit(mappingPane(), 'Привет 🚀' + separator + 'next' + separator);
        await saveTop();
        const expected = (bom ? '\ufeff' : '') + 'Привет 🚀' + separator + 'next' + separator;
        assert.equal(putsFor(name).at(-1).content, expected);
        assert.equal(scenarioContents[savePath(name)], expected);
        await reloadScenario();
        assert.equal(editor(mappingPane()).state.doc.toString(), 'Привет 🚀\nnext\n');
      }
    });
    await t.test('scenario file and parent PATCH migrate all cached drafts with native history at slash boundaries', async () => {
      await openNode(node(tree(), savePath('folder/a.json')));
      await edit(mappingPane(), 'first a');
      await edit(mappingPane(), 'second a');
      await click(historyButton(mappingPane(), 'Undo'));
      await act(async () => { editor(mappingPane()).dispatch({ selection: { anchor: 1, head: 5 } }); await settle(); });
      const aState = editor(mappingPane()).state;
      await openNode(node(tree(), savePath('folder/b.txt')));
      await edit(mappingPane(), 'cached b draft');
      const bDepth = undoDepth(editor(mappingPane()).state);
      await openNode(node(tree(), savePath('folder-extra/neighbor.txt')));
      await edit(mappingPane(), 'neighbor draft');
      const neighborDepth = undoDepth(editor(mappingPane()).state);
      await openNode(node(tree(), savePath('folder/a.json')));
      const reads = scenarioFileCalls.length;
      await renameUI(tree(), savePath('folder/a.json'), 'a.txt');
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/' + savePath('folder/a.txt'));
      assertHistory(aState);
      assert.ok(mappingPane().querySelector('.save-button.is-dirty'));
      await renameUI(tree(), savePath('folder'), 'folder-v2');
      assertHistory(aState);
      assert.equal(scenarioFileCalls.length, reads);
      await saveTop();
      assert.equal(scenarioPutCalls.at(-1).path, savePath('folder-v2/a.txt'));
      assert.equal(scenarioPutCalls.at(-1).content, 'first a');
      await click(historyButton(mappingPane(), 'Redo'));
      assert.equal(editor(mappingPane()).state.doc.toString(), 'second a');
      await openNode(node(tree(), savePath('folder-v2/b.txt')));
      assert.equal(editor(mappingPane()).state.doc.toString(), 'cached b draft');
      assert.equal(undoDepth(editor(mappingPane()).state), bDepth);
      await saveTop();
      assert.equal(scenarioPutCalls.at(-1).path, savePath('folder-v2/b.txt'));
      await openNode(node(tree(), savePath('folder-extra/neighbor.txt')));
      assert.equal(editor(mappingPane()).state.doc.toString(), 'neighbor draft');
      assert.equal(undoDepth(editor(mappingPane()).state), neighborDepth);
    });
    await t.test('failed scenario PATCH retains drafts; confirmed PATCH with failed GET migrates only after GET recovery', async () => {
      const path = savePath('folder-v2/a.txt');
      await openNode(node(tree(), path));
      const state = editor(mappingPane()).state;
      scenarioEntries.find((entry) => entry.name === saveRoot).children.push(entryFile('pending-switch.txt'));
      scenarioContents[savePath('pending-switch.txt')] = 'selected during PATCH';
      await click(tree().querySelector('.tree-refresh-button'));
      const patchGate = deferred();
      scenarioPatchGates.set(path, patchGate);
      scenarioPatchFaults.set(path, { status: 409, code: 'ALREADY_EXISTS' });
      await renameUI(tree(), path, 'renamed.txt');
      await openNode(node(tree(), savePath('pending-switch.txt')));
      await act(async () => { patchGate.resolve(); await settle(); });
      scenarioPatchGates.delete(path);
      assert.equal(editor(mappingPane()).state.doc.toString(), 'selected during PATCH');
      await act(async () => { tree().querySelector('[aria-label="Новое имя"]').dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Escape', bubbles: true })); await settle(); });
      await openNode(node(tree(), path));
      assertHistory(state);

      await renameUI(tree(), path, 'renamed.txt');
      assert.match(tree().querySelector('.tree-error').textContent, /ALREADY_EXISTS/);
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/' + path);
      assertHistory(state);
      await act(async () => { tree().querySelector('[aria-label="Новое имя"]').dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Escape', bubbles: true })); await settle(); });
      scenarioPatchFaults.delete(path);
      scenarioFault = { network: true };
      const patches = scenarioPatches().length;
      await renameUI(tree(), path, 'renamed.txt');
      assert.equal(scenarioPatches().length, patches + 1);
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/' + path);
      assertHistory(state);
      assert.equal(editor(mappingPane()).state.readOnly, true);
      const puts = scenarioPutCalls.length;
      await keypress(mappingPane(), 's');
      assert.equal(scenarioPutCalls.length, puts);
      scenarioFault = null;
      await click(tree().querySelector('.tree-load-state button'));
      assert.equal(scenarioPatches().length, patches + 1);
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/' + savePath('folder-v2/renamed.txt'));
      assertHistory(state);
      assert.ok(mappingPane().querySelector('.save-button.is-dirty'));
      await saveTop();
      assert.equal(scenarioPutCalls.at(-1).path, savePath('folder-v2/renamed.txt'));
    });
    await t.test('scenario DELETE warns about dirty files, cancellation preserves drafts, and recreation starts with fresh empty history', async () => {
      await createUI(tree(), saveRoot, 'file', 'delete.txt');
      await edit(mappingPane(), 'first deleted draft');
      await edit(mappingPane(), 'second deleted draft');
      const state = editor(mappingPane()).state;
      const deletes = scenarioDeletes().length;
      allowDelete = false;
      await deleteUI(tree(), savePath('delete.txt'));
      assert.match(confirmations.at(-1), /несохранённые изменения в 1 файлах/);
      assert.equal(scenarioDeletes().length, deletes);
      assertHistory(state);
      allowDelete = true;
      scenarioGate = deferred();
      await deleteUI(tree(), savePath('delete.txt'));
      assert.equal(editor(mappingPane()).state.doc.toString(), state.doc.toString());
      assert.ok(mappingPane().querySelector('.save-button.is-dirty'));
      await act(async () => { scenarioGate.resolve(); await settle(); });
      scenarioGate = null;
      assert.equal(mappingPane().querySelector('.editor-path').title, '');
      await createUI(tree(), saveRoot, 'file', 'delete.txt');
      assert.equal(editor(mappingPane()).state.doc.toString(), '');
      assert.equal(undoDepth(editor(mappingPane()).state), 0);
      assert.equal(redoDepth(editor(mappingPane()).state), 0);
      assert.ok(mappingPane().querySelector('.save-button.is-dirty') === null);
    });
    await t.test('non-atomic scenario DELETE reconciles missing dirty documents and retains surviving drafts and history', async () => {
      const fixture = scenarioEntries.find((entry) => entry.name === saveRoot);
      fixture.children.push(entryDir('partial', [entryFile('gone.txt'), entryFile('stay.txt')]));
      await click(tree().querySelector('.tree-refresh-button'));
      await reveal(tree(), savePath('partial/gone.txt'));
      await openNode(node(tree(), savePath('partial/gone.txt')));
      await edit(mappingPane(), 'gone draft');
      await openNode(node(tree(), savePath('partial/stay.txt')));
      await edit(mappingPane(), 'surviving draft');
      const state = editor(mappingPane()).state;
      allowDelete = false;
      await deleteUI(tree(), savePath('partial'));
      assert.match(confirmations.at(-1), /несохранённые изменения в 2 файлах/);
      assertHistory(state);
      allowDelete = true;
      scenarioDeleteFaults.set(savePath('partial'), { status: 500, code: 'IO_ERROR', mutate: (entry) => entry.children.shift() });
      await deleteUI(tree(), savePath('partial'));
      assert.match(tree().querySelector('.tree-load-state [role="alert"]').textContent, /частично/);
      assertHistory(state);
      assert.ok(mappingPane().querySelector('.save-button.is-dirty'));
      scenarioDeleteFaults.delete(savePath('partial'));
      await createUI(tree(), savePath('partial'), 'file', 'gone.txt');
      assert.equal(editor(mappingPane()).state.doc.toString(), '');
      assert.equal(undoDepth(editor(mappingPane()).state), 0);
      await openNode(node(tree(), savePath('partial/stay.txt')));
      assertHistory(state);
      await reveal(tree(), saveRoot, 'start');
    });
    await t.test('external tree deletion aborts pending scenario PUT and late failure cannot attach to a recreated document', async () => {
      await openNode(node(tree(), savePath('external.txt')));
      await edit(mappingPane(), 'old external draft');
      const gate = deferred();
      scenarioPutGates.set(savePath('external.txt'), gate);
      await saveTop();
      const fixture = scenarioEntries.find((entry) => entry.name === saveRoot);
      fixture.children = fixture.children.filter((entry) => entry.name !== 'external.txt');
      await click(tree().querySelector('.tree-refresh-button'));
      assert.equal(putsFor('external.txt').at(-1).options.signal.aborted, true);
      assert.equal(mappingPane().querySelector('.editor-path').title, '');
      fixture.children.push(entryFile('external.txt'));
      scenarioContents[savePath('external.txt')] = 'fresh external bytes';
      await click(tree().querySelector('.tree-refresh-button'));
      await openNode(node(tree(), savePath('external.txt')));
      scenarioPutFaults.set(savePath('external.txt'), { status: 404, code: 'NOT_FOUND' });
      await act(async () => { gate.resolve(); await settle(); });
      scenarioPutGates.delete(savePath('external.txt'));
      scenarioPutFaults.delete(savePath('external.txt'));
      assert.equal(editor(mappingPane()).state.doc.toString(), 'fresh external bytes');
      assert.equal(undoDepth(editor(mappingPane()).state), 0);
      assert.ok(mappingPane().querySelector('.editor-save-error') === null);
      assert.ok(mappingPane().querySelector('.save-button.is-dirty') === null);
    });
    await t.test('pending scenario PUT blocks its structural operations while response CRUD drafts and history stay independent', async () => {
      await edit(mappingPane(), 'pending independent PUT');
      const gate = deferred();
      scenarioPutGates.set(savePath('external.txt'), gate);
      await saveTop();
      const operations = scenarioCalls.filter(({ options }) => options.method !== 'GET').length;
      assert.equal(tree().querySelector('.tree-add-button').disabled, true);
      await openNode(node(tree(), savePath('external.txt')).querySelector('.node-menu-button'));
      assert.ok(document.querySelector('[role="menu"]') === null);
      assert.equal(scenarioCalls.filter(({ options }) => options.method !== 'GET').length, operations);
      await browse(responseTree(), 'crud-folder-extra');
      await openNode(node(responseTree(), 'crud-folder-extra/neighbor.txt'));
      await edit(responsePane(), 'pending response first');
      await edit(responsePane(), 'pending response second');
      await click(historyButton(responsePane(), 'Undo'));
      await renameUI(responseTree(), 'crud-folder-extra/neighbor.txt', 'neighbor-save.txt');
      const bottom = editor(responsePane());
      const state = bottom.state;
      await act(async () => { gate.resolve(); await settle(); });
      scenarioPutGates.delete(savePath('external.txt'));
      assert.ok(editor(responsePane()) === bottom, 'scenario PUT retains response EditorView');
      assertEditingState(bottom.state, state);
      assert.ok(responsePane().querySelector('.save-button.is-dirty'));
      await click(historyButton(responsePane(), 'Redo'));
      assert.equal(editor(responsePane()).state.doc.toString(), 'pending response second');
      await keypress(responsePane(), 's');
      assert.equal(apiCalls.at(-1).path, 'crud-folder-extra/neighbor-save.txt');
      assert.ok(mappingPane().querySelector('.save-button.is-dirty') === null);
      await browse(responseTree(), '');
    });

    // Identical lifecycle and viewport checks for both roots at a normal panel height.
    await act(async () => {
      mockHeight = 760;
      for (const observer of [...observers]) observer.emit();
      await settle();
    });
    await act(async () => { for (const observer of [...observers]) observer.emit(); await settle(); });
    for (const rootName of ['scenarios', '__files']) {
      const scenarios = rootName === 'scenarios';
      const panel = () => scenarios ? tree() : responseTree();
      const currentEditor = () => scenarios ? mappingPane() : responsePane();
      const otherEditor = () => scenarios ? responsePane() : mappingPane();
      let group = 'unified-' + (scenarios ? 'scenarios' : 'responses');
      let viewport, scroller, otherView, otherState, selectedState;
      const writes = () => scenarios ? scenarioCalls.filter(({ options }) => options.method !== 'GET').length
        : apiCalls.filter(({ kind }) => ['create', 'rename', 'delete'].includes(kind)).length;
      const failTree = (fail) => {
        if (scenarios) scenarioFault = fail ? { network: true } : null;
        else fail ? faults.set('dir:', { network: true }) : faults.delete('dir:');
      };
      const scroll = async (offset) => act(async () => {
        scroller.scrollTop = offset; scroller.dispatchEvent(new window.Event('scroll')); await settle();
      });
      const checkDocument = () => {
        const state = editor(currentEditor()).state;
        assert.equal(state.doc.toString(), selectedState.doc.toString());
        assert.equal(undoDepth(state), undoDepth(selectedState));
        assert.equal(redoDepth(state), redoDepth(selectedState));
        assert.deepEqual(state.selection.toJSON(), selectedState.selection.toJSON());
        assert.ok(currentEditor().querySelector('.save-button.is-dirty'));
        assert.ok(editor(otherEditor()) === otherView, 'other root retains EditorView');
        assertEditingState(otherView.state, otherState);
      };
      await t.test(rootName + ' normal-height creation reveals offscreen files and folders with real virtualization', async () => {
        const makeNode = (name, children, parent = '') => {
          const id = parent ? parent + '/' + name : name;
          return { id, name, ...(children ? { children: children.map(([name, children]) => makeNode(name, children, id)) } : {}) };
        };
        const nodes = [makeNode(group, [
          ['closed', [['selected.txt']]], ['open', [['deep', [['keep.txt']]]]],
          ...Array.from({ length: 55 }, (_, i) => ['file-' + i + '.txt']),
        ]), makeNode('neighbor-' + rootName.replaceAll('_', ''), [['keep.txt']])];
        if (scenarios) scenarioEntries = asScenarioEntries(nodes);
        else apiNodes.splice(0, apiNodes.length, ...nodes);
        const seed = (entries) => entries.forEach((entry) => entry.children ? seed(entry.children) : (scenarios ? scenarioContents : contents)[entry.id] = 'original bytes');
        seed(nodes);
        await browse(panel(), '');
        await click(panel().querySelector('.tree-refresh-button'));
        otherView = editor(otherEditor()); otherState = otherView.state;
        viewport = panel().querySelector('[role="tree"]'); scroller = viewport.firstElementChild;
        await createUI(panel(), group, 'file', 'new-file.txt');
        assert.ok(node(panel(), group + '/new-file.txt')?.classList.contains('selected'));
        assert.ok(scroller.scrollTop > 500, 'new file was beyond the original viewport');
        assert.ok(panel().querySelectorAll('.tree-node').length < 40, 'rows outside the viewport are virtualized');
        await browse(panel(), group);
        await createUI(panel(), group, 'folder', 'new-folder');
        assert.ok(node(panel(), group + '/new-folder')?.classList.contains('selected'));
        assert.ok(scroller.scrollTop > 500, 'new folder is revealed');
        assert.ok(panel().querySelector('[role="tree"]') === viewport);
        assert.ok(editor(otherEditor()) === otherView);
        assertEditingState(otherView.state, otherState);
      });
      await t.test(rootName + ' normal-height restore remaps hidden selection without scrolling or opening closed ancestors', async () => {
        await browse(panel(), '');
        await scroll(0);
        const toggleOpen = async (path) => {
          const button = node(panel(), path).querySelector('.disclosure');
          if (button.getAttribute('aria-label').startsWith('Раскрыть')) await click(button);
        };
        await toggleOpen(group);
        await toggleOpen(group + '/closed');
        await toggleOpen(group + '/open');
        await toggleOpen(group + '/open/deep');
        await openNode(node(panel(), group + '/closed/selected.txt'));
        await edit(currentEditor(), 'first viewport draft');
        await edit(currentEditor(), 'second viewport draft');
        await click(historyButton(currentEditor(), 'Undo'));
        await act(async () => { editor(currentEditor()).dispatch({ selection: { anchor: 1, head: 6 } }); await settle(); });
        selectedState = editor(currentEditor()).state;
        await openNode(node(panel(), group + '/closed').querySelector('.disclosure'));
        await scroll(24);
        await renameUI(panel(), group + '/closed', 'closed-v2');
        assert.equal(scroller.scrollTop, 24);
        assert.equal(node(panel(), group + '/closed-v2').querySelector('.disclosure').getAttribute('aria-label'), 'Раскрыть closed-v2');
        assert.ok(node(panel(), group + '/closed-v2/selected.txt') === null);
        assert.ok(node(panel(), group + '/open/deep/keep.txt'));
        await renameUI(panel(), group, group + '-v2');
        group += '-v2';
        assert.equal(scroller.scrollTop, 24);
        assert.equal(currentEditor().querySelector('.editor-path').title, rootName + '/' + group + '/closed-v2/selected.txt');
        assert.equal(node(panel(), group + '/closed-v2').querySelector('.disclosure').getAttribute('aria-label'), 'Раскрыть closed-v2');
        checkDocument();
        await scroll(480);
        await click(panel().querySelector('.tree-refresh-button'));
        assert.equal(scroller.scrollTop, 480, 'ordinary GET restores viewport while selection is offscreen');
        checkDocument();
        await search(panel(), group);
        await renameUI(panel(), group, 'filtered-moved-' + rootName.replaceAll('_', ''));
        group = 'filtered-moved-' + rootName.replaceAll('_', '');
        assert.equal(panel().querySelector('input[type="search"]'), null);
        assert.equal(panel().querySelector('.tree-search-status'), null);
        checkDocument();
        await browse(panel(), '');
        assert.equal(node(panel(), group + '/closed-v2').querySelector('.disclosure').getAttribute('aria-label'), 'Раскрыть closed-v2');
        await openNode(node(panel(), group + '/closed-v2').querySelector('.disclosure'));
        assert.ok(node(panel(), group + '/closed-v2/selected.txt').classList.contains('selected'));
        assert.equal(scroller.scrollTop, 0, 'revealing a saved selection by disclosure does not scroll');
        assert.ok(panel().querySelector('[role="tree"]') === viewport);
        checkDocument();
      });
      await t.test(rootName + ' normal-height confirmed group DELETE with failed GET retains dirty documents and retries only GET', async () => {
        allowDelete = false;
        const beforeCancel = writes();
        await deleteUI(panel(), group);
        assert.equal(writes(), beforeCancel);
        assert.match(confirmations.at(-1), /несохранённые изменения/);
        checkDocument();
        allowDelete = true;
        failTree(true);
        await deleteUI(panel(), group);
        const count = writes();
        assert.ok(node(panel(), group));
        assert.equal(panel().querySelector('.tree-add-button').disabled, true);
        assert.match(panel().querySelector('.tree-load-state [role="alert"]').textContent, /Удаление.*выполнено на сервере.*только загрузку дерева/);
        checkDocument();
        await click(panel().querySelector('.tree-load-state button'));
        assert.equal(writes(), count);
        failTree(false);
        await click(panel().querySelector('.tree-load-state button'));
        assert.equal(writes(), count);
        assert.ok(node(panel(), group) === null);
        assert.equal(currentEditor().querySelector('.editor-path').title, '');
        assert.ok(panel().querySelector('.tree-node.selected') === null);
        await createUI(panel(), null, 'folder', group);
        await createUI(panel(), group, 'folder', 'closed-v2');
        await createUI(panel(), group + '/closed-v2', 'file', 'selected.txt');
        assert.equal(editor(currentEditor()).state.doc.toString(), '');
        assert.equal(undoDepth(editor(currentEditor()).state), 0);
        assert.equal(redoDepth(editor(currentEditor()).state), 0);
        assert.ok(currentEditor().querySelector('.save-button.is-dirty') === null);
        assert.ok(editor(otherEditor()) === otherView);
        assertEditingState(otherView.state, otherState);
        assert.ok(panel().querySelector('[role="tree"]') === viewport);
      });
      await t.test(rootName + ' keeps the latest neighbor selection during a confirmed PATCH and pending GET', async () => {
        const gate = deferred();
        if (scenarios) scenarioGate = gate;
        else gates.set('dir:', gate);
        const oldGroup = group;
        await renameUI(panel(), group, group + '-again');
        assert.ok(node(panel(), oldGroup));
        assert.equal(panel().querySelector('.tree-add-button').disabled, true);
        const neighbor = 'neighbor-' + rootName.replaceAll('_', '');
        const toggle = node(panel(), neighbor).querySelector('.disclosure');
        if (toggle.getAttribute('aria-label').startsWith('Раскрыть')) await click(toggle);
        await openNode(node(panel(), neighbor + '/keep.txt'));
        assert.equal(currentEditor().querySelector('.editor-path').title, rootName + '/' + neighbor + '/keep.txt');
        await act(async () => { gate.resolve(); await settle(); });
        if (scenarios) scenarioGate = null;
        else gates.delete('dir:');
        group += '-again';
        assert.ok(node(panel(), oldGroup) === null);
        assert.ok(node(panel(), neighbor + '/keep.txt').classList.contains('selected'));
        assert.equal(editor(currentEditor()).state.doc.toString(), 'original bytes');
        assert.equal(panel().querySelector('.tree-add-button').disabled, false);
        assert.ok(editor(otherEditor()) === otherView);
        assertEditingState(otherView.state, otherState);
      });
    }

    const lifecyclePanel = () => document.querySelector('.scenario-status');
    const assertNoCleanupUi = () => assert.doesNotMatch(lifecyclePanel().textContent,
      /cleanupRequired|Повторить очистку|Остановить сценарий/);
    const lifecycleGets = () => lifecycleCalls.filter(({ options }) => options.method === 'GET');
    const lifecycleWrites = () => lifecycleCalls.filter(({ options }) => options.method === 'POST');
    const flowA = 'lifecycle-ui/a';
    const flowB = 'lifecycle-ui/b';
    let lifecycleFile = flowA + '/mappings/stub.json';

    await t.test('startup cleanupRequired does not block files or activation and dirty activation has no prompt or auto-save', async () => {
      lifecycleState = { activeScenario: null, cleanupRequired: true };
      await deleteFixture('lifecycle-ui', [entryScenario('a'), entryScenario('b')]);
      assertNoCleanupUi();
      await createUI(tree(), 'lifecycle-ui', 'file', 'notes.txt');
      await openNode(node(tree(), lifecycleFile));
      await edit(mappingPane(), 'unsaved activation draft');
      const view = editor(mappingPane()); const state = view.state;
      const prompts = confirmations.length; const puts = scenarioPutCalls.length;
      const gate = deferred(); lifecycleGates.set('activate', gate);
      const writes = lifecycleWrites().length;
      await click(scenarioSwitch());
      assert.equal(lifecycleWrites().length, writes + 1);
      assert.equal(scenarioSwitch().checked, false, 'never optimistically activate');
      assert.equal(scenarioSwitch().disabled, true);
      assert.equal(lifecyclePanel().getAttribute('data-busy'), 'true');
      assert.equal(window.getComputedStyle(scenarioSwitch().nextElementSibling).opacity, '1');
      assert.equal(tree().querySelector('.tree-add-button').disabled, true);
      assert.equal(lifecyclePanel().querySelector('.lifecycle-progress'), null);
      const slot = lifecyclePanel().querySelector('.lifecycle-progress-slot');
      assert.ok(slot.previousElementSibling.classList.contains('scenario-row'));
      assert.equal(slot.previousElementSibling.classList.contains('other-active-scenario'), false);
      assert.equal(window.getComputedStyle(slot).flexBasis, '14px');
      assert.equal(window.getComputedStyle(lifecyclePanel()).height, '44px');
      await act(async () => { await new Promise((resolve) => setTimeout(resolve, 280)); });
      assert.equal(lifecyclePanel().querySelector('.lifecycle-progress').parentElement, slot);
      assert.equal(lifecyclePanel().querySelector('.lifecycle-progress').getAttribute('role'), 'status');
      assert.equal(lifecyclePanel().querySelector('.lifecycle-progress').getAttribute('aria-label'), 'Активация сценария…');
      await act(async () => { gate.resolve(); await settle(); }); lifecycleGates.delete('activate');
      assert.equal(lifecyclePanel().querySelector('.lifecycle-progress'), null);
      assert.equal(lifecyclePanel().getAttribute('data-busy'), 'false');
      assert.equal(scenarioSwitch().checked, true);
      assert.equal(lifecycleState.activeScenario, flowA);
      assert.equal(confirmations.length, prompts); assert.equal(scenarioPutCalls.length, puts);
      assert.ok(editor(mappingPane()) === view); assert.equal(view.state.doc.toString(), state.doc.toString());
      assert.equal(undoDepth(view.state), undoDepth(state)); assert.ok(view.state.selection.eq(state.selection));
      assert.ok(mappingPane().querySelector('.save-button.is-dirty'));
    });

    await t.test('switch and stop use the server without changing the selected editor or native undo history', async () => {
      const view = editor(mappingPane()); const state = view.state;
      await openNode(node(tree(), flowB));
      assert.equal(scenarioSwitch().checked, false);
      await click(scenarioSwitch());
      assert.equal(lifecycleState.activeScenario, flowB); assert.equal(scenarioSwitch().checked, true);
      assert.ok(editor(mappingPane()) === view); assert.equal(view.state.doc.toString(), state.doc.toString());
      assert.equal(undoDepth(view.state), undoDepth(state)); assert.ok(view.state.selection.eq(state.selection));
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/' + lifecycleFile);
      await click(scenarioSwitch());
      assert.equal(lifecycleState.activeScenario, null); assert.equal(scenarioSwitch().checked, false);
      assert.equal(view.state.doc.toString(), state.doc.toString());
      assert.equal(undoDepth(view.state), undoDepth(state)); assert.ok(view.state.selection.eq(state.selection));
      await openNode(node(tree(), flowA)); await click(scenarioSwitch());
    });

    await t.test('late GET cannot overwrite a newer activation and file changes cannot overlap lifecycle POST', async () => {
      const oldGet = deferred(); lifecycleGates.set('scenarios', oldGet);
      await click(tree().querySelector('.tree-refresh-button'));
      assert.equal(lifecyclePanel().querySelector('.lifecycle-progress'), null);
      await act(async () => { await new Promise((resolve) => setTimeout(resolve, 280)); });
      assert.equal(lifecyclePanel().querySelector('.lifecycle-progress').getAttribute('aria-label'), 'Загрузка состояния сценария…');
      await openNode(node(tree(), flowB));
      const slot = lifecyclePanel().querySelector('.lifecycle-progress-slot');
      assert.equal(slot.previousElementSibling, lifecyclePanel().querySelector('.other-active-scenario'));
      assert.equal(slot.querySelector('.lifecycle-progress').parentElement, slot);
      const activateGate = deferred(); lifecycleGates.set('activate', activateGate);
      const puts = scenarioPutCalls.length; const writes = scenarioCalls.filter(({ options }) => options.method !== 'GET').length;
      await click(scenarioSwitch());
      await keypress(mappingPane(), 's');
      assert.equal(scenarioPutCalls.length, puts);
      assert.equal(scenarioCalls.filter(({ options }) => options.method !== 'GET').length, writes);
      await act(async () => { activateGate.resolve(); await settle(); }); lifecycleGates.delete('activate');
      assert.equal(scenarioSwitch().checked, true);
      await act(async () => { oldGet.resolve(); await settle(); }); lifecycleGates.delete('scenarios');
      assert.equal(lifecycleState.activeScenario, flowB); assert.equal(scenarioSwitch().checked, true);
      assert.ok(node(tree(), flowB).querySelector('.active-dot'));
    });

    await t.test('preflight activation errors keep the previous server scenario; cleanup failure works without an active scenario', async () => {
      await openNode(node(tree(), flowA));
      lifecycleFaults.set('activate', { status: 422, body: { error: { code: 'INVALID_MAPPING', message: 'bad.json is invalid' } } });
      const gets = lifecycleGets().length;
      const reconcileGate = deferred(); lifecycleGates.set('scenarios', reconcileGate);
      await click(scenarioSwitch());
      assert.equal(lifecycleState.activeScenario, flowB); assert.equal(scenarioSwitch().checked, false);
      assert.match(lifecyclePanel().textContent, /INVALID_MAPPING.*bad.json/);
      assert.equal(lifecycleGets().length, gets + 1);
      const disclosure = lifecyclePanel().querySelector('.lifecycle-error');
      const errorToggle = disclosure.querySelector('summary');
      const message = disclosure.querySelector('.lifecycle-error-message');
      assert.equal(errorToggle.tabIndex, 0);
      assert.equal(errorToggle.getAttribute('aria-label'), 'Показать ошибку управления сценарием');
      assert.equal(errorToggle.getAttribute('aria-controls'), message.id);
      assert.match(disclosure.querySelector('[role="alert"]').textContent, /INVALID_MAPPING.*bad.json/);
      assert.equal(window.getComputedStyle(disclosure.querySelector('.lifecycle-error-text')).textOverflow, 'ellipsis');
      assert.equal(window.getComputedStyle(message).position, 'absolute');
      assert.equal(disclosure.open, false);
      await act(async () => { errorToggle.focus(); await settle(); });
      assert.equal(document.activeElement, errorToggle);
      await click(errorToggle);
      assert.equal(disclosure.open, true);
      assert.equal(message.textContent, errorToggle.title);
      await act(async () => {
        errorToggle.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
        await settle();
      });
      assert.equal(disclosure.open, false);
      assert.equal(document.activeElement, errorToggle);
      assert.equal(lifecycleGets().length, gets + 1, 'opening an error never calls the API');
      const closeError = lifecyclePanel().querySelector('[aria-label="Скрыть ошибку управления сценарием"]');
      assert.equal(closeError.closest('summary, details'), null);
      assert.equal(closeError.tabIndex, 0);
      await click(errorToggle);
      assert.equal(disclosure.open, true);
      await act(async () => { closeError.focus(); await settle(); });
      assert.equal(document.activeElement, closeError);
      const disclosureState = disclosure.open;
      const serverBeforeDismiss = structuredClone(lifecycleState);
      const callsBeforeDismiss = lifecycleCalls.length;
      await click(closeError);
      assert.equal(disclosure.open, disclosureState, 'dismissal does not toggle details');
      assert.equal(lifecyclePanel().querySelector('.lifecycle-error-notice'), null);
      assert.deepEqual(lifecycleState, serverBeforeDismiss);
      assert.equal(lifecycleCalls.length, callsBeforeDismiss);
      assert.equal(scenarioSwitch().checked, false);
      assert.equal(scenarioSwitch().disabled, true, 'hiding the notice does not unblock the pending operation');
      assert.equal(tree().querySelector('.tree-add-button').disabled, true);
      await act(async () => { reconcileGate.resolve(); await settle(); });
      lifecycleGates.delete('scenarios');
      assert.equal(lifecyclePanel().querySelector('.lifecycle-error-notice'), null, 'completion of the same error reconciliation keeps it hidden');
      assert.equal(scenarioSwitch().disabled, false);
      await click(scenarioSwitch());
      assert.match(lifecyclePanel().querySelector('[role="alert"]').textContent, /INVALID_MAPPING.*bad.json/,
        'a new occurrence of the same error is displayed again');
      await click(lifecyclePanel().querySelector('[aria-label="Скрыть ошибку управления сценарием"]'));
      assert.equal(lifecyclePanel().querySelector('.lifecycle-error-notice'), null);
      const longError = 'Reset unavailable: ' + 'long diagnostic detail '.repeat(80);
      lifecycleFaults.set('activate', { status: 500, body: { error: { code: 'CLEANUP_FAILED', message: longError },
        state: { activeScenario: null, cleanupRequired: true } } });
      const knownGets = lifecycleGets().length;
      await click(scenarioSwitch());
      assert.equal(lifecycleGets().length, knownGets, 'use the error state without an unnecessary GET');
      assert.equal(otherActive(), null);
      assert.match(lifecyclePanel().querySelector('[role="alert"]').textContent, /CLEANUP_FAILED.*Reset unavailable/);
      const longDisclosure = lifecyclePanel().querySelector('.lifecycle-error');
      assert.equal(longDisclosure.open, false, 'a new error starts collapsed');
      await click(longDisclosure.querySelector('summary'));
      assert.ok(longDisclosure.querySelector('.lifecycle-error-message').textContent.endsWith(longError));
      assert.equal(window.getComputedStyle(lifecyclePanel()).height, '44px');
      assert.equal(window.getComputedStyle(longDisclosure).minWidth, '28px');
      assert.equal(window.getComputedStyle(openedRow()).flexShrink, '0');
      await click(longDisclosure.querySelector('summary'));
      assertNoCleanupUi();
      const writes = lifecycleWrites().length;
      await createUI(tree(), 'lifecycle-ui', 'file', 'during-cleanup.txt');
      assert.equal(lifecycleState.cleanupRequired, true);
      assert.equal(lifecycleWrites().length, writes, 'file creation must not trigger cleanup');
      assertNoCleanupUi();
      lifecycleFaults.delete('activate');
    });

    await t.test('lost activation response is reconciled by GET, never retried, and GET failure is visibly unknown', async () => {
      await openNode(node(tree(), flowB));
      lifecycleFaults.set('activate', { network: true, commit: true });
      lifecycleFaults.set('scenarios', { network: true });
      const writes = lifecycleWrites().length;
      await click(scenarioSwitch());
      assert.equal(lifecycleState.activeScenario, flowB); assert.equal(lifecycleWrites().length, writes + 1);
      assert.match(lifecyclePanel().textContent, /состояние сценария неизвестно/);
      assert.equal(tree().querySelectorAll('.tree-node .active-dot').length, 0);
      lifecycleFaults.delete('scenarios');
      await click(tree().querySelector('.tree-refresh-button'));
      assert.equal(lifecycleWrites().length, writes + 1); assert.equal(scenarioSwitch().checked, true);
      lifecycleFaults.delete('activate');
    });

    await t.test('tree refresh never guesses activity from existing nodes and manual refresh restores authoritative server state', async () => {
      lifecycleState = { activeScenario: 'server/path-not-in-tree', cleanupRequired: false };
      await click(tree().querySelector('.tree-refresh-button'));
      assert.equal(otherActive().querySelector('.scenario-path').textContent, 'server/path-not-in-tree');
      lifecycleState = { activeScenario: flowA, cleanupRequired: false };
      await click(tree().querySelector('.tree-refresh-button'));
      assert.equal(otherActive().querySelector('.scenario-path').textContent, flowA);
    });

    await t.test('active PUT mappingUpdated=true is successful and saved=true runtime failure preserves newer edits and history', async () => {
      await openNode(node(tree(), lifecycleFile));
      await edit(mappingPane(), 'successful active PUT');
      await keypress(mappingPane(), 's');
      assert.equal(scenarioContents[lifecycleFile], 'successful active PUT');
      assert.equal(mappingPane().querySelector('.save-button.is-dirty'), null); assert.equal(mappingPane().querySelector('.editor-save-error'), null);
      await edit(mappingPane(), 'submitted before runtime failure');
      const gate = deferred(); scenarioPutGates.set(lifecycleFile, gate);
      scenarioPutFaults.set(lifecycleFile, { status: 500, body: { saved: true, path: lifecycleFile,
        state: { activeScenario: null, cleanupRequired: true }, error: { code: 'MAPPING_APPLY_FAILED', message: 'edit failed' } } });
      const puts = scenarioPutCalls.length; const gets = lifecycleGets().length;
      await keypress(mappingPane(), 's');
      assert.equal(scenarioSwitch().disabled, true);
      assert.equal(lifecyclePanel().getAttribute('data-busy'), 'true');
      assert.equal(window.getComputedStyle(scenarioSwitch().nextElementSibling).opacity, '1');
      await edit(mappingPane(), 'newer draft after submitted text');
      const view = editor(mappingPane()); const history = undoDepth(view.state);
      await act(async () => { gate.resolve(); await settle(); }); scenarioPutGates.delete(lifecycleFile);
      assert.equal(scenarioPutCalls.length, puts + 1); assert.equal(lifecycleGets().length, gets);
      assert.equal(scenarioContents[lifecycleFile], 'submitted before runtime failure');
      assert.equal(view.state.doc.toString(), 'newer draft after submitted text'); assert.equal(undoDepth(view.state), history);
      assert.ok(mappingPane().querySelector('.save-button.is-dirty'));
      assert.match(mappingPane().querySelector('.editor-save-error').textContent, /Файл сохранён.*WireMock.*MAPPING_APPLY_FAILED/);
      assert.equal(lifecycleState.cleanupRequired, true);
      assertNoCleanupUi();
      await keypress(mappingPane(), 'z');
      assert.equal(view.state.doc.toString(), 'submitted before runtime failure'); assert.equal(mappingPane().querySelector('.save-button.is-dirty'), null);
      scenarioPutFaults.delete(lifecycleFile);
    });

    await t.test('renamed=true runtime failure uses existing document reconciliation and retry after GET failure never repeats PATCH', async () => {
      await edit(mappingPane(), 'dirty draft across partial rename');
      const state = editor(mappingPane()).state; const history = undoDepth(state);
      const destination = flowA + '/mappings/renamed.json';
      scenarioPatchFaults.set(lifecycleFile, { status: 500, body: { renamed: true, path: destination,
        state: { activeScenario: null, cleanupRequired: false }, error: { code: 'MAPPING_RENAME_APPLY_FAILED', message: 'runtime unavailable' } } });
      scenarioFault = { network: true };
      const patches = scenarioPatches().length;
      await renameUI(tree(), lifecycleFile, 'renamed.json');
      assert.equal(scenarioPatches().length, patches + 1);
      assert.match(tree().querySelector('.tree-load-state [role="alert"]').textContent, /выполнено на сервере.*MAPPING_RENAME_APPLY_FAILED/);
      assert.equal(tree().querySelector('.tree-add-button').disabled, true);
      assert.equal(editor(mappingPane()).state.doc.toString(), 'dirty draft across partial rename');
      scenarioFault = null;
      await click(tree().querySelector('.tree-load-state button'));
      assert.equal(scenarioPatches().length, patches + 1);
      assert.ok(node(tree(), lifecycleFile) === null); assert.ok(node(tree(), destination));
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/' + destination);
      assert.equal(editor(mappingPane()).state.doc.toString(), 'dirty draft across partial rename');
      assert.equal(undoDepth(editor(mappingPane()).state), history);
      scenarioPatchFaults.delete(lifecycleFile); lifecycleFile = destination;
    });

    await t.test('lost PATCH response refreshes observed paths and preserves drafts without automatically retrying the move', async () => {
      const destination = flowA + '/mappings/after-lost-response.json';
      scenarioPatchFaults.set(lifecycleFile, { network: true, commit: true });
      const patches = scenarioPatches().length; const history = undoDepth(editor(mappingPane()).state);
      await renameUI(tree(), lifecycleFile, 'after-lost-response.json');
      assert.equal(scenarioPatches().length, patches + 1); assert.ok(node(tree(), destination));
      assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/' + destination);
      assert.equal(editor(mappingPane()).state.doc.toString(), 'dirty draft across partial rename');
      assert.equal(undoDepth(editor(mappingPane()).state), history);
      await click(tree().querySelector('.tree-refresh-button'));
      assert.equal(scenarioPatches().length, patches + 1);
      scenarioPatchFaults.delete(lifecycleFile); lifecycleFile = destination;
    });

    await t.test('file operation stop failure keeps files and dirty documents without repeating DELETE', async () => {
      allowDelete = true;
      scenarioDeleteFaults.set(flowA, { status: 500, body: { deleted: false, deletionStarted: false, path: flowA,
        state: { activeScenario: null, cleanupRequired: true }, error: { code: 'SCENARIO_DELETE_STOP_FAILED', message: 'Reset offline' } } });
      const deletes = scenarioDeletes().length;
      await deleteUI(tree(), flowA);
      assert.equal(scenarioDeletes().length, deletes + 1); assert.ok(node(tree(), lifecycleFile));
      assert.match(tree().querySelector('.tree-load-state [role="alert"]').textContent, /Удаление файлов не началось/);
      assert.equal(editor(mappingPane()).state.doc.toString(), 'dirty draft across partial rename');
      assert.match(tree().querySelector('.tree-load-state [role="alert"]').textContent, /SCENARIO_DELETE_STOP_FAILED.*Reset offline/);
      assert.equal(lifecycleState.cleanupRequired, true);
      assertNoCleanupUi();
      scenarioDeleteFaults.delete(flowA);
    });

    await t.test('unknown lifecycle state stays visible and manual refresh recovers without a mutation', async () => {
      lifecycleFaults.set('scenarios', { network: true });
      const writes = lifecycleWrites().length;
      await click(tree().querySelector('.tree-refresh-button'));
      assert.match(lifecyclePanel().querySelector('[role="alert"]').textContent, /состояние сценария неизвестно/);
      assertNoCleanupUi();
      assert.equal(lifecycleWrites().length, writes);
      lifecycleFaults.delete('scenarios');
      await click(tree().querySelector('.tree-refresh-button'));
      assert.equal(lifecycleWrites().length, writes);
      assert.equal(lifecycleState.activeScenario, null);
      assert.equal(scenarioSwitch().checked, false);
      assert.equal(otherActive(), null);
      assert.doesNotMatch(lifecyclePanel().textContent, /Активного сценария нет/);
      assert.equal(lifecyclePanel().querySelector('[role="alert"]'), null);
      assertNoCleanupUi();
    });

    await t.test('reload reads the existing active server scenario without reactivation and without opening a file', async () => {
      lifecycleState = { activeScenario: flowB, cleanupRequired: false };
      const writes = lifecycleWrites().length; const gets = lifecycleGets().length;
      await act(async () => { root.render(null); await settle(); });
      await act(async () => { root.render(React.createElement(React.StrictMode, null, React.createElement(App))); await settle(); });
      assert.equal(lifecycleGets().length, gets + 1); assert.equal(lifecycleWrites().length, writes);
      assert.equal(otherActive().querySelector('.scenario-path').textContent, flowB);
      assert.equal(mappingPane().querySelector('.editor-path').title, '');
    });

    const fileTabs = (panel) => [...panel.querySelectorAll('.editor-tabs [role="tab"]')];
    const fileTab = (panel, path) => fileTabs(panel).find((tab) => tab.title === path);
    const closeFileTab = (panel, path) => button(panel, 'Закрыть ' + path);
    const closeAllTabs = async (panel) => {
      allowDelete = true;
      for (const close of [...panel.querySelectorAll('.tab-close')]) await click(close);
    };
    let tabGroup = 'tabs-ui';
    let responseGroup = 'tabs-responses';
    const tabPath = (index) => tabGroup + '/doc-' + index + '.txt';
    const responseTabPath = (index) => responseGroup + '/doc-' + index + '.txt';
    await t.test('single click only selects files and scenarios; double click opens and reuses editor tabs', async () => {
      scenarioEntries.push(entryDir(tabGroup, [entryScenario('flow'), ...Array.from({ length: 12 }, (_, index) => entryFile('doc-' + index + '.txt'))]));
      apiNodes.push({ id: responseGroup, name: responseGroup, children: Array.from({ length: 12 }, (_, index) => ({ id: responseTabPath(index), name: 'doc-' + index + '.txt' })) });
      for (let index = 0; index < 12; index++) {
        scenarioContents[tabPath(index)] = 'scenario ' + index;
        contents[responseTabPath(index)] = 'response ' + index;
      }
      await act(async () => { mockHeight = 2200; for (const observer of [...observers]) observer.emit(); await settle(); });
      await click(tree().querySelector('.tree-refresh-button'));
      await click(responseTree().querySelector('.tree-refresh-button'));
      await browse(tree(), tabGroup);
      await browse(responseTree(), responseGroup);
      const reads = scenarioFileCalls.length;
      await click(node(tree(), tabPath(0)));
      assert.equal(scenarioFileCalls.length, reads);
      assert.equal(fileTabs(mappingPane()).length, 0);
      assert.equal(mappingPane().querySelector('.cm-editor'), null);
      await click(node(tree(), tabGroup + '/flow'));
      assert.equal(openedRow().querySelector('.scenario-path').title, tabGroup + '/flow');
      assert.equal(scenarioSwitch().disabled, false);
      assert.equal(fileTabs(mappingPane()).length, 0);
      await doubleClick(node(tree(), tabPath(0)));
      assert.equal(fileTabs(mappingPane()).length, 1);
      assert.equal(editor(mappingPane()).state.doc.toString(), 'scenario 0');
      const view = editor(mappingPane());
      await click(node(tree(), tabPath(1)));
      assert.equal(editor(mappingPane()), view);
      assert.equal(fileTabs(mappingPane()).length, 1);
      await doubleClick(node(tree(), tabPath(1)));
      assert.equal(fileTabs(mappingPane()).length, 2);
      const loaded = scenarioFileCalls.length;
      await doubleClick(node(tree(), tabPath(0)));
      assert.equal(fileTabs(mappingPane()).length, 2);
      assert.equal(fileTab(mappingPane(), 'scenarios/' + tabPath(0)).getAttribute('aria-selected'), 'true');
      assert.equal(scenarioFileCalls.length, loaded);
      const responseReads = apiCalls.length;
      await click(node(responseTree(), responseTabPath(0)));
      assert.equal(apiCalls.length, responseReads);
      assert.equal(fileTabs(responsePane()).length, 0);
    });
    await t.test('tabs preserve drafts, native undo redo and selection; panes and dirty close decisions are independent', async () => {
      await edit(mappingPane(), 'first tab draft');
      await edit(mappingPane(), 'second tab draft');
      await click(historyButton(mappingPane(), 'Undo'));
      await act(async () => { editor(mappingPane()).dispatch({ selection: { anchor: 1, head: 5 } }); await settle(); });
      const state = editor(mappingPane()).state;
      assert.ok(fileTab(mappingPane(), 'scenarios/' + tabPath(0)).querySelector('.tab-dirty.is-dirty'));
      await click(fileTab(mappingPane(), 'scenarios/' + tabPath(1)));
      await doubleClick(node(responseTree(), responseTabPath(0)));
      const responseView = editor(responsePane()); const responseState = responseView.state;
      await click(fileTab(mappingPane(), 'scenarios/' + tabPath(0)));
      assertHistory(state);
      assert.equal(document.querySelectorAll('.editor-panel .cm-editor').length, 2);
      await click(historyButton(mappingPane(), 'Redo'));
      assert.equal(editor(mappingPane()).state.doc.toString(), 'second tab draft');
      await click(historyButton(mappingPane(), 'Undo'));
      const retained = editor(mappingPane()).state;
      await click(closeFileTab(mappingPane(), 'scenarios/' + tabPath(1)));
      allowDelete = false;
      await click(closeFileTab(mappingPane(), 'scenarios/' + tabPath(0)));
      assert.equal(fileTabs(mappingPane()).length, 1);
      allowDelete = true;
      await click(closeFileTab(mappingPane(), 'scenarios/' + tabPath(0)));
      assert.equal(fileTabs(mappingPane()).length, 0);
      assert.equal(mappingPane().querySelector('.cm-editor'), null);
      assert.match(document.querySelector('.app-footer').textContent, /Несохранённых файлов/);
      await doubleClick(node(tree(), tabPath(0)));
      assertHistory(retained);
      assert.ok(fileTab(mappingPane(), 'scenarios/' + tabPath(0)).querySelector('.tab-dirty.is-dirty'));
      await doubleClick(node(tree(), tabPath(1)));
      await click(closeFileTab(mappingPane(), 'scenarios/' + tabPath(1)));
      assert.equal(fileTab(mappingPane(), 'scenarios/' + tabPath(0)).getAttribute('aria-selected'), 'true');
      assert.equal(editor(responsePane()), responseView);
      assertEditingState(responseView.state, responseState);
    });
    await t.test('each editor independently limits tabs to ten without evicting files and permits existing tabs and freed slots', async () => {
      await closeAllTabs(mappingPane()); await closeAllTabs(responsePane());
      for (let index = 0; index < 10; index++) {
        await doubleClick(node(tree(), tabPath(index)));
        await doubleClick(node(responseTree(), responseTabPath(index)));
      }
      assert.equal(fileTabs(mappingPane()).length, 10);
      assert.equal(fileTabs(responsePane()).length, 10);
      const topPaths = fileTabs(mappingPane()).map((tab) => tab.title);
      const bottomPaths = fileTabs(responsePane()).map((tab) => tab.title);
      await doubleClick(node(tree(), tabPath(10)));
      assert.deepEqual(fileTabs(mappingPane()).map((tab) => tab.title), topPaths);
      assert.match(mappingPane().querySelector('[role="alert"]').textContent, /10 вкладок/);
      assert.equal(fileTab(mappingPane(), 'scenarios/' + tabPath(9)).getAttribute('aria-selected'), 'true');
      await doubleClick(node(responseTree(), responseTabPath(10)));
      assert.deepEqual(fileTabs(responsePane()).map((tab) => tab.title), bottomPaths);
      assert.match(responsePane().querySelector('[role="alert"]').textContent, /10 вкладок/);
      await doubleClick(node(tree(), tabPath(0)));
      assert.equal(fileTabs(mappingPane()).length, 10);
      assert.equal(fileTab(mappingPane(), 'scenarios/' + tabPath(0)).getAttribute('aria-selected'), 'true');
      await click(closeFileTab(mappingPane(), 'scenarios/' + tabPath(0)));
      await doubleClick(node(tree(), tabPath(10)));
      assert.equal(fileTabs(mappingPane()).length, 10);
      assert.equal(fileTab(mappingPane(), 'scenarios/' + tabPath(10)).getAttribute('aria-selected'), 'true');
      assert.deepEqual(fileTabs(responsePane()).map((tab) => tab.title), bottomPaths);
      assert.equal(mappingPane().querySelector('[role="alert"]'), null);
      await closeAllTabs(mappingPane()); await closeAllTabs(responsePane());
    });
    await t.test('renaming groups remaps all open tabs and dirty history; deletion selects a surviving tab in the same pane', async () => {
      await doubleClick(node(tree(), tabPath(1)));
      await edit(mappingPane(), 'dirty renamed tab');
      const state = editor(mappingPane()).state;
      await doubleClick(node(tree(), tabPath(2)));
      await doubleClick(node(responseTree(), responseTabPath(1)));
      const bottom = editor(responsePane()); const bottomState = bottom.state;
      await renameUI(tree(), tabGroup, tabGroup + '-renamed');
      tabGroup += '-renamed';
      assert.deepEqual(fileTabs(mappingPane()).map((tab) => tab.title), ['scenarios/' + tabPath(1), 'scenarios/' + tabPath(2)]);
      assert.equal(fileTab(mappingPane(), 'scenarios/' + tabPath(2)).getAttribute('aria-selected'), 'true');
      await click(fileTab(mappingPane(), 'scenarios/' + tabPath(1)));
      assertHistory(state);
      await deleteUI(tree(), tabPath(1));
      assert.equal(fileTabs(mappingPane()).length, 1);
      assert.equal(fileTab(mappingPane(), 'scenarios/' + tabPath(2)).getAttribute('aria-selected'), 'true');
      assert.equal(editor(responsePane()), bottom);
      assertEditingState(bottom.state, bottomState);
      await doubleClick(node(responseTree(), responseTabPath(2)));
      await edit(responsePane(), 'dirty response tab');
      const responseHistory = editor(responsePane()).state;
      await renameUI(responseTree(), responseGroup, responseGroup + '-renamed');
      responseGroup += '-renamed';
      assert.deepEqual(fileTabs(responsePane()).map((tab) => tab.title), ['__files/' + responseTabPath(1), '__files/' + responseTabPath(2)]);
      assert.equal(editor(responsePane()).state.doc.toString(), responseHistory.doc.toString());
      assert.equal(undoDepth(editor(responsePane()).state), undoDepth(responseHistory));
      await deleteUI(responseTree(), responseGroup);
      assert.equal(fileTabs(responsePane()).length, 0);
      assert.equal(responsePane().querySelector('.cm-editor'), null);
      assert.equal(fileTabs(mappingPane()).length, 1);
    });
    await t.test('closing a loading tab aborts it and late responses cannot replace the selected document or reopen a tab', async () => {
      const slow = tabPath(11); const gate = deferred(); scenarioFileGates.set(slow, gate);
      try {
        await doubleClick(node(tree(), slow));
        const request = scenarioFileCalls.at(-1);
        assert.equal(request.path, slow);
        await click(closeFileTab(mappingPane(), 'scenarios/' + slow));
        assert.equal(request.options.signal.aborted, true);
        await doubleClick(node(tree(), tabPath(4)));
        const view = editor(mappingPane()); const state = view.state;
        await act(async () => { gate.resolve(); await settle(); });
        assert.equal(fileTab(mappingPane(), 'scenarios/' + slow), undefined);
        assert.equal(editor(mappingPane()), view); assertEditingState(view.state, state);
      } finally { gate.resolve(); scenarioFileGates.delete(slow); }
      apiNodes.push({ id: 'tabs-late-response.txt', name: 'tabs-late-response.txt' });
      contents['tabs-late-response.txt'] = 'late response';
      await browse(responseTree(), '');
      await click(responseTree().querySelector('.tree-refresh-button'));
      await browse(responseTree(), 'tabs-late-response');
      const responseGate = deferred(); gates.set('file:tabs-late-response.txt', responseGate);
      try {
        await doubleClick(node(responseTree(), 'tabs-late-response.txt'));
        const request = apiCalls.at(-1);
        await click(closeFileTab(responsePane(), '__files/tabs-late-response.txt'));
        assert.equal(request.signal.aborted, true);
        await act(async () => { responseGate.resolve(); await settle(); });
        assert.equal(fileTabs(responsePane()).length, 0);
        assert.equal(responsePane().querySelector('.cm-editor'), null);
      } finally { responseGate.resolve(); gates.delete('file:tabs-late-response.txt'); }
    });
    await t.test('opening a journal mapping selects or creates its scenario tab without duplicate tabs', async () => {
      journalMappingPath = tabPath(0);
      try {
        await click(requestRow(0));
        await click(detailTab('mapping'));
        const source = button(details(), 'Открыть исходный файл');
        assert.ok(source);
        await click(source);
        assert.equal(fileTab(mappingPane(), 'scenarios/' + journalMappingPath).getAttribute('aria-selected'), 'true');
        const count = fileTabs(mappingPane()).length;
        await click(source);
        assert.equal(fileTabs(mappingPane()).length, count);
        assert.equal(editor(mappingPane()).state.doc.toString(), 'first tab draft');
        assert.ok(node(tree(), journalMappingPath).classList.contains('selected'));
      } finally { journalMappingPath = null; }
    });


    const globalRefreshPaths = ['/__zeta/api/files/scenarios', '/__zeta/api/files/responses', '/__zeta/api/scenarios', '/__zeta/api/requests'];
    const globalFetch = globalThis.fetch;
    const globalCalls = [];
    const globalGates = new Map();
    const globalFailures = new Set();
    let globalJournalUrl = null;
    const globalScenarioPath = 'refresh-scenario/mappings/rule.json';
    const globalResponsePath = 'refresh-responses/body.txt';
    const globalButton = () => document.querySelector('[aria-label="Обновить данные"]');
    const refreshGeometry = () => {
      const style = window.getComputedStyle(globalButton());
      const icon = window.getComputedStyle(globalButton().querySelector('svg'));
      return [style.width, style.height, style.minHeight, style.flex, style.marginRight, icon.width, icon.height,
        window.getComputedStyle(document.querySelector('.app-bar')).height];
    };
    globalThis.fetch = async (url, options) => {
      const path = new URL(url, 'http://localhost').pathname;
      globalCalls.push({ path, url, method: options.method });
      if (globalGates.has(path)) await globalGates.get(path).promise;
      if (globalFailures.has(path)) return { ok: false, status: 503,
        json: async () => ({ error: { code: 'UNAVAILABLE', message: 'Global refresh failure' } }) };
      if (path === '/__zeta/api/requests' && options.method === 'DELETE') return { ok: true, status: 204 };
      const result = await globalFetch(url, options);
      if (path !== '/__zeta/api/requests' || !globalJournalUrl) return result;
      return { ...result, json: async () => {
        const body = await result.json();
        return { ...body, requests: body.requests.map((row, index) => index ? row : { ...row, url: globalJournalUrl }) };
      } };
    };
    const freshRefreshApp = async () => {
      await act(async () => { root.render(null); await settle(); });
      globalGates.clear(); globalFailures.clear(); globalJournalUrl = null;
      scenarioFault = null; scenarioGate = null; rootUnavailable = false; gates.clear();
      lifecycleFaults.clear(); lifecycleGates.clear();
      lifecycleState = { activeScenario: null, cleanupRequired: false };
      scenarioEntries = [{ name: 'refresh-scenario', type: 'directory', isScenario: true, children: [
        { name: 'mappings', type: 'directory', isScenario: false, children: [{ name: 'rule.json', type: 'file' }] },
      ] }];
      apiNodes.splice(0, apiNodes.length, { id: 'refresh-responses', name: 'refresh-responses', children: [
        { id: globalResponsePath, name: 'body.txt' },
      ] });
      scenarioContents[globalScenarioPath] = '{"response":{"status":200}}';
      contents[globalResponsePath] = 'response before refresh';
      await act(async () => { root.render(React.createElement(React.StrictMode, null, React.createElement(App))); await settle(); });
      assert.equal(globalButton().disabled, false);
      globalCalls.length = 0;
    };
    const openRefreshEditors = async () => {
      await expandScenarios();
      await click(node(responseTree(), 'refresh-responses').querySelector('.disclosure'));
      await openNode(node(tree(), globalScenarioPath));
      await openNode(node(responseTree(), globalResponsePath));
    };
    try {
      await t.test('global refresh issues one GET per resource, waits for the journal and preserves tree expansion and fixed toolbar geometry', async () => {
        await freshRefreshApp();
        await expandScenarios();
        await click(node(responseTree(), 'refresh-responses').querySelector('.disclosure'));
        const refresh = globalButton(), icon = refresh.querySelector('svg');
        const geometry = refreshGeometry();
        assert.equal(refresh.title, 'Обновить данные');
        assert.equal(refresh.parentElement.firstElementChild, refresh);
        assert.ok(refresh.nextElementSibling.classList.contains('scenario-row'));
        assert.ok(refresh.compareDocumentPosition(document.querySelector('.scenario-folder')) & window.Node.DOCUMENT_POSITION_FOLLOWING);
        assert.equal(geometry[0], '28px'); assert.equal(geometry[1], '28px');
        const folders = [[tree, 'refresh-scenario'], [tree, 'refresh-scenario/mappings'], [responseTree, 'refresh-responses']];
        const folderStates = () => folders.map(([panel, path]) => node(panel(), path).querySelector('.disclosure').getAttribute('aria-label'));
        const snapshots = folderStates();
        for (const path of globalRefreshPaths) globalGates.set(path, deferred());
        scenarioEntries.push({ name: 'added-by-agent', type: 'directory', isScenario: true, children: [] });
        apiNodes[0].children.push({ id: 'refresh-responses/added.txt', name: 'added.txt' });
        lifecycleState = { activeScenario: 'added-by-agent', cleanupRequired: false };
        globalJournalUrl = '/updated-by-agent';
        try {
          await act(async () => { refresh.click(); refresh.click(); await settle(); });
          assert.deepEqual(globalCalls.map(call => call.path).sort(), [...globalRefreshPaths].sort());
          assert.ok(globalCalls.every(call => call.method === 'GET'));
          assert.equal(refresh.disabled, true); assert.equal(refresh.getAttribute('aria-busy'), 'true');
          assert.equal(refresh.querySelector('svg'), icon); assert.deepEqual(refreshGeometry(), geometry);
          assert.equal(tree().querySelector('.tree-refresh-button').disabled, true);
          assert.equal(responseTree().querySelector('.tree-refresh-button').disabled, true);
          assert.equal(document.querySelector('[aria-label="Обновить журнал"]').disabled, true);
          await click(tree().querySelector('.tree-refresh-button'));
          await click(document.querySelector('[aria-label="Обновить журнал"]'));
          assert.equal(globalCalls.length, 4);
          await act(async () => { for (const path of globalRefreshPaths.slice(0, 3)) globalGates.get(path).resolve(); await settle(); });
          assert.ok(node(tree(), 'added-by-agent'));
          assert.ok(node(responseTree(), 'refresh-responses/added.txt'));
          assert.ok(document.querySelector('.other-active-scenario').textContent.includes('added-by-agent'));
          assert.equal(refresh.disabled, true, 'a slow journal keeps the common update in flight');
          assert.deepEqual(refreshGeometry(), geometry);
          await act(async () => { globalGates.get('/__zeta/api/requests').resolve(); await settle(); });
          assert.equal(refresh.disabled, false); assert.equal(refresh.getAttribute('aria-busy'), 'false');
          assert.match(document.querySelector('.http-journal').textContent, /updated-by-agent/);
          assert.deepEqual(folderStates(), snapshots);
          assert.equal(globalButton(), refresh); assert.equal(refresh.querySelector('svg'), icon);
          assert.deepEqual(refreshGeometry(), geometry); assert.equal(globalCalls.length, 4);
        } finally { for (const gate of globalGates.values()) gate.resolve(); globalGates.clear(); }
      });
      await t.test('global refresh preserves deleted or externally renamed dirty documents and native editing state without content reads or writes', async () => {
        await freshRefreshApp(); await openRefreshEditors();
        await edit(mappingPane(), '{"draft":"scenario"}'); await edit(responsePane(), 'response draft');
        const scenarioView = editor(mappingPane()), responseView = editor(responsePane());
        const gate = deferred(); globalGates.set('/__zeta/api/files/scenarios', gate);
        scenarioEntries[0].children[0].children = [{ name: 'renamed.json', type: 'file' }];
        apiNodes[0].children = [{ id: 'refresh-responses/renamed.txt', name: 'renamed.txt' }];
        delete scenarioContents[globalScenarioPath]; delete contents[globalResponsePath];
        globalCalls.length = 0;
        const originalConfirm = window.confirm;
        let confirmations = 0; window.confirm = () => { confirmations++; return false; };
        try {
          await click(globalButton());
          await edit(mappingPane(), '{"draft":"edited while refreshing"}');
          const scenarioState = scenarioView.state, responseState = responseView.state;
          await act(async () => { gate.resolve(); await settle(); });
          assert.equal(editor(mappingPane()), scenarioView); assertEditingState(scenarioView.state, scenarioState);
          assert.equal(editor(responsePane()), responseView); assertEditingState(responseView.state, responseState);
          assert.equal(mappingPane().querySelector('.editor-path').title, 'scenarios/' + globalScenarioPath);
          assert.equal(responsePane().querySelector('.editor-path').title, '__files/' + globalResponsePath);
          assert.ok(mappingPane().querySelector('.save-button.is-dirty')); assert.ok(responsePane().querySelector('.save-button.is-dirty'));
          assert.equal(node(tree(), globalScenarioPath), null); assert.equal(node(responseTree(), globalResponsePath), null);
          assert.ok(node(tree(), 'refresh-scenario/mappings/renamed.json'));
          assert.ok(node(responseTree(), 'refresh-responses/renamed.txt'));
          assert.equal(confirmations, 0);
          assert.deepEqual(globalCalls.map(call => call.path).sort(), [...globalRefreshPaths].sort());
          assert.ok(globalCalls.every(call => call.method === 'GET'));
          assert.equal(globalButton().disabled, false);
        } finally { window.confirm = originalConfirm; gate.resolve(); globalGates.clear(); }
      });
      await t.test('global refresh handles partial errors independently, refreshes files only for successful trees and retains local refresh behaviour', async () => {
        await freshRefreshApp(); await openRefreshEditors();
        const scenarioView = editor(mappingPane()), responseView = editor(responsePane());
        const scenarioState = scenarioView.state;
        const geometry = refreshGeometry();
        scenarioContents[globalScenarioPath] = '{"response":{"status":201}}'; contents[globalResponsePath] = 'changed outside editor';
        apiNodes[0].children.push({ id: 'refresh-responses/new.txt', name: 'new.txt' });
        lifecycleState = { activeScenario: 'server/active', cleanupRequired: false };
        globalFailures.add('/__zeta/api/files/scenarios'); globalFailures.add('/__zeta/api/requests');
        globalCalls.length = 0;
        await click(globalButton());
        assert.match(tree().querySelector('[role="alert"]').textContent, /Global refresh failure/);
        assert.match(document.querySelector('.journal-message[role="alert"]').textContent, /Global refresh failure/);
        assert.ok(node(tree(), globalScenarioPath), 'failed tree read keeps its previous snapshot');
        assert.ok(node(responseTree(), 'refresh-responses/new.txt'));
        assert.match(document.querySelector('.other-active-scenario').textContent, /server\/active/);
        assert.equal(editor(mappingPane()), scenarioView); assertEditingState(scenarioView.state, scenarioState);
        assert.notEqual(editor(responsePane()), responseView);
        assert.equal(editor(responsePane()).state.doc.toString(), contents[globalResponsePath]);
        assert.deepEqual(refreshGeometry(), geometry); assert.equal(globalButton().disabled, false);
        assert.deepEqual(globalCalls.map(call => call.path).sort(), [...globalRefreshPaths, '/__zeta/api/files/responses/content'].sort());
        globalFailures.clear(); globalCalls.length = 0;
        await click(tree().querySelector('.tree-refresh-button'));
        assert.deepEqual(globalCalls.map(call => call.path).sort(), [globalRefreshPaths[0], globalRefreshPaths[2]].sort());
        globalCalls.length = 0; await click(responseTree().querySelector('.tree-refresh-button'));
        assert.deepEqual(globalCalls.map(call => call.path), [globalRefreshPaths[1]]);
        globalCalls.length = 0; await click(document.querySelector('[aria-label="Обновить журнал"]'));
        assert.deepEqual(globalCalls.map(call => call.path), [globalRefreshPaths[3]]);
      });
      await t.test('global refresh cannot overlap a journal clear or scenario save', async () => {
        await freshRefreshApp();
        const clearGate = deferred(); globalGates.set('/__zeta/api/requests', clearGate);
        const originalConfirm = window.confirm; window.confirm = () => true;
        try {
          await click(button(document.querySelector('.http-journal'), 'Очистить'));
          assert.equal(globalButton().disabled, true);
          const calls = globalCalls.length; await click(globalButton()); assert.equal(globalCalls.length, calls);
          await act(async () => { clearGate.resolve(); await settle(); });
        } finally { clearGate.resolve(); globalGates.clear(); window.confirm = originalConfirm; }
        await openRefreshEditors(); await edit(mappingPane(), '{"save":"pending"}');
        const saveGate = deferred(); scenarioPutGates.set(globalScenarioPath, saveGate);
        try {
          await click(button(mappingPane(), 'Сохранить'));
          assert.equal(globalButton().disabled, true);
          const calls = globalCalls.length; await click(globalButton()); assert.equal(globalCalls.length, calls);
          await act(async () => { saveGate.resolve(); await settle(); });
          assert.equal(globalButton().disabled, false);
        } finally { saveGate.resolve(); scenarioPutGates.delete(globalScenarioPath); }
      });

      await t.test('global refresh updates clean active files and revalidates other cached tabs only when selected', async () => {
        await freshRefreshApp(); await openRefreshEditors();
        const secondScenario = 'refresh-scenario/mappings/second.json', secondResponse = 'refresh-responses/second.txt';
        scenarioEntries[0].children[0].children.push({ name: 'second.json', type: 'file' });
        apiNodes[0].children.push({ id: secondResponse, name: 'second.txt' });
        scenarioContents[secondScenario] = '{"second":1}'; contents[secondResponse] = 'second before refresh';
        await click(tree().querySelector('.tree-refresh-button')); await click(responseTree().querySelector('.tree-refresh-button'));
        await doubleClick(node(tree(), secondScenario)); await doubleClick(node(responseTree(), secondResponse));
        await click(fileTab(mappingPane(), 'scenarios/' + globalScenarioPath));
        await click(fileTab(responsePane(), '__files/' + globalResponsePath));
        scenarioContents[globalScenarioPath] = '{"response":{"status":201}}'; contents[globalResponsePath] = 'first after refresh';
        scenarioContents[secondScenario] = '{"second":2}'; contents[secondResponse] = 'second after refresh';
        globalCalls.length = 0;
        await click(globalButton());
        assert.equal(editor(mappingPane()).state.doc.toString(), scenarioContents[globalScenarioPath]);
        assert.equal(editor(responsePane()).state.doc.toString(), contents[globalResponsePath]);
        const reads = () => globalCalls.filter(call => call.path.endsWith('/content'));
        assert.deepEqual(reads().map(call => new URL(call.url, 'http://localhost').searchParams.get('path')).sort(), [globalScenarioPath, globalResponsePath].sort());
        assert.ok(globalCalls.every(call => call.method === 'GET'));
        await click(fileTab(mappingPane(), 'scenarios/' + secondScenario));
        await click(fileTab(responsePane(), '__files/' + secondResponse));
        assert.equal(editor(mappingPane()).state.doc.toString(), scenarioContents[secondScenario]);
        assert.equal(editor(responsePane()).state.doc.toString(), contents[secondResponse]);
        assert.equal(reads().length, 4);
        await click(fileTab(mappingPane(), 'scenarios/' + globalScenarioPath));
        await click(fileTab(responsePane(), '__files/' + globalResponsePath));
        await click(fileTab(mappingPane(), 'scenarios/' + secondScenario));
        await click(fileTab(responsePane(), '__files/' + secondResponse));
        assert.equal(reads().length, 4, 'validated cached tabs are reused without more reads');
      });
      await t.test('global refresh of unchanged clean files preserves native document history and selection', async () => {
        await freshRefreshApp(); await openRefreshEditors();
        await edit(mappingPane(), '{"saved":"scenario"}'); await edit(responsePane(), 'saved response');
        await click(button(mappingPane(), 'Сохранить')); await click(button(responsePane(), 'Сохранить'));
        const scenarioView = editor(mappingPane()), responseView = editor(responsePane());
        await act(async () => {
          scenarioView.dispatch({ selection: { anchor: 2, head: 7 } });
          responseView.dispatch({ selection: { anchor: 1, head: 5 } }); await settle();
        });
        const scenarioState = scenarioView.state, responseState = responseView.state;
        assert.ok(undoDepth(scenarioState) > 0); assert.ok(undoDepth(responseState) > 0);
        globalCalls.length = 0; await click(globalButton());
        assert.equal(editor(mappingPane()), scenarioView); assertEditingState(scenarioView.state, scenarioState);
        assert.equal(editor(responsePane()), responseView); assertEditingState(responseView.state, responseState);
        assert.equal(globalCalls.filter(call => call.path.endsWith('/content')).length, 2);
        assert.ok(mappingPane().querySelector('.save-button.is-dirty') === null);
        assert.ok(responsePane().querySelector('.save-button.is-dirty') === null);
      });
      await t.test('global content responses never overwrite edits made while their HTTP requests are pending', async () => {
        await freshRefreshApp(); await openRefreshEditors();
        scenarioContents[globalScenarioPath] = '{"server":"changed"}'; contents[globalResponsePath] = 'server changed response';
        const scenarioGate = deferred(), responseGate = deferred();
        globalGates.set('/__zeta/api/files/scenarios/content', scenarioGate);
        globalGates.set('/__zeta/api/files/responses/content', responseGate);
        const scenarioView = editor(mappingPane()), responseView = editor(responsePane());
        const originalConfirm = window.confirm;
        let confirmations = 0; window.confirm = () => { confirmations++; return false; };
        try {
          globalCalls.length = 0; await click(globalButton());
          assert.equal(globalCalls.filter(call => call.path.endsWith('/content')).length, 2);
          assert.equal(globalButton().disabled, true);
          assert.equal(scenarioView.state.readOnly, false); assert.equal(responseView.state.readOnly, false);
          await edit(mappingPane(), '{"local":"newer scenario"}'); await edit(responsePane(), 'newer local response');
          const scenarioState = scenarioView.state, responseState = responseView.state;
          await act(async () => { scenarioGate.resolve(); responseGate.resolve(); await settle(); });
          assert.equal(editor(mappingPane()), scenarioView); assertEditingState(scenarioView.state, scenarioState);
          assert.equal(editor(responsePane()), responseView); assertEditingState(responseView.state, responseState);
          assert.ok(mappingPane().querySelector('.save-button.is-dirty')); assert.ok(responsePane().querySelector('.save-button.is-dirty'));
          assert.equal(confirmations, 0); assert.equal(globalButton().disabled, false);
          assert.ok(globalCalls.every(call => call.method === 'GET'));
        } finally { window.confirm = originalConfirm; scenarioGate.resolve(); responseGate.resolve(); globalGates.clear(); }
      });
      await t.test('global file read errors preserve cached text and do not discard another successfully refreshed editor', async () => {
        await freshRefreshApp(); await openRefreshEditors();
        const scenarioView = editor(mappingPane()), scenarioState = scenarioView.state;
        scenarioContents[globalScenarioPath] = '{"server":"latest"}'; contents[globalResponsePath] = 'successfully refreshed response';
        scenarioFileFaults.set(globalScenarioPath, { status: 404, code: 'NOT_FOUND' });
        const originalConfirm = window.confirm; window.confirm = () => { throw new Error('background refresh must not ask for confirmation'); };
        try {
          globalCalls.length = 0; await click(globalButton());
          assert.match(mappingPane().querySelector('.editor-load-error').textContent, /NOT_FOUND/);
          assert.equal(editor(mappingPane()), scenarioView); assertEditingState(scenarioView.state, scenarioState);
          assert.equal(editor(responsePane()).state.doc.toString(), contents[globalResponsePath]);
          assert.equal(globalButton().disabled, false); assert.ok(globalCalls.every(call => call.method === 'GET'));
          scenarioFileFaults.delete(globalScenarioPath);
          await click(globalButton());
          assert.equal(mappingPane().querySelector('.editor-load-error'), null);
          assert.equal(editor(mappingPane()).state.doc.toString(), scenarioContents[globalScenarioPath]);
        } finally { scenarioFileFaults.delete(globalScenarioPath); window.confirm = originalConfirm; }
      });
      await t.test('a late background content response cannot replace a newly selected tab and the old cache revalidates on return', async () => {
        await freshRefreshApp(); await openRefreshEditors();
        const nextPath = 'refresh-scenario/mappings/next.json';
        scenarioEntries[0].children[0].children.push({ name: 'next.json', type: 'file' });
        scenarioContents[nextPath] = '{"next":"tab"}'; scenarioContents[globalScenarioPath] = '{"old":"updated"}';
        const gate = deferred(); scenarioFileGates.set(globalScenarioPath, gate);
        try {
          await click(globalButton());
          const pending = scenarioFileCalls.at(-1);
          assert.equal(pending.path, globalScenarioPath);
          await doubleClick(node(tree(), nextPath));
          assert.equal(pending.options.signal.aborted, true);
          const nextView = editor(mappingPane()), nextState = nextView.state;
          assert.equal(nextView.state.doc.toString(), scenarioContents[nextPath]);
          await act(async () => { gate.resolve(); await settle(); });
          assert.equal(editor(mappingPane()), nextView); assertEditingState(nextView.state, nextState);
          scenarioFileGates.delete(globalScenarioPath);
          await click(fileTab(mappingPane(), 'scenarios/' + globalScenarioPath));
          assert.equal(editor(mappingPane()).state.doc.toString(), scenarioContents[globalScenarioPath]);
        } finally { gate.resolve(); scenarioFileGates.delete(globalScenarioPath); }
      });
    } finally {
      for (const gate of globalGates.values()) gate.resolve();
      globalThis.fetch = globalFetch;
    }

  } finally {
    await act(async () => { root.unmount(); await settle(); });

    TreeApi.prototype.scrollTo = originalTreeScrollTo;
    globalThis.fetch = originalFetch;
    window.close();
  }
});
