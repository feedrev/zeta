import React from 'react';
import Icon from '../Icons.jsx';
import CodeEditor from './CodeEditor.jsx';
import ScenarioTabs from './ScenarioTabs.jsx';

export default function ScenarioEditor({ side, project, panel, kind, canCollapse, onRestoreOther }) {
  const tab = panel.tabs.find((item) => item.id === panel.activeDocuments[kind]);
  const doc = tab ? panel.documents[tab.id] : null;
  const editorId = `${side}-${project.id}-${kind}-editor`;
  const label = kind === 'mapping' ? 'Mapping' : 'Ответы';
  const otherLabel = kind === 'mapping' ? 'ответов' : 'mappings';
  const dirty = doc && panel.isDirty(doc.id);

  return (
    <section className="scenario-editor" aria-label={`Редактор ${kind === 'mapping' ? 'mappings' : 'ответов'}`}>
      <div className="scenario-editor-heading">
        <span className="editor-kind-label">{label}</span>
        <ScenarioTabs panel={panel} editorId={editorId} kind={kind} />
        <button type="button" className={`icon-button editor-save${dirty ? ' is-dirty' : ''}`}
          disabled={!dirty} title="Сохранить в памяти страницы (Ctrl+S / Cmd+S)"
          aria-label={`Сохранить ${kind === 'mapping' ? 'mapping' : 'ответ'} в памяти страницы`}
          onClick={() => panel.saveDocument(doc.id, panel.valueFor(doc.id))}><Icon name="save" /></button>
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
      {doc ? (
        <>
          <div className="editor-context" title={`${doc.scenarioName} / ${doc.stubName} / ${doc.fileName}`}>
            {doc.scenarioName} / {doc.stubName} · {doc.label} · {doc.fileName}
          </div>
          <div className="scenario-editor-document" role="tabpanel" id={editorId}
            aria-labelledby={`${editorId}-tab-${encodeURIComponent(doc.id)}`}>
            <CodeEditor document={doc} session={tab.editorSession} value={panel.valueFor(doc.id)}
              onChange={(value) => panel.changeDocument(doc.id, value)}
              onSave={(value) => panel.saveDocument(doc.id, value)} />
          </div>
          <footer className="scenario-editor-footer">
            <span>{doc.format}</span>
            <span role="status">{dirty ? 'Несохранённые изменения' : 'Сохранено в памяти страницы'}</span>
          </footer>
        </>
      ) : <p className="scenario-editor-empty">Выберите {kind === 'mapping' ? 'Mapping' : 'Ответ'} у заглушки в дереве.</p>}
    </section>
  );
}
