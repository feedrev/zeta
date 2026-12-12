import React, { useRef, useState } from 'react';
import { Cell, Grid, Gridline } from 'react-resizable-panels';
import NavigationRail from './NavigationRail.jsx';
import WorkPanel from './WorkPanel.jsx';
import HttpJournal from './journal/HttpJournal.jsx';
import useJournalPanel from './journal/useJournalPanel.js';
import ScenarioSection from './scenarios/ScenarioSection.jsx';

const columns = [
  { id: 'left', defaultSize: '50%', minSize: '20%' },
  { id: 'right', defaultSize: '50%', minSize: '20%' },
];
const rows = [{ id: 'workspace' }];

export default function Workspace({ project, activeScenario, trees, leftScenario, rightScenario, projectPending,
  onClearJournal, onJournalProjectChange }) {
  const [panels, setPanels] = useState({
    left: { sectionId: 'scenarios', visible: true },
    right: { sectionId: 'journal', visible: true },
  });
  const leftJournal = useJournalPanel(panels.left.visible && panels.left.sectionId === 'journal');
  const rightJournal = useJournalPanel(panels.right.visible && panels.right.sectionId === 'journal');
  const leftNavigation = useRef(null);
  const rightNavigation = useRef(null);
  // Keep the two-panel ratio while one panel temporarily occupies the whole space.
  const splitLayout = useRef(undefined);
  const bothVisible = panels.left.visible && panels.right.visible;

  const selectSection = (side, sectionId) => {
    setPanels((current) => ({ ...current, [side]: { sectionId, visible: true } }));
  };

  async function clearJournal() {
    if (await onClearJournal()) {
      leftJournal.reset();
      rightJournal.reset();
    }
  }

  function openMapping(side, address) {
    if (address.project !== project) {
      if (!window.confirm('Переключить обе панели на проект «' + address.project + '»? Внутренний буфер будет очищен. Открытые документы и черновики сохранятся.')) return;
      onJournalProjectChange(address.project);
    } else {
      trees.retry();
    }
    const target = side === 'left' ? rightScenario : leftScenario;
    const source = side === 'left' ? leftScenario : rightScenario;
    target.revealMapping(address, source);
    selectSection(side === 'left' ? 'right' : 'left', 'scenarios');
  }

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
        <ScenarioSection side={side} projectPending={projectPending} project={project} activeScenario={activeScenario} trees={trees}
          panel={side === 'left' ? leftScenario : rightScenario} />
      )}
      {panels[side].sectionId === 'journal' && (
        <HttpJournal side={side} panel={side === 'left' ? leftJournal : rightJournal}
          busy={side === 'left' ? leftScenario.busy : rightScenario.busy} project={project} onClear={clearJournal}
          onOpen={address => openMapping(side, address)} />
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
