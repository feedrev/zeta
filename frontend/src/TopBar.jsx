import React from 'react';
import Icon from './Icons.jsx';

function RuntimeStatus({ runtime }) {
  if (runtime.status === 'loading' && !runtime.data) return <span>Загрузка Runtime…</span>;
  if (runtime.status === 'error') {
    return <span className="active-scenario-text" title={runtime.message}>Состояние Runtime неизвестно</span>;
  }

  const { activeScenario, cleanupRequired } = runtime.data;
  const label = activeScenario
    ? `Активен ${activeScenario.project} / ${activeScenario.scenario}`
    : 'Нет активного сценария';

  return (
    <>
      <span className={`active-dot${activeScenario ? '' : ' is-inactive'}`} aria-hidden="true" />
      <span className="active-scenario-text" title={label}>{label}</span>
      {runtime.status === 'loading' && <span>Обновление…</span>}
      {cleanupRequired && <span className="cleanup-required">Требуется очистка Runtime</span>}
    </>
  );
}

export default function TopBar({ projects, project, onProjectChange, runtime, actions }) {
  const items = projects.data?.projects ?? [];
  const refreshLabel = runtime.status === 'error' ? 'Повторить загрузку Runtime' : 'Обновить состояние Runtime';
  const canStop = runtime.status === 'error' || runtime.data?.activeScenario || runtime.data?.cleanupRequired;
  let prompt = items.length ? 'Выберите проект' : 'Нет проектов';
  if (projects.status === 'loading') prompt = 'Загрузка…';
  if (projects.status === 'error') prompt = 'Ошибка загрузки';

  return (
    <header className="top-bar">
      <span className="brand">Zeta</span>
      <label className="project-picker">
        <span className="project-label">Проект</span>
        <select aria-label="Выбранный проект" value={project} disabled={actions.pending || !items.length}
          title={projects.message || project || prompt} onChange={event => onProjectChange(event.target.value)}>
          <option value="">{prompt}</option>
          {project && !projects.data && <option value={project}>{project}</option>}
          {items.map(({ project: key }) => <option key={key} value={key}>{key}</option>)}
        </select>
      </label>
      <div className="project-actions" role="group" aria-label="Управление проектами" aria-busy={actions.pending}>
        <button type="button" className="icon-button" disabled={actions.busy}
          title="Создать проект" aria-label="Создать проект" onClick={actions.create}><Icon name="plus" /></button>
        <button type="button" className="icon-button" disabled={actions.busy || !project}
          title="Переименовать проект" aria-label="Переименовать проект" onClick={actions.rename}><Icon name="rename" /></button>
        <button type="button" className="icon-button" disabled={actions.busy || !project}
          title="Удалить проект" aria-label="Удалить проект" onClick={actions.remove}><Icon name="delete" /></button>
      </div>
      {projects.status === 'error' && (
        <button type="button" className="compact-button" disabled={actions.pending} onClick={projects.retry}
          aria-label="Повторить загрузку проектов" title={projects.message}>Повторить</button>
      )}
      <div className="active-scenario" role="status">
        <RuntimeStatus runtime={runtime} />
        <button type="button" className="compact-button" disabled={actions.runtimeBusy || !canStop}
          onClick={actions.stop} title="Остановить активный сценарий и очистить Runtime">Стоп</button>
        <button type="button" className="icon-button" disabled={actions.runtimeBusy}
          onClick={() => runtime.refresh(runtime.data)} title={refreshLabel} aria-label={refreshLabel}>
          <Icon name="refresh" />
        </button>
      </div>
    </header>
  );
}
