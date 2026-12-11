import { useState } from 'react';

const initial = { selected: null, expanded: new Set(), collapsedGroups: new Set() };

function toggled(values, key) {
  const next = new Set(values);
  if (next.has(key)) next.delete(key);
  else next.add(key);
  return next;
}

export default function useScenarioPanel(project) {
  const [projects, setProjects] = useState(() => new Map());
  const update = change => setProjects(previous => {
    const panel = previous.get(project) ?? initial;
    return new Map(previous).set(project, change(panel));
  });

  return {
    ...(projects.get(project) ?? initial),
    moveProject: (source, destination) => setProjects(previous => {
      const next = new Map(previous);
      next.delete(source);
      if (destination) {
        next.delete(destination);
        if (previous.has(source)) next.set(destination, previous.get(source));
      }
      return next;
    }),
    toggleScenario: scenario => update(panel => ({
      ...panel, selected: scenario, expanded: toggled(panel.expanded, scenario),
    })),
    toggleGroup: key => update(panel => ({
      ...panel, collapsedGroups: toggled(panel.collapsedGroups, key),
    })),
  };
}
