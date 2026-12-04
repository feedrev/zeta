import React from 'react';
import Icon from '../Icons.jsx';
import DocumentTabs from '../components/DocumentTabs.jsx';
import CodeEditor from '../scenarios/CodeEditor.jsx';
import { libraryPath } from '../components/libraryModel.js';

export default function ContractFileEditor({ side, projectId, entries, panel }) {
  const entry = entries[panel.activeId];
  const tab = panel.tabs.find((item) => item.id === panel.activeId);
  const editorId = `${side}-${projectId}-contract-editor`;
  const document = entry ? { ...entry, label: 'Контракт', fileName: libraryPath(entries, entry.id) } : null;
  const tabs = panel.tabs.map((tab) => ({ id: tab.id, label: entries[tab.id].name,
    title: libraryPath(entries, tab.id), dirty: panel.isDirty(tab.id) }));
  return (
    <section className="scenario-editor contract-file-editor" aria-label="Редактор файла контракта">
      <div className="scenario-editor-heading">
        <DocumentTabs tabs={tabs} activeId={panel.activeId} editorId={editorId} label="Открытые файлы контрактов"
          onSelect={panel.openFile} onClose={panel.closeFile} />
        <button type="button" className="icon-button editor-save" disabled={!entry || !panel.isDirty(entry.id)}
          title="Сохранить файл в памяти страницы (Ctrl+S / Cmd+S)" aria-label="Сохранить файл контракта"
          onClick={() => panel.saveFile(entry.id, panel.valueFor(entry.id))}><Icon name="save" /></button>
      </div>
      {entry ? <>
        <div className="editor-context" title={document.fileName}>{document.fileName} · {entry.format}</div>
        <div className="scenario-editor-document" id={editorId} role="tabpanel"
          aria-labelledby={`${editorId}-tab-${encodeURIComponent(entry.id)}`}>
          <CodeEditor document={document} session={tab.editorSession} value={panel.valueFor(entry.id)}
            onChange={(content) => panel.changeFile(entry.id, content)} onSave={(content) => panel.saveFile(entry.id, content)} />
        </div>
        <footer className="scenario-editor-footer"><span>{entry.format === 'YAML' ? 'YAML · без подсветки' : entry.format}</span>
          <span role="status">{panel.isDirty(entry.id) ? 'Несохранённые изменения' : 'Сохранено в памяти страницы'}</span></footer>
      </> : <p className="scenario-editor-empty">Выберите файл контракта в дереве.</p>}
    </section>
  );
}
