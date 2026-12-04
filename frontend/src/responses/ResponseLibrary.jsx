import React from 'react';
import LibraryTree from '../components/LibraryTree.jsx';

export default function ResponseLibrary({ side, projectId, library, panel }) {
  return <LibraryTree idPrefix={`${side}-library`} projectId={projectId} entries={library} panel={panel}
    onOpenFile={panel.openResponse} label="Библиотека ответов" rootLabel="Корень библиотеки" />;
}
