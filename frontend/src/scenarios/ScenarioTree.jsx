import React from 'react';
import Icon from '../Icons.jsx';
import { documentId } from './demoScenarios.js';

export default function ScenarioTree({ side, project, panel, activeScenario, onCopyResponse, onCopyStub, onReplaceResponse, canPasteResponse }) {
  const renderNodes = (nodes) => nodes.map((node) => {
    if (node.children) {
      const expanded = !panel.collapsedFolders[node.id];
      const childrenId = `${side}-${project.id}-folder-${node.id}`;
      return (
        <li key={node.id}>
          <button type="button" className="scenario-tree-row folder-row"
            aria-expanded={expanded} aria-controls={childrenId}
            onClick={() => panel.toggleFolder(node.id)} title={node.name}>
            <span className={`tree-chevron${expanded ? ' is-open' : ''}`}><Icon name="chevron" /></span>
            <Icon name="folder" /><span className="tree-label">{node.name}</span>
          </button>
          <ul id={childrenId} hidden={!expanded}>{renderNodes(node.children)}</ul>
        </li>
      );
    }

    const selected = panel.scenarioId === node.id;
    const expanded = Boolean(panel.expandedScenarios[node.id]);
    const stubsId = `${side}-${project.id}-scenario-${node.id}`;
    const active = activeScenario?.projectId === project.id && activeScenario.scenarioId === node.id;
    return (
      <li key={node.id}>
        <button type="button" className={`scenario-tree-row scenario-row${selected ? ' is-selected' : ''}`}
          onClick={() => panel.toggleScenario(node.id)} aria-pressed={selected} aria-expanded={expanded} aria-controls={stubsId}
          title={`${node.name} · Заглушек: ${node.stubs.length}${active ? ' · Активен (демо)' : ''}`}>
          <span className={`tree-chevron${expanded ? ' is-open' : ''}`}><Icon name="chevron" /></span>
          <Icon name="scenario" /><span className="tree-label">{node.name}</span>
          <span className="stub-count">{node.stubs.length}</span>
          {active && <span className="active-dot" role="img" aria-label="Активный сценарий (демо)" />}
        </button>
        <ul id={stubsId} className="scenario-stubs" hidden={!expanded}>
          {!node.stubs.length && <li className="empty-scenario">Нет заглушек</li>}
          {node.stubs.map((stub) => (
            <li key={stub.id} className="scenario-stub">
              <div className="stub-name" title={`${stub.name} · ${stub.method} ${stub.url}`}>
                <span className={`protocol-badge protocol-${stub.protocol.toLowerCase()}`}>{stub.protocol}</span>
                <span className="tree-label">{stub.name}</span>
              </div>
              <div className="stub-file-actions">
                {['mapping', 'response'].map((kind) => {
                  const id = documentId(project.id, node.id, stub.id, kind);
                  const label = kind === 'mapping' ? 'Mapping' : 'Ответ';
                  return (
                    <button key={kind} type="button"
                      className={panel.activeDocuments[kind] === id ? 'is-selected' : ''}
                      aria-label={`Открыть ${label}: ${stub.name}`} title={`${stub.name} · ${label}`}
                      onClick={() => panel.openDocument(id)}>
                      <Icon name={kind === 'mapping' ? 'mapping' : 'file'} />{label}
                      {panel.isDirty(id) && <span className="dirty-dot" aria-label="Несохранённые изменения">●</span>}
                    </button>
                  );
                })}
                <button type="button" title="Копировать сохранённый ответ в буфер Zeta" aria-label={`Копировать ответ: ${stub.name}`}
                  onClick={() => onCopyResponse(documentId(project.id, node.id, stub.id, 'response'))}><Icon name="copy" /></button>
                <button type="button" title="Копировать заглушку целиком: mapping и сохранённый ответ" aria-label={`Копировать заглушку: ${stub.name}`}
                  onClick={() => onCopyStub(node.id, stub.id)}><Icon name="copyStub" /></button>
                <button type="button" title="Заменить сохранённое тело ответа из буфера Zeta" aria-label={`Заменить ответ: ${stub.name}`}
                  disabled={!canPasteResponse} onClick={() => onReplaceResponse(node.id, stub)}><Icon name="paste" /></button>
              </div>
            </li>
          ))}
        </ul>
      </li>
    );
  });

  return (
    <nav className="scenario-tree" aria-label={`${project.name}: дерево сценариев`}>
      <ul>{renderNodes(project.tree)}</ul>
    </nav>
  );
}
