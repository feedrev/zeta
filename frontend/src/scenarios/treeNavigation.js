function inside(path, group) {
  return path.startsWith(group + '/');
}

export function containsDocument(field, source, document) {
  if (source.project !== document.project) return false;
  if (field === 'scenarioGroup') return inside(document.scenario, source.scenarioGroup);
  if (source.scenario !== document.scenario) return false;
  if (field === 'scenario') return true;
  if (field === 'stubGroup') return inside(document.stub, source.stubGroup);
  return document.stub === source.stub;
}

export function revealParent(panel, parent, created) {
  const collapsedGroups = new Set(panel.collapsedGroups);
  if (parent.scenarioGroup !== undefined) {
    collapsedGroups.delete(JSON.stringify(['scenarioGroup', parent.scenarioGroup]));
    return { ...panel, collapsedGroups, selected: created.scenario ?? panel.selected };
  }
  collapsedGroups.delete(JSON.stringify(['stubGroup', parent.scenario, parent.stubGroup]));
  return { ...panel, collapsedGroups, selected: parent.scenario, expanded: new Set(panel.expanded).add(parent.scenario) };
}

export function changeNavigation(panel, field, source, destination) {
  if (field === 'stub') return panel;
  const from = source[field];
  const to = destination?.[field];
  function replace(path) {
    if (!path || (path !== from && !inside(path, from))) return path;
    return to ? to + path.slice(from.length) : null;
  }

  const collapsedGroups = new Set();
  for (const key of panel.collapsedGroups) {
    const [type, path, group] = JSON.parse(key);
    if (type === 'scenarioGroup') {
      const next = field === 'scenarioGroup' ? replace(path) : path;
      if (next) collapsedGroups.add(JSON.stringify([type, next]));
    } else {
      const scenario = field === 'stubGroup' ? path : replace(path);
      const next = field === 'stubGroup' && path === source.scenario ? replace(group) : group;
      if (scenario && next) collapsedGroups.add(JSON.stringify([type, scenario, next]));
    }
  }
  if (field === 'stubGroup') return { ...panel, collapsedGroups };
  const expanded = new Set([...panel.expanded].map(replace).filter(Boolean));
  return { ...panel, collapsedGroups, expanded, selected: replace(panel.selected) };
}
