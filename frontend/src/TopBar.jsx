import React from 'react';

function RuntimeStatus({ runtime }) {
  if (runtime.status === 'loading') return <span>Загрузка Runtime…</span>;
  if (runtime.status === 'error') {
    return (
      <>
        <span className="active-scenario-text" title={runtime.message}>Состояние Runtime неизвестно</span>
        <button type="button" className="compact-button" onClick={runtime.retry}
          aria-label="Повторить загрузку Runtime">Повторить</button>
      </>
    );
  }

  const { activeScenario, cleanupRequired } = runtime.data;
  const label = activeScenario
    ? `Активен ${activeScenario.project} / ${activeScenario.scenario}`
    : 'Нет активного сценария';

  return (
    <>
      <span className={`active-dot${activeScenario ? '' : ' is-inactive'}`} aria-hidden="true" />
      <span className="active-scenario-text" title={label}>{label}</span>
      {cleanupRequired && <span className="cleanup-required">Требуется очистка Runtime</span>}
    </>
  );
}

export default function TopBar({ projects, project, onProjectChange, runtime }) {
  const items = projects.data?.projects ?? [];
  let prompt = items.length ? 'Выберите проект' : 'Нет проектов';
  if (projects.status === 'loading') prompt = 'Загрузка…';
  if (projects.status === 'error') prompt = 'Ошибка загрузки';

  return (
    <header className="top-bar">
      <span className="brand">Zeta</span>
      <label className="project-picker">
        <span className="project-label">Проект</span>
        <select aria-label="Выбранный проект" value={project} disabled={!items.length}
          title={projects.message || project || prompt} onChange={event => onProjectChange(event.target.value)}>
          <option value="">{prompt}</option>
          {items.map(({ project: key }) => <option key={key} value={key}>{key}</option>)}
        </select>
      </label>
      {projects.status === 'error' && (
        <button type="button" className="compact-button" onClick={projects.retry}
          aria-label="Повторить загрузку проектов" title={projects.message}>Повторить</button>
      )}
      <div className="active-scenario" role="status">
        <RuntimeStatus runtime={runtime} />
      </div>
    </header>
  );
}
