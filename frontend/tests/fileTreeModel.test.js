import { reconcileTree } from '../src/fileTreeModel.js';
import assert from 'node:assert/strict';
import test from 'node:test';
import { demoDocuments, scenarioTree, responseTree } from '../src/demo.js';
import { scenarioRenameRequest, scenarioCreateRequest, scenarioNodes, scenarioForPath, collectScenarios, createWorkspace, createEntry, renameEntry, deleteEntry, findNode, createActions } from '../src/fileTreeModel.js';

const fresh = () => createWorkspace(scenarioTree, responseTree, demoDocuments);

test('creating a scenario makes only mappings and permits JSON documents in its descendants', () => {
  let workspace = fresh();
  workspace = createEntry(workspace, 'scenarios', null, 'folder', 'team').workspace;
  workspace = createEntry(workspace, 'scenarios', 'team', 'scenario', 'quote').workspace;
  assert.deepEqual(findNode(workspace.trees.scenarios, 'team/quote').children, [
    { id: 'team/quote/mappings', name: 'mappings', children: [] },
  ]);
  assert.ok(collectScenarios(workspace.trees.scenarios).includes('team/quote'));
  assert.equal(Object.keys(workspace.documents).filter((path) => path.startsWith('scenarios/team/')).length, 0);
  workspace = createEntry(workspace, 'scenarios', 'team/quote/mappings', 'folder', 'auth').workspace;
  workspace = createEntry(workspace, 'scenarios', 'team/quote/mappings/auth', 'file', 'login.json').workspace;
  assert.equal(workspace.documents['scenarios/team/quote/mappings/auth/login.json'].draft, '{}');
});

test('names, mapping formats and nested mappings are validated without changing state', () => {
  let workspace = fresh();
  for (const name of ['', ' ', '.', '..', 'a/b', 'a\\b']) {
    assert.throws(() => createEntry(workspace, '__files', null, 'folder', name));
  }
  assert.throws(() => createEntry(workspace, '__files', null, 'folder', 'responses'), /уже существует/);
  assert.throws(() => createEntry(workspace, 'scenarios', null, 'file', 'wrong.json'));
  const scenario = 'from-petya/kasko-success';
  const mappings = scenario + '/mappings';
  assert.deepEqual(createActions('scenarios', workspace.trees.scenarios, scenario), ['folder', 'file']);
  assert.throws(() => createEntry(workspace, 'scenarios', mappings, 'file', 'wrong.xml'), /\.json/);
  assert.throws(() => createEntry(workspace, 'scenarios', mappings, 'scenario', 'nested'));
  workspace = createEntry(workspace, 'scenarios', mappings + '/auth', 'folder', 'deep').workspace;
  for (const parent of [mappings, mappings + '/auth', mappings + '/auth/deep']) {
    assert.throws(() => createEntry(workspace, 'scenarios', parent, 'folder', 'mappings'), /mappings/);
  }
  assert.throws(() => renameEntry(workspace, 'scenarios', mappings + '/auth/deep', 'mappings'), /mappings/);
  assert.throws(() => renameEntry(workspace, 'scenarios', mappings, 'other'), /mappings/);
  assert.throws(() => deleteEntry(workspace, 'scenarios', mappings), /mappings/);
  assert.throws(() => createEntry(workspace, 'scenarios', 'from-petya', 'folder', 'mappings'), /вложенн/);
  assert.throws(() => renameEntry(workspace, 'scenarios', mappings + '/tariff.json', 'tariff.txt'), /\.json/);
  assert.ok(findNode(workspace.trees.scenarios, mappings + '/auth/deep'));
});

test('nested mapping directories cannot become independent scenarios', () => {
  const nested = [{ id: 'outer', name: 'outer', children: [
    { id: 'outer/mappings', name: 'mappings', children: [
      { id: 'outer/mappings/inner', name: 'inner', children: [
        { id: 'outer/mappings/inner/mappings', name: 'mappings', children: [] },
      ] },
    ] },
  ] }];
  assert.deepEqual(collectScenarios(nested), ['outer']);
});

