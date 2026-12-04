import React from 'react';
import CodeEditor from '../scenarios/CodeEditor.jsx';
import DocumentTabs from '../components/DocumentTabs.jsx';
import Icon from '../Icons.jsx';

export default function ResponseEditor({ side, projectId, panel, onCopy }) {
  const item = panel.items[panel.activeId];
  const tab = panel.tabs.find((tab) => tab.id === panel.activeId);
  const value = item ? panel.valueFor(item.id) : null;
  const readOnly = item?.source === 'scenario';
  const editorId = `${side}-${projectId}-responses-editor`;
  const tabs = panel.tabs.map((tab) => ({ id: tab.id, label: panel.items[tab.id].name,
    title: `${panel.items[tab.id].name} / ${panel.items[tab.id].origin}`, dirty: panel.isDirty(tab.id) }));

  return (
    <section className="scenario-editor response-editor" aria-label="Редактор ответа">
      <div className="scenario-editor-heading">
        <DocumentTabs tabs={tabs} activeId={panel.activeId} editorId={editorId} label="Открытые ответы"
          onSelect={panel.openResponse} onClose={panel.closeResponse} />
        <button type="button" className="icon-button editor-save" disabled={!item || readOnly || !panel.isDirty(item.id)}
          title="Сохранить пример в памяти страницы (Ctrl+S / Cmd+S)" aria-label="Сохранить пример"
          onClick={() => panel.saveResponse(item.id)}><Icon name="save" /></button>
        <button type="button" className="icon-button" disabled={!item} title="Копировать сохранённый ответ в буфер Zeta"
          aria-label="Копировать ответ" onClick={() => onCopy(item.id)}><Icon name="copy" /></button>
      </div>
      {item ? (
        <>
          <div className="editor-context" title={item.origin}>
            {readOnly ? `Из сценария · Только просмотр · ${item.origin}` : `Библиотека · ${item.origin}`}
          </div>
          {!readOnly && <div className="response-metadata">
            <input aria-label="Название примера" value={value.name}
              onChange={(event) => panel.changeResponse(item.id, { name: event.target.value })} />
            <details>
              <summary>{value.comment ? `Комментарий: ${value.comment.split('\n')[0]}` : 'Добавить комментарий'}</summary>
              <textarea rows={3} aria-label="Комментарий примера" value={value.comment}
                onChange={(event) => panel.changeResponse(item.id, { comment: event.target.value })} />
            </details>
          </div>}
          <div className="scenario-editor-document" role="tabpanel" id={editorId}
            aria-labelledby={`${editorId}-tab-${encodeURIComponent(item.id)}`}>
            <CodeEditor document={item} session={tab.editorSession} value={value.content} readOnly={readOnly}
              onChange={(content) => panel.changeResponse(item.id, { content })}
              onSave={(content) => panel.saveResponse(item.id, content)} />
          </div>
          <footer className="scenario-editor-footer"><span>{item.format}</span><span role="status">
            {readOnly ? 'Только просмотр' : panel.isDirty(item.id) ? 'Несохранённые изменения' : 'Сохранено в памяти страницы'}
          </span></footer>
        </>
      ) : <p className="scenario-editor-empty">Выберите ответ из списка или библиотеки.</p>}
    </section>
  );
}
