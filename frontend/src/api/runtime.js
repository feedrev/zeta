import { requestJson } from './http.js';

export function isRuntimeState(state) {
  const active = state?.activeScenario;
  return typeof state?.cleanupRequired === 'boolean' &&
    (active === null || (typeof active?.project === 'string' && typeof active?.scenario === 'string'));
}

export async function readRuntime(signal) {
  const { state } = await requestJson('/runtime', { signal });
  if (!isRuntimeState(state)) throw new Error('Некорректное состояние Runtime.');
  return state;
}

export function activateScenario(project, scenario) {
  return requestJson('/runtime/activate', { method: 'POST', body: { project, scenario } });
}

export function stopScenario() {
  return requestJson('/runtime/stop', { method: 'POST' });
}
