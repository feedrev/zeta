import { useState } from 'react';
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

export default function useScenarioPanel(project) {
  const [projects, setProjects] = useState(() => new Map());
  const update = change => setProjects(previous => {
    const panel = previous.get(project) ?? initial;
    return new Map(previous).set(project, change(panel));
  });

  const current = projects.get(project) ?? initial;

  function load(tab) {
    const controller = new AbortController();
    const loading = { ...tab, controller, status: 'loading' };
    update(panel => {
      const tabs = panel.tabs.slice();
      const index = tabs.findIndex(item => item.id === tab.id);
      if (index === -1) tabs.push(loading);
      else tabs[index] = loading;
      return activate({ ...panel, tabs }, loading);
    });

    function finish(result) {
      if (controller.signal.aborted) return;
      update(panel => ({
        ...panel,
        tabs: panel.tabs.map(item => item.controller === controller ? { ...item, ...result } : item),
      }));
    }

    readStubDocument(tab.address, tab.kind, controller.signal).then(
      content => finish({ status: 'ready', ...content }),
      error => finish({ status: 'error', message: error.message }),
    );
  }

  function openDocument(address, kind) {
    const id = JSON.stringify([address.project, address.scenario, address.stub, kind]);
    const existing = current.tabs.find(tab => tab.id === id);
    if (existing) {
      update(panel => activate(panel, existing));
      return;
    }
    load({
      id, address, kind, editorSession: {},
      stubName: address.stub.slice(address.stub.lastIndexOf('/') + 1),
      label: kind === 'mapping' ? 'Mapping' : 'Ответ',
    });
  }

  function closeDocument(id) {
    const tab = current.tabs.find(item => item.id === id);
    tab.controller.abort();
    update(panel => {
      const tabs = panel.tabs.filter(item => item.id !== id);
      if (panel.activeDocuments[tab.kind] !== id) return { ...panel, tabs };
      const siblings = panel.tabs.filter(item => item.kind === tab.kind);
      const index = siblings.findIndex(item => item.id === id);
      const next = siblings[index + 1] ?? siblings[index - 1];
      return { ...panel, tabs, activeDocuments: { ...panel.activeDocuments, [tab.kind]: next?.id } };
    });
  }

  return {
    ...current,
    openDocument,
    closeDocument,
    retryDocument: load,
    selectDocument: id => update(panel => activate(panel, panel.tabs.find(tab => tab.id === id))),
    collapseEditor: kind => update(panel => ({ ...panel, collapsedEditor: kind })),
    restoreEditor: () => update(panel => ({ ...panel, collapsedEditor: null })),
    rememberEditorLayout: editorLayout => update(panel => ({ ...panel, editorLayout })),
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
