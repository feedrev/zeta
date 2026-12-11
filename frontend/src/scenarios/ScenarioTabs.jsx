import React from 'react';
import { isDirty } from './documentSave.js';
import DocumentTabs from '../components/DocumentTabs.jsx';

export default function ScenarioTabs({ panel, editorId, kind }) {
  const tabs = panel.tabs.filter(tab => tab.kind === kind).map(tab => ({
    id: tab.id,
    dirty: isDirty(tab),
    label: tab.stubName + ' · ' + tab.label,
    title: tab.address.scenario + ' / ' + tab.address.stub + ' · ' + tab.label,
    icon: kind === 'mapping' ? 'mapping' : 'file',
  }));
  return <DocumentTabs tabs={tabs} activeId={panel.activeDocuments[kind]} editorId={editorId}
    label={kind === 'mapping' ? 'Открытые mappings' : 'Открытые ответы'}
    onSelect={panel.selectDocument} onClose={panel.closeDocument} />;
}
