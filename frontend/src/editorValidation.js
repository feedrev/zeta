import { jsonLanguage, jsonParseLinter } from '@codemirror/lang-json';
import { linter } from '@codemirror/lint';

const parseJson = jsonParseLinter();
const diagnostic = (doc, format, message, position) => {
  const from = Math.max(0, Math.min(position ?? 0, doc.length));
  const line = doc.lineAt(from);
  const location = position == null ? '' : ', строка ' + line.number + ', столбец ' + (from - line.from + 1);
  return { from, to: Math.min(from + 1, doc.length), severity: 'error', source: format,
    message: 'Ошибка ' + format + location + ': ' + message };
};

const validateJson = (view) => parseJson(view).map((error) => {
  let position = /unexpected end/i.test(error.message) ? view.state.doc.length : error.from;
  // Some JavaScript engines omit coordinates from JSON.parse errors. Reuse the
  // installed JSON language parser solely to locate the syntax error in that case.
  if (position === 0) {
    const cursor = jsonLanguage.parser.parse(view.state.doc.toString()).cursor();
    do {
      if (cursor.type.isError) { position = cursor.from; break; }
    } while (cursor.next());
  }
  return diagnostic(view.state.doc, 'JSON', error.message, position);
});

const validateXml = (view) => {
  const { DOMParser } = view.dom.ownerDocument.defaultView;
  const doc = view.state.doc;
  const parsed = new DOMParser().parseFromString(doc.toString(), 'application/xml');
  const error = parsed.getElementsByTagNameNS('http://www.mozilla.org/newlayout/xml/parsererror.xml', 'parsererror')[0]
    ?? parsed.getElementsByTagNameNS('http://www.w3.org/1999/xhtml', 'parsererror')[0];
  if (!error) return [];
  const message = error.textContent.trim();
  // Firefox/Chromium report line/column in prose; jsdom uses line:column.
  const location = message.match(/line(?:\s+number)?\s+(\d+)[^\d]+column\s+(\d+)/i)
    ?? message.match(/^(\d+):(\d+):/);
  let position = null;
  if (location) {
    const line = doc.line(Math.max(1, Math.min(Number(location[1]), doc.lines)));
    position = Math.min(line.from + Math.max(0, Number(location[2]) - 1), line.to);
  }
  return [diagnostic(doc, 'XML', message, position)];
};

export function syntaxValidation(format) {
  return format === 'JSON' ? linter(validateJson, { delay: 300 })
    : format === 'XML' ? linter(validateXml, { delay: 300 }) : [];
}
