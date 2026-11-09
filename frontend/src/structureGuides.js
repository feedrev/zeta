import { syntaxTree } from '@codemirror/language';
import { countColumn } from '@codemirror/state';
import { Decoration, ViewPlugin } from '@codemirror/view';

export function structureGuideDecorations(view, format) {
  const doc = view.state.doc;
  const lines = [...new Set(view.viewportLineBlocks.map((block) => doc.lineAt(block.from).from))].map((from) => doc.lineAt(from));
  const columns = new Map();
  const seen = new Set();
  for (const range of view.visibleRanges) {
    syntaxTree(view.state).iterate({
      from: range.from, to: range.to,
      enter(ref) {
        if (ref.name !== (format === 'JSON' ? 'Object' : 'Element') || seen.has(ref.from)) return;
        seen.add(ref.from);
        const open = ref.node.firstChild;
        const close = ref.node.lastChild;
        if (open?.name !== (format === 'JSON' ? '{' : 'OpenTag')
            || close?.name !== (format === 'JSON' ? '}' : 'CloseTag')) return;
        const first = doc.lineAt(open.from);
        const last = doc.lineAt(close.from);
        if (first.number === last.number) return;
        const column = countColumn(first.text.match(/^[ \t]*/)[0], view.state.tabSize);
        for (const line of lines) {
          if (line.number <= first.number || line.number > last.number) continue;
          if (!columns.has(line.from)) columns.set(line.from, new Map());
          const guides = columns.get(line.from);
          const ending = line.number === last.number;
          guides.set(column, guides.has(column) ? guides.get(column) && ending : ending);
        }
      },
    });
  }
  const image = 'linear-gradient(var(--cm-structure-guide-color), var(--cm-structure-guide-color))';
  return Decoration.set([...columns].map(([from, guides]) => {
    const entries = [...guides].sort(([left], [right]) => left - right);
    return Decoration.line({ class: 'cm-structure-guides', attributes: {
      style: 'background-image:' + entries.map(() => image).join(',')
        + ';background-position:' + entries.map(([column]) => column + 'ch 0').join(',')
        + ';background-size:' + entries.map(([, ending]) => '1px ' + (ending ? '50%' : '100%')).join(',') + ';',
    } }).range(from);
  }), true);
}

function guidesFor(format) {
  return ViewPlugin.define((view) => ({
    decorations: structureGuideDecorations(view, format),
    update(update) {
      if (update.docChanged || update.viewportChanged || update.geometryChanged || syntaxTree(update.state) !== syntaxTree(update.startState)) {
        this.decorations = structureGuideDecorations(update.view, format);
      }
    },
  }), { decorations: (plugin) => plugin.decorations });
}

const jsonGuides = guidesFor('JSON');
const xmlGuides = guidesFor('XML');

export function structureGuides(format) {
  return format === 'JSON' ? jsonGuides : format === 'XML' ? xmlGuides : [];
}
