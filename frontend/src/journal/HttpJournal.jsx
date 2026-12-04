import React, { useMemo, useRef } from 'react';
import { Group, Panel, Separator } from 'react-resizable-panels';
import Icon from '../Icons.jsx';
import ClipboardStatus from '../components/ClipboardStatus.jsx';
import ContentViewer from './ContentViewer.jsx';
import { contentFormat, historyKey, historyLabel, historyScopes } from './journalModel.js';

const tabs = ['request', 'response', 'mapping'];
const labels = { request: 'Запрос', response: 'Ответ', mapping: 'Mapping' };

// Table, detail tabs, body-only view and resizable stack adapted from legacy HttpJournal.
// The HTTP/loading/retry layer is intentionally absent from this in-memory prototype.
export default function HttpJournal({ side, journal, panel, project, clipboard, onFindAnswer, onCopyResponse }) {
  const tabButtons = useRef({});
  const data = panel.selected;
  const prefix = `${side}-journal`;
  const listId = `${prefix}-list`;
  const detailsId = `${prefix}-details`;
  const jsonId = `${prefix}-json-panel`;
  const scopes = historyScopes(journal.entries);
  if (!scopes.some((scope) => scope.key === panel.scope.key)) scopes.push(panel.scope);
  const rows = panel.rows.slice(panel.offset, panel.offset + 25);
  const scopeEntries = journal.entries.filter((entry) => historyKey(entry) === panel.scope.key);
  const hasSelection = Boolean(data);
  const defaultLayout = useMemo(() => hasSelection ? panel.layout ?? { [listId]: 50, [detailsId]: 50 }
    : { [listId]: 100 }, [hasSelection, panel.layout, listId, detailsId]);
  const chooseTab = (tab) => panel.patch({ tab });
  const onTabKeyDown = (event) => {
    if (!['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key)) return;
    event.preventDefault();
    const index = tabs.indexOf(panel.tab);
    const next = event.key === 'Home' ? tabs[0] : event.key === 'End' ? tabs.at(-1)
      : tabs[(index + (event.key === 'ArrowLeft' ? -1 : 1) + tabs.length) % tabs.length];
    chooseTab(next);
    tabButtons.current[next]?.focus();
  };
  const clear = () => {
    if (panel.scope.key === 'all' || !scopeEntries.length) return;
    if (!window.confirm(`Очистить «${panel.scope.label}»: ${scopeEntries.length} записей? Фильтр matched/unmatched не ограничивает очистку этой истории.`)) return;
    journal.clearHistory(panel.scope.key);
    panel.patch({ selectedId: null, offset: 0, message: 'Выбранная история очищена в памяти страницы.' });
  };

  const value = data?.[panel.tab];
  const bodyView = panel.bodyOnly && panel.tab !== 'mapping';
  const absentBody = bodyView && value?.body == null;
  const text = bodyView ? value?.body ?? ''
    : JSON.stringify(panel.tab === 'mapping' ? value?.definition ?? null : value, null, 2) ?? '';
  const format = bodyView ? contentFormat(value).toLowerCase() : 'json';

  return (
    <section className="http-journal" aria-label="HTTP-журнал Runtime">
      <div className="journal-controls">
        <select aria-label="История журнала" value={panel.scope.key}
          onChange={(event) => panel.chooseScope(scopes.find((scope) => scope.key === event.target.value))}>
          {scopes.map((scope) => <option key={scope.key} value={scope.key}>{scope.label}</option>)}
        </select>
        <div className="journal-actions">
          <select aria-label="Фильтр сопоставления" value={panel.filter}
            onChange={(event) => panel.chooseFilter(event.target.value)}>
            <option value="all">Все</option><option value="matched">Matched</option><option value="unmatched">Unmatched</option>
          </select>
          <button type="button" className="compact-button" disabled={panel.scope.key === 'all' || !scopeEntries.length}
            title={panel.scope.key === 'all' ? 'Для очистки выберите историю сценария или историю без сценария' : 'Очистить выбранную историю Runtime (демо)'}
            onClick={clear}>Очистить</button>
        </div>
      </div>
      <div className="journal-summary"><span>Runtime · демо</span><ClipboardStatus clipboard={clipboard} /></div>
      <div className="journal-workspace">
        <Group key={data ? 'details' : 'list'} orientation="vertical" id={`${prefix}-stack`}
          defaultLayout={defaultLayout} onLayoutChanged={(layout) => { if (data) panel.rememberLayout(layout); }}
          resizeTargetMinimumSize={{ fine: 8, coarse: 20 }}>
          <Panel id={listId} defaultSize="50%" minSize="20%">
            <div className="journal-scroll">
              <table className="request-table">
                <caption className="sr-only">Журнал сервисных HTTP/SOAP-запросов Runtime</caption>
                <thead><tr><th>Время</th><th>Метод / URL</th><th>Код</th></tr></thead>
                <tbody>{rows.map((row) => (
                  <tr key={row.id} data-request-id={row.id} tabIndex={0} aria-selected={data?.id === row.id}
                    className={data?.id === row.id ? 'is-selected' : ''}
                    onClick={() => panel.patch({ selectedId: row.id, message: null })}
                    onKeyDown={(event) => {
                      if (event.key === 'Enter' || event.key === ' ') { event.preventDefault(); panel.patch({ selectedId: row.id, message: null }); }
                    }}>
                    <td title={row.timestamp}>{new Date(row.timestamp).toLocaleTimeString()}</td>
                    <td><span className={`method method-${row.method.toLowerCase()}`}>{row.method}</span>
                      <span className="request-url" title={row.url}>{row.url}</span>
                      <span className={row.matched ? 'journal-matched' : 'journal-unmatched'}>{row.matched ? 'Matched' : 'Unmatched · Нет совпадения'}</span>
                      <span className="journal-row-origin" title={historyLabel(row)}>{historyLabel(row)}</span></td>
                    <td className={row.status >= 400 ? 'http-error' : 'http-success'}>{row.status ?? '—'}</td>
                  </tr>
                ))}</tbody>
              </table>
              {!rows.length && <p className="journal-note">Обращений нет</p>}
              <nav className="journal-pagination" aria-label="Страницы журнала">
                <button type="button" className="compact-button" disabled={!panel.offset}
                  onClick={() => panel.patch({ offset: Math.max(0, panel.offset - 25), selectedId: null })}>Назад</button>
                <span>{panel.offset + (rows.length ? 1 : 0)}–{panel.offset + rows.length} из {panel.rows.length}</span>
                <button type="button" className="compact-button" disabled={panel.offset + rows.length >= panel.rows.length}
                  onClick={() => panel.patch({ offset: panel.offset + 25, selectedId: null })}>Далее</button>
              </nav>
            </div>
          </Panel>
          {data && <>
            <Separator className="journal-separator" id={`${prefix}-resize`} aria-label="Изменить высоту списка и подробностей журнала" />
            <Panel id={detailsId} defaultSize="50%" minSize="20%">
              <section className="request-details" aria-label="Подробности HTTP-обращения">
                <header className="request-details-heading">
                  <div role="tablist" aria-label="Запрос, ответ или mapping" onKeyDown={onTabKeyDown}>
                    {tabs.map((name) => <button key={name} type="button" role="tab" id={`${prefix}-tab-${name}`}
                      ref={(element) => { tabButtons.current[name] = element; }} aria-selected={panel.tab === name}
                      aria-controls={jsonId} tabIndex={panel.tab === name ? 0 : -1} onClick={() => chooseTab(name)}>{labels[name]}</button>)}
                  </div>
                  <button type="button" className="close-details icon-button" aria-label="Закрыть подробности" title="Закрыть подробности"
                    onClick={() => panel.patch({ selectedId: null })}><Icon name="close" /></button>
                </header>
                <div className="journal-detail-origin" title={`${data.timestamp} · ${historyLabel(data)}`}>{data.method} {data.url} · {historyLabel(data)}</div>
                <div className="journal-detail-tools">
                  <span>{data.matched ? `Matched · ${data.mapping?.id ?? 'Снимок mapping недоступен'}` : 'Подходящий mapping не найден'}</span>
                  {panel.tab !== 'mapping' && <button type="button" className="compact-button" aria-pressed={panel.bodyOnly}
                    onClick={() => panel.patch({ bodyOnly: !panel.bodyOnly })}>Только тело</button>}
                  {panel.tab === 'mapping' && data.mapping && <span title={data.mapping.fileName}>Исторический снимок · {data.mapping.fileName}</span>}
                  {!data.matched && <button type="button" className="compact-button" onClick={() => onFindAnswer(data)}>Найти ответ</button>}
                  <button type="button" className="icon-button" disabled={typeof data.response?.body !== 'string'}
                    title={typeof data.response?.body === 'string' ? `Копировать тело ответа в буфер проекта «${project.name}»` : 'Тело ответа отсутствует'} aria-label="Копировать тело ответа из журнала"
                    onClick={() => { onCopyResponse(data); panel.patch({ message: `Тело ответа скопировано в буфер проекта «${project.name}».` }); }}><Icon name="copy" /></button>
                </div>
                <div className="request-json-panel" id={jsonId} role="tabpanel" aria-labelledby={`${prefix}-tab-${panel.tab}`}>
                  {panel.tab === 'mapping' && !data.mapping ? <p className="journal-note">
                    {data.matched ? 'Запрос сопоставлен, но исторический снимок mapping не сохранён.' : 'Для unmatched-запроса mapping отсутствует.'}
                  </p> : absentBody ? <p className="journal-note">Тело отсутствует.</p>
                    : <ContentViewer text={text} format={format} label={`${labels[panel.tab]}${bodyView ? ': тело' : ': данные'}`} />}
                </div>
              </section>
            </Panel>
          </>}
        </Group>
      </div>
      {panel.message && <p className="prototype-notice" role="status">{panel.message}</p>}
    </section>
  );
}
