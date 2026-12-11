import React, { useEffect, useId } from 'react';
import TreeActions from './TreeActions.jsx';
import Icon from '../Icons.jsx';

function nameOf(path) {
  return path.slice(path.lastIndexOf('/') + 1);
}

function Chevron({ expanded }) {
  return <span className={expanded ? 'tree-chevron is-open' : 'tree-chevron'}><Icon name="chevron" /></span>;
}

function Group({ field, address, groupKey, panel, children }) {
  const path = address[field];
  const id = useId();
  const expanded = !panel.collapsedGroups.has(groupKey);
  return (
    <li>
      <TreeActions panel={panel} field={field} address={address}>
        <button type="button" className="scenario-tree-row folder-row" title={path}
          aria-expanded={expanded} aria-controls={id} onClick={() => panel.toggleGroup(groupKey)}>
          <Chevron expanded={expanded} />
          <Icon name="folder" /><span className="tree-label">{nameOf(path)}</span>
        </button>
      </TreeActions>
      <ul id={id} hidden={!expanded}>{expanded && children}</ul>
    </li>
  );
}

function StubNodes({ nodes, panel }) {
  if (!nodes.length) return <li className="empty-scenario">Нет заглушек</li>;
  return nodes.map(({ kind, address, children }) => {
    if (kind === 'GROUP') {
      const key = JSON.stringify(['stubGroup', address.scenario, address.stubGroup]);
      return (
        <Group key={key} groupKey={key} field="stubGroup" address={address} panel={panel}>
          <StubNodes nodes={children} panel={panel} />
        </Group>
      );
    }
    return (
      <li key={address.stub} className="scenario-stub">
        <TreeActions panel={panel} field="stub" address={address}>
          <div className="stub-name" title={address.stub}>
            <Icon name="mapping" /><span className="tree-label">{nameOf(address.stub)}</span>
          </div>
        </TreeActions>
        <div className="stub-file-actions">
          <button type="button" disabled={panel.projectPending} title={address.stub + ' · Mapping'}
            onClick={() => panel.openDocument(address, 'mapping')}><Icon name="mapping" />Mapping</button>
          <button type="button" disabled={panel.projectPending} title={address.stub + ' · Ответ'}
            onClick={() => panel.openDocument(address, 'body')}><Icon name="file" />Ответ</button>
        </div>
      </li>
    );
  });
}

function StubTree({ address, branch, panel, loadStubs }) {
  useEffect(() => {
    if (!branch) loadStubs(address);
  }, [address, branch, loadStubs]);

  if (!branch || branch.loading) {
    return <li className="empty-scenario" role="status">Загрузка заглушек…</li>;
  }
  if (branch.error) {
    return (
      <li className="empty-scenario" role="alert">
        {branch.error} <button type="button" className="compact-button" onClick={() => loadStubs(address)}>Повторить</button>
      </li>
    );
  }
  return <StubNodes nodes={branch.nodes} panel={panel} />;
}

function countStubs(nodes) {
  return nodes.reduce((count, node) => count + (node.kind === 'GROUP' ? countStubs(node.children) : 1), 0);
}

function ScenarioRow({ node, panel, activeScenario, stubs, loadStubs }) {
  const id = useId();
  const { project, scenario } = node.address;
  const damaged = node.kind === 'DAMAGED_SCENARIO';
  const selected = panel.selected === scenario;
  const expanded = !damaged && panel.expanded.has(scenario);
  const active = activeScenario?.project === project && activeScenario.scenario === scenario;
  const branch = stubs.get(scenario);
  return (
    <li>
      <TreeActions panel={panel} field="scenario" address={node.address} damaged={damaged}>
        <button type="button" className={'scenario-tree-row scenario-row' + (selected ? ' is-selected' : '')}
          title={scenario} disabled={damaged} aria-pressed={selected} aria-expanded={expanded}
          aria-controls={id} onClick={() => panel.toggleScenario(scenario)}>
          {!damaged && <Chevron expanded={expanded} />}
          <Icon name="scenario" /><span className="tree-label">{nameOf(scenario)}</span>
          {damaged && <span className="stub-count">Повреждён</span>}
          {branch?.nodes && <span className="stub-count">{countStubs(branch.nodes)}</span>}
          {active && <span className="active-dot" role="img" aria-label="Активный сценарий" />}
        </button>
      </TreeActions>
      <ul id={id} className="scenario-stubs" hidden={!expanded}>
        {expanded && <StubTree address={node.address} branch={branch} panel={panel} loadStubs={loadStubs} />}
      </ul>
    </li>
  );
}

export default function ScenarioTree({ nodes, panel, activeScenario, stubs, loadStubs }) {
  function renderNodes(items) {
    if (!items.length) return <li className="empty-scenario">Нет сценариев</li>;
    return items.map(node => {
      if (node.kind === 'GROUP') {
        const path = node.address.scenarioGroup;
        const key = JSON.stringify(['scenarioGroup', path]);
        return (
          <Group key={key} groupKey={key} field="scenarioGroup" address={node.address} panel={panel}>
            {renderNodes(node.children)}
          </Group>
        );
      }
      return (
        <ScenarioRow key={node.address.scenario} node={node} panel={panel}
          activeScenario={activeScenario} stubs={stubs} loadStubs={loadStubs} />
      );
    });
  }

  return <ul>{renderNodes(nodes)}</ul>;
}
