'use strict';

const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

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
    const memory = JSON.parse(
      fs.readFileSync(MEMORY_FILE, 'utf8')
    );

    if (
      !Array.isArray(memory.projects) ||
      !Array.isArray(memory.tasks) ||
      !Array.isArray(memory.notes)
    ) {
      throw new Error('Formato de memoria inválido.');
    }

    return memory;
  } catch (error) {
    throw new Error('No se pudo leer la memoria de Lira.');
  }
}

function writeMemory(memory) {
  if (
    !memory ||
    !Array.isArray(memory.projects) ||
    !Array.isArray(memory.tasks) ||
    !Array.isArray(memory.notes)
  ) {
    throw new Error('Los datos de memoria no son válidos.');
  }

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
  if (
    !project ||
    typeof project.name !== 'string' ||
    !project.name.trim()
  ) {
    throw new Error('El proyecto necesita un nombre válido.');
  }

  const memory = readMemory();

  const newProject = {
    id: crypto.randomUUID(),
    name: project.name.trim(),
    description: typeof project.description === 'string'
      ? project.description.trim()
      : '',
    status: project.status || 'active',
    repository: project.repository || null,
    createdAt: new Date().toISOString()
  };

  memory.projects.push(newProject);

  writeMemory(memory);

  return newProject;
}

function addNote(text, projectId = null) {
  if (typeof text !== 'string' || !text.trim()) {
    throw new Error('La nota no puede estar vacía.');
  }

  const memory = readMemory();

  const note = {
    id: crypto.randomUUID(),
    projectId,
    text: text.trim(),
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
