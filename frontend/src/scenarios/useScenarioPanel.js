import { useState } from 'react';
import { confirmSave, isDirty, saveSnapshot } from './documentSave.js';
import { changeNavigation, revealParent } from './treeNavigation.js';
import readStubDocument from './readStubDocument.js';

const initial = {
  selected: null, expanded: new Set(), collapsedGroups: new Set(),
  tabs: [], activeDocuments: {}, collapsedEditor: null,
};

function activate(panel, tab) {
  return {
    ...panel,
    activeDocuments: { ...panel.activeDocuments, [tab.kind]: tab.id },
    collapsedEditor: panel.collapsedEditor === tab.kind ? null : panel.collapsedEditor,
  };
}

function toggled(values, key) {
  const next = new Set(values);
  if (next.has(key)) next.delete(key);
  else next.add(key);
  return next;
}

export default function useScenarioPanel(project, runtime) {
  const [projects, setProjects] = useState(() => new Map());
  const update = (change, key = project) => setProjects(previous => {
    const panel = previous.get(key) ?? initial;
    return new Map(previous).set(key, change(panel));
  });

  const current = projects.get(project) ?? initial;

  function showTab(tab) {
    update(panel => {
      const tabs = panel.tabs.slice();
      const index = tabs.findIndex(item => item.id === tab.id);
      if (index === -1) tabs.push(tab);
      else tabs[index] = tab;
      return activate({ ...panel, tabs }, tab);
    }, tab.address.project);
  }

  function load(tab) {
    const controller = new AbortController();
    const loading = { ...tab, controller, status: 'loading' };
    showTab(loading);

    function finish(result) {
      if (!controller.signal.aborted) updateTab(loading, result);
    }

    readStubDocument(tab.address, tab.kind, controller.signal).then(
      content => finish({ status: 'ready', ...content }),
      error => finish({ status: 'error', message: error.message }),
    );
  }

  function openDocument(address, kind, otherTabs = []) {
    const id = JSON.stringify([address.project, address.scenario, address.stub, kind]);
    if (otherTabs.some(tab => tab.id === id)) {
      window.alert('Этот документ уже открыт в другой панели. Чтобы открыть его здесь, сначала закройте вкладку там.');
      return;
    }
    const existing = projects.get(address.project)?.tabs.find(tab => tab.id === id);
    if (existing) {
      showTab(existing);
      return;
    }
    load({
      id, address, kind, editorSession: {},
      stubName: address.stub.slice(address.stub.lastIndexOf('/') + 1),
      label: kind === 'mapping' ? 'Mapping' : 'Ответ',
    });
  }

  function updateTab(tab, patch) {
    update(panel => ({
      ...panel,
      tabs: panel.tabs.map(item => item.controller === tab.controller ? { ...item, ...patch } : item),
    }), tab.address.project);
  }

  async function saveDocument(tab, snapshot) {
    if (tab.format === 'BINARY' || tab.status !== 'ready' || tab.saving) return;
    if (snapshot === tab.saved && !tab.outcomeUnknown) return;
    if (!confirmSave(tab)) return;
    updateTab(tab, { saving: true, saveMessage: '' });
    const result = await saveSnapshot(tab, snapshot, runtime);
    updateTab(tab, result);
  }

  function closeDocument(id) {
    const tab = current.tabs.find(item => item.id === id);
    if (tab.saving) {
      window.alert('Дождитесь завершения сохранения документа.');
      return;
    }
    if (isDirty(tab) && !window.confirm('Закрыть «' + tab.address.stub + '»? Несохранённые изменения будут потеряны.')) return;
    tab.controller.abort();
    removeTab(tab);
  }

  function removeTab(tab) {
    const { id } = tab;
    update(panel => {
      const tabs = panel.tabs.filter(item => item.id !== id);
      if (panel.activeDocuments[tab.kind] !== id) return { ...panel, tabs };
      const siblings = panel.tabs.filter(item => item.kind === tab.kind);
      const index = siblings.findIndex(item => item.id === id);
      const next = siblings[index + 1] ?? siblings[index - 1];
      return { ...panel, tabs, activeDocuments: { ...panel.activeDocuments, [tab.kind]: next?.id } };
    }, tab.address.project);
  }

  function takeMapping(address) {
    const tab = projects.get(address.project)?.tabs.find(item => item.kind === 'mapping'
      && item.address.scenario === address.scenario && item.address.stub === address.stub);
    if (!tab) return;
    removeTab(tab);
    if (tab.status === 'ready') return tab;
    tab.controller.abort();
  }

  function revealMapping(address, other) {
    const tab = other.takeMapping(address);
    if (tab) showTab(tab);
    else openDocument(address, 'mapping');
    update(panel => {
      const collapsedGroups = new Set(panel.collapsedGroups);
      for (const key of collapsedGroups) {
        const [type, path, group] = JSON.parse(key);
        if (type === 'scenarioGroup' && address.scenario.startsWith(path + '/')) collapsedGroups.delete(key);
        if (type === 'stubGroup' && path === address.scenario && address.stub.startsWith(group + '/')) collapsedGroups.delete(key);
      }
      return { ...panel, collapsedGroups, selected: address.scenario, expanded: new Set(panel.expanded).add(address.scenario) };
    }, address.project);
  }

  return {
    ...current,
    takeMapping,
    revealMapping,
    saving: [...projects.values()].some(panel => panel.tabs.some(tab => tab.saving)),
    dirty: [...projects.values()].some(panel => panel.tabs.some(isDirty)),
    changeDocument: (tab, text) => updateTab(tab, { text }),
    saveDocument,
    openDocument,
    closeDocument,
    retryDocument: load,
    selectDocument: id => update(panel => activate(panel, panel.tabs.find(tab => tab.id === id))),
    collapseEditor: kind => update(panel => ({ ...panel, collapsedEditor: kind })),
    restoreEditor: () => update(panel => ({ ...panel, collapsedEditor: null })),
    rememberEditorLayout: editorLayout => update(panel => ({ ...panel, editorLayout })),
    revealParent: (parent, created) => update(panel => revealParent(panel, parent, created)),
    changeNavigation: (field, source, destination) => update(panel => changeNavigation(panel, field, source, destination)),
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
