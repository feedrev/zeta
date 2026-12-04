import React from 'react';

export default function TopBar({ projects, projectId, onProjectChange, activeScenario, activeChanged }) {
  const activeLabel = activeScenario ? `${activeScenario.projectName} / ${activeScenario.name}` : 'Нет активного сценария';
  const activeTitle = activeScenario
    ? `Демо: активен ${activeLabel}. ${activeChanged ? 'Сохранённые данные изменились; нужна повторная активация.' : 'Активирована сохранённая копия.'}`
    : 'Демо: сценарий остановлен';

  return (
    <header className="top-bar">
      <span className="brand">Zeta</span>
      <label className="project-picker">
        <span className="project-label">Проект</span>
        <select aria-label="Выбранный проект" value={projectId}
          onChange={(event) => onProjectChange(event.target.value)}>
          {projects.map((project) => <option key={project.id} value={project.id}>{project.name}</option>)}
        </select>
      </label>
      <div className="active-scenario" title={activeTitle} role="status">
        <span className={`active-dot${activeScenario ? '' : ' is-inactive'}`} aria-hidden="true" />
        <span className="active-scenario-text">
          {activeScenario ? `Активен (демо): ${activeLabel}` : `${activeLabel} (демо)`}
          {activeChanged && ' · Есть сохранённые изменения'}
        </span>
      </div>
    </header>
  );
}
