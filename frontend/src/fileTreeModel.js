export const inside = (path, directory) => Boolean(path && directory && (path === directory || path.startsWith(directory + '/')));
export const parentPath = (path) => path.includes('/') ? path.slice(0, path.lastIndexOf('/')) : null;
export const movePath = (path, from, to) => inside(path, from) ? to + path.slice(from.length) : path;
export const isDirectory = (node) => Array.isArray(node?.children);
// Remote nodes always carry the backend flag; the fallback serves legacy demo fixtures only.
export const isScenario = (node) => isDirectory(node) && (typeof node.isScenario === 'boolean'
  ? node.isScenario : node.children.some((child) => child.name === 'mappings' && isDirectory(child)));

export function scenarioNodes(entries, parent = '') {
  return entries.map((entry) => {
    const id = parent ? parent + '/' + entry.name : entry.name;
    return { id, name: entry.name, ...(entry.type === 'directory'
      ? { isScenario: entry.isScenario, children: scenarioNodes(entry.children, id) } : {}) };
  });
}

export function findNode(nodes, id) {
  for (const node of nodes) {
    if (node.id === id) return node;
    const found = node.children && findNode(node.children, id);
    if (found) return found;
  }
  return null;
}

export function collectScenarios(nodes) {
  // Stop at a scenario: its descendants are never independent scenarios.
  return nodes.flatMap((node) => isScenario(node) ? [node.id] : node.children ? collectScenarios(node.children) : []);
}

export function scenarioForPath(nodes, path) {
  return collectScenarios(nodes).find((id) => inside(path, id)) ?? null;
}

export function structuralMappings(nodes, id) {
  const parent = findNode(nodes, parentPath(id));
  return isScenario(parent) && id === parent.id + '/mappings';
}

export function createActions(root, nodes, parentId) {
  if (parentId && !isDirectory(findNode(nodes, parentId))) return [];
  if (root === '__files') return ['folder', 'file'];
  const scenario = scenarioForPath(nodes, parentId);
  return scenario ? ['folder', 'file'] : ['folder', 'scenario', 'file'];
}

// Prepare only a safe single-component name; scenario topology is validated by the backend.
export function scenarioCreateRequest(nodes, parentId, type, value) {
  if (!['folder', 'file', 'scenario'].includes(type)) throw new Error('Неизвестный тип элемента.');
  if (parentId && !isDirectory(findNode(nodes, parentId))) throw new Error('Родительская директория не найдена. Обновите дерево.');
  const name = scenarioObjectName(value);
  return { path: parentId ? parentId + '/' + name : name, type: type === 'folder' ? 'directory' : type };
}

function scenarioObjectName(value) {
  const name = value.trim();
  const control = [...name].some((character) => character.charCodeAt(0) < 32
    || (character.charCodeAt(0) >= 127 && character.charCodeAt(0) <= 159));
  if (!name || name === '.' || name === '..' || name.includes('/') || name.includes(String.fromCharCode(92)) || control || /^[A-Za-z]:/.test(name)) {
    throw new Error('Введите одно имя без разделителей пути и управляющих символов.');
  }
  return name;
}

export function scenarioRenameRequest(nodes, id, value) {
  if (!findNode(nodes, id)) throw new Error('Элемент больше не существует. Обновите дерево.');
  if (structuralMappings(nodes, id)) throw new Error('Служебный каталог mappings нельзя переименовать.');
  return { path: id, newName: scenarioObjectName(value) };
}

export function changeChildren(nodes, parentId, change) {
  if (!parentId) return change(nodes);
  return nodes.map((node) => node.id === parentId ? { ...node, children: change(node.children) }
    : node.children ? { ...node, children: changeChildren(node.children, parentId, change) } : node);
}

function validateTopology(nodes, scenario = null) {
  for (const node of nodes) {
    if (!node.children) continue;
    if (scenario && node.name === 'mappings' && node.id !== scenario + '/mappings') {
      throw new Error('Внутри сценария нельзя создавать вложенный каталог mappings или вложенные сценарии.');
    }
    validateTopology(node.children, scenario ?? (isScenario(node) ? node.id : null));
  }
}

function validateName(root, nodes, parentId, value, directory, exceptId = null) {
  const name = value.trim();
  if (!name || name === '.' || name === '..' || /[/\\\u0000-\u001f]/.test(name)) {
    throw new Error('Введите имя без / и \\. Имена «.» и «..» недопустимы.');
  }
  const siblings = parentId ? findNode(nodes, parentId)?.children : nodes;
  if (!siblings) throw new Error('Родительская директория не найдена.');
  if (siblings.some((node) => node.id !== exceptId && node.name === name)) {
    throw new Error('Элемент с таким именем уже существует в этой директории.');
  }
  const scenario = root === 'scenarios' && scenarioForPath(nodes, parentId);
  if (directory && name === 'mappings' && scenario) {
    throw new Error('Внутри сценария запрещён вложенный каталог с именем mappings.');
  }
  if (!directory && root === 'scenarios' &&
      (!scenario || !inside(parentId, scenario + '/mappings') || !name.toLowerCase().endsWith('.json'))) {
    throw new Error('Файлы сценария должны иметь расширение .json и находиться внутри mappings/.');
  }
  return name;
}

export function createWorkspace(scenarios, responses, contents) {
  const documents = {};
  let nextId = 1;
  const add = (root, nodes) => nodes.forEach((node) => {
    if (node.children) add(root, node.children);
    else documents[root + '/' + node.id] = { id: nextId++, saved: contents[node.id] ?? '', draft: contents[node.id] ?? '' };
  });
  add('scenarios', scenarios);
  add('__files', responses);
  return { trees: { scenarios, __files: responses }, documents, nextId };
}

