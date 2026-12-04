import React from 'react';
import { Cell, Grid, Gridline } from 'react-resizable-panels';
import OperationList from '../contracts/OperationList.jsx';
import OperationInfo from '../contracts/OperationInfo.jsx';
import { searchOperations, suggestOperations } from '../contracts/contractModel.js';
import ClipboardStatus from '../components/ClipboardStatus.jsx';
import GenerationResult from './GenerationResult.jsx';

const columns = [
  { id: 'operations', defaultSize: '38%', minSize: '20%' },
  { id: 'result', defaultSize: '62%', minSize: '20%' },
];
const rows = [{ id: 'generation' }];

// A temporary workspace within one pane: the opposite journal/scenario remains fully usable.
export default function GenerationWorkspace({ side, project, entries, operations, generation, clipboard, onCopy }) {
  const suggestions = suggestOperations(operations, generation.requestContext);
  const manualSearch = Boolean(generation.query.trim());
  const shown = searchOperations(manualSearch || generation.mode === 'all' ? operations : suggestions, generation.query);
  const operation = operations.find((item) => item.id === generation.operationId);
  const context = generation.requestContext;

  return (
    <div className="generation-workspace">
      <div className="generation-heading">
        <button type="button" className="compact-button" onClick={generation.close}>
          {generation.origin === 'contracts' ? 'К контрактам' : 'К ответам'}
        </button>
        <span>Генерация · Демо</span><ClipboardStatus clipboard={clipboard} />
      </div>
      {context && <div className="generation-request-context">
        <span title={`${context.method} ${context.url}`}>Для запроса: {context.method} {context.url}</span>
        {context.soapAction && <span>SOAPAction: {context.soapAction}</span>}
        <span>История: {context.history} · Проект: {project.name}</span>
      </div>}
      <Grid id={`${side}-${project.id}-generation`} className="generation-grid" columns={columns} rows={rows}
        defaultLayout={generation.layout} onLayoutChanged={generation.rememberLayout} resizeTargetMinimumSize={{ fine: 8, coarse: 20 }}>
        <Cell id={`${side}-${project.id}-generation-operations`} column={0} row={0} className="generation-selection">
          <input type="search" className="operation-search" aria-label="Поиск операции для генерации" value={generation.query}
            placeholder="Сервис, операция, endpoint…" onChange={(event) => generation.patch({ query: event.target.value })} />
          {context && <div className="operation-search-modes">
            <button type="button" className="compact-button" aria-pressed={!manualSearch && generation.mode === 'suggested'}
              onClick={() => generation.patch({ mode: 'suggested', query: '' })}>Подходящие ({suggestions.length})</button>
            <button type="button" className="compact-button" aria-pressed={manualSearch || generation.mode === 'all'}
              onClick={() => generation.patch({ mode: 'all', query: '' })}>Все операции</button>
          </div>}
          <div className="operation-list-caption">{manualSearch ? 'Ручной поиск по всем операциям проекта' : context && generation.mode === 'suggested'
            ? `Потенциальных операций: ${suggestions.length}. Это демо-подбор.` : `Операций проекта: ${operations.length}`}</div>
          <OperationList operations={shown} selectedId={generation.operationId} onSelect={generation.chooseOperation} />
          {!shown.length && <div className="operation-no-match">
            <p>{context ? 'Уточните ручной поиск или выберите «Все операции».' : 'Попробуйте другую строку поиска операции.'}</p>
            <p>Если подходящего контракта нет, можно обратиться к внешнему Assistant. Интеграция здесь не выполняется.</p>
          </div>}
        </Cell>
        <Gridline type="column" column={1} className="workspace-divider" aria-label="Изменить ширину операций и результата генерации" />
        <Cell id={`${side}-${project.id}-generation-preview`} column={1} row={0} className="generation-main">
          <div className="generation-operation-info"><OperationInfo operation={operation} entries={entries} /></div>
          <div className="generation-actions">
            {operation?.protocol === 'REST' && <label>Ответ
              <select aria-label="Вариант REST-ответа" value={generation.variantId ?? ''}
                onChange={(event) => generation.patch({ variantId: event.target.value, activeResultId: null, error: null, message: null })}>
                {operation.responses.map((response) => <option key={response.id} value={response.id}>
                  {response.status} · {response.mediaType} · {response.description}
                </option>)}
              </select>
            </label>}
            <button type="button" className="compact-button" disabled={!operation || operation.protocol === 'REST' && !generation.variantId}
              onClick={generation.run}>Запустить генерацию</button>
          </div>
          {generation.error && <div className="prototype-error" role="alert">{generation.error}</div>}
          <GenerationResult side={side} project={project} generation={generation} onCopy={onCopy} />
        </Cell>
      </Grid>
      {generation.message && <p className="prototype-notice" role="status">{generation.message}</p>}
    </div>
  );
}
