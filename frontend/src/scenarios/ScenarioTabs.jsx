import React from 'react';
import DocumentTabs from '../components/DocumentTabs.jsx';

export default function ScenarioTabs({ panel, editorId, kind }) {
  const tabs = panel.tabs.filter((tab) => panel.documents[tab.id].kind === kind).map((tab) => {
    const doc = panel.documents[tab.id];
    return { id: tab.id, label: `${doc.stubName} · ${doc.label}`,
      title: `${doc.scenarioName} / ${doc.stubName} / ${doc.fileName}`,
      dirty: panel.isDirty(tab.id), icon: kind === 'mapping' ? 'mapping' : 'file' };
  });
  return <DocumentTabs tabs={tabs} activeId={panel.activeDocuments[kind]} editorId={editorId}
    label={kind === 'mapping' ? 'Открытые mappings' : 'Открытые ответы'}
    onSelect={panel.openDocument} onClose={panel.closeDocument} />;
}