test('renaming and deleting preserve unrelated documents and invalidate affected identities', () => {
  let workspace = fresh();
  const oldPath = 'scenarios/from-petya/kasko-success/mappings/tariff.json';
  workspace.documents[oldPath] = { ...workspace.documents[oldPath], draft: '{"unsaved":true}' };
  const identity = workspace.documents[oldPath].id;
  const unaffected = workspace.documents['__files/responses/auth.json'];
  workspace = renameEntry(workspace, 'scenarios', 'from-petya', 'renamed').workspace;
  const renamedPath = 'scenarios/renamed/kasko-success/mappings/tariff.json';
  assert.equal(workspace.documents[renamedPath].draft, '{"unsaved":true}');
  assert.notEqual(workspace.documents[renamedPath].id, identity);
  assert.equal(workspace.documents[oldPath], undefined);
  assert.equal(workspace.documents['__files/responses/auth.json'], unaffected);
  const deletedIdentity = workspace.documents[renamedPath].id;
  workspace = deleteEntry(workspace, 'scenarios', 'renamed/kasko-success/mappings/tariff.json');
  workspace = createEntry(workspace, 'scenarios', 'renamed/kasko-success/mappings', 'file', 'tariff.json').workspace;
  assert.equal(workspace.documents[renamedPath].draft, '{}');
  assert.notEqual(workspace.documents[renamedPath].id, deletedIdentity);
  workspace = deleteEntry(workspace, 'scenarios', 'renamed');
  assert.equal(collectScenarios(workspace.trees.scenarios).some((id) => id.startsWith('renamed/')), false);
  assert.equal(Object.keys(workspace.documents).some((path) => path.startsWith('scenarios/renamed/')), false);
});

test('the two roots have independent documents even for identical relative paths', () => {
  let workspace = createWorkspace([], [], {});
  workspace = createEntry(workspace, 'scenarios', null, 'scenario', 'same').workspace;
  workspace = createEntry(workspace, 'scenarios', 'same/mappings', 'file', 'test.json').workspace;
  workspace = createEntry(workspace, '__files', null, 'folder', 'same').workspace;
  workspace = createEntry(workspace, '__files', 'same', 'folder', 'mappings').workspace;
  workspace = createEntry(workspace, '__files', 'same/mappings', 'file', 'test.json').workspace;
  assert.notEqual(workspace.documents['scenarios/same/mappings/test.json'].id, workspace.documents['__files/same/mappings/test.json'].id);
  workspace = createEntry(workspace, '__files', 'same', 'file', 'text.xml').workspace;
  assert.equal(workspace.documents['__files/same/text.xml'].draft, '');
  assert.equal(workspace.documents['__files/same/text.xml'].saved, '');
});

test('response rename preserves document identities, drafts and neighboring prefix paths', () => {
  let workspace = createWorkspace([], [], {});
  for (const name of ['folder', 'folder-other']) {
    workspace = createEntry(workspace, '__files', null, 'folder', name).workspace;
    workspace = createEntry(workspace, '__files', name, 'file', 'body.json').workspace;
  }
  const key = '__files/folder/body.json';
  workspace.documents[key].draft = 'unsaved';
  const doc = workspace.documents[key];
  const neighbor = workspace.documents['__files/folder-other/body.json'];
  assert.equal(doc.saved, '');
  workspace = renameEntry(workspace, '__files', 'folder', 'renamed').workspace;
  assert.equal(workspace.documents['__files/renamed/body.json'], doc);
  assert.equal(workspace.documents['__files/folder-other/body.json'], neighbor);
  assert.equal(workspace.documents[key], undefined);
  const id = doc.id;
  workspace = deleteEntry(workspace, '__files', 'renamed');
  workspace = createEntry(workspace, '__files', null, 'folder', 'renamed').workspace;
  workspace = createEntry(workspace, '__files', 'renamed', 'file', 'body.json').workspace;
  assert.notEqual(workspace.documents['__files/renamed/body.json'].id, id);
  assert.equal(workspace.documents['__files/folder-other/body.json'], neighbor);
});