export function createEntry(workspace, root, parentId, type, value) {
  const nodes = workspace.trees[root];
  if (!createActions(root, nodes, parentId).includes(type)) {
    throw new Error('Этот тип элемента нельзя создать в выбранной директории.');
  }
  const name = validateName(root, nodes, parentId, value, type !== 'file');
  const id = parentId ? parentId + '/' + name : name;
  const node = { id, name };
  if (type !== 'file') node.children = type === 'scenario' ? [{ id: id + '/mappings', name: 'mappings', children: [] }] : [];
  const updated = changeChildren(nodes, parentId, (children) => [...children, node]);
  if (root === 'scenarios') validateTopology(updated);
  const documents = { ...workspace.documents };
  let nextId = workspace.nextId;
  if (type === 'file') {
    const text = root === 'scenarios' && name.toLowerCase().endsWith('.json') ? '{}' : '';
    documents[root + '/' + id] = { id: nextId++, saved: text, draft: text };
  }
  return { workspace: { ...workspace, trees: { ...workspace.trees, [root]: updated }, documents, nextId }, id };
}

export function moveDocuments(documents, root, from, to) {
  return Object.fromEntries(Object.entries(documents).map(([path, document]) =>
    [movePath(path, root + '/' + from, root + '/' + to), document]));
}

export function renameEntry(workspace, root, id, value) {
  const nodes = workspace.trees[root];
  const node = findNode(nodes, id);
  if (!node) throw new Error('Элемент больше не существует.');
  if (root === 'scenarios' && structuralMappings(nodes, id)) throw new Error('Структурный каталог mappings нельзя переименовать.');
  const name = validateName(root, nodes, parentPath(id), value, isDirectory(node), id);
  if (name === node.name) return { workspace, id };
  const newId = parentPath(id) ? parentPath(id) + '/' + name : name;
  const rename = (entry) => ({
    ...entry, id: movePath(entry.id, id, newId),
    name: entry.id === id ? name : entry.name,
    ...(entry.children ? { children: entry.children.map(rename) } : {}),
  });
  const updated = changeChildren(nodes, parentPath(id), (children) => children.map((entry) => entry.id === id ? rename(entry) : entry));
  if (root === 'scenarios') validateTopology(updated);
  const documents = moveDocuments(workspace.documents, root, id, newId);
  let nextId = workspace.nextId;
  // Keep the legacy demo reset behavior; remote areas preserve document identities.
  if (root !== '__files') for (const [path, document] of Object.entries(workspace.documents)) {
    const newPath = movePath(path, root + '/' + id, root + '/' + newId);
    if (newPath !== path) documents[newPath] = { ...document, id: nextId++ };
  }
  return { workspace: { ...workspace, trees: { ...workspace.trees, [root]: updated }, documents, nextId }, id: newId };
}

export function deleteEntry(workspace, root, id) {
  const nodes = workspace.trees[root];
  if (!findNode(nodes, id)) throw new Error('Элемент больше не существует.');
  if (root === 'scenarios' && structuralMappings(nodes, id)) throw new Error('Удаляйте весь сценарий, а не его структурный каталог mappings.');
  const updated = changeChildren(nodes, parentPath(id), (children) => children.filter((node) => node.id !== id));
  const documents = Object.fromEntries(Object.entries(workspace.documents).filter(([path]) => !inside(path, root + '/' + id)));
  return { ...workspace, trees: { ...workspace.trees, [root]: updated }, documents };
}

// Reconcile only a successful full metadata snapshot. Never manufacture tree nodes.
export function reconcileTree(workspace, root, nodes, change, { preserveDirtyDocuments = false } = {}) {
  const renamed = change?.kind === 'rename' ? change : null;
  const remap = (path) => renamed ? movePath(path, renamed.from, renamed.path) : path;
  const isFile = (path) => { const node = findNode(nodes, path); return Boolean(node && !node.children); };
  const documents = renamed ? moveDocuments(workspace.documents, root, renamed.from, renamed.path) : workspace.documents;
  const retained = Object.fromEntries(Object.entries(documents).filter(([key, document]) => {
    if (!key.startsWith(root + '/')) return true;
    const path = key.slice(root.length + 1);
    if (change?.kind === 'create' && path === change.path) return false;
    if (preserveDirtyDocuments && document.draft !== document.saved) return true;
    // Responses retain external orphan drafts for copying. A confirmed creation
    // always starts a fresh document; deletion reconciles only its target subtree.
    if (root === '__files' && !(renamed && inside(path, renamed.path))
        && !(['delete', 'deleteFailed'].includes(change?.kind) && inside(path, change.path))) return true;
    return isFile(path);
  }));
  return { workspace: { ...workspace, trees: { ...workspace.trees, [root]: nodes }, documents: retained }, remap, isFile };
}

export function responseCreateRequest(nodes, parentId, type, value) {
  if (!['folder', 'file'].includes(type)) throw new Error('Неизвестный тип элемента.');
  if (parentId && !isDirectory(findNode(nodes, parentId))) throw new Error('Родительская директория не найдена.');
  const name = validateName('__files', nodes, parentId, value, type !== 'file');
  return { path: parentId ? parentId + '/' + name : name, type: type === 'file' ? 'file' : 'directory' };
}

export function responseRenameRequest(nodes, id, value) {
  const node = findNode(nodes, id);
  if (!node) throw new Error('Элемент больше не существует.');
  const name = validateName('__files', nodes, parentPath(id), value, isDirectory(node), id);
  return { path: parentPath(id) ? parentPath(id) + '/' + name : name, newName: name };
}
