import React from 'react';
import ClipboardStatus from '../components/ClipboardStatus.jsx';
import ScenarioEditors from './ScenarioEditors.jsx';
import TreeActions from './TreeActions.jsx';
import ScenarioTree from './ScenarioTree.jsx';

export default function ScenarioSection({ side, projectPending, project, activeScenario, panel, trees }) {
  if (!project) return <div className="section-placeholder">Выберите проект в верхней панели.</div>;

  const { tree } = trees;
  return (
    <div className="scenario-section">
      <div className="scenario-toolbar">
        <TreeActions key={project} panel={panel} address={{ project, scenarioGroup: '' }} />
        <span className="selected-scenario-name" title={panel.selected}>
          {panel.selected ?? 'Сценарий не выбран'}
        </span>
      </div>
      {panel.clipboard && (
        <div className="scenario-clipboard-bar">
          <ClipboardStatus clipboard={panel.clipboard} />
          <button type="button" className="compact-button" disabled={projectPending}
            onClick={panel.clearClipboard} aria-label="Очистить буфер">Очистить</button>
        </div>
      )}
      <div className="scenario-body">
        <nav className="scenario-tree" aria-label={`${project} · дерево сценариев`}>
          {!tree ? <p className="empty-scenario" role="status">Загрузка сценариев…</p>
            : tree.error ? <div className="empty-scenario" role="alert">
              {tree.error} <button type="button" className="compact-button" onClick={trees.retry}>Повторить</button>
            </div>
              : <ScenarioTree nodes={tree.nodes} panel={{ ...panel, projectPending }} activeScenario={activeScenario}
                stubs={tree.stubs} loadStubs={trees.loadStubs} />}
        </nav>
        <ScenarioEditors key={project} side={side} project={project} panel={panel} />
      </div>
    </div>
  );
}
