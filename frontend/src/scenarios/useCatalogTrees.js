import { useCallback, useEffect, useRef, useState } from 'react';
import { readScenarioTree, readStubTree } from '../api/catalog.js';

export default function useCatalogTrees(project) {
  const [tree, setTree] = useState(null);
  const [attempt, setAttempt] = useState(0);
  const current = useRef(null);

  useEffect(() => {
    if (!project) {
      setTree(null);
      return;
    }
    const controller = new AbortController();
    const { signal } = controller;
    current.current = { project, signal, pending: new Map() };
    setTree(null);
    readScenarioTree(project, signal).then(
      nodes => {
        if (!signal.aborted) setTree({ project, nodes, stubs: new Map() });
      },
      error => {
        if (!signal.aborted) setTree({ project, error: error.message });
      },
    );
    return () => controller.abort();
  }, [project, attempt]);

  const loadStubs = useCallback((address, reload = false) => {
    const { scenario } = address;
    const { project, signal, pending } = current.current;
    if (address.project !== project || signal.aborted || (!reload && pending.has(scenario))) return;
    const request = readStubTree(address, signal);
    pending.set(scenario, request);
    const update = branch => {
      if (signal.aborted || pending.get(scenario) !== request) return;
      setTree(previous => ({
        ...previous, stubs: new Map(previous.stubs).set(scenario, branch),
      }));
    };
    update({ loading: true });
    request.then(
      nodes => update({ nodes }),
      error => update({ error: error.message }),
    ).finally(() => {
      if (pending.get(scenario) === request) pending.delete(scenario);
    });
  }, []);

  return {
    tree: tree?.project === project ? tree : null,
    retry: () => setAttempt(value => value + 1),
    loadStubs,
  };
}
