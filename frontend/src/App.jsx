import React, { useState } from 'react';
import TopBar from './TopBar.jsx';
import Workspace from './Workspace.jsx';

const projects = ['Магазин', 'Платежи', 'Доставка'];
const activeScenario = { project: 'Платежи', name: 'Успешная оплата' };

export default function App() {
  const [project, setProject] = useState(projects[0]);

  return (
    <div className="app">
      <TopBar projects={projects} project={project} onProjectChange={setProject}
        activeScenario={activeScenario} />
      <Workspace />
    </div>
  );
}
