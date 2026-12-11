import React from 'react';
import { Cell, Grid, Gridline } from 'react-resizable-panels';
import ScenarioEditor from './ScenarioEditor.jsx';

const columns = [{ id: 'editor' }];
const rows = [
  { id: 'mapping', defaultSize: '50%', minSize: '20%' },
  { id: 'body', defaultSize: '50%', minSize: '20%' },
];

export default function ScenarioEditors({ side, project, panel }) {
  const prefix = side + '-' + encodeURIComponent(project);
  const bothVisible = !panel.collapsedEditor;
  const editor = (kind) => {
    const otherKind = kind === 'mapping' ? 'body' : 'mapping';
    return (
      <ScenarioEditor side={side} project={project} panel={panel} kind={kind}
        canCollapse={bothVisible}
        onRestoreOther={panel.collapsedEditor === otherKind ? panel.restoreEditor : undefined} />
    );
  };

  return (
    <div className="scenario-editors">
      {bothVisible ? (
        <Grid id={`${prefix}-editors-split`} className="scenario-editors-grid"
          columns={columns} rows={rows} defaultLayout={panel.editorLayout}
          onLayoutChanged={panel.rememberEditorLayout} resizeTargetMinimumSize={{ fine: 8, coarse: 20 }}>
          <Cell id={`${prefix}-mapping-cell`} column={0} row={0} className="scenario-editor-cell">
            {editor('mapping')}
          </Cell>
          <Gridline type="row" row={1} className="editor-divider" aria-label="Изменить высоту редакторов mappings и ответов" />
          <Cell id={`${prefix}-body-cell`} column={0} row={1} className="scenario-editor-cell">
            {editor('body')}
          </Cell>
        </Grid>
      ) : editor(panel.collapsedEditor === 'mapping' ? 'body' : 'mapping')}
    </div>
  );
}