test('remote scenario nodes keep full paths and authoritative backend flags', () => {
  const nodes = scenarioNodes([{ name: 'team', type: 'directory', isScenario: false, children: [
    { name: 'deep', type: 'directory', isScenario: false, children: [
      { name: 'custom', type: 'directory', isScenario: true, children: [
        { name: 'note.txt', type: 'file' },
      ] },
    ] },
    { name: 'plain', type: 'directory', isScenario: false, children: [
      { name: 'mappings', type: 'directory', isScenario: false, children: [] },
    ] },
  ] }]);
  assert.deepEqual(collectScenarios(nodes), ['team/deep/custom']);
  assert.equal(scenarioForPath(nodes, 'team/deep/custom/note.txt'), 'team/deep/custom');
  assert.equal(scenarioForPath(nodes, 'team/plain/mappings'), null);
  assert.deepEqual(findNode(nodes, 'team/deep/custom/note.txt'), { id: 'team/deep/custom/note.txt', name: 'note.txt' });
});


test('scenario creation menus allow arbitrary files and auxiliary folders but no nested scenario action', () => {
  const nodes = scenarioNodes([{ name: 'group', type: 'directory', isScenario: false, children: [
    { name: 's', type: 'directory', isScenario: true, children: [
      { name: 'mappings', type: 'directory', isScenario: false, children: [] },
      { name: 'aux', type: 'directory', isScenario: false, children: [] },
    ] },
    { name: 'note', type: 'file' },
  ] }]);
  for (const parent of [null, 'group']) assert.deepEqual(createActions('scenarios', nodes, parent), ['folder', 'scenario', 'file']);
  for (const parent of ['group/s', 'group/s/mappings', 'group/s/aux']) assert.deepEqual(createActions('scenarios', nodes, parent), ['folder', 'file']);
  assert.deepEqual(createActions('scenarios', nodes, 'group/note'), []);
  assert.deepEqual(scenarioCreateRequest(nodes, 'group/s/aux', 'file', 'note.xml'), { path: 'group/s/aux/note.xml', type: 'file' });
  // Complex topology and name conflicts are deliberately left to the backend.
  assert.deepEqual(scenarioCreateRequest(nodes, null, 'folder', 'mappings'), { path: 'mappings', type: 'directory' });
  assert.deepEqual(scenarioCreateRequest(nodes, null, 'folder', 'group'), { path: 'group', type: 'directory' });
  assert.deepEqual(scenarioCreateRequest(nodes, 'group', 'scenario', 'deep'), { path: 'group/deep', type: 'scenario' });
});

test('scenario creation prepares only one safe name and never changes the metadata or documents', () => {
  const nodes = scenarioNodes([{ name: 'group', type: 'directory', isScenario: false, children: [] }]);
  const before = structuredClone(nodes);
  for (const name of ['', ' ', '.', '..', 'a/b', String.fromCharCode(92) + 'bad', 'C:bad', 'bad' + String.fromCharCode(0)]) {
    assert.throws(() => scenarioCreateRequest(nodes, 'group', 'file', name));
  }
  assert.throws(() => scenarioCreateRequest(nodes, 'missing', 'file', 'note'));
  assert.throws(() => scenarioCreateRequest(nodes, null, 'unknown', 'note'));
  assert.deepEqual(nodes, before);
});


