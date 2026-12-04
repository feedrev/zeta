import React from 'react';
import { Cell, Grid, Gridline } from 'react-resizable-panels';
import ScenarioEditor from './ScenarioEditor.jsx';

const columns = [{ id: 'editor' }];
const rows = [
  { id: 'mapping', defaultSize: '50%', minSize: '20%' },
  { id: 'response', defaultSize: '50%', minSize: '20%' },
];

export default function ScenarioEditors({ side, project, panel }) {
  const bothVisible = !panel.collapsedEditors.mapping && !panel.collapsedEditors.response;
  const editor = (kind) => {
    const otherKind = kind === 'mapping' ? 'response' : 'mapping';
    return (
      <ScenarioEditor side={side} project={project} panel={panel} kind={kind}
        canCollapse={bothVisible}
        onRestoreOther={panel.collapsedEditors[otherKind] ? () => panel.restoreEditor(otherKind) : undefined} />
    );
  };

  return (
    <div className="scenario-editors">
      {bothVisible ? (
        <Grid id={`${side}-${project.id}-editors-split`} className="scenario-editors-grid"
          columns={columns} rows={rows} defaultLayout={panel.editorLayout}
          onLayoutChanged={panel.rememberEditorLayout} resizeTargetMinimumSize={{ fine: 8, coarse: 20 }}>
          <Cell id={`${side}-${project.id}-mapping-cell`} column={0} row={0} className="scenario-editor-cell">
            {editor('mapping')}
          </Cell>
          <Gridline type="row" row={1} className="editor-divider" aria-label="Изменить высоту редакторов mappings и ответов" />
          <Cell id={`${side}-${project.id}-response-cell`} column={0} row={1} className="scenario-editor-cell">
            {editor('response')}
          </Cell>
        </Grid>
      ) : editor(panel.collapsedEditors.mapping ? 'response' : 'mapping')}
    </div>
  );
}
