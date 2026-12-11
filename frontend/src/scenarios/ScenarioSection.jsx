import React from 'react';
import ScenarioTree from './ScenarioTree.jsx';

export default function ScenarioSection({ project, activeScenario, panel, trees }) {
  if (!project) return <div className="section-placeholder">Выберите проект в верхней панели.</div>;

  const { tree } = trees;
  return (
    <div className="scenario-section">
      <div className="scenario-toolbar">
        <span className="selected-scenario-name" title={panel.selected}>
          {panel.selected ?? 'Сценарий не выбран'}
        </span>
      </div>
      <div className="scenario-body">
        <nav className="scenario-tree" aria-label={`${project} · дерево сценариев`}>
          {!tree ? <p className="empty-scenario" role="status">Загрузка сценариев…</p>
            : tree.error ? <div className="empty-scenario" role="alert">
              {tree.error} <button type="button" className="compact-button" onClick={trees.retry}>Повторить</button>
            </div>
              : <ScenarioTree nodes={tree.nodes} panel={panel} activeScenario={activeScenario}
                stubs={tree.stubs} loadStubs={trees.loadStubs} />}
        </nav>
        <div className="section-placeholder">Редакторы пока не подключены.</div>
      </div>
    </div>
  );
}