test('remote rename prepares one name without duplicating backend topology or name-conflict checks', () => {
  const nodes = scenarioNodes([{ name: 'group', type: 'directory', isScenario: false, children: [
    { name: 'plain', type: 'directory', isScenario: false, children: [] },
    { name: 's', type: 'directory', isScenario: true, children: [
      { name: 'mappings', type: 'directory', isScenario: false, children: [] },
      { name: 'aux', type: 'directory', isScenario: false, children: [] },
    ] },
    { name: 'file', type: 'file' },
  ] }]);
  const before = structuredClone(nodes);
  assert.deepEqual(scenarioRenameRequest(nodes, 'group/plain', 'mappings'), { path: 'group/plain', newName: 'mappings' });
  assert.deepEqual(scenarioRenameRequest(nodes, 'group/file', 'mappings'), { path: 'group/file', newName: 'mappings' });
  assert.deepEqual(scenarioRenameRequest(nodes, 'group/s', 'plain'), { path: 'group/s', newName: 'plain' });
  assert.throws(() => scenarioRenameRequest(nodes, 'group/s/mappings', 'other'), /Служебный/);
  for (const name of ['', '.', '..', 'parent/new', 'C:bad', 'bad' + String.fromCharCode(0)]) {
    assert.throws(() => scenarioRenameRequest(nodes, 'group/file', name));
  }
  assert.throws(() => scenarioRenameRequest(nodes, 'missing', 'new'));
  assert.deepEqual(nodes, before);
});


test('full tree reconciliation moves documents at path boundaries with ids and drafts intact in both roots', () => {
  for (const root of ['scenarios', '__files']) {
    const document = { id: 1, saved: 'disk', draft: 'dirty', hasBom: true, lineSeparator: '\r\n' };
    const neighbor = { id: 2, saved: 'neighbor', draft: 'neighbor' };
    const other = { id: 3, saved: 'other', draft: 'other dirty' };
    const otherRoot = root === 'scenarios' ? '__files' : 'scenarios';
    const workspace = { trees: { scenarios: [], __files: [] }, nextId: 4, documents: {
      [root + '/group/a.txt']: document, [root + '/group-extra.txt']: neighbor, [otherRoot + '/file']: other,
    } };
    const nodes = [{ id: 'moved', name: 'moved', children: [{ id: 'moved/a.txt', name: 'a.txt' }] },
      { id: 'group-extra.txt', name: 'group-extra.txt' }];
    const result = reconcileTree(workspace, root, nodes, { kind: 'rename', from: 'group', path: 'moved' });
    assert.ok(result.workspace.documents[root + '/moved/a.txt'] === document);
    assert.ok(result.workspace.documents[root + '/group-extra.txt'] === neighbor);
    assert.ok(result.workspace.documents[otherRoot + '/file'] === other);
    assert.equal(result.workspace.nextId, 4);
    assert.equal(result.remap('group/a.txt'), 'moved/a.txt');
    assert.equal(result.remap('group-extra.txt'), 'group-extra.txt');
    assert.ok(workspace.documents[root + '/group/a.txt'] === document);
  }
});

test('DELETE reconciles actual absence only and a confirmed creation never revives a previous document', () => {
  for (const root of ['scenarios', '__files']) {
    const document = { id: 1, saved: 'old', draft: 'dirty' };
    const neighbor = { id: 2, saved: '', draft: 'neighbor' };
    const workspace = { trees: { scenarios: [], __files: [] }, nextId: 3, documents: {
      [root + '/file']: document, [root + '/neighbor']: neighbor,
    } };
    const nodes = [{ id: 'file', name: 'file' }, { id: 'neighbor', name: 'neighbor' }];
    const kept = reconcileTree(workspace, root, nodes, { kind: 'delete', path: 'file' }).workspace;
    assert.ok(kept.documents[root + '/file'] === document);
    const removed = reconcileTree(workspace, root, nodes.slice(1), { kind: 'delete', path: 'file' }).workspace;
    assert.equal(removed.documents[root + '/file'], undefined);
    assert.ok(removed.documents[root + '/neighbor'] === neighbor);
    const recreated = reconcileTree(workspace, root, nodes, { kind: 'create', path: 'file' }).workspace;
    assert.equal(recreated.documents[root + '/file'], undefined);
    assert.ok(recreated.documents[root + '/neighbor'] === neighbor);
  }
});


