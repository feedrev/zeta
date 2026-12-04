import React, { useLayoutEffect, useRef } from 'react';
import { basicSetup } from 'codemirror';
import { EditorState } from '@codemirror/state';
import { EditorView } from '@codemirror/view';
import { json } from '@codemirror/lang-json';
import { xml } from '@codemirror/lang-xml';
import { editorHighlighting } from '../scenarios/editorHighlighting.js';

// ContentViewer extracted from legacy HttpJournal, with the shared dark palette.
const viewerTheme = EditorView.theme({
  '&': { height: '100%', fontSize: '11px' },
  '.cm-scroller': { overflow: 'auto', fontFamily: 'Consolas, "Liberation Mono", monospace' },
  '.cm-content': { padding: '7px 0' },
  '.cm-line': { padding: '0 8px' },
  '&.cm-focused': { outline: 'none' },
}, { dark: true });

export default function ContentViewer({ text, format, label }) {
  const host = useRef(null);
  useLayoutEffect(() => {
    const view = new EditorView({
      parent: host.current,
      state: EditorState.create({
        doc: text,
        extensions: [
          basicSetup, ...(format === 'json' ? [json()] : format === 'xml' ? [xml()] : []), viewerTheme, editorHighlighting,
          EditorState.readOnly.of(true), EditorView.editable.of(false),
          EditorView.contentAttributes.of({ 'aria-label': label, 'aria-readonly': 'true', tabindex: '0' }),
        ],
      }),
    });
    const observer = new ResizeObserver(() => view.requestMeasure());
    observer.observe(host.current);
    return () => { observer.disconnect(); view.destroy(); };
  }, [text, format, label]);
  return <div className="request-json" ref={host} />;
}
