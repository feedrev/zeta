import React, { useEffect, useMemo, useRef } from 'react';
import { Group, Panel, Separator } from 'react-resizable-panels';
import Icon from '../Icons.jsx';
import ContentViewer from './ContentViewer.jsx';
import { contentFormat } from './journalModel.js';

const tabs = ['request', 'response', 'mapping'];
const labels = { request: 'Запрос', response: 'Ответ', mapping: 'Сопоставление' };

function sourceLabel(entry) {
  if (!entry.matched) return 'Нет соответствующей заглушки';
  if (!entry.source) return 'Источник неизвестен';
  const { project, scenario, stub } = entry.source;
  return [project, scenario, stub].join(' / ');
}

function DetailContent({ panel, onOpen, busy }) {
  const { detail, tab, bodyOnly } = panel;
  if (!detail) return <p className="journal-note" role="status">Загрузка подробностей…</p>;
  if (detail.error) {
    return <p className="journal-note" role="alert">{detail.error}{' '}
      <button type="button" className="compact-button" onClick={() => panel.select(panel.selectedId)}>Повторить</button>
    </p>;
  }
  const { data } = detail;
  if (tab === 'mapping') {
    return (
      <div className="journal-note">
        <p>{data.matched ? 'Matched' : 'Unmatched'} · {sourceLabel(data)}</p>
        {data.source && !data.sourceAvailable && <p>Заглушка по историческому адресу недоступна.</p>}
        {data.mapping?.id && <p>Mapping ID · {data.mapping.id}</p>}
        {data.matched && data.source && data.sourceAvailable === true && <>
          <button type="button" className="compact-button" disabled={busy}
            onClick={onOpen}>Открыть текущую заглушку</button>
          <p>Откроется текущий mapping по историческому адресу. Снимок на момент запроса недоступен.</p>
        </>}
      </div>
    );
  }
  const value = data[tab];
  if (bodyOnly && value.body == null) return <p className="journal-note">Тело отсутствует.</p>;
  if (bodyOnly && value.body === '') return <p className="journal-note">Тело пустое.</p>;
  return <ContentViewer text={bodyOnly ? value.body : JSON.stringify(value, null, 2)}
    format={bodyOnly ? contentFormat(value).toLowerCase() : 'json'}
    label={labels[tab] + (bodyOnly ? ' · тело' : ' · данные')} />;
}

