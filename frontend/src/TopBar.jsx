import React from 'react';

export default function TopBar({ projects, project, onProjectChange, activeScenario }) {
  const activeLabel = `${activeScenario.project} / ${activeScenario.name}`;

  return (
    <header className="top-bar">
      <span className="brand">Zeta</span>
      <label className="project-picker">
        <span className="project-label">Проект</span>
        <select aria-label="Выбранный проект" value={project}
          onChange={(event) => onProjectChange(event.target.value)}>
          {projects.map((name) => <option key={name} value={name}>{name}</option>)}
        </select>
      </label>
      <div className="active-scenario" title={`Демо: активен ${activeLabel}`}>
        <span className="active-dot" aria-hidden="true" />
        <span className="active-scenario-text">Активен (демо): {activeLabel}</span>
      </div>
    </header>
  );
}
