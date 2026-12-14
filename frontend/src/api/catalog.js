import { readDocument, requestJson } from './http.js';

export async function listProjects(signal) {
  const result = await requestJson('/projects', { signal });
  if (!Array.isArray(result.projects) || result.projects.some(item => !item?.project || typeof item.project !== 'string')) {
    throw new Error('Некорректный список проектов.');
  }
  return result;
}

export function createProject(project) {
  return requestJson('/projects', { method: 'POST', body: { project }, expectedStatus: 201 });
}

export function renameProject(project, newName) {
  return requestJson('/projects', { method: 'PATCH', body: { source: { project }, newName } });
}

export function deleteProject(project) {
  return requestJson('/projects', { method: 'DELETE', query: { project } });
}

export async function readScenarioTree(project, signal) {
  const { root, nodes } = await requestJson('/scenarios/tree', { query: { project }, signal });
  if (root?.project !== project || root.scenarioGroup !== '' || !Array.isArray(nodes)) {
    throw new Error('Некорректное дерево сценариев.');
  }
  return nodes;
}

export async function listStubs({ project, scenario }, signal) {
  const { stubs } = await requestJson('/stubs', { query: { project, scenario }, signal });
  if (!Array.isArray(stubs) || stubs.some(item => item?.project !== project || item.scenario !== scenario ||
      typeof item.stub !== 'string' || !item.stub)) {
    throw new Error('Некорректный список заглушек.');
  }
  return stubs;
}

export async function readMapping(address, signal) {
  const response = await readDocument('/stubs/mapping', address, 'text/plain', signal);
  return new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(await response.arrayBuffer());
}

export function saveMapping(address, text) {
  return requestJson('/stubs/mapping', { method: 'PUT', query: address, text });
}

export async function readBody(address, signal) {
  const response = await readDocument('/stubs/body', address, 'application/octet-stream', signal);
  return new Uint8Array(await response.arrayBuffer());
}

export function saveBody(address, bytes) {
  return requestJson('/stubs/body', { method: 'PUT', query: address, bytes });
}

const treeRoutes = {
  scenario: '/scenarios',
  scenarioGroup: '/scenario-groups',
  stub: '/stubs',
};

export function createTreeItem(field, parent, name) {
  return requestJson(treeRoutes[field], { method: 'POST', body: { parent, name }, expectedStatus: 201 });
}

export function renameTreeItem(field, source, newName) {
  return requestJson(treeRoutes[field], { method: 'PATCH', body: { source, newName } });
}

export function deleteTreeItem(field, address) {
  return requestJson(treeRoutes[field], { method: 'DELETE', query: address });
}

export function transferTreeItem(operation, field, source, destinationParent, name) {
  return requestJson(treeRoutes[field] + '/' + operation, {
    method: 'POST', body: { source, destinationParent, name },
    expectedStatus: operation === 'copy' ? 201 : 200,
  });
}
