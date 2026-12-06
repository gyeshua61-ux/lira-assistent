'use strict';

const { readMemory, addProject } = require('./store');

function createProject(userId, data) {
  return addProject(userId, data);
}

function getProjects(userId) {
  const memory = readMemory(userId);

  return memory.projects;
}

function findProject(userId, id) {
  const memory = readMemory(userId);

  return memory.projects.find(
    project => project.id === id
  ) || null;
}

function searchProjects(userId, query) {
  if (typeof query !== 'string' || !query.trim()) {
    return [];
  }

  const memory = readMemory(userId);
  const search = query.trim().toLowerCase();

  return memory.projects.filter(project =>
    (typeof project.name === 'string' &&
      project.name.toLowerCase().includes(search)) ||
    (typeof project.description === 'string' &&
      project.description.toLowerCase().includes(search))
  );
}

module.exports = {
  createProject,
  getProjects,
  findProject,
  searchProjects
};
