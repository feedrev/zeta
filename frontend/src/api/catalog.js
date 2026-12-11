import { requestJson } from './http.js';

export function listProjects(signal) {
  return requestJson('/projects', { signal });
}

export function createProject(project) {
  return requestJson('/projects', { method: 'POST', body: { project }, expectedStatus: 201 });
}
