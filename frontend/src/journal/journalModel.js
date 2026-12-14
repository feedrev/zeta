export function contentFormat(value) {
  const contentType = Object.entries(value?.headers ?? {}).find(([name]) => name.toLowerCase() === 'content-type')?.[1];
  const type = String(contentType ?? '').toLowerCase();
  if (type.includes('json')) return 'JSON';
  if (type.includes('xml')) return 'XML';
  if (type) return 'TEXT';
  const text = typeof value?.body === 'string' ? value.body : '';
  return /^\s*</.test(text) ? 'XML' : /^\s*[{[]/.test(text) ? 'JSON' : 'TEXT';
}

// Deliberately just a format-based demonstration, never a WireMock matching engine.
export function journalCandidates(items, context) {
  return Object.values(items).filter((item) => item.format === context.expectedFormat);
}
