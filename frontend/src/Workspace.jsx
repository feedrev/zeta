import React, { useRef, useState } from 'react';
import { Cell, Grid, Gridline } from 'react-resizable-panels';
import NavigationRail from './NavigationRail.jsx';
import WorkPanel from './WorkPanel.jsx';
import ScenarioSection from './scenarios/ScenarioSection.jsx';
import useScenarioPanel from './scenarios/useScenarioPanel.js';
import useCatalogTrees from './scenarios/useCatalogTrees.js';

const columns = [
  { id: 'left', defaultSize: '50%', minSize: '20%' },
  { id: 'right', defaultSize: '50%', minSize: '20%' },
];
const rows = [{ id: 'workspace' }];

export default function Workspace({ project, activeScenario }) {
  const trees = useCatalogTrees(project);
  const leftScenario = useScenarioPanel(project);
  const rightScenario = useScenarioPanel(project);
  const [panels, setPanels] = useState({
    left: { sectionId: 'scenarios', visible: true },
    right: { sectionId: 'journal', visible: true },
  });
  const leftNavigation = useRef(null);
  const rightNavigation = useRef(null);
  // Keep the two-panel ratio while one panel temporarily occupies the whole space.
  const splitLayout = useRef(undefined);
  const bothVisible = panels.left.visible && panels.right.visible;

  const selectSection = (side, sectionId) => {
    setPanels((current) => ({ ...current, [side]: { sectionId, visible: true } }));
  };

  const hidePanel = (side) => {
    const otherSide = side === 'left' ? 'right' : 'left';
    setPanels((current) => {
      if (!current[otherSide].visible) return current;
      return { ...current, [side]: { ...current[side], visible: false } };
    });
    // The close button is unmounted; leave keyboard focus on a way to reopen it.
    const navigation = side === 'left' ? leftNavigation : rightNavigation;
    navigation.current?.querySelector('button')?.focus();
  };

  const panel = (side) => (
    <WorkPanel side={side} sectionId={panels[side].sectionId}
      canHide={bothVisible} onHide={() => hidePanel(side)}>
      {panels[side].sectionId === 'scenarios' && (
        <ScenarioSection project={project} activeScenario={activeScenario} trees={trees}
          panel={side === 'left' ? leftScenario : rightScenario} />
      )}
    </WorkPanel>
  );

  return (
    <div className="workspace">
      <NavigationRail side="left" sectionId={panels.left.sectionId}
        visible={panels.left.visible} onSelect={(sectionId) => selectSection('left', sectionId)}
        navigationRef={leftNavigation} />
      <main className="working-area" aria-label="Рабочее пространство">
        {bothVisible ? (
          <Grid id="workspace-split" className="workspace-grid" columns={columns} rows={rows}
            defaultLayout={splitLayout.current}
            onLayoutChanged={(layout) => { splitLayout.current = layout; }}
            resizeTargetMinimumSize={{ fine: 8, coarse: 20 }}>
            <Cell id="left-workspace" column={0} row={0} className="workspace-cell">
              {panel('left')}
            </Cell>
            <Gridline type="column" column={1} className="workspace-divider"
              aria-label="Изменить ширину рабочих панелей" />
            <Cell id="right-workspace" column={1} row={0} className="workspace-cell">
              {panel('right')}
            </Cell>
          </Grid>
        ) : panel(panels.left.visible ? 'left' : 'right')}
      </main>
      <NavigationRail side="right" sectionId={panels.right.sectionId}
        visible={panels.right.visible} onSelect={(sectionId) => selectSection('right', sectionId)}
        navigationRef={rightNavigation} />
    </div>
  );
}
