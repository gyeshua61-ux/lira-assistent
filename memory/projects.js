'use strict';

const { readMemory, addProject } = require('./store');

function createProject(data) {
  return addProject(data);
}

function getProjects() {
  const memory = readMemory();

  return memory.projects;
}

function findProject(id) {
  const memory = readMemory();

  return memory.projects.find(
    project => project.id === id
  ) || null;
}

function searchProjects(query) {
  if (typeof query !== 'string' || !query.trim()) {
    return [];
  }

  const memory = readMemory();
  const search = query.trim().toLowerCase();

  return memory.projects.filter(project =>
    project.name.toLowerCase().includes(search) ||
    project.description.toLowerCase().includes(search)
  );
}

module.exports = {
  createProject,
  getProjects,
  findProject,
  searchProjects
};
