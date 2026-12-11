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
  if (field === 'stubGroup') {
    return address.stubGroup === source.stubGroup ||
      inside(address.stubGroup ?? address.stub ?? '', source.stubGroup);
  }
  return address.stub === source.stub;
}

export function updateAddress(field, source, destination, address) {
  if (!containsAddress(field, source, address)) return address;
  if (!destination) return null;
  if (field === 'scenario') return { ...address, scenario: destination.scenario };
  if (field === 'stub') return destination;
  const path = field === 'scenarioGroup' ? 'scenario' : 'stub';
  const key = address[field] !== undefined ? field : path;
  const next = { ...address, [key]: destination[field] + address[key].slice(source[field].length) };
  if (field === 'stubGroup') next.scenario = destination.scenario;
  return next;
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
  function scenarioPath(scenario) {
    if (!scenario) return null;
    return updateAddress(field, source, destination, { project: source.project, scenario })?.scenario ?? null;
  }

  const collapsedGroups = new Set();
  for (const key of panel.collapsedGroups) {
    const [type, path, group] = JSON.parse(key);
    const address = type === 'scenarioGroup'
      ? { project: source.project, scenarioGroup: path }
      : { project: source.project, scenario: path, stubGroup: group };
    const next = updateAddress(field, source, destination, address);
    if (!next) continue;
    collapsedGroups.add(JSON.stringify(type === 'scenarioGroup'
      ? [type, next.scenarioGroup] : [type, next.scenario, next.stubGroup]));
  }
  if (field === 'stubGroup') return { ...panel, collapsedGroups };
  const expanded = new Set([...panel.expanded].map(scenarioPath).filter(Boolean));
  return { ...panel, collapsedGroups, expanded, selected: scenarioPath(panel.selected) };
}
