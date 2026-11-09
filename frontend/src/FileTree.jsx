import React, { createContext, useCallback, useContext, useEffect, useImperativeHandle, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { Tree } from 'react-arborist';
import Icon from './Icons.jsx';
import useDelayedIndicator from './useDelayedIndicator.js';
import { createActions, findNode, movePath, structuralMappings } from './fileTreeModel.js';

const TreeActions = createContext(null);
const labels = { folder: 'Создать папку', file: 'Создать файл', scenario: 'Создать сценарий' };

function matchingPaths(nodes, query) {
  return nodes.flatMap((node) => [
    ...(node.name.toLowerCase().includes(query) ? [node.id] : []),
    ...(node.children ? matchingPaths(node.children, query) : []),
  ]);
}

function TreeNode({ node, style }) {
  const { scenarioIds, activeScenario, openMenu, editing, setEditing, submitRename, readOnly, busy, remote, onOpen, searchMatch } = useContext(TreeActions);
  const isScenario = scenarioIds.includes(node.id);
  return (
    <div style={style} className={'tree-node' + (node.isSelected ? ' selected' : '') + (node.id === searchMatch ? ' search-match' : '')} title={node.id}
      onClick={(event) => node.handleClick(event)}
      onDoubleClick={(event) => {
        if (!event.target.closest('button, input') && !node.isInternal) onOpen?.(node.data);
      }} onContextMenu={(event) => openMenu(event, node.data)}>
      {node.isInternal ? (
        <button className={'disclosure icon-button' + (node.isOpen ? ' is-open' : '')} tabIndex={-1}
          aria-label={(node.isOpen ? 'Свернуть ' : 'Раскрыть ') + node.data.name}
          onClick={(event) => { event.stopPropagation(); node.toggle(); }}>
          <Icon name="chevron" />
        </button>
      ) : <span className="disclosure" />}
      <span className={'node-icon ' + (isScenario ? 'scenario-icon' : '')} aria-hidden="true">
        <Icon name={isScenario ? 'scenario' : node.isInternal ? 'folder' : node.data.name.toLowerCase().endsWith('.json') ? 'json' : 'file'} />
      </span>
      {editing?.id === node.id ? (
        <input className="tree-name-input" aria-label="Новое имя" disabled={busy} autoFocus value={editing.value}
          onFocus={(event) => event.target.select()} onClick={(event) => event.stopPropagation()}
          onChange={(event) => setEditing({ ...editing, value: event.target.value, error: '' })}
          onKeyDown={(event) => {
            event.stopPropagation();
            if (event.key === 'Enter') { event.preventDefault(); submitRename(); }
            if (event.key === 'Escape') { event.preventDefault(); setEditing(null); }
          }} />
      ) : <span className={'node-name' + (isScenario ? ' scenario-name' : '')}>{node.data.name}</span>}
      {node.id === activeScenario && <span className="active-dot" title="Активный сценарий" aria-label="Активный сценарий" />}
      {!readOnly && <button className="node-menu-button icon-button" aria-label={'Действия ' + node.data.name} aria-haspopup="menu"
        disabled={busy} onClick={(event) => openMenu(event, node.data)}><Icon name="more" /></button>}
    </div>
  );
}

export default function FileTree({
  ref, refreshDisabled = false, title, data, onSelect, onOpen, selection, scenarioIds = [], activeScenario, revealRequest,
  onCreate, onRename, onDelete, readOnly = false, loadState, onRefresh, busy = false, mutationStatus, renameWarning,
}) {
  const [query, setQuery] = useState('');
  const [searchOpen, setSearchOpen] = useState(false);
  const [navigation, setNavigation] = useState({ index: 0 });
  const [size, setSize] = useState({ width: 0, height: 0 });
  const [menu, setMenu] = useState(null);
  const [creating, setCreating] = useState(null);
  const [editing, setEditing] = useState(null);
  const [error, setError] = useState('');
  const [pendingReveal, setPendingReveal] = useState(null);
  const [submitting, setSubmitting] = useState(false);
  const showLoading = useDelayedIndicator(loadState?.status === 'loading');
  const inFlight = useRef(false);
  const restoredOpen = useRef({});
  const syncing = useRef(false);
  const [viewRevision, setViewRevision] = useState(0);
  const panel = useRef(null);
  const searchInput = useRef(null);
  const searchBlock = useRef(null);
  const container = useRef(null);
  const tree = useRef(null);
  const menuElement = useRef(null);
  const createInput = useRef(null);
  const matches = useMemo(() => query.trim() ? matchingPaths(data, query.trim().toLowerCase()) : [], [data, query]);
  const searchMatch = searchOpen ? matches[navigation.index % matches.length] ?? null : null;

  const closeSearch = useCallback(() => {
    setSearchOpen(false);
    setQuery('');
    setNavigation({ index: 0 });
  }, []);
  useEffect(() => {
    if (!searchOpen) return;
    const dismiss = (event) => { if (!searchBlock.current?.contains(event.target)) closeSearch(); };
    document.addEventListener('click', dismiss, true);
    return () => document.removeEventListener('click', dismiss, true);
  }, [searchOpen, closeSearch]);
  const navigate = (direction) => {
    if (!matches.length) return;
    // A fresh navigation also revisits a sole result after scrolling or collapsing its parent.
    setNavigation((current) => ({ index: (current.index + direction + matches.length) % matches.length }));
    searchInput.current?.focus();
  };

  useLayoutEffect(() => { if (searchOpen) searchInput.current?.focus(); }, [searchOpen]);
  useEffect(() => {
    if (searchMatch) tree.current?.scrollTo(searchMatch);
  }, [searchMatch, query, searchOpen, navigation, size.width > 0]);

  const searchKeyDown = (event) => {
    const input = event.target.closest('input, textarea, select, [contenteditable="true"]');
    if (input && input !== searchInput.current) return;
    if ((event.ctrlKey || event.metaKey) && (event.code === 'KeyF' || (!event.code && event.key.toLowerCase() === 'f'))) {
      event.preventDefault();
      event.stopPropagation();
      setSearchOpen(true);
      searchInput.current?.focus();
    } else if (searchOpen && event.key === 'Escape') {
      event.preventDefault();
      event.stopPropagation();
      closeSearch();
      panel.current?.focus({ preventScroll: true });
    }
  };

  useLayoutEffect(() => {
    const observer = new ResizeObserver(([entry]) => {
      setSize({ width: Math.floor(entry.contentRect.width), height: Math.floor(entry.contentRect.height) });
    });
    observer.observe(container.current);
    return () => observer.disconnect();
  }, []);

  const snapshot = () => ({ offset: tree.current?.scrollOffset ?? 0,
    openState: Object.entries({ ...tree.current?.openState, ...restoredOpen.current }) });
  useImperativeHandle(ref, () => ({ snapshot }));
  const refresh = () => { if (!refreshDisabled) return onRefresh(snapshot()); };
  const syncSelection = (id) => {
    const current = tree.current;
    if (!current) return;
    if ((id && current.selectedIds.size === 1 && current.selectedIds.has(id)) || (!id && !current.selectedIds.size)) return;
    // Arborist's controlled selection calls select(), which always scrolls.
    // setSelection() stores even a hidden id without opening or scrolling it.
    syncing.current = true;
    try {
      current.setSelection({ ids: id ? [id] : [], anchor: id ?? null, mostRecent: id ?? null });
      if (id) current.focus(id, { scroll: false });
    } finally { syncing.current = false; }
  };
  useEffect(() => {
    if (!revealRequest) return;
    if (revealRequest.openState) restoredOpen.current = Object.fromEntries(revealRequest.openState);
    setPendingReveal(revealRequest);
  }, [revealRequest]);

  useEffect(() => {
    const current = tree.current;
    if (!current) return;
    syncing.current = true;
    try {
      const states = restoredOpen.current;
      for (const [id, open] of Object.entries(states)) {
        if (findNode(data, id)) open ? current.open(id) : current.close(id);
      }
      restoredOpen.current = {};
    } finally { syncing.current = false; }
    syncSelection(selection);
    if (!pendingReveal) return;
    if (pendingReveal.kind !== 'reveal') {
      if (pendingReveal.offset !== undefined) current.scrollToOffset(pendingReveal.offset);
      setPendingReveal(null);
      return;
    }
    const id = pendingReveal.id;
    if (!findNode(data, id)) { setPendingReveal(null); return; }
    current.openParents(id);
    // onToggle triggers the next parent render; after that commit get(id)
    // resolves the visible row. Only explicit navigation calls scrollTo.
    if (!current.get(id)) return;
    syncSelection(id);
    current.scrollTo(id);
    setPendingReveal(null);
  }, [selection, pendingReveal, data, size.width > 0, viewRevision]);

  useEffect(() => {
    if (creating) createInput.current?.focus();
  }, [creating?.type, creating?.parentId]);

  useEffect(() => {
    if (!menu) return;
    menuElement.current?.querySelector('button')?.focus();
    const dismiss = (event) => {
      if (!menuElement.current?.contains(event.target)) setMenu(null);
    };
    const escape = (event) => { if (event.key === 'Escape') setMenu(null); };
    document.addEventListener('mousedown', dismiss);
    document.addEventListener('keydown', escape);
    return () => {
      document.removeEventListener('mousedown', dismiss);
      document.removeEventListener('keydown', escape);
    };
  }, [menu]);

  const openMenu = (event, node = null) => {
    event.preventDefault();
    event.stopPropagation();
    if (readOnly || busy || inFlight.current) return;
    const rect = event.currentTarget.getBoundingClientRect();
    setError('');
    setMenu({
      id: node?.id ?? null,
      x: Math.max(8, Math.min(event.type === 'contextmenu' ? event.clientX : rect.left, window.innerWidth - 198)),
      y: Math.max(8, Math.min(event.type === 'contextmenu' ? event.clientY : rect.bottom, window.innerHeight - 170)),
    });
  };
  const startCreate = (type, parentId) => {
    setMenu(null);
    setEditing(null);
    setCreating({ type, parentId, value: '', error: '' });
  };
  const submitCreate = async (event) => {
    event.preventDefault();
    if (busy || inFlight.current) return;
    inFlight.current = true;
    setSubmitting(true);
    const view = snapshot();
    try {
      const result = await onCreate(creating.parentId, creating.type, creating.value, view);
      setCreating(null);
      if (!result?.viewHandled && result) setPendingReveal({ kind: 'reveal', id: result });
    } catch (failure) {
      setCreating((current) => current && { ...current, error: failure.message });
    } finally { inFlight.current = false; setSubmitting(false); }
  };
  const submitRename = async () => {
    if (busy || inFlight.current) return;
    inFlight.current = true;
    setSubmitting(true);
    try {
      const oldId = editing.id;
      const view = snapshot();
      const result = await onRename(oldId, editing.value, view);
      setEditing(null);
      if (!result?.viewHandled) {
        restoredOpen.current = Object.fromEntries(view.openState.map(([id, open]) => [movePath(id, oldId, result.id), open]));
        setPendingReveal({ kind: 'restore', offset: view.offset });
      }
    } catch (failure) {
      setEditing((current) => current && { ...current, error: failure.message });
    } finally { inFlight.current = false; setSubmitting(false); }
  };
  const submitDelete = async (id) => {
    if (busy || inFlight.current) return;
    setMenu(null);
    setEditing(null);
    inFlight.current = true;
    setSubmitting(true);
    const view = snapshot();
    try {
      const deleted = await onDelete(id, view);
      if (deleted?.viewHandled) return;
      if (deleted && onRefresh) setPendingReveal({ kind: 'restore', offset: view.offset });
    } catch (failure) { setError(failure.message); }
    finally { inFlight.current = false; setSubmitting(false); }
  };
  const target = menu?.id ? findNode(data, menu.id) : null;
  const allowedCreate = onCreate && menu && (!menu.id || target?.children) ? createActions(title, data, menu.id) : [];
  const protectedNode = target && title === 'scenarios' && structuralMappings(data, target.id);
  const context = { scenarioIds, activeScenario, openMenu, editing, setEditing, submitRename, readOnly, busy: busy || submitting, remote: Boolean(onRefresh), onOpen, searchMatch };

  return (
    <TreeActions.Provider value={context}>
      <section className="file-panel" aria-label={'Дерево ' + title} ref={panel} tabIndex={-1} onKeyDownCapture={searchKeyDown}>
        <header className="panel-heading">
          {searchOpen ? <div className="tree-search" ref={searchBlock}>
            <span className="tree-search-icon" aria-hidden="true"><Icon name="search" /></span>
            <input ref={searchInput} type="search" aria-label={'Поиск в ' + title} value={query}
              onChange={(event) => { setQuery(event.target.value); setNavigation({ index: 0 }); }}
              onKeyDown={(event) => {
                if (event.key !== 'Enter') return;
                event.preventDefault();
                event.stopPropagation();
                navigate(event.shiftKey ? -1 : 1);
              }} />
            <div className="tree-search-navigation">
              <button type="button" className="tree-search-nav icon-button" aria-label="Предыдущее совпадение"
                title="Предыдущее совпадение (Shift+Enter)" disabled={!matches.length} onClick={() => navigate(-1)}><Icon name="arrowUp" /></button>
              <button type="button" className="tree-search-nav icon-button" aria-label="Следующее совпадение"
                title="Следующее совпадение (Enter)" disabled={!matches.length} onClick={() => navigate(1)}><Icon name="arrowDown" /></button>
            </div>
            {query.trim() && !matches.length && <span className="tree-search-status" role="status" title="Нет совпадений">Нет совпадений</span>}
          </div> : <span>{title}/</span>}
          <div className="tree-heading-actions">
            {onRefresh && <button className={'tree-refresh-button icon-button' + (showLoading ? ' is-loading' : '')} aria-label={'Обновить дерево ' + title}
              title="Обновить корневой каталог" disabled={refreshDisabled || loadState?.status === 'loading' || Boolean(mutationStatus) || submitting} onClick={refresh}><Icon name="refresh" /></button>}
            <button className="tree-add-button icon-button" aria-label={'Создать элемент в ' + title} aria-haspopup="menu"
              title={readOnly ? 'Изменение структуры пока недоступно' : 'Создать элемент'} disabled={readOnly || busy || submitting}
              aria-expanded={Boolean(menu && menu.id === null)} onClick={(event) => openMenu(event)}><Icon name="plus" /></button>
          </div>
        </header>
        {onRefresh && <div className="tree-load-state">
          {mutationStatus && <p className="sr-only" role="status">{mutationStatus}</p>}
          {loadState?.status === 'loading' && <p className="sr-only" role="status">Загрузка дерева…</p>}
          {loadState?.error && <div role="alert"><span>{loadState.error}</span>
            <button aria-label={'Повторить загрузку ' + title + '/'} disabled={refreshDisabled || Boolean(mutationStatus) || submitting} onClick={refresh}>Повторить</button>
          </div>}
        </div>}
        {creating && (
          <form className="tree-create-form" onSubmit={submitCreate}>
            <label htmlFor={'new-entry-' + title} title={creating.parentId ?? title + '/'}>
              {labels[creating.type]} · {creating.parentId ?? title + '/'}
            </label>
            <input id={'new-entry-' + title} ref={createInput} className="tree-name-input"
              aria-label="Имя нового элемента" disabled={busy || submitting} value={creating.value}
              onChange={(event) => setCreating({ ...creating, value: event.target.value, error: '' })}
              onKeyDown={(event) => {
                if (event.key === 'Escape') { event.preventDefault(); setCreating(null); }
              }} />
            <button type="submit" className="icon-button" disabled={busy || submitting} aria-label="Подтвердить создание"><Icon name="check" /></button>
            <button type="button" className="icon-button" disabled={submitting} aria-label="Отменить создание" onClick={() => setCreating(null)}><Icon name="close" /></button>
          </form>
        )}
        {editing && renameWarning && <p className="tree-operation-warning">{renameWarning}</p>}
        {(creating?.error || editing?.error || error) && <p className="tree-error" role="alert">{creating?.error || editing?.error || error}</p>}
        <div className="tree-container" ref={container}>
          {size.width > 0 && size.height > 0 && (
            <Tree ref={tree} data={data} width={size.width} height={size.height}
              rowHeight={24} indent={12} paddingTop={4} paddingBottom={4} openByDefault={!onRefresh}
              disableDrag disableDrop disableEdit disableMultiSelection disableDeselectOnClick
              onToggle={() => setViewRevision((revision) => revision + 1)}
              onSelect={(nodes) => { if (!syncing.current && nodes[0]) onSelect(nodes[0].data); }}>
              {TreeNode}
            </Tree>
          )}
          {onRefresh && !data.length && loadState?.status === 'ready' && <p className="tree-empty">Каталог пуст</p>}
        </div>
      </section>
      {menu && createPortal(
        <div className="tree-context-menu" role="menu" aria-label={'Действия ' + (target?.name ?? title)}
          ref={menuElement} style={{ left: menu.x, top: menu.y }}
          onKeyDown={(event) => {
            if (!['ArrowDown', 'ArrowUp'].includes(event.key)) return;
            event.preventDefault();
            const buttons = [...event.currentTarget.querySelectorAll('button')];
            const index = buttons.indexOf(document.activeElement);
            buttons[(index + (event.key === 'ArrowDown' ? 1 : buttons.length - 1)) % buttons.length]?.focus();
          }}>
          {allowedCreate.map((type) => <button key={type} role="menuitem" disabled={busy || submitting} onClick={() => startCreate(type, menu.id)}>{labels[type]}</button>)}
          {target && !protectedNode && <>
            {onRename && <button role="menuitem" disabled={busy || submitting} onClick={() => { setMenu(null); setCreating(null); setEditing({ id: target.id, value: target.name, error: '' }); }}>Переименовать</button>}
            {onDelete && <button role="menuitem" disabled={busy || submitting} onClick={() => submitDelete(target.id)}>Удалить</button>}
          </>}
          {!allowedCreate.length && (!target || protectedNode || (!onRename && !onDelete)) && <span>Нет доступных действий</span>}
        </div>, document.body,
      )}
    </TreeActions.Provider>
  );
}
