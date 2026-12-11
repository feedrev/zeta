import { requestJson } from './http.js';

export async function readRuntime(signal) {
  const { state } = await requestJson('/runtime', { signal });
  const active = state?.activeScenario;
  if (typeof state?.cleanupRequired !== 'boolean' ||
      (active !== null && (typeof active?.project !== 'string' || typeof active?.scenario !== 'string'))) {
    throw new Error('Некорректное состояние Runtime.');
  }
  return state;
}
