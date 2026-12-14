function inside(path, group) {
  return path.startsWith(group + '/');
}

// A group prefix must end at a path boundary, e.g. orders does not contain orders-v2.
export function containsAddress(field, source, address) {
  if (source.project !== address.project) return false;
  if (field === 'scenarioGroup') {
    return address.scenarioGroup === source.scenarioGroup ||
      inside(address.scenarioGroup ?? address.scenario, source.scenarioGroup);
  }
  if (source.scenario !== address.scenario) return false;
  if (field === 'scenario') return true;
  return address.stub === source.stub;
}

export function updateAddress(field, source, destination, address) {
  if (!containsAddress(field, source, address)) return address;
  if (!destination) return null;
  if (field === 'scenario') return { ...address, scenario: destination.scenario };
  if (field === 'stub') return destination;
  const key = address.scenarioGroup !== undefined ? 'scenarioGroup' : 'scenario';
  return { ...address, [key]: destination.scenarioGroup + address[key].slice(source.scenarioGroup.length) };
}

export function revealScenario(panel, scenario) {
  const collapsedGroups = new Set(panel.collapsedGroups);
  for (const path of collapsedGroups) {
    if (inside(scenario, path)) collapsedGroups.delete(path);
  }
  return { ...panel, collapsedGroups, selected: scenario, expanded: new Set(panel.expanded).add(scenario) };
}

export function revealParent(panel, parent, created) {
  if (parent.scenario !== undefined) return revealScenario(panel, parent.scenario);
  const collapsedGroups = new Set(panel.collapsedGroups);
  collapsedGroups.delete(parent.scenarioGroup);
  return { ...panel, collapsedGroups, selected: created.scenario ?? panel.selected };
}

export function changeNavigation(panel, field, source, destination) {
  if (field === 'stub') return panel;
  function scenarioPath(scenario) {
    if (!scenario) return null;
    return updateAddress(field, source, destination, { project: source.project, scenario })?.scenario ?? null;
  }

  const collapsedGroups = new Set();
  for (const scenarioGroup of panel.collapsedGroups) {
    const next = updateAddress(field, source, destination, { project: source.project, scenarioGroup });
    if (next) collapsedGroups.add(next.scenarioGroup);
  }
  const expanded = new Set([...panel.expanded].map(scenarioPath).filter(Boolean));
  return { ...panel, collapsedGroups, expanded, selected: scenarioPath(panel.selected) };
}
