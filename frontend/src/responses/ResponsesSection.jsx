import React from 'react';
import { Cell, Grid, Gridline } from 'react-resizable-panels';
import Icon from '../Icons.jsx';
import ClipboardStatus from '../components/ClipboardStatus.jsx';
import ResponseLibrary from './ResponseLibrary.jsx';
import ResponseResults from './ResponseResults.jsx';
import ResponseEditor from './ResponseEditor.jsx';
import LibraryEntryForm from './LibraryEntryForm.jsx';
import { filterResponses, libraryPath } from './responseModel.js';
import { journalCandidates } from '../journal/journalModel.js';
import GenerationWorkspace from '../generation/GenerationWorkspace.jsx';

const columns = [
  { id: 'selection', defaultSize: '40%', minSize: '20%' },
  { id: 'editor', defaultSize: '60%', minSize: '20%' },
];
const rows = [{ id: 'responses' }];

export default function ResponsesSection({ side, project, panel, demo, contracts, operations, generation }) {
  if (generation.open && generation.origin === 'responses') return <GenerationWorkspace
    side={side} project={project} entries={contracts.entries} operations={operations} generation={generation}
    clipboard={demo.clipboard} onCopy={demo.copyResponseSnapshot} />;
  const selected = demo.library[panel.selectedId];
  const parentId = selected?.type === 'folder' ? selected.id : selected?.parentId ?? null;
  const canPaste = demo.clipboard?.type === 'response' && demo.clipboard.projectId === project.id
    && (panel.selectedId === null || selected?.type === 'folder');
  const candidateItems = panel.requestContext ? Object.fromEntries(journalCandidates(panel.items, panel.requestContext)
    .map((item) => [item.id, item])) : panel.items;
  const results = filterResponses(candidateItems, panel.source, panel.query);
  const tree = panel.source === 'library' && !panel.query.trim() && !panel.requestContext;
  const destination = parentId ? libraryPath(demo.library, parentId) : 'Корень библиотеки';

  const create = (type) => panel.patch({ form: { mode: 'create', type, parentId, name: '', format: 'JSON' }, error: null });
  const submit = () => {
    const form = panel.form;
    const result = form.mode === 'rename'
      ? { error: demo.renameLibraryEntry(form.id, form.name) }
      : demo.createLibraryEntry(project.id, form.parentId, form.type, form.name, form.format);
    if (result.error) { panel.patch({ error: result.error }); return; }
    const id = result.id ?? form.id;
    panel.patch({ form: null, error: null, query: '', selectedId: id,
      collapsedFolders: { ...panel.collapsedFolders, [form.parentId]: false }, message: 'Изменения сохранены в памяти страницы.' });
    if (form.mode === 'create' && form.type === 'example') panel.openResponse(id);
  };
  const remove = () => {
    if (!selected || !window.confirm(`Удалить «${selected.name}»${selected.type === 'folder' ? ' со всем содержимым' : ''}? Вкладки удалённых примеров закроются в обеих панелях, их черновики будут потеряны.`)) return;
    demo.deleteLibraryEntry(selected.id);
    panel.patch({ selectedId: null, form: null, error: null, message: 'Объект удалён из библиотеки.' });
  };
  const paste = () => {
    const result = demo.pasteLibraryResponse(project.id, panel.selectedId);
    if (result.error) { panel.patch({ error: result.error }); return; }
    panel.patch({ query: '', error: null, message: `Вставлен независимый пример «${result.name}».`,
      collapsedFolders: { ...panel.collapsedFolders, [panel.selectedId]: false } });
    panel.openResponse(result.id);
  };
  const copy = (id) => {
    demo.copyResponse(id);
    panel.patch({ error: null, message: 'Сохранённый ответ скопирован в буфер Zeta.' });
  };

  return (
    <div className="responses-section">
      {panel.requestContext && <div className="journal-search-context">
        <div className="journal-search-summary" title={`${panel.requestContext.method} ${panel.requestContext.url}`}>
          Для запроса: <strong>{panel.requestContext.method}</strong> {panel.requestContext.url}
        </div>
        <span>История: {panel.requestContext.history} · Проект поиска: {project.name}</span>
        <span>Демо-кандидаты по формату {panel.requestContext.expectedFormat}; соответствие запросу не проверено.</span>
        <button type="button" className="compact-button" onClick={panel.resetRequestSearch}>Сбросить подбор</button>
      </div>}
      <div className="responses-searchbar">
        <input type="search" value={panel.query} placeholder="Название, комментарий, содержимое…"
          aria-label="Поиск ответов" onChange={(event) => panel.patch({ query: event.target.value })} />
        <select aria-label="Источники ответов" value={panel.source}
          onChange={(event) => panel.patch({ source: event.target.value, form: null, error: null })}>
          <option value="all">Все источники</option><option value="scenario">Из сценариев</option><option value="library">Библиотека</option>
        </select>
      </div>
      <div className="responses-statusbar"><span>{tree ? 'Библиотека' : `Ответов: ${results.length}`}</span><ClipboardStatus clipboard={demo.clipboard} /></div>
      <div className="responses-generation-action">
        <button type="button" className="compact-button" onClick={() => generation.openFrom('responses', panel.requestContext)}>Сгенерировать ответ</button>
        <span>По демо-контракту · Только явный запуск</span>
      </div>
      {panel.error && <div className="prototype-error" role="alert">{panel.error}</div>}
      <Grid id={`${side}-${project.id}-responses`} className="responses-grid" columns={columns} rows={rows}
        defaultLayout={panel.layout} onLayoutChanged={panel.rememberLayout} resizeTargetMinimumSize={{ fine: 8, coarse: 20 }}>
        <Cell id={`${side}-${project.id}-response-selection`} column={0} row={0} className="response-selection">
          {panel.source === 'library' && <>
            <div className="library-actions">
              <button type="button" className="icon-button" title="Корень библиотеки" aria-label="Выбрать корень библиотеки" onClick={() => panel.patch({ selectedId: null })}><Icon name="folder" /></button>
              <button type="button" className="icon-button" title="Создать папку" aria-label="Создать папку" onClick={() => create('folder')}><Icon name="newFolder" /></button>
              <button type="button" className="icon-button" title="Создать пример" aria-label="Создать пример" onClick={() => create('example')}><Icon name="plus" /></button>
              <button type="button" className="icon-button" title="Переименовать выбранный объект" aria-label="Переименовать" disabled={!selected}
                onClick={() => panel.patch({ form: { mode: 'rename', id: selected.id, name: selected.name, parentId: selected.parentId }, error: null })}><Icon name="rename" /></button>
              <button type="button" className="icon-button" title="Удалить выбранный объект" aria-label="Удалить" disabled={!selected} onClick={remove}><Icon name="delete" /></button>
              <button type="button" className="icon-button" title="Вставить ответ в выбранную папку или корень" aria-label="Вставить ответ в библиотеку" disabled={!canPaste} onClick={paste}><Icon name="paste" /></button>
            </div>
            <div className="library-destination" title={destination}>Папка: {destination}</div>
          </>}
          {panel.form && <LibraryEntryForm form={panel.form} destination={panel.form.parentId ? libraryPath(demo.library, panel.form.parentId) : 'Корень библиотеки'} onChange={(form) => panel.patch({ form })}
            onSubmit={submit} onCancel={() => panel.patch({ form: null, error: null })} />}
          {tree ? <ResponseLibrary side={side} projectId={project.id} library={demo.library} panel={panel} />
            : <ResponseResults items={results} panel={panel} />}
        </Cell>
        <Gridline type="column" column={1} className="workspace-divider" aria-label="Изменить ширину списка ответов и редактора" />
        <Cell id={`${side}-${project.id}-response-preview`} column={1} row={0} className="response-preview">
          <ResponseEditor side={side} projectId={project.id} panel={panel} onCopy={copy} />
        </Cell>
      </Grid>
      {panel.message && <div className="prototype-notice" role="status">{panel.message}</div>}
    </div>
  );
}
