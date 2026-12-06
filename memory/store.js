'use strict';

const fs = require('fs');
const path = require('path');

const MEMORY_DIR = process.env.LIRA_MEMORY_DIR ||
  path.join(process.cwd(), 'data');

const MEMORY_FILE = path.join(MEMORY_DIR, 'memory.json');

function ensureMemory() {
  fs.mkdirSync(MEMORY_DIR, { recursive: true });

  if (!fs.existsSync(MEMORY_FILE)) {
    fs.writeFileSync(
      MEMORY_FILE,
      JSON.stringify({
        projects: [],
        tasks: [],
        notes: [],
        updatedAt: new Date().toISOString()
      }, null, 2),
      'utf8'
    );
  }
}

function readMemory() {
  ensureMemory();

  try {
    return JSON.parse(
      fs.readFileSync(MEMORY_FILE, 'utf8')
    );
  } catch (error) {
    throw new Error('No se pudo leer la memoria de Lira.');
  }
}

function writeMemory(memory) {
  ensureMemory();

  memory.updatedAt = new Date().toISOString();

  const tempFile = MEMORY_FILE + '.tmp';

  fs.writeFileSync(
    tempFile,
    JSON.stringify(memory, null, 2),
    'utf8'
  );

  fs.renameSync(tempFile, MEMORY_FILE);

  return memory;
}

function addProject(project) {
  const memory = readMemory();

  const newProject = {
    id: require('crypto').randomUUID(),
    name: project.name,
    description: project.description || '',
    status: project.status || 'active',
    repository: project.repository || null,
    createdAt: new Date().toISOString()
  };

  memory.projects.push(newProject);

  writeMemory(memory);

  return newProject;
}

function addNote(text, projectId = null) {
  const memory = readMemory();

  const note = {
    id: require('crypto').randomUUID(),
    projectId,
    text,
    createdAt: new Date().toISOString()
  };

  memory.notes.push(note);

  writeMemory(memory);

  return note;
}

module.exports = {
  readMemory,
  writeMemory,
  addProject,
  addNote
};
