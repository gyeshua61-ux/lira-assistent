'use strict';

const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const MEMORY_DIR = path.resolve(
  process.env.LIRA_MEMORY_DIR ||
  path.join(process.cwd(), 'data')
);

const MEMORY_FILE = path.join(MEMORY_DIR, 'memory.json');

function createEmptyMemory() {
  return {
    projects: [],
    tasks: [],
    notes: [],
    updatedAt: new Date().toISOString()
  };
}

function validateMemory(memory) {
  if (
    !memory ||
    typeof memory !== 'object' ||
    Array.isArray(memory) ||
    !Array.isArray(memory.projects) ||
    !Array.isArray(memory.tasks) ||
    !Array.isArray(memory.notes)
  ) {
    throw new Error('Formato de memoria inválido.');
  }

  return memory;
}

function ensureMemory() {
  fs.mkdirSync(MEMORY_DIR, { recursive: true });

  if (!fs.statSync(MEMORY_DIR).isDirectory()) {
    throw new Error('El directorio de memoria no es válido.');
  }

  if (!fs.existsSync(MEMORY_FILE)) {
    fs.writeFileSync(
      MEMORY_FILE,
      JSON.stringify(createEmptyMemory(), null, 2),
      {
        encoding: 'utf8',
        flag: 'wx'
      }
    );
  }
}

function readMemory() {
  ensureMemory();

  try {
    const content = fs.readFileSync(MEMORY_FILE, 'utf8');
    const memory = JSON.parse(content);

    return validateMemory(memory);

  } catch (error) {
    throw new Error(
      'No se pudo leer la memoria de LIRA. Revisa el archivo de memoria.'
    );
  }
}

function writeMemory(memory) {
  validateMemory(memory);

  ensureMemory();

  memory.updatedAt = new Date().toISOString();

  const temporaryFile = path.join(
    MEMORY_DIR,
    `memory-${crypto.randomUUID()}.tmp`
  );

  try {
    fs.writeFileSync(
      temporaryFile,
      JSON.stringify(memory, null, 2),
      {
        encoding: 'utf8',
        flag: 'wx'
      }
    );

    fs.renameSync(temporaryFile, MEMORY_FILE);

    return memory;

  } catch (error) {
    try {
      if (fs.existsSync(temporaryFile)) {
        fs.unlinkSync(temporaryFile);
      }
    } catch (_) {
      // No ocultar el error original.
    }

    throw new Error('No se pudo guardar la memoria de LIRA.');
  }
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
    description:
      typeof project.description === 'string'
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
  if (
    typeof text !== 'string' ||
    !text.trim()
  ) {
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
