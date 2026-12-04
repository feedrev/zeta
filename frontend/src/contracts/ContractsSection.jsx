import React from 'react';
import { Cell, Grid, Gridline } from 'react-resizable-panels';
import Icon from '../Icons.jsx';
import LibraryTree from '../components/LibraryTree.jsx';
import ClipboardStatus from '../components/ClipboardStatus.jsx';
import { libraryPath } from '../components/libraryModel.js';
import LibraryEntryForm from '../responses/LibraryEntryForm.jsx';
import GenerationWorkspace from '../generation/GenerationWorkspace.jsx';
import ContractFileEditor from './ContractFileEditor.jsx';
import OperationList from './OperationList.jsx';
import OperationInfo from './OperationInfo.jsx';
import { searchOperations } from './contractModel.js';

const columns = [
  { id: 'navigation', defaultSize: '36%', minSize: '20%' },
  { id: 'content', defaultSize: '64%', minSize: '20%' },
];
const rows = [{ id: 'contracts' }];

export default function ContractsSection({ side, project, contracts, operations, panel, generation, demo }) {
  if (generation.open && generation.origin === 'contracts') return <GenerationWorkspace
    side={side} project={project} entries={contracts.entries} operations={operations} generation={generation}
    clipboard={demo.clipboard} onCopy={demo.copyResponseSnapshot} />;

  const entries = contracts.entries;
  const selected = entries[panel.selectedId];
  const parentId = selected?.type === 'folder' ? selected.id : selected?.parentId ?? null;
  const shown = searchOperations(operations, panel.query);
  const operation = operations.find((item) => item.id === panel.operationId);
  const create = (type) => panel.patch({ error: null, form: { mode: 'create', type, parentId, name: '' } });
  const submit = () => {
    const form = panel.form;
    const result = form.mode === 'rename' ? { error: contracts.renameEntry(form.id, form.name) }
      : contracts.createEntry(project.id, form.parentId, form.type, form.name);
    if (result.error) { panel.patch({ error: result.error }); return; }
    const id = result.id ?? form.id;
    panel.patch({ form: null, selectedId: id, error: null, collapsedFolders: { ...panel.collapsedFolders, [form.parentId]: false },
      message: 'Изменение сохранено в памяти. Демо-сведения об операциях не перепарсиваются.' });
    if (form.mode === 'create' && form.type === 'file') panel.openFile(id);
  };
  const remove = () => {
    if (!selected || !window.confirm(`Удалить «${selected.name}»${selected.type === 'folder' ? ' со всем содержимым' : ''}? Вкладки удалённых файлов закроются в обеих панелях, их черновики будут потеряны. Сгенерированные ответы сохранятся.`)) return;
    contracts.deleteEntry(selected.id);
    panel.patch({ selectedId: null, form: null, error: null, message: 'Объект удалён. Связанные демо-операции больше не доступны для нового запуска.' });
  };

  return (
    <div className="contracts-section">
      <div className="contracts-toolbar">
        <div className="contract-view-switch" role="group" aria-label="Представление контрактов">
          <button type="button" className="compact-button" aria-pressed={panel.view === 'files'}
            onClick={() => panel.patch({ view: 'files', form: null, error: null })}>Файлы</button>
          <button type="button" className="compact-button" aria-pressed={panel.view === 'operations'}
            onClick={() => panel.patch({ view: 'operations', form: null, error: null })}>Сервисы и операции</button>
        </div>
        <ClipboardStatus clipboard={demo.clipboard} />
      </div>
      {panel.error && <div className="prototype-error" role="alert">{panel.error}</div>}
      <Grid id={`${side}-${project.id}-contracts`} className="contracts-grid" columns={columns} rows={rows}
        defaultLayout={panel.layout} onLayoutChanged={panel.rememberLayout} resizeTargetMinimumSize={{ fine: 8, coarse: 20 }}>
        <Cell id={`${side}-${project.id}-contract-navigation`} column={0} row={0} className="contract-navigation">
          {panel.view === 'files' ? <>
            <div className="library-actions">
              <button type="button" className="icon-button" title="Корень контрактов" aria-label="Выбрать корень контрактов"
                onClick={() => panel.patch({ selectedId: null })}><Icon name="folder" /></button>
              <button type="button" className="icon-button" title="Создать папку" aria-label="Создать папку контрактов" onClick={() => create('folder')}><Icon name="newFolder" /></button>
              <button type="button" className="icon-button" title="Создать файл" aria-label="Создать файл контракта" onClick={() => create('file')}><Icon name="plus" /></button>
              <button type="button" className="icon-button" title="Переименовать" aria-label="Переименовать объект контрактов" disabled={!selected}
                onClick={() => panel.patch({ form: { mode: 'rename', id: selected.id, name: selected.name, parentId: selected.parentId }, error: null })}><Icon name="rename" /></button>
              <button type="button" className="icon-button" title="Удалить" aria-label="Удалить объект контрактов" disabled={!selected} onClick={remove}><Icon name="delete" /></button>
            </div>
            <div className="library-destination" title={parentId ? libraryPath(entries, parentId) : 'Корень контрактов'}>
              Папка: {parentId ? libraryPath(entries, parentId) : 'Корень контрактов'}
            </div>
            {panel.form && <LibraryEntryForm form={panel.form} destination={panel.form.parentId ? libraryPath(entries, panel.form.parentId) : 'Корень контрактов'}
              onChange={(form) => panel.patch({ form })} onSubmit={submit} onCancel={() => panel.patch({ form: null, error: null })} />}
            <LibraryTree idPrefix={`${side}-contracts`} projectId={project.id} entries={entries} panel={panel}
              onOpenFile={panel.openFile} label="Файлы контрактов" rootLabel="Корень контрактов" />
          </> : <>
            <input type="search" className="operation-search" aria-label="Поиск сервисов и операций" placeholder="Сервис, операция, endpoint…"
              value={panel.query} onChange={(event) => panel.patch({ query: event.target.value })} />
            <OperationList operations={shown} selectedId={panel.operationId} onSelect={(item) => panel.patch({ operationId: item.id })} />
          </>}
        </Cell>
        <Gridline type="column" column={1} className="workspace-divider" aria-label="Изменить ширину навигации и содержимого контрактов" />
        <Cell id={`${side}-${project.id}-contract-content`} column={1} row={0} className="contract-content">
          {panel.view === 'files' ? <ContractFileEditor side={side} projectId={project.id} entries={entries} panel={panel} />
            : <div className="contract-operation-details">
              <div className="contract-operation-actions"><button type="button" className="compact-button" disabled={!operation}
                onClick={() => generation.openFrom('contracts', null, operation.id)}>Сгенерировать ответ</button></div>
              <OperationInfo operation={operation} entries={entries} onOpenFile={panel.openFile} />
            </div>}
        </Cell>
      </Grid>
      <div className="prototype-notice">Только демо-данные. Новые и изменённые файлы не анализируются; сведения об операциях подготовлены заранее.</div>
      {panel.message && <div className="prototype-notice" role="status">{panel.message}</div>}
    </div>
  );
}
