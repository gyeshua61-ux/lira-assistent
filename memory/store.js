'use strict';

const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const MEMORY_DIR = path.resolve(
  process.env.LIRA_MEMORY_DIR ||
  path.join(process.cwd(), 'data')
);

function validateUserId(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.length > 128
  ) {
    throw new Error('Se necesita un usuario autenticado para acceder a la memoria.');
  }

  return userId.trim();
}

function getUserMemoryFile(userId) {
  const cleanUserId = validateUserId(userId);

  // El hash evita utilizar directamente el UID como nombre de carpeta.
  const userFolder = crypto
    .createHash('sha256')
    .update(cleanUserId)
    .digest('hex');

  return path.join(MEMORY_DIR, userFolder, 'memory.json');
}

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

function ensureMemory(userId) {
  const memoryFile = getUserMemoryFile(userId);
  const userDirectory = path.dirname(memoryFile);

  fs.mkdirSync(userDirectory, { recursive: true });

  if (!fs.statSync(userDirectory).isDirectory()) {
    throw new Error('El directorio de memoria no es válido.');
  }

  if (!fs.existsSync(memoryFile)) {
    try {
      fs.writeFileSync(
        memoryFile,
        JSON.stringify(createEmptyMemory(), null, 2),
        {
          encoding: 'utf8',
          flag: 'wx'
        }
      );
    } catch (error) {
      // Otro proceso pudo crear el archivo al mismo tiempo.
      if (error.code !== 'EEXIST') {
        throw error;
      }
    }
  }

  return memoryFile;
}

function readMemory(userId) {
  const memoryFile = ensureMemory(userId);

  try {
    const content = fs.readFileSync(memoryFile, 'utf8');
    const memory = JSON.parse(content);

    return validateMemory(memory);
  } catch (error) {
    throw new Error(
      'No se pudo leer la memoria de esta cuenta.'
    );
  }
}

function writeMemory(userId, memory) {
  validateUserId(userId);
  validateMemory(memory);

  const memoryFile = ensureMemory(userId);
  const memoryDirectory = path.dirname(memoryFile);

  memory.updatedAt = new Date().toISOString();

  const temporaryFile = path.join(
    memoryDirectory,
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

    fs.renameSync(temporaryFile, memoryFile);

    return memory;
  } catch (error) {
    try {
      if (fs.existsSync(temporaryFile)) {
        fs.unlinkSync(temporaryFile);
      }
    } catch (_) {
      // Conserva el error original.
    }

    throw new Error(
      'No se pudo guardar la memoria de esta cuenta.'
    );
  }
}

function addProject(userId, project) {
  if (
    !project ||
    typeof project.name !== 'string' ||
    !project.name.trim()
  ) {
    throw new Error('El proyecto necesita un nombre válido.');
  }

  const memory = readMemory(userId);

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

  writeMemory(userId, memory);

  return newProject;
}

function addNote(userId, text, projectId = null) {
  if (
    typeof text !== 'string' ||
    !text.trim()
  ) {
    throw new Error('La nota no puede estar vacía.');
  }

  const memory = readMemory(userId);

  const note = {
    id: crypto.randomUUID(),
    projectId,
    text: text.trim(),
    createdAt: new Date().toISOString()
  };

  memory.notes.push(note);

  writeMemory(userId, memory);

  return note;
}

module.exports = {
  readMemory,
  writeMemory,
  addProject,
  addNote
};
  
