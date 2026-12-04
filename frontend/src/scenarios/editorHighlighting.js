import { syntaxHighlighting } from '@codemirror/language';
import { classHighlighter, tagHighlighter, tags } from '@lezer/highlight';

const nullHighlighter = tagHighlighter([{ tag: tags.null, class: 'tok-null' }]);

// Stable token classes let CSS themes apply without recreating editor states.
export const editorHighlighting = syntaxHighlighting({
  style: tokenTags => nullHighlighter.style(tokenTags) ?? classHighlighter.style(tokenTags),
});
