import React from 'react';
import { isDirty } from './mappingSave.js';
import Icon from '../Icons.jsx';
import CodeEditor from './CodeEditor.jsx';
import ScenarioTabs from './ScenarioTabs.jsx';

function DocumentContent({ tab, panel }) {
  if (tab.status === 'loading') return <p className="scenario-editor-empty" role="status">Загрузка…</p>;
  if (tab.status === 'error') {
    return (
      <div className="scenario-editor-empty" role="alert">
        {tab.message} <button type="button" className="compact-button" onClick={() => panel.retryDocument(tab)}>Повторить</button>
      </div>
    );
  }
  if (tab.format === 'BINARY') {
    return <p className="scenario-editor-empty">Тело ответа ({tab.bytes.length} байт) содержит двоичные данные или использует другую кодировку. Текстовый просмотр недоступен.</p>;
  }
  if (tab.kind === 'mapping') {
    return <CodeEditor document={tab} session={tab.editorSession} value={tab.text}
      onChange={text => panel.changeDocument(tab, text)}
      onSave={text => { if (!panel.saveBlocked) panel.saveDocument(tab, text); }} />;
  }
  if (tab.text === '') return <p className="scenario-editor-empty">Документ пуст</p>;
  return <CodeEditor document={tab} session={tab.editorSession} value={tab.text} readOnly />;
}

export default function ScenarioEditor({ side, project, panel, kind, canCollapse, onRestoreOther }) {
  const tab = panel.tabs.find((item) => item.id === panel.activeDocuments[kind]);
  const editorId = `${side}-${encodeURIComponent(project)}-${kind}-editor`;
  const label = kind === 'mapping' ? 'Mapping' : 'Ответы';
  const otherLabel = kind === 'mapping' ? 'ответов' : 'mappings';
  const dirty = tab && isDirty(tab);
  const context = tab && tab.address.scenario + ' / ' + tab.address.stub + ' · ' + tab.label;

  return (
    <section className="scenario-editor" aria-label={`Редактор ${kind === 'mapping' ? 'mappings' : 'ответов'}`}>
      <div className="scenario-editor-heading">
        <span className="editor-kind-label">{label}</span>
        <ScenarioTabs panel={panel} editorId={editorId} kind={kind} />
        {kind === 'mapping' && (
          <button type="button" className={'icon-button editor-save' + (dirty ? ' is-dirty' : '')}
            title="Сохранить mapping (Ctrl+S / Cmd+S)" aria-label="Сохранить mapping"
            disabled={!dirty || panel.saveBlocked} onClick={() => panel.saveDocument(tab, tab.text)}>
            <Icon name="save" />
          </button>
        )}
        {onRestoreOther && (
          <button type="button" className="icon-button editor-restore" onClick={onRestoreOther}
            title={`Восстановить редактор ${otherLabel}`} aria-label={`Восстановить редактор ${otherLabel}`}>
            <Icon name={kind === 'mapping' ? 'expandDown' : 'expandUp'} />
          </button>
        )}
        <button type="button" className="icon-button editor-collapse" disabled={!canCollapse}
          title={canCollapse ? `Свернуть редактор ${label}` : 'Нельзя свернуть единственный открытый редактор'}
          aria-label={`Свернуть редактор ${label}`} onClick={() => panel.collapseEditor(kind)}>
          <Icon name={kind === 'mapping' ? 'collapseUp' : 'collapseDown'} />
        </button>
      </div>
      {tab ? (
        <>
          <div className="editor-context" title={context}>{context}</div>
          <div className="scenario-editor-document" role="tabpanel" id={editorId}
            aria-labelledby={editorId + '-tab-' + encodeURIComponent(tab.id)}>
            <DocumentContent tab={tab} panel={panel} />
          </div>
          {tab.saveMessage && <div className="mapping-message" role="alert">{tab.saveMessage}</div>}
          <footer className="scenario-editor-footer">
            <span>{tab.format}</span>
            {kind === 'body' ? <span>Только чтение</span> : tab.status === 'ready' && (
              <span role="status">{tab.saving ? 'Сохранение…' : dirty ? 'Несохранённые изменения' : 'Нет изменений'}</span>
            )}
          </footer>
        </>
      ) : <p className="scenario-editor-empty">Выберите {kind === 'mapping' ? 'Mapping' : 'Ответ'} у заглушки в дереве.</p>}
    </section>
  );
}
