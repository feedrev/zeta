import React, { useRef, useState } from 'react';
import { Cell, Grid, Gridline } from 'react-resizable-panels';
import NavigationRail from './NavigationRail.jsx';
import WorkPanel from './WorkPanel.jsx';
import ScenarioSection from './scenarios/ScenarioSection.jsx';
import useScenarioPanel from './scenarios/useScenarioPanel.js';
import ResponsesSection from './responses/ResponsesSection.jsx';
import useResponsesPanel from './responses/useResponsesPanel.js';
import { responsesForProject } from './responses/responseModel.js';
import HttpJournal from './journal/HttpJournal.jsx';
import useJournalPanel from './journal/useJournalPanel.js';
import { contentFormat, historyLabel, requestSearchContext } from './journal/journalModel.js';
import ContractsSection from './contracts/ContractsSection.jsx';
import useContractsPanel from './contracts/useContractsPanel.js';
import { availableOperations } from './contracts/contractModel.js';
import useGenerationPanel from './generation/useGenerationPanel.js';

const columns = [
  { id: 'left', defaultSize: '50%', minSize: '20%' },
  { id: 'right', defaultSize: '50%', minSize: '20%' },
];
const rows = [{ id: 'workspace' }];

export default function Workspace({ project, demo, journal, contracts }) {
  const leftJournal = useJournalPanel(journal.entries);
  const rightJournal = useJournalPanel(journal.entries);
  const leftScenario = useScenarioPanel(project, demo.documents, demo.savedDocuments, demo.saveDocument);
  const rightScenario = useScenarioPanel(project, demo.documents, demo.savedDocuments, demo.saveDocument);
  const responseItems = responsesForProject(project.id, demo.documents, demo.savedDocuments, demo.library);
  const leftResponses = useResponsesPanel(project.id, responseItems, demo.saveLibraryEntry);
  const rightResponses = useResponsesPanel(project.id, responseItems, demo.saveLibraryEntry);
  const operations = availableOperations(contracts.entries, project.id);
  const leftContracts = useContractsPanel(project.id, contracts.entries, contracts.saveFile);
  const rightContracts = useContractsPanel(project.id, contracts.entries, contracts.saveFile);
  const leftGeneration = useGenerationPanel(project.id, operations);
  const rightGeneration = useGenerationPanel(project.id, operations);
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

  const findAnswer = (side, entry) => {
    const opposite = side === 'left' ? 'right' : 'left';
    const responses = opposite === 'left' ? leftResponses : rightResponses;
    const generation = opposite === 'left' ? leftGeneration : rightGeneration;
    generation.close();
    responses.startRequestSearch(requestSearchContext(entry));
    setPanels((current) => ({ ...current, [opposite]: { sectionId: 'responses', visible: true } }));
  };
  const copyJournalResponse = (entry) => {
    if (typeof entry.response?.body !== 'string') return;
    demo.copyResponseSnapshot(project.id, {
      name: `HTTP ${entry.status}: ${entry.method} ${entry.url}`,
      comment: `Из журнала Runtime: ${entry.timestamp}\n${historyLabel(entry)}`,
      content: entry.response.body, format: contentFormat(entry.response),
    });
  };

  const panel = (side) => (
    <WorkPanel side={side} sectionId={panels[side].sectionId}
      canHide={bothVisible} onHide={() => hidePanel(side)}>
      {panels[side].sectionId === 'scenarios' && (
        <ScenarioSection side={side} project={project}
          panel={side === 'left' ? leftScenario : rightScenario} activeScenario={demo.activeScenario}
          onActivate={demo.activateScenario} onStop={demo.stopScenario} transfer={demo} />
      )}
      {panels[side].sectionId === 'responses' && (
        <ResponsesSection side={side} project={project} panel={side === 'left' ? leftResponses : rightResponses} demo={demo}
          contracts={contracts} operations={operations} generation={side === 'left' ? leftGeneration : rightGeneration} />
      )}
      {panels[side].sectionId === 'journal' && (
        <HttpJournal side={side} project={project} journal={journal}
          panel={side === 'left' ? leftJournal : rightJournal} clipboard={demo.clipboard}
          onFindAnswer={(entry) => findAnswer(side, entry)} onCopyResponse={copyJournalResponse} />
      )}
      {panels[side].sectionId === 'contracts' && (
        <ContractsSection side={side} project={project} contracts={contracts} operations={operations}
          panel={side === 'left' ? leftContracts : rightContracts} generation={side === 'left' ? leftGeneration : rightGeneration} demo={demo} />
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