export default function HttpJournal({ side, panel, busy, project, onOpen, onClear }) {
  const tabButtons = useRef({});
  const data = panel.detail?.data;
  const opening = useRef(null);

  function checkSource() {
    opening.current = { project, id: data.id, refresh: panel.refresh, retry: panel.retry + 1 };
    panel.select(data.id);
  }

  // Reuse the detail request so selection changes and journal resets cancel navigation too.
  useEffect(() => {
    const request = opening.current;
    if (!request) return;
    if (busy || project !== request.project || panel.selectedId !== request.id ||
        panel.refresh !== request.refresh || panel.retry !== request.retry || panel.tab !== 'mapping') {
      opening.current = null;
      return;
    }
    if (!panel.detail) return;
    opening.current = null;
    if (data?.matched && data.source && data.sourceAvailable) onOpen(data.source);
  }, [busy, project, panel, data, onOpen]);

  const prefix = `${side}-journal`;
  const listId = `${prefix}-list`;
  const detailsId = `${prefix}-details`;
  const jsonId = `${prefix}-json-panel`;
  const page = panel.listing?.page;
  const rows = page?.requests ?? [];
  const hasSelection = Boolean(panel.selectedId);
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

  return (
    <section className="http-journal" aria-label="HTTP-журнал Runtime">
      <div className="journal-controls">
        <div className="journal-actions">
          <select aria-label="Фильтр сопоставления" value={panel.filter}
            onChange={(event) => panel.chooseFilter(event.target.value)}>
            <option value="all">Все</option><option value="matched">Matched</option><option value="unmatched">Unmatched</option>
          </select>
          <button type="button" className="compact-button" disabled={!panel.listing}
            onClick={panel.refreshList}>{panel.listing?.error ? 'Повторить' : 'Обновить'}</button>
          <button type="button" className="compact-button" disabled={busy}
            title="Очистить весь глобальный журнал" onClick={onClear}>Очистить</button>
        </div>
      </div>
      {panel.message && <p className="journal-note" role="status">{panel.message}</p>}
      <div className="journal-workspace">
        <Group key={hasSelection ? 'details' : 'list'} orientation="vertical" id={`${prefix}-stack`}
          defaultLayout={defaultLayout} onLayoutChanged={(layout) => { if (hasSelection) panel.rememberLayout(layout); }}
          resizeTargetMinimumSize={{ fine: 8, coarse: 20 }}>
          <Panel id={listId} defaultSize="50%" minSize="20%">
            <div className="journal-scroll">
              <table className="request-table">
                <caption className="sr-only">Журнал сервисных HTTP/SOAP-запросов Runtime</caption>
                <thead><tr><th>Время</th><th>Метод / URL</th><th>Код</th></tr></thead>
                <tbody>{rows.map((row) => (
                  <tr key={row.id} data-request-id={row.id} tabIndex={0} aria-selected={panel.selectedId === row.id}
                    className={panel.selectedId === row.id ? 'is-selected' : ''}
                    onClick={() => panel.select(row.id)}
                    onKeyDown={(event) => {
                      if (event.key === 'Enter' || event.key === ' ') { event.preventDefault(); panel.select(row.id); }
                    }}>
                    <td title={row.timestamp}>{new Date(row.timestamp).toLocaleTimeString()}</td>
                    <td><span className={`method method-${row.method.toLowerCase()}`}>{row.method}</span>
                      <span className="request-url" title={row.url}>{row.url}</span>
                      <span className={row.matched ? 'journal-matched' : 'journal-unmatched'}>{row.matched ? 'Matched' : 'Unmatched · Нет совпадения'}</span>
                      <span className="journal-row-origin" title={sourceLabel(row)}>{sourceLabel(row)}</span></td>
                    <td className={row.status == null ? '' : row.status >= 400 ? 'http-error' : 'http-success'}>{row.status ?? '—'}</td>
                  </tr>
                ))}</tbody>
              </table>
              {!panel.listing && <p className="journal-note" role="status">Загрузка журнала…</p>}
              {panel.listing?.error && <p className="journal-note" role="alert">{panel.listing.error}</p>}
              {page && !rows.length && <p className="journal-note">Обращений нет</p>}
              {page && rows.length > 0 && (
                <nav className="journal-pagination" aria-label="Страницы журнала">
                  <button type="button" className="compact-button" disabled={!page.offset}
                    onClick={() => panel.goTo(Math.max(0, page.offset - page.limit))}>Назад</button>
                  <span>{page.offset + 1}–{page.offset + rows.length} из {page.total}</span>
                  <button type="button" className="compact-button" disabled={!page.hasMore}
                    onClick={() => panel.goTo(page.offset + page.limit)}>Далее</button>
                </nav>
              )}
            </div>
          </Panel>
          {hasSelection && <>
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
                    onClick={() => panel.select(null)}><Icon name="close" /></button>
                </header>
                {data && <>
                  <div className="journal-detail-origin" title={data.timestamp}>{data.method} {data.url}</div>
                  {panel.tab !== 'mapping' && <div className="journal-detail-tools">
                    <span>{sourceLabel(data)}</span>
                    <button type="button" className="compact-button" aria-pressed={panel.bodyOnly}
                      onClick={() => panel.patch({ bodyOnly: !panel.bodyOnly })}>Только тело</button>
                  </div>}
                </>}
                <div className="request-json-panel" id={jsonId} role="tabpanel" aria-labelledby={`${prefix}-tab-${panel.tab}`}>
                  <DetailContent panel={panel} onOpen={checkSource} busy={busy} />
                </div>
              </section>
            </Panel>
          </>}
        </Group>
      </div>
    </section>
  );
}
