export function historyKey(entry) {
  return entry.origin ? `${entry.origin.projectId}/${entry.origin.scenarioId}` : 'noScenario';
}

export function historyLabel(entry) {
  return entry.origin ? `${entry.origin.projectName} / ${entry.origin.scenarioName}` : 'История без сценария';
}

export function historyScopes(entries) {
  return [
    { key: 'all', label: 'Все истории Runtime' },
    { key: 'noScenario', label: 'История без сценария' },
    ...Array.from(new Map(entries.filter((entry) => entry.origin)
      .map((entry) => [historyKey(entry), { key: historyKey(entry), label: historyLabel(entry) }])).values()),
  ];
}

export function filterJournal(entries, scope, filter) {
  return entries.filter((entry) => (scope === 'all' || historyKey(entry) === scope)
    && (filter === 'all' || entry.matched === (filter === 'matched')));
}

export function contentFormat(value) {
  const contentType = Object.entries(value?.headers ?? {}).find(([name]) => name.toLowerCase() === 'content-type')?.[1];
  const type = String(contentType ?? '').toLowerCase();
  if (type.includes('json')) return 'JSON';
  if (type.includes('xml')) return 'XML';
  if (type) return 'TEXT';
  const text = typeof value?.body === 'string' ? value.body : '';
  return /^\s*</.test(text) ? 'XML' : /^\s*[{[]/.test(text) ? 'JSON' : 'TEXT';
}

export function requestSearchContext(entry) {
  const soapAction = Object.entries(entry.request?.headers ?? {}).find(([name]) => name.toLowerCase() === 'soapaction')?.[1];
  return { id: entry.id, method: entry.method, url: entry.url, timestamp: entry.timestamp,
    soapAction: soapAction == null ? null : String(soapAction).replace(/^"|"$/g, ''),
    history: historyLabel(entry), expectedFormat: entry.expectedFormat ?? contentFormat(entry.request) };
}

// Deliberately just a format-based demonstration, never a WireMock matching engine.
export function journalCandidates(items, context) {
  return Object.values(items).filter((item) => item.format === context.expectedFormat);
}
