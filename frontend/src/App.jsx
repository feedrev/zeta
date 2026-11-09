import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import Icon from './Icons.jsx';
import useDelayedIndicator from './useDelayedIndicator.js';
import { Cell, Grid, Gridline } from 'react-resizable-panels';
import FileTree from './FileTree.jsx';
import useEditorTabs from './useEditorTabs.js';
import JsonEditor from './JsonEditor.jsx';
import HttpJournal from './HttpJournal.jsx';
import { readScenarioState, activateScenario, stopScenario, parseScenarioState, saveScenarioFile, readScenarioFile, deleteScenarioObject, renameScenarioObject, createScenarioObject, readScenarioTree, readResponseTree, readResponseFile, saveResponseFile, createResponseObject, renameResponseObject, deleteResponseObject } from './responsesApi.js';
import { collectScenarios, createWorkspace, responseCreateRequest, responseRenameRequest, scenarioRenameRequest, scenarioCreateRequest, scenarioNodes, scenarioForPath, reconcileTree, structuralMappings, findNode, inside, movePath } from './fileTreeModel.js';

const columns = [
  { id: 'trees', defaultSize: '17%', minSize: 180 },
  { id: 'editors', defaultSize: '50%', minSize: 320 },
  { id: 'inspector', defaultSize: '33%', minSize: 280 },
];
const rows = [
  { id: 'mapping', defaultSize: '63%', minSize: 140 },
  { id: 'response', defaultSize: '37%', minSize: 140 },
];
const cellStyle = { overflow: 'hidden' };
const responseNodes = (entries, parent = '') => entries.map((entry) => {
  const id = parent ? parent + '/' + entry.name : entry.name;
  return { id, name: entry.name, ...(entry.type === 'directory' ? { children: responseNodes(entry.children, id) } : {}) };
});

const textMetadata = (content) => {
  const separators = content.match(/\r\n|\r|\n/g) ?? [];
  return { lineSeparator: separators[0] ?? '\n', mixedLineEndings: new Set(separators).size > 1,
    hasBom: content.startsWith('\ufeff') };
};

