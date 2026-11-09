import { useCallback, useRef, useState } from 'react';

const limit = 10;
const openTab = (state, path) => {
  if (state.paths.includes(path)) return { ...state, active: path, error: null };
  if (state.paths.length >= limit) return { ...state, error: 'Открыто 10 вкладок. Закройте одну из вкладок, чтобы открыть другой файл.' };
  return { paths: [...state.paths, path], active: path, error: null };
};

export default function useEditorTabs() {
  const [state, setState] = useState({ paths: [], active: null, error: null });
  const current = useRef(state);
  const update = useCallback((change) => {
    const next = change(current.current);
    current.current = next;
    setState(next);
    return next;
  }, []);
  const open = useCallback((path) => update((previous) => openTab(previous, path)).paths.includes(path), [update]);
  const close = useCallback((path) => update((previous) => {
    const index = previous.paths.indexOf(path);
    const paths = previous.paths.filter((entry) => entry !== path);
    return { paths, active: previous.active === path ? paths[Math.min(index, paths.length - 1)] ?? null : previous.active, error: null };
  }), [update]);
  const reconcile = useCallback((remap, retain, createdPath = null) => update((previous) => {
    const paths = [...new Set(previous.paths.map(remap))].filter(retain);
    const active = remap(previous.active);
    const next = { ...previous, paths, active: paths.includes(active) ? active : paths[0] ?? null };
    return createdPath ? openTab(next, createdPath) : next;
  }), [update]);
  return { ...state, open, close, reconcile };
}
