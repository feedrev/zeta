import React, { useEffect, useImperativeHandle, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { Group, Panel, Separator } from 'react-resizable-panels';
import { basicSetup } from 'codemirror';
import Icon from './Icons.jsx';
import { EditorState } from '@codemirror/state';
import { EditorView } from '@codemirror/view';
import { json } from '@codemirror/lang-json';
import { xml } from '@codemirror/lang-xml';
import { readJournal, readJournalDetail, clearJournal } from './journalApi.js';
import { editorHighlighting } from './editorHighlighting.js';

const viewerTheme = EditorView.theme({
  '&': { height: '100%', fontSize: '11px' },
  '.cm-scroller': { overflow: 'auto', fontFamily: 'Consolas, "Liberation Mono", monospace' },
  '.cm-content': { padding: '7px 0' },
  '.cm-line': { padding: '0 8px' },
  '&.cm-focused': { outline: 'none' },
});

function ContentViewer({ text, format, label }) {
  const host = useRef(null);
  useLayoutEffect(() => {
    const view = new EditorView({
      parent: host.current,
      state: EditorState.create({
        doc: text,
        extensions: [
          basicSetup, ...(format === 'json' ? [json()] : format === 'xml' ? [xml()] : []), viewerTheme, editorHighlighting,
          EditorState.readOnly.of(true), EditorView.editable.of(false),
          EditorView.contentAttributes.of({ 'aria-label': label, 'aria-readonly': 'true', tabindex: '0' }),
        ],
      }),
    });
    const observer = new ResizeObserver(() => view.requestMeasure());
    observer.observe(host.current);
    return () => { observer.disconnect(); view.destroy(); };
  }, [text, format, label]);
  return <div className="request-json" ref={host} />;
}

const tabs = ['request', 'response', 'mapping'];
const labels = { request: 'Запрос', response: 'Ответ', mapping: 'Mapping' };

export default function HttpJournal({ ref, scenario = null, scenarios = [], onOpenMapping, refreshDisabled = false, onBusyChange }) {
  const [filter, setFilter] = useState(scenario ?? '');
  const unmatched = false;
  const [offset, setOffset] = useState(0);
  const [refresh, setRefresh] = useState(0);
  const [catalog, setCatalog] = useState([]);
  const [listing, setListing] = useState(null);
  const [selection, setSelection] = useState(null);
  const [details, setDetails] = useState(null);
  const [detailRetry, setDetailRetry] = useState(0);
  const [tab, setTab] = useState('request');
  const [bodyOnly, setBodyOnly] = useState(false);
  const [clearing, setClearing] = useState(null);
  const [fileError, setFileError] = useState(null);
  const listRequest = useRef(null);
  const detailRequest = useRef(null);
  const clearRequest = useRef(null);
  const tabButtons = useRef({});
  const refreshCompletion = useRef(null);
  const scope = JSON.stringify([filter, unmatched, offset, refresh]);
  const currentScope = useRef(scope);
  currentScope.current = scope;

  // Tree selection changes the viewed history. Activation alone does not change this prop.
  useEffect(() => { if (scenario) { setFilter(scenario); setOffset(0); } }, [scenario]);
  useEffect(() => {
    const controller = new AbortController();
    listRequest.current = controller;
    setListing({ scope, status: 'loading' });
    setSelection(null);
    setFileError(null);
    readJournal(filter, unmatched, offset, controller.signal).then(data => {
      if (controller.signal.aborted || listRequest.current !== controller || currentScope.current !== scope) return;
      setCatalog(data.scenarios);
      setListing({ scope, status: 'ready', ...data });
    }).catch(error => {
      if (!controller.signal.aborted && listRequest.current === controller && currentScope.current === scope)
        setListing({ scope, status: 'error', error: error.message });
    }).finally(() => {
      if (!controller.signal.aborted && listRequest.current === controller && currentScope.current === scope) {
        refreshCompletion.current?.();
        refreshCompletion.current = null;
      }
    });
    return () => controller.abort();
  }, [scope]); // scope contains the full request identity

  const selected = selection?.scope === scope ? selection.id : null;
  useEffect(() => {
    setFileError(null);
    if (!selected) { setDetails(null); return; }
    const controller = new AbortController();
    detailRequest.current = controller;
    setDetails({ id: selected, scope, status: 'loading' });
    readJournalDetail(selected, controller.signal).then(data => {
      if (!controller.signal.aborted && detailRequest.current === controller && currentScope.current === scope)
        setDetails({ id: selected, scope, status: 'ready', data });
    }).catch(error => {
      if (!controller.signal.aborted && detailRequest.current === controller && currentScope.current === scope)
        setDetails({ id: selected, scope, status: 'error', error: error.status === 404
          ? 'Запись удалена или вытеснена из журнала. Обновите список.' : error.message });
    });
    return () => controller.abort();
  }, [selected, scope, detailRetry]);
  useEffect(() => () => {
    clearRequest.current?.abort();
    refreshCompletion.current?.();
    refreshCompletion.current = null;
  }, []);

  const ready = listing?.scope === scope && listing.status === 'ready';
  const loading = listing?.scope !== scope || listing.status === 'loading';
  const rows = ready ? listing.requests : [];
  const detail = details?.id === selected && details.scope === scope ? details : null;
  const data = detail?.status === 'ready' ? detail.data : null;
  const options = [...new Set([...scenarios, ...catalog, ...(filter ? [filter] : [])])].sort();
  const clearBusy = clearing?.scope === scope && clearing.status === 'loading';
  const defaultLayout = useMemo(() => selected
    ? { 'journal-list': 50, 'journal-details': 50 } : { 'journal-list': 100 }, [Boolean(selected)]);
  const reload = () => { setOffset(0); setRefresh(value => value + 1); };
  useEffect(() => { onBusyChange?.(loading || clearBusy); }, [loading, clearBusy, onBusyChange]);
  useImperativeHandle(ref, () => ({
    isBusy: () => loading || clearBusy || Boolean(refreshCompletion.current),
    refresh: () => {
      if (loading || clearBusy || refreshCompletion.current) return;
      return new Promise((resolve) => { refreshCompletion.current = resolve; reload(); });
    },
  }));
  const choose = value => { setFilter(value); setOffset(0); };
  const onTabKeyDown = event => {
    if (!['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key)) return;
    event.preventDefault();
    const index = tabs.indexOf(tab);
    const next = event.key === 'Home' ? tabs[0] : event.key === 'End' ? tabs.at(-1)
      : tabs[(index + (event.key === 'ArrowLeft' ? -1 : 1) + tabs.length) % tabs.length];
    setTab(next); tabButtons.current[next].focus();
  };
  const clear = async () => {
    if (!window.confirm('Очистить журнал: ' + (filter || 'без сценария') + '?')) return;
    clearRequest.current?.abort();
    const controller = new AbortController();
    clearRequest.current = controller;
    setClearing({ scope, status: 'loading' });
    try {
      await clearJournal(filter, controller.signal);
      if (!controller.signal.aborted && currentScope.current === scope) {
        setClearing(null); reload();
      }
    } catch (error) {
      if (!controller.signal.aborted && currentScope.current === scope)
        setClearing({ scope, status: 'error', error: error.message + ' Обновите журнал перед повторной очисткой.' });
    }
  };
  const openMapping = async () => {
    setFileError(null);
    const request = detailRequest.current;
    try { await onOpenMapping(data.mapping.file.path); }
    catch (error) {
      if (currentScope.current === scope && detailRequest.current === request && !request?.signal.aborted)
        setFileError('Файл недоступен. Сохранённый mapping остаётся в журнале. ' + error.message);
    }
  };

  let value = data?.[tab];
  let text = JSON.stringify(tab === 'mapping' ? value?.definition ?? null : value, null, 2) ?? '';
  let format = 'json';
  if (bodyOnly && tab !== 'mapping') {
    text = typeof value?.body === 'string' ? value.body : value?.body == null ? '' : JSON.stringify(value.body, null, 2);
    format = /^\s*</.test(text) ? 'xml' : /^\s*[{[]/.test(text) ? 'json' : 'text';
  }

  return (
    <section className="http-journal" aria-label="HTTP-журнал">
      <header className="panel-heading journal-heading"><span>HTTP-журнал</span></header>
      <div className="journal-controls">
        <select aria-label="Сценарий журнала" disabled={refreshDisabled} value={filter} onChange={event => choose(event.target.value)}>
          <option value="">Без сценария</option>
          {options.map(path => <option key={path} value={path}>{path}</option>)}
        </select>
        <div className="journal-actions">
          <button className="icon-button" onClick={reload} disabled={refreshDisabled || clearBusy} aria-label="Обновить журнал"><Icon name="refresh" /></button>
          <button onClick={clear} disabled={refreshDisabled || loading || clearBusy}>Очистить</button>
        </div>
        {clearing?.scope === scope && clearing.status === 'error' && <p role="alert">{clearing.error}</p>}
      </div>
      <div className="journal-workspace">
        <Group orientation="vertical" id="journal-stack" defaultLayout={defaultLayout} resizeTargetMinimumSize={{ fine: 8, coarse: 20 }}>
          <Panel id="journal-list" defaultSize="50%" minSize="20%">
            <div className="journal-scroll" aria-busy={loading}>
              {loading && <p className="journal-note" role="status">Загрузка журнала…</p>}
              {listing?.scope === scope && listing.status === 'error' && <div className="journal-message" role="alert">
                {listing.error} <button disabled={refreshDisabled} onClick={reload}>Повторить загрузку журнала</button>
              </div>}
              <table className="request-table">
                <caption className="sr-only">Журнал сервисных HTTP/SOAP-запросов</caption>
                <thead><tr><th>Время</th><th>Метод / URL</th><th>Код</th></tr></thead>
                <tbody>{rows.map(row => (
                  <tr key={row.id} data-request-id={row.id} tabIndex={0} aria-selected={selected === row.id}
                    className={selected === row.id ? 'is-selected' : ''}
                    onClick={() => setSelection({ scope, id: row.id })}
                    onKeyDown={event => { if (event.key === 'Enter' || event.key === ' ') { event.preventDefault(); setSelection({ scope, id: row.id }); } }}>
                    <td title={row.timestamp}>{new Date(row.timestamp).toLocaleTimeString()}</td>
                    <td><span className={'method method-' + row.method.toLowerCase()}>{row.method}</span>
                      <span className="request-url" title={row.url}>{row.url}</span>
                      {!row.matched && <span className="journal-unmatched">Нет совпадения</span>}</td>
                    <td className={row.status >= 400 ? 'http-error' : 'http-success'}>{row.status ?? '—'}</td>
                  </tr>
                ))}</tbody>
              </table>
              {ready && !rows.length && <p className="journal-note">Обращений нет</p>}
              {ready && <nav className="journal-pagination" aria-label="Страницы журнала">
                <button disabled={refreshDisabled || !offset} onClick={() => setOffset(value => Math.max(0, value - 25))}>Назад</button>
                <span>{offset + (rows.length ? 1 : 0)}–{offset + rows.length} из {listing.total}</span>
                <button disabled={refreshDisabled || !listing.hasMore} onClick={() => setOffset(value => value + 25)}>Далее</button>
              </nav>}
            </div>
          </Panel>
          {selected && <>
            <Separator className="separator horizontal" id="resize-journal" />
            <Panel id="journal-details" defaultSize="50%" minSize="20%">
              <section className="request-details" aria-label="Подробности HTTP-обращения">
                <header className="request-details-heading">
                  <div role="tablist" aria-label="Запрос, ответ или mapping" onKeyDown={onTabKeyDown}>
                    {tabs.map(name => <button key={name} role="tab" id={'journal-tab-' + name}
                      ref={element => { tabButtons.current[name] = element; }} aria-selected={tab === name}
                      aria-controls="journal-json-panel" tabIndex={tab === name ? 0 : -1} onClick={() => setTab(name)}>{labels[name]}</button>)}
                  </div>
                  <button className="close-details icon-button" aria-label="Закрыть подробности" title="Закрыть подробности" onClick={() => setSelection(null)}><Icon name="close" /></button>
                </header>
                {!data && detail?.status !== 'error' && <p role="status" className="journal-note">Загрузка подробностей…</p>}
                {detail?.status === 'error' && <div role="alert" className="journal-message">{detail.error}
                  <button onClick={() => setDetailRetry(value => value + 1)}>Повторить загрузку записи</button>
                </div>}
                {data && <>
                  <div className="journal-detail-tools">
                    {!data.matched ? <span>Подходящий mapping не найден</span> : <span title={data.mapping?.id}>Mapping: {data.mapping?.id}</span>}
                    {tab !== 'mapping' && <button aria-pressed={bodyOnly} onClick={() => setBodyOnly(value => !value)}>Только тело</button>}
                    {tab === 'mapping' && data.mapping?.file && <>
                      <span title={data.mapping.file.path}>{data.mapping.file.path}</span>
                      {data.mapping.file.available && onOpenMapping
                        ? <button onClick={openMapping}>Открыть исходный файл</button>
                        : <span>Исходный файл недоступен</span>}
                    </>}
                    {fileError && <p role="alert">{fileError}</p>}
                  </div>
                  <div className="request-json-panel" id="journal-json-panel" role="tabpanel" aria-labelledby={'journal-tab-' + tab}>
                    <ContentViewer text={text} format={format} label={labels[tab] + (bodyOnly && tab !== 'mapping' ? ': тело' : ': данные')} />
                  </div>
                </>}
              </section>
            </Panel>
          </>}
        </Group>
      </div>
    </section>
  );
}