export default function App() {
  const [workspace, setWorkspace] = useState(() => createWorkspace([], [], {}));
  const mappingTabs = useEditorTabs();
  const responseTabs = useEditorTabs();
  const mapping = mappingTabs.active;
  const response = responseTabs.active;
  const [scenarioSelection, setScenarioSelection] = useState(null);
  const [responseSelection, setResponseSelection] = useState(null);
  const [lifecycle, setLifecycle] = useState({ state: null, status: 'loading', error: null });
  const [lifecycleMutation, setLifecycleMutation] = useState(null);
  const [lifecycleErrorHidden, setLifecycleErrorHidden] = useState(false);
  const showLifecycleProgress = useDelayedIndicator(Boolean(lifecycleMutation || lifecycle.status === 'loading'));
  const lifecycleRead = useRef(null);
  const lifecycleWrite = useRef(null);
  const lifecycleStarted = useRef(false);
  const activeScenario = lifecycle.status === 'error' ? null : lifecycle.state?.activeScenario ?? null;
  const [revealRequest, setRevealRequest] = useState(null);
  const [responseRevealRequest, setResponseRevealRequest] = useState(null);
  const pendingResponseChange = useRef(null);
  const responseSelectionRef = useRef(responseSelection);
  responseSelectionRef.current = responseSelection;
  const [scenarioMutation, setScenarioMutation] = useState(null);
  const scenarioOperation = useRef(null);
  const pendingScenarioChange = useRef(null);
  const [scenarioTreeRequest, setScenarioTreeRequest] = useState({ status: 'idle', error: null });
  const scenarioSelectionRef = useRef(scenarioSelection);
  scenarioSelectionRef.current = scenarioSelection;
  const [responseTreeRequest, setResponseTreeRequest] = useState({ status: 'idle', error: null });
  const [scenarioContentRequest, setScenarioContentRequest] = useState({ path: null, status: 'idle', error: null });
  const scenarioContent = useRef(null);
  const [responseRequest, setResponseRequest] = useState({ path: null, status: 'idle', error: null });
  const [responseSaves, setResponseSaves] = useState({});
  const [scenarioSaves, setScenarioSaves] = useState({});
  const scenarioSaveRequests = useRef(new Map());
  const [responseMutation, setResponseMutation] = useState(null);
  const mutationRequest = useRef(null);
  const workspaceRef = useRef(workspace);
  workspaceRef.current = workspace;
  const saveRequests = useRef(new Map());
  const treeRequest = useRef(null);
  const treeStarted = useRef(false);
  const scenarioRequest = useRef(null);
  const scenarioTreeStarted = useRef(false);
  const mounted = useRef(false);
  const fileRequest = useRef(null);
  const fileRequestPath = useRef(null);
  const scenarioTreeView = useRef(null);
  const responseTreeView = useRef(null);
  const journalView = useRef(null);
  const globalRefresh = useRef(false);
  const [refreshing, setRefreshing] = useState(false);
  const [journalBusy, setJournalBusy] = useState(true);
  const contentVersions = useRef({ scenarios: 0, __files: 0 });
  const cachedReads = useRef(new Map());
  const activeEditors = useRef(null);
  activeEditors.current = { scenarios: mapping, __files: response };

  const invalidateLifecycle = useCallback(() => {
    lifecycleRead.current?.abort();
    lifecycleRead.current = null;
    setLifecycleErrorHidden(false);
    setLifecycle((previous) => ({ ...previous, status: 'loading', error: null }));
  }, []);

  const applyLifecycle = useCallback((state, error = null) => {
    const parsed = parseScenarioState(state);
    lifecycleRead.current?.abort();
    lifecycleRead.current = null;
    if (error) setLifecycleErrorHidden(false);
    setLifecycle({ state: parsed, status: 'ready', error });
  }, []);

  const loadLifecycle = useCallback(async (notice = null) => {
    lifecycleRead.current?.abort();
    const controller = new AbortController();
    lifecycleRead.current = controller;
    if (!notice) setLifecycleErrorHidden(false);
    setLifecycle((previous) => ({ ...previous, status: 'loading', error: notice }));
    try {
      const state = await readScenarioState(controller.signal);
      if (!mounted.current || controller.signal.aborted || lifecycleRead.current !== controller) return;
      setLifecycle({ state, status: 'ready', error: notice });
    } catch (failure) {
      if (!mounted.current || controller.signal.aborted || lifecycleRead.current !== controller) return;
      setLifecycleErrorHidden(false);
      setLifecycle((previous) => ({ ...previous, status: 'error',
        error: (notice ? notice + ' ' : '') + 'Актуальное состояние сценария неизвестно. ' + failure.message + ' Обновите scenarios (↻).' }));
    } finally { if (lifecycleRead.current === controller) lifecycleRead.current = null; }
  }, []);

  const syncLifecycle = async (failure, notice = null) => {
    if (!mounted.current) return;
    if (failure?.result?.state) {
      try { applyLifecycle(failure.result.state, notice); return; }
      catch { /* An invalid error snapshot cannot establish server state. */ }
    }
    await loadLifecycle(notice);
  };

  const loadTree = useCallback(async (root, view, options) => {
    if (globalRefresh.current && !options?.preserveDirtyDocuments) return;
    const scenarios = root === 'scenarios';
    const requestRef = scenarios ? scenarioRequest : treeRequest;
    const pending = scenarios ? pendingScenarioChange : pendingResponseChange;
    const setTreeRequest = scenarios ? setScenarioTreeRequest : setResponseTreeRequest;
    requestRef.current?.abort();
    const controller = new AbortController();
    requestRef.current = controller;
    if (pending.current && view) pending.current.view = view;
    setTreeRequest({ status: 'loading', error: pending.current?.kind === 'deleteFailed'
      ? pending.current.failure + ' Обновление дерева…' : null });
    try {
      const entries = await (scenarios ? readScenarioTree : readResponseTree)(controller.signal);
      if (!mounted.current || controller.signal.aborted || requestRef.current !== controller) return;
      const nodes = scenarios ? scenarioNodes(entries) : responseNodes(entries);
      let change = pending.current;
      // A lost PATCH response is not proof of a move. Reconcile paths only after observing it in the full tree.
      if (change?.kind === 'unknown' && change.from && !findNode(nodes, change.from) && findNode(nodes, change.path)) {
        change = { ...change, kind: 'rename' };
      }
      const snapshot = reconcileTree(workspaceRef.current, root, nodes, change, options);
      if (options?.preserveDirtyDocuments) contentVersions.current[root]++;
      const createdNode = change?.kind === 'create' && findNode(nodes, change.path);
      const selected = snapshot.remap((scenarios ? scenarioSelectionRef : responseSelectionRef).current);
      const setSelection = scenarios ? setScenarioSelection : setResponseSelection;
      const reconcileTabs = scenarios ? mappingTabs.reconcile : responseTabs.reconcile;
      const setReading = scenarios ? setScenarioContentRequest : setResponseRequest;
      const setSaves = scenarios ? setScenarioSaves : setResponseSaves;
      const saves = scenarios ? scenarioSaveRequests.current : saveRequests.current;
      const readingPath = scenarios ? scenarioContent.current?.path : fileRequestPath.current;
      const readingController = scenarios ? scenarioContent.current?.controller : fileRequest.current;
      if (readingController && (!snapshot.isFile(readingPath) || (change?.kind === 'rename' && inside(readingPath, change.from)))) {
        readingController.abort();
        if (scenarios) scenarioContent.current = null;
        else { fileRequest.current = null; fileRequestPath.current = null; }
        setReading({ path: null, status: 'idle', error: null });
      } else setReading((previous) => ({ ...previous, path: snapshot.remap(previous.path) }));
      for (const [path, save] of saves) {
        if (!snapshot.isFile(path)) { save.abort(); if (!scenarios) saves.delete(path); }
      }
      setSaves((previous) => Object.fromEntries(Object.entries(previous)
        .map(([path, status]) => [snapshot.remap(path), status]).filter(([path]) => snapshot.isFile(path))));
      setWorkspace((previous) => reconcileTree(previous, root, nodes, change, options).workspace);
      setSelection((path) => createdNode ? change.path : findNode(nodes, snapshot.remap(path)) ? snapshot.remap(path) : null);
      reconcileTabs(snapshot.remap, (path) => snapshot.isFile(path) || Boolean(snapshot.workspace.documents[root + '/' + path]),
        createdNode && !createdNode.children ? change.path : null);
      pending.current = null;
      const savedView = view ?? change?.view;
      (scenarios ? setRevealRequest : setResponseRevealRequest)({
        kind: createdNode ? 'reveal' : 'restore', id: createdNode ? change.path : selected,
        ...savedView,
        openState: savedView?.openState?.map(([id, open]) => [snapshot.remap(id), open]),
      });
      setTreeRequest({ status: 'ready', error: change?.kind === 'create' && !createdNode
        ? 'Создание подтверждено, но объект не найден в новом дереве. Возможно, он изменён извне.'
        : change?.failure ? change.failure + ' Дерево обновлено по фактическому состоянию. Операция автоматически не повторяется.' : null });
      return options?.preserveDirtyDocuments ? snapshot : true;
    } catch (failure) {
      if (!mounted.current || controller.signal.aborted || requestRef.current !== controller) return;
      const change = pending.current;
      const confirmed = !change ? '' : ['deleteFailed', 'unknown'].includes(change.kind)
        ? change.failure + ' Предыдущий снимок дерева может быть неактуален'
        : change.kind === 'delete' ? 'Удаление «' + change.path + '» выполнено на сервере'
        : change.kind === 'rename' ? 'Переименование «' + change.from + '» в «' + change.path + '» выполнено на сервере'
        : 'Объект «' + change.path + '» создан на сервере';
      setTreeRequest({ status: 'error', error: (change
        ? confirmed + ', но дерево не удалось обновить. Повторите только загрузку дерева. ' + (change.failure && !['deleteFailed', 'unknown'].includes(change.kind) ? change.failure + ' ' : '') : '') + failure.message });
      return false;
    } finally { if (requestRef.current === controller) requestRef.current = null; }
  }, []);
  const loadResponseTree = useCallback((view) => loadTree('__files', view), [loadTree]);
  const loadScenarioTree = useCallback((view) => loadTree('scenarios', view), [loadTree]);
  const refreshScenarios = (view) => {
    if (globalRefresh.current) return;
    const writing = lifecycleWrite.current || scenarioOperation.current || scenarioSaveRequests.current.size;
    return Promise.all([loadScenarioTree(view), writing ? Promise.resolve() : loadLifecycle()]);
  };

  const refreshCachedDocument = useCallback((root, path, snapshot = workspaceRef.current) => {
    if (!path) return;
    const key = root + '/' + path;
    const pending = cachedReads.current.get(key);
    if (pending && !pending.controller.signal.aborted) return pending.promise;
    const version = contentVersions.current[root];
    const candidate = snapshot.documents[key];
    const latest = workspaceRef.current.documents[key];
    if (!candidate || (latest && (latest.refreshVersion ?? 0) >= version)) return;
    const document = latest?.id === candidate.id ? latest : candidate;
    const node = findNode(snapshot.trees[root], path);
    if (document.draft !== document.saved || !node || node.children) return;
    const scenarios = root === 'scenarios';
    if (scenarios ? scenarioOperation.current || pendingScenarioChange.current || scenarioSaveRequests.current.has(path)
      : mutationRequest.current || pendingResponseChange.current || saveRequests.current.has(path)) return;
    const reading = scenarios ? scenarioContent.current?.controller : fileRequest.current;
    const readingPath = scenarios ? scenarioContent.current?.path : fileRequestPath.current;
    if (reading && !reading.signal.aborted && readingPath === path) return;
    reading?.abort();
    const controller = new AbortController();
    if (scenarios) scenarioContent.current = { path, controller };
    else { fileRequest.current = controller; fileRequestPath.current = path; }
    const isCurrent = () => !controller.signal.aborted && mounted.current
      && (scenarios ? scenarioContent.current?.controller === controller : fileRequest.current === controller);
    const setReading = scenarios ? setScenarioContentRequest : setResponseRequest;
    setReading({ path, status: 'loading', background: true, error: null });
    const request = { controller, promise: null };
    cachedReads.current.set(key, request);
    request.promise = (async () => {
      try {
        const content = await (scenarios ? readScenarioFile : readResponseFile)(path, controller.signal);
        if (!isCurrent()) return;
        setWorkspace((previous) => {
          const current = previous.documents[key];
          const file = findNode(previous.trees[root], path);
          if (current !== document || current.draft !== current.saved || !file || file.children
              || contentVersions.current[root] !== version) return previous;
          const unchanged = content === current.saved;
          return { ...previous, nextId: previous.nextId + (unchanged ? 0 : 1), documents: {
            ...previous.documents, [key]: unchanged ? { ...current, refreshVersion: version }
              : { id: previous.nextId, saved: content, draft: content, ...textMetadata(content), refreshVersion: version },
          } };
        });
        setReading({ path, status: 'ready', error: null });
      } catch (failure) {
        if (isCurrent()) setReading({ path, status: 'error', error: failure.message });
      } finally {
        if (cachedReads.current.get(key) === request) cachedReads.current.delete(key);
        if (scenarios && scenarioContent.current?.controller === controller) scenarioContent.current = null;
        if (!scenarios && fileRequest.current === controller) fileRequest.current = null;
      }
    })();
    return request.promise;
  }, []);

  const loadScenarioFile = useCallback(async (path, reload = false) => {
    if (scenarioOperation.current || pendingScenarioChange.current) return;
    const node = findNode(workspaceRef.current.trees.scenarios, path);
    if (!node || node.children) return;
    const existing = workspaceRef.current.documents['scenarios/' + path];
    if (!reload && existing && existing.draft === existing.saved
        && (existing.refreshVersion ?? 0) < contentVersions.current.scenarios) return refreshCachedDocument('scenarios', path);
    if (reload && scenarioSaveRequests.current.has(path)) return;
    if (reload && existing?.draft !== existing?.saved
        && !window.confirm('Перечитать «' + path + '» с диска?\nНесохранённые изменения будут потеряны.')) return;
    if (scenarioContent.current?.path === path && !reload) return;
    scenarioContent.current?.controller.abort();
    scenarioContent.current = null;
    if (existing && !reload) {
      setScenarioContentRequest({ path, status: 'ready', error: null });
      return;
    }
    const controller = new AbortController();
    const request = { path, controller };
    scenarioContent.current = request;
    setScenarioContentRequest({ path, status: 'loading', error: null });
    try {
      const content = await readScenarioFile(path, controller.signal);
      if (!mounted.current || controller.signal.aborted || scenarioContent.current !== request) return;
      setWorkspace((previous) => ({ ...previous, nextId: previous.nextId + 1,
        documents: { ...previous.documents,
          ['scenarios/' + path]: { id: previous.nextId, saved: content, draft: content, ...textMetadata(content), refreshVersion: contentVersions.current.scenarios } } }));
      setScenarioSaves((previous) => ({ ...previous, [path]: { status: 'idle', error: null } }));
      setScenarioContentRequest({ path, status: 'ready', error: null });
    } catch (failure) {
      if (!mounted.current || controller.signal.aborted || scenarioContent.current !== request) return;
      setScenarioContentRequest({ path, status: 'error', error: failure.message });
    } finally {
      if (scenarioContent.current === request) scenarioContent.current = null;
    }
  }, [refreshCachedDocument]);

  useEffect(() => {
    if (mapping) loadScenarioFile(mapping);
    else {
      scenarioContent.current?.controller.abort();
      scenarioContent.current = null;
      setScenarioContentRequest({ path: null, status: 'idle', error: null });
    }
  }, [mapping, loadScenarioFile, workspace.trees.scenarios, scenarioMutation]);

  const loadResponseFile = async (path, reload = false) => {
    if (mutationRequest.current || pendingResponseChange.current) return;
    const existing = workspaceRef.current.documents['__files/' + path];
    if (!reload && existing && existing.draft === existing.saved
        && (existing.refreshVersion ?? 0) < contentVersions.current.__files) return refreshCachedDocument('__files', path);
    if (!reload && !existing && fileRequestPath.current === path && fileRequest.current && !fileRequest.current.signal.aborted) return;
    if (reload && saveRequests.current.has(path)) return;
    if (reload && existing?.draft !== existing?.saved
        && !window.confirm('Перечитать «' + path + '» с диска?\nНесохранённые изменения будут потеряны.')) return;
    fileRequest.current?.abort();
    fileRequest.current = null;
    if (existing && !reload) {
      setResponseRequest({ path, status: 'ready', error: null });
      return;
    }
    const controller = new AbortController();
    fileRequest.current = controller;
    fileRequestPath.current = path;
    setResponseRequest({ path, status: 'loading', error: null });
    try {
      const content = await readResponseFile(path, controller.signal);
      if (controller.signal.aborted || fileRequest.current !== controller) return;
      setWorkspace((previous) => ({ ...previous, nextId: previous.nextId + 1, documents: {
        ...previous.documents,
        ['__files/' + path]: { id: previous.nextId, saved: content, draft: content,
          ...textMetadata(content), refreshVersion: contentVersions.current.__files },
      } }));
      setResponseSaves((previous) => ({ ...previous, [path]: { status: 'idle', error: null } }));
      setResponseRequest({ path, status: 'ready', error: null });
    } catch (failure) {
      if (controller.signal.aborted || fileRequest.current !== controller) return;
      setResponseRequest({ path, status: 'error', error: failure.message });
    } finally {
      if (fileRequest.current === controller) fileRequest.current = null;
    }
  };

  useEffect(() => {
    if (response && findNode(workspace.trees.__files, response)
        && !mutationRequest.current && !pendingResponseChange.current) loadResponseFile(response);
    else if (!response) {
      fileRequest.current?.abort();
      fileRequest.current = null;
      fileRequestPath.current = null;
      setResponseRequest({ path: null, status: 'idle', error: null });
    }
  }, [response, workspace.trees.__files, responseMutation]);

  const saveDocument = async (root, path, snapshot) => {
    const scenarios = root === 'scenarios';
    const requests = scenarios ? scenarioSaveRequests.current : saveRequests.current;
    const setSaves = scenarios ? setScenarioSaves : setResponseSaves;
    const reading = scenarios ? scenarioContentRequest : responseRequest;
    const blocked = scenarios ? lifecycleWrite.current || scenarioOperation.current || pendingScenarioChange.current || scenarioSaveRequests.current.size : mutationRequest.current || pendingResponseChange.current;
    const doc = workspaceRef.current.documents[root + '/' + path];
    const content = snapshot ?? doc?.draft;
    if (globalRefresh.current || blocked || !doc || doc.draft === doc.saved || content === doc.saved || requests.has(path)
        || (reading.path === path && reading.status === 'loading')) return;
    const controller = new AbortController();
    requests.set(path, controller);
    if (scenarios) invalidateLifecycle();
    let saveFailure = null;
    let saveMessage = null;
    const markSaved = () => setWorkspace((previous) => {
      const key = root + '/' + path;
      const current = previous.documents[key];
      return current?.id === doc.id ? { ...previous, documents: {
        ...previous.documents, [key]: { ...current, saved: content, refreshVersion: contentVersions.current[root] },
      } } : previous;
    });
    setSaves((previous) => ({ ...previous, [path]: { status: 'saving', error: null } }));
    try {
      await (scenarios ? saveScenarioFile : saveResponseFile)(path, content, controller.signal);
      if (!mounted.current || controller.signal.aborted || requests.get(path) !== controller) return;
      markSaved();
    } catch (failure) {
      if (!mounted.current || controller.signal.aborted || requests.get(path) !== controller) return;
      saveFailure = failure;
      if (failure.result?.saved === true) markSaved();
      const message = failure.result?.saved === true
        ? 'Файл сохранён на диске, но применение в WireMock завершилось ошибкой. ' + failure.message
        : failure.outcomeUnknown ? 'Результат сохранения не подтверждён. Операция автоматически не повторяется. ' + failure.message
        : failure.status === 404
        ? 'Файл больше не найден на диске. Черновик остался в редакторе; скопируйте текст. ' + failure.message
        : 'Не удалось сохранить файл. ' + failure.message;
      saveMessage = message;
    } finally {
      if (scenarios && mounted.current && requests.get(path) === controller) await syncLifecycle(saveFailure);
      if (mounted.current && !controller.signal.aborted && requests.get(path) === controller) {
        setSaves((previous) => ({ ...previous, [path]: { status: saveFailure ? 'error' : 'idle', error: saveMessage } }));
      }
      if (requests.get(path) === controller) requests.delete(path);
      if (scenarios && mounted.current && controller.signal.aborted) setSaves((previous) => ({ ...previous }));
    }
  };

  useEffect(() => {
    mounted.current = true;
    // StrictMode replays effects. Keep the initial metadata request and ignore
    // its result after a real unmount, rather than issuing a second GET.
    if (!lifecycleStarted.current) {
      lifecycleStarted.current = true;
      loadLifecycle();
    }
    if (!treeStarted.current) {
      treeStarted.current = true;
      loadResponseTree();
    }
    if (!scenarioTreeStarted.current) {
      scenarioTreeStarted.current = true;
      loadScenarioTree();
    }
    return () => {
      mounted.current = false;
      fileRequest.current?.abort();
      scenarioContent.current?.controller.abort();
      mutationRequest.current?.abort();
      scenarioOperation.current?.abort();
      lifecycleWrite.current?.abort();
      for (const controller of saveRequests.current.values()) controller.abort();
      saveRequests.current.clear();
      for (const controller of scenarioSaveRequests.current.values()) controller.abort();
      scenarioSaveRequests.current.clear();
    };
  }, [loadResponseTree, loadScenarioTree, loadLifecycle]);

  const scenarioIds = useMemo(() => collectScenarios(workspace.trees.scenarios), [workspace.trees.scenarios]);
  const openedScenario = scenarioForPath(workspace.trees.scenarios, scenarioSelection);
  const documentIds = useMemo(() => Object.fromEntries(['scenarios', '__files'].map((root) => [
    root, new Set(Object.entries(workspace.documents).filter(([path]) => path.startsWith(root + '/')).map(([, doc]) => doc.id)),
  ])), [workspace.documents]);
  const dirtyCount = Object.values(workspace.documents).filter((doc) => doc.draft !== doc.saved).length;

  useEffect(() => {
    if (!dirtyCount) return;
    const warn = (event) => { event.preventDefault(); event.returnValue = ''; };
    window.addEventListener('beforeunload', warn);
    return () => window.removeEventListener('beforeunload', warn);
  }, [dirtyCount]);

  const selectScenarioNode = (node) => {
    setScenarioSelection(node.id);
  };
  const openJournalMapping = async (path) => {
    if (scenarioOperation.current || pendingScenarioChange.current) throw new Error('Дождитесь завершения файловой операции.');
    // Check the historical path again: the file may have disappeared since detail loading.
    await readScenarioFile(path);
    if (!mounted.current) return;
    if (scenarioOperation.current || pendingScenarioChange.current) throw new Error('Дождитесь завершения файловой операции.');
    if (!findNode(workspaceRef.current.trees.scenarios, path) && !await loadScenarioTree())
      throw new Error('Не удалось обновить дерево scenarios.');
    if (!mappingTabs.open(path)) throw new Error('Открыто 10 вкладок scenarios. Закройте одну из вкладок.');
    setScenarioSelection(path);
    setRevealRequest({ kind: 'reveal', id: path });
  };
  const selectResponseNode = (node) => {
    if (!findNode(workspaceRef.current.trees.__files, node.id)) return;
    setResponseSelection(node.id);
  };
  const openFile = (root, path) => {
    const node = findNode(workspaceRef.current.trees[root], path);
    if (!node || node.children) return;
    (root === 'scenarios' ? mappingTabs : responseTabs).open(path);
  };
  const closeTab = (root, path) => {
    const doc = workspaceRef.current.documents[root + '/' + path];
    if (doc && doc.draft !== doc.saved && !window.confirm('Закрыть вкладку «' + path + '»?\nНесохранённый черновик останется в памяти до перезагрузки страницы.')) return;
    (root === 'scenarios' ? mappingTabs : responseTabs).close(path);
  };
  const changeDocument = (root, path, update) => {
    const key = root + '/' + path;
    setWorkspace((previous) => {
      const doc = previous.documents[key];
      return doc ? { ...previous, documents: { ...previous.documents, [key]: update(doc) } } : previous;
    });
  };
  const mutateTree = async (root, change, operation) => {
    const scenarios = root === 'scenarios';
    const pending = scenarios ? pendingScenarioChange : pendingResponseChange;
    const operationRef = scenarios ? scenarioOperation : mutationRequest;
    if (globalRefresh.current || operationRef.current || pending.current || (scenarios && lifecycleWrite.current) || (scenarios ? scenarioRequest.current || scenarioContent.current || scenarioSaveRequests.current.size
      : treeRequest.current || fileRequest.current || saveRequests.current.size)) {
      throw new Error('Дождитесь завершения чтения, сохранения или изменения файлов и обновите дерево после операции.');
    }
    const controller = new AbortController();
    operationRef.current = controller;
    const setMutation = scenarios ? setScenarioMutation : setResponseMutation;
    setMutation('Изменение файлов…');
    if (scenarios) invalidateLifecycle();
    let mutationFailure = null;
    let lifecycleSync = null;
    try {
      try { await operation(controller.signal); }
      catch (failure) {
        if (!mounted.current || controller.signal.aborted) return { viewHandled: true };
        mutationFailure = failure;
        if (scenarios) lifecycleSync = syncLifecycle(failure);
        if (scenarios && change.kind === 'rename' && failure.result?.renamed === true && failure.result.path === change.path) {
          pending.current = { ...change, failure: 'Переименование выполнено на диске, но применение в WireMock завершилось ошибкой. ' + failure.message };
        } else if (change.kind === 'delete' && (scenarios || change.type === 'directory')) {
          pending.current = { ...change, kind: failure.result?.deleted === true ? 'delete' : 'deleteFailed',
            failure: failure.message + (failure.result?.deleted === true ? ' Файлы удалены, но применение в WireMock завершилось ошибкой.'
              : failure.result?.deletionStarted === false ? ' Удаление файлов не началось.'
              : ' Удаление не подтверждено; объект мог быть удалён частично.') };
        } else if (scenarios && (failure.outcomeUnknown || failure.result?.creationStarted)) {
          pending.current = { ...change, kind: 'unknown', failure: failure.message + ' Результат файловой операции не подтверждён.' };
        } else throw failure;
        await loadTree(root);
        return { viewHandled: true };
      }
      if (!mounted.current || controller.signal.aborted) return { viewHandled: true };
      pending.current = change;
      if (scenarios) lifecycleSync = syncLifecycle();
      await loadTree(root);
      return { viewHandled: true };
    } finally {
      if (scenarios && mounted.current && !controller.signal.aborted && operationRef.current === controller) await (lifecycleSync ?? syncLifecycle(mutationFailure));
      if (operationRef.current === controller) { operationRef.current = null; if (mounted.current) setMutation(null); }
    }
  };
  const createScenario = (parentId, type, name, view) => {
    const object = scenarioCreateRequest(workspaceRef.current.trees.scenarios, parentId, type, name);
    return mutateTree('scenarios', { ...object, kind: 'create', view },
      (signal) => createScenarioObject(object.path, object.type, signal));
  };
  const renameObject = (root, id, newName, path, view) => {
    for (const key of Object.keys(workspaceRef.current.documents)) {
      const destination = movePath(key, root + '/' + id, root + '/' + path);
      if (destination !== key && workspaceRef.current.documents[destination]) {
        throw new Error('По новому пути уже есть открытый документ. Скопируйте его черновик перед переименованием.');
      }
    }
    return mutateTree(root, { kind: 'rename', from: id, path, view },
      (signal) => (root === 'scenarios' ? renameScenarioObject : renameResponseObject)(id, newName, signal));
  };
  const renameScenario = (id, name, view) => {
    const request = scenarioRenameRequest(workspaceRef.current.trees.scenarios, id, name);
    const path = id.includes('/') ? id.slice(0, id.lastIndexOf('/') + 1) + request.newName : request.newName;
    return renameObject('scenarios', id, request.newName, path, view);
  };
  const createResponse = (parentId, type, name, view) => {
    const object = responseCreateRequest(workspaceRef.current.trees.__files, parentId, type, name);
    return mutateTree('__files', { ...object, kind: 'create', view },
      (signal) => createResponseObject(object.path, object.type, signal));
  };
  const renameResponse = (id, name, view) => {
    const request = responseRenameRequest(workspaceRef.current.trees.__files, id, name);
    if (request.path === id) return { viewHandled: true };
    return renameObject('__files', id, request.newName, request.path, view);
  };
  const deleteObject = (root, id, view) => {
    const nodes = workspaceRef.current.trees[root];
    const node = findNode(nodes, id);
    if (!node) throw new Error('Элемент больше не существует. Обновите дерево.');
    if (root === 'scenarios' && structuralMappings(nodes, id)) throw new Error('Служебный mappings нельзя удалить отдельно.');
    const lost = Object.entries(workspaceRef.current.documents).filter(([path, doc]) =>
      inside(path, root + '/' + id) && doc.draft !== doc.saved).length;
    const message = 'Удалить «' + id + '»' + (node.children ? ' и все вложенные элементы' : '') + '?'
      + (node.children ? '\nКаталог непустой: всё содержимое будет удалено рекурсивно без возможности восстановления.' : '\nУдаление без возможности восстановления.')
      + (lost ? '\nБудут потеряны несохранённые изменения в ' + lost + ' файлах.' : '')
      + (root === '__files' ? '\nСсылки bodyFileName в mappings могут перестать работать.' : '');
    if (!window.confirm(message)) return false;
    return mutateTree(root, { kind: 'delete', path: id, type: node.children ? 'directory' : 'file', view },
      (signal) => (root === 'scenarios' ? deleteScenarioObject : deleteResponseObject)(id, signal));
  };
  const deleteScenario = (id, view) => deleteObject('scenarios', id, view);
  const deleteResponse = (id, view) => deleteObject('__files', id, view);
  const changeLifecycle = async (path = null) => {
    if (globalRefresh.current || lifecycleWrite.current || scenarioOperation.current || scenarioSaveRequests.current.size) return;
    const controller = new AbortController();
    lifecycleWrite.current = controller;
    invalidateLifecycle();
    setLifecycleMutation(path ? 'Активация сценария…' : 'Остановка сценария…');
    try {
      const state = await (path ? activateScenario(path, controller.signal) : stopScenario(controller.signal));
      if (!mounted.current || controller.signal.aborted || lifecycleWrite.current !== controller) return;
      applyLifecycle(state);
    } catch (failure) {
      if (!mounted.current || controller.signal.aborted || lifecycleWrite.current !== controller) return;
      await syncLifecycle(failure, failure.message);
    } finally {
      if (lifecycleWrite.current === controller) {
        lifecycleWrite.current = null;
        if (mounted.current) setLifecycleMutation(null);
      }
    }
  };
  const scenarioSaving = Object.values(scenarioSaves).some((status) => status.status === 'saving');
  const lifecycleBusy = Boolean(refreshing || lifecycleMutation || scenarioMutation || scenarioSaving || scenarioSaveRequests.current.size);
  const refreshBusy = lifecycleBusy || Boolean(responseMutation) || journalBusy
    || scenarioTreeRequest.status === 'loading' || responseTreeRequest.status === 'loading' || lifecycle.status === 'loading'
    || scenarioContentRequest.status === 'loading' || responseRequest.status === 'loading'
    || Object.values(responseSaves).some((status) => status.status === 'saving');
  const refreshData = async () => {
    if (globalRefresh.current || lifecycleWrite.current || scenarioOperation.current || mutationRequest.current
        || scenarioSaveRequests.current.size || saveRequests.current.size || scenarioRequest.current || treeRequest.current
        || lifecycleRead.current || scenarioContent.current || fileRequest.current || journalView.current?.isBusy()) return;
    globalRefresh.current = true;
    setRefreshing(true);
    try {
      const refreshRoot = async (root, view) => {
        const snapshot = await loadTree(root, view, { preserveDirtyDocuments: true });
        if (snapshot) await refreshCachedDocument(root, snapshot.remap(activeEditors.current[root]), snapshot.workspace);
      };
      await Promise.allSettled([
        refreshRoot('scenarios', scenarioTreeView.current?.snapshot()),
        refreshRoot('__files', responseTreeView.current?.snapshot()),
        loadLifecycle(),
        journalView.current?.refresh(),
      ]);
    } finally {
      globalRefresh.current = false;
      if (mounted.current) setRefreshing(false);
    }
  };
  const editor = (path, root) => {
    const doc = workspace.documents[root + '/' + path];
    const remote = root === '__files';
    const request = remote ? responseRequest : scenarioContentRequest;
    const loading = request.path === path && request.status === 'loading';
    return (
      <JsonEditor key={root} path={path} root={root}
        tabs={(root === 'scenarios' ? mappingTabs : responseTabs).paths} documents={workspace.documents}
        tabError={(root === 'scenarios' ? mappingTabs : responseTabs).error}
        onSelectTab={(selected) => (root === 'scenarios' ? mappingTabs : responseTabs).open(selected)}
        onCloseTab={(closed) => closeTab(root, closed)}
        documentId={doc?.id ?? null} validDocumentIds={documentIds[root]}
        value={doc?.draft ?? ''} dirty={Boolean(doc && doc.draft !== doc.saved)}
        ready={Boolean(doc)} loading={loading && !request.background}
        busy={remote ? Boolean(responseMutation || pendingResponseChange.current) : Boolean(lifecycleMutation || scenarioMutation || pendingScenarioChange.current)}
        error={request.path === path ? request.error : null}
        saving={refreshing || loading || (remote ? responseSaves[path]?.status === 'saving' : scenarioSaving)}
        saveError={(remote ? responseSaves : scenarioSaves)[path]?.error}
        lineSeparator={doc?.lineSeparator} mixedLineEndings={doc?.mixedLineEndings} hasBom={doc?.hasBom}
        onReload={remote ? () => loadResponseFile(path, true) : () => loadScenarioFile(path, true)}
        onChange={(value) => changeDocument(root, path, (current) => ({ ...current, draft: value }))}
        onSave={(content) => saveDocument(root, path, content)}
      />
    );
  };
  const isActive = Boolean(openedScenario && openedScenario === activeScenario);


  return (
    <div className="app">
      <header className="app-bar scenario-status" aria-label="Управление сценарием" data-busy={lifecycleBusy}
        data-scenario-open={Boolean(openedScenario)}>
        <button type="button" className={'global-refresh-button icon-button' + (refreshing ? ' is-loading' : '')}
          title="Обновить данные" aria-label="Обновить данные" aria-busy={refreshing} disabled={refreshBusy}
          onClick={refreshData}><Icon name="refresh" /></button>
        <div className={'scenario-row' + (isActive ? ' is-active' : '')}>
          <span className="scenario-path" dir="rtl" title={openedScenario ?? ''}>
            <span className="scenario-folder" aria-hidden="true"><Icon name="folder" /></span>
            <bdi dir="ltr">{openedScenario ?? 'Сценарий не выбран'}</bdi>
          </span>
          <label className="scenario-switch">
            <input type="checkbox" role="switch" aria-label="Активность открытого сценария"
              aria-checked={isActive} checked={isActive} disabled={!openedScenario || lifecycleBusy}
              onChange={(event) => changeLifecycle(event.target.checked ? openedScenario : null)} />
            <span className="switch-track" aria-hidden="true" />
          </label>
        </div>
        {activeScenario && activeScenario !== openedScenario && (
          <div className="other-active-scenario scenario-row is-active">
            <button className="stop-scenario" disabled={lifecycleBusy} onClick={() => changeLifecycle()}>Стоп</button>
            <span className="active-dot" aria-label="Активный сценарий" />
            <span className="scenario-path" dir="rtl" title={activeScenario}>
              <bdi dir="ltr">{activeScenario}</bdi>
            </span>
            <button className="go-to-active icon-button" aria-label="Перейти к активному" title="Перейти к активному"
              onClick={() => {
                setScenarioSelection(activeScenario);
                setRevealRequest({ kind: 'reveal', id: activeScenario });
              }}><Icon name="navigate" /></button>
          </div>
        )}
        <span className="lifecycle-progress-slot">
          {showLifecycleProgress && (
            <span className="lifecycle-progress" role="status"
              aria-label={lifecycleMutation ?? 'Загрузка состояния сценария…'}
              title={lifecycleMutation ?? 'Загрузка состояния сценария…'} />
          )}
        </span>
        {lifecycle.error && !lifecycleErrorHidden && (
          <div className="lifecycle-error-notice">
            <details className="lifecycle-error" key={lifecycle.error} onKeyDown={(event) => {
              if (event.key === 'Escape' && event.currentTarget.open) {
                event.preventDefault();
                event.currentTarget.open = false;
                event.currentTarget.querySelector('summary').focus();
              }
            }}>
              <summary tabIndex={0} aria-label="Показать ошибку управления сценарием" aria-controls="lifecycle-error-message" title={lifecycle.error}>
                <span className="lifecycle-error-icon" aria-hidden="true">!</span>
                <span className="lifecycle-error-text" aria-hidden="true">{lifecycle.error}</span>
                <span className="sr-only" role="alert">{lifecycle.error}</span>
              </summary>
              <p className="lifecycle-error-message" id="lifecycle-error-message">{lifecycle.error}</p>
            </details>
            <button type="button" className="lifecycle-error-close icon-button" aria-label="Скрыть ошибку управления сценарием"
              title="Скрыть ошибку" onClick={(event) => {
                event.preventDefault();
                event.stopPropagation();
                setLifecycleErrorHidden(true);
              }}>×</button>
          </div>
        )}
      </header>
      <main className="workspace" aria-label="Рабочая область">
        <Grid id="workspace" columns={columns} rows={rows} resizeTargetMinimumSize={{ fine: 8, coarse: 20 }}>
          <Cell id="scenarios" column={0} row={0} style={cellStyle}>
            <FileTree ref={scenarioTreeView} refreshDisabled={refreshing} title="scenarios" data={workspace.trees.scenarios} selection={scenarioSelection} scenarioIds={scenarioIds}
              onSelect={selectScenarioNode} onOpen={(node) => openFile('scenarios', node.id)} activeScenario={activeScenario} revealRequest={revealRequest}
              onCreate={createScenario} onRename={renameScenario} onDelete={deleteScenario}
              busy={refreshing || Boolean(lifecycleMutation || scenarioMutation) || scenarioTreeRequest.status === 'loading' || Boolean(pendingScenarioChange.current)
                || scenarioContentRequest.status === 'loading' || Object.values(scenarioSaves).some((status) => status.status === 'saving')}
              mutationStatus={scenarioMutation} loadState={scenarioTreeRequest} onRefresh={refreshScenarios} />
          </Cell>
          <Cell id="responses" column={0} row={1} style={cellStyle}>
            <div className="response-tree-pane">
              <FileTree ref={responseTreeView} refreshDisabled={refreshing} title="__files" data={workspace.trees.__files} selection={responseSelection}
                onSelect={selectResponseNode} onOpen={(node) => openFile('__files', node.id)} revealRequest={responseRevealRequest}
                busy={refreshing || Boolean(responseMutation) || Boolean(pendingResponseChange.current) || responseTreeRequest.status === 'loading' || responseRequest.status === 'loading' || Object.values(responseSaves).some((status) => status.status === 'saving')}
                mutationStatus={responseMutation} renameWarning="Ссылки bodyFileName в mappings могут перестать работать."
                onCreate={createResponse}
                onRename={renameResponse} onDelete={deleteResponse}
                loadState={responseTreeRequest} onRefresh={loadResponseTree} />
              <footer className="app-footer">
                <span role="status">{dirtyCount ? 'Несохранённых файлов: ' + dirtyCount : 'Все изменения сохранены'}</span>
                <span>Ctrl+S — сохранить</span>
              </footer>
            </div>
          </Cell>
          <Gridline type="column" column={1} className="separator vertical resize-trees" />
          <Cell id="mapping-editor" column={1} row={0} style={cellStyle}>{editor(mapping, 'scenarios')}</Cell>
          <Gridline type="row" row={1} columnSpan={2} className="separator horizontal resize-editors" />
          <Cell id="response-editor" column={1} row={1} style={cellStyle}>{editor(response, '__files')}</Cell>
          <Gridline type="column" column={2} className="separator vertical resize-inspector" />
          <Cell id="inspector" column={2} row={0} rowSpan={2} style={cellStyle}>
            <aside className="inspector" aria-label="HTTP-журнал">
              <HttpJournal ref={journalView} refreshDisabled={refreshing} onBusyChange={setJournalBusy} scenario={openedScenario} scenarios={scenarioIds} onOpenMapping={openJournalMapping} />
            </aside>
          </Cell>
        </Grid>
      </main>
    </div>
  );
}