test('opt-in reconciliation retains orphan drafts without guessing external renames or changing document data', () => {
  for (const root of ['scenarios', '__files']) {
    const document = Object.freeze({ id: 1, saved: 'disk', draft: 'unsaved', hasBom: true,
      lineSeparator: '\r\n', mixedLineEndings: true });
    const clean = { id: 2, saved: 'clean', draft: 'clean' };
    const other = { id: 3, saved: 'other', draft: 'other draft' };
    const otherRoot = root === 'scenarios' ? '__files' : 'scenarios';
    const workspace = { trees: { scenarios: [], __files: [] }, nextId: 4, documents: {
      [root + '/group/a.txt']: document, [root + '/group/clean.txt']: clean, [otherRoot + '/file']: other,
    } };
    const before = structuredClone(workspace);
    const renamedNodes = [{ id: 'moved', name: 'moved', children: [{ id: 'moved/a.txt', name: 'a.txt' }] }];
    for (const nodes of [[], renamedNodes]) {
      const result = reconcileTree(workspace, root, nodes, undefined, { preserveDirtyDocuments: true });
      assert.equal(result.workspace.documents[root + '/group/a.txt'], document);
      assert.equal(result.workspace.documents[root + '/group/clean.txt'], root === '__files' ? clean : undefined);
      assert.equal(result.workspace.documents[otherRoot + '/file'], other);
      assert.equal(result.workspace.documents[root + '/moved/a.txt'], undefined);
      assert.equal(result.remap('group/a.txt'), 'group/a.txt');
      assert.equal(result.isFile('group/a.txt'), false, 'the retained draft does not manufacture a file node');
      assert.equal(result.workspace.trees[root], nodes);
      assert.equal(result.workspace.nextId, workspace.nextId);
      assert.deepEqual(workspace, before);
    }
  }
});

test('default reconciliation still evicts missing scenario drafts and retains external response drafts', () => {
  for (const root of ['scenarios', '__files']) {
    const document = { id: 1, saved: 'disk', draft: 'unsaved' };
    const workspace = { trees: { scenarios: [], __files: [] }, nextId: 2, documents: { [root + '/file']: document } };
    const implicit = reconcileTree(workspace, root, []);
    const disabled = reconcileTree(workspace, root, [], undefined, { preserveDirtyDocuments: false });
    const expected = root === '__files' ? document : undefined;
    assert.equal(implicit.workspace.documents[root + '/file'], expected);
    assert.equal(disabled.workspace.documents[root + '/file'], expected);
    assert.deepEqual(disabled.workspace, implicit.workspace);
    assert.equal(workspace.documents[root + '/file'], document);
  }
});


test('confirmed creation discards the previous dirty document even when dirty preservation is enabled', () => {
  for (const root of ['scenarios', '__files']) {
    const document = { id: 1, saved: 'old file', draft: 'unsaved old draft' };
    const neighbor = { id: 2, saved: 'neighbor', draft: 'neighbor draft' };
    const workspace = { trees: { scenarios: [], __files: [] }, nextId: 3, documents: {
      [root + '/file']: document, [root + '/file-other']: neighbor,
    } };
    const nodes = [{ id: 'file', name: 'file' }, { id: 'file-other', name: 'file-other' }];
    const result = reconcileTree(workspace, root, nodes, { kind: 'create', path: 'file' }, { preserveDirtyDocuments: true });
    assert.equal(result.workspace.documents[root + '/file'], undefined);
    assert.equal(result.workspace.documents[root + '/file-other'], neighbor);
    assert.equal(result.isFile('file'), true);
    assert.equal(result.workspace.nextId, workspace.nextId);
    assert.equal(workspace.documents[root + '/file'], document);
  }
});
