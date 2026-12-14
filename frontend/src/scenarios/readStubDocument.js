import { readBody, readMapping } from '../api/catalog.js';

function textContent(source, format) {
  const hasBom = source.startsWith('\uFEFF');
  const separators = source.match(/\r\n|\r|\n/g) ?? [];
  // CodeMirror exposes LF through doc.toString(). Compare drafts in that same form.
  const text = (hasBom ? source.slice(1) : source).replace(/\r\n?/g, '\n');
  return {
    format, text, saved: text, hasBom,
    lineSeparator: separators[0] ?? '\n', mixedLineEndings: new Set(separators).size > 1,
  };
}

function bodyContent(bytes) {
  const binary = { format: 'BINARY', byteLength: bytes.byteLength };
  let text;
  try {
    text = new TextDecoder('utf-8', { fatal: true, ignoreBOM: true }).decode(bytes);
  } catch (error) {
    if (error instanceof TypeError) return binary;
    throw error;
  }

  if (/[\x00-\x08\x0B\x0C\x0E-\x1F\x7F-\x9F]/.test(text)) return binary;
  const encoding = text.match(/^\s*<\?xml\s+[^?]*\bencoding\s*=\s*['"]([^'"]+)['"]/i)?.[1];
  if (encoding && !/^utf-?8$/i.test(encoding)) return binary;

  const start = text.trimStart();
  const json = start.startsWith('{') || start.startsWith('[');
  const format = start.startsWith('<') ? 'XML' : json ? 'JSON' : 'TEXT';
  return textContent(text, format);
}

export default async function readStubDocument(address, kind, signal) {
  if (kind === 'mapping') {
    return textContent(await readMapping(address, signal), 'JSON');
  }
  return bodyContent(await readBody(address, signal));
}
