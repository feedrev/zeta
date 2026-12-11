import { readBody, readMapping } from '../api/catalog.js';

function bodyContent(bytes) {
  const binary = { format: 'BINARY', bytes };
  let text;
  try {
    text = new TextDecoder('utf-8', { fatal: true }).decode(bytes);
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
  return { bytes, text, format };
}

export default async function readStubDocument(address, kind, signal) {
  if (kind === 'mapping') return { text: await readMapping(address, signal), format: 'JSON' };
  return bodyContent(await readBody(address, signal));
}
