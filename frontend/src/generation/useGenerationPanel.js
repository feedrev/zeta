import { useRef, useState } from 'react';
import { suggestOperations } from '../contracts/contractModel.js';
import { generateDemoResponse } from './demoGeneration.js';

const initialPanel = () => ({ open: false, origin: null, requestContext: null, mode: 'all', query: '',
  operationId: null, variantId: null, results: [], activeResultId: null, error: null, message: null });
const firstVariant = (operation) => operation?.protocol === 'REST' ? operation.responses[0]?.id ?? null : null;

// One implementation and independent result tabs per working pane/project, shared by both entry points.
export default function useGenerationPanel(projectId, operations) {
  const [projects, setProjects] = useState({});
  const sequence = useRef(0);
  const layouts = useRef({});
  const state = projects[projectId] ?? initialPanel();
  const update = (change) => setProjects((current) => ({ ...current,
    [projectId]: change(current[projectId] ?? initialPanel()),
  }));
  return {
    ...state,
    layout: layouts.current[projectId], rememberLayout: (layout) => { layouts.current[projectId] = layout; },
    patch: (patch) => update((current) => ({ ...current, ...patch })),
    openFrom: (origin, requestContext = null, operationId = null) => {
      const candidates = suggestOperations(operations, requestContext);
      const operation = operations.find((item) => item.id === operationId)
        ?? (requestContext && candidates.length === 1 ? candidates[0] : null);
      update((current) => ({ ...current, open: true, origin, requestContext,
        mode: requestContext ? 'suggested' : 'all', query: '', operationId: operation?.id ?? null,
        variantId: firstVariant(operation), activeResultId: null, error: null, message: null,
      }));
    },
    close: () => update((current) => ({ ...current, open: false })),
    chooseOperation: (operation) => update((current) => ({ ...current, operationId: operation.id,
      variantId: firstVariant(operation), activeResultId: null, error: null, message: null,
    })),
    run: () => {
      const operation = operations.find((item) => item.id === state.operationId);
      const generated = generateDemoResponse(operation, state.variantId);
      if (generated.error) {
        update((current) => ({ ...current, error: generated.error, activeResultId: null, message: null }));
        return;
      }
      const result = { ...generated, id: `${projectId}/generated-${++sequence.current}`, projectId,
        initialContent: generated.content, editorSession: { state: null, callbacks: null },
      };
      update((current) => ({ ...current, results: [...current.results, result], activeResultId: result.id,
        error: null, message: 'Демонстрационный результат готов. Он не сохранён в библиотеке или сценарии.',
      }));
    },
    changeResult: (id, content) => update((current) => ({ ...current,
      results: current.results.map((result) => result.id === id ? { ...result, content } : result),
    })),
    chooseResult: (id) => update((current) => ({ ...current, activeResultId: id, error: null, message: null })),
    closeResult: (id) => {
      const result = state.results.find((item) => item.id === id);
      if (result?.content !== result?.initialContent && !window.confirm('Удалить изменённый результат из этой панели? Скопированный ранее текст в буфере сохранится.')) return;
      update((current) => {
        const index = current.results.findIndex((item) => item.id === id);
        const results = current.results.filter((item) => item.id !== id);
        return { ...current, results, activeResultId: current.activeResultId === id
          ? results[Math.min(index, results.length - 1)]?.id ?? null : current.activeResultId };
      });
    },
  };
}
