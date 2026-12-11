import { requestJson } from './http.js';

export async function listProjects(signal) {
  const result = await requestJson('/projects', { signal });
  if (!Array.isArray(result.projects) || result.projects.some(item => !item?.project || typeof item.project !== 'string')) {
    throw new Error('Некорректный список проектов.');
  }
  return result;
}

export function createProject(project) {
  return requestJson('/projects', { method: 'POST', body: { project }, expectedStatus: 201 });
}
