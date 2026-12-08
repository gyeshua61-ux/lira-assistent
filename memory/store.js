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
    memories: [],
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

  // Compatibilidad con archivos de memoria anteriores.
  if (!Array.isArray(memory.memories)) {
    memory.memories = [];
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

// Guarda recuerdos importantes y evita duplicados exactos.
function addMemory(userId, data) {
  if (
    !data ||
    typeof data.content !== 'string' ||
    !data.content.trim()
  ) {
    throw new Error('El recuerdo necesita contenido válido.');
  }

  const content = data.content.trim();

  if (content.length > 5000) {
    throw new Error('El recuerdo supera el límite permitido.');
  }

  const category =
    typeof data.category === 'string' && data.category.trim()
      ? data.category.trim().toLowerCase()
      : 'general';

  const projectId =
    typeof data.projectId === 'string' && data.projectId.trim()
      ? data.projectId.trim()
      : null;

  const normalizedContent = content
    .toLowerCase()
    .replace(/\s+/g, ' ');

  const memory = readMemory(userId);

  const existing = memory.memories.find(item =>
    item.category === category &&
    (item.projectId || null) === projectId &&
    typeof item.content === 'string' &&
    item.content.toLowerCase().replace(/\s+/g, ' ') === normalizedContent
  );

  if (existing) {
    existing.updatedAt = new Date().toISOString();

    if (typeof data.importance === 'number') {
      existing.importance = Math.max(
        1,
        Math.min(10, Math.round(data.importance))
      );
    }

    writeMemory(userId, memory);
    return existing;
  }

  const now = new Date().toISOString();

  const newMemory = {
    id: crypto.randomUUID(),
    category,
    content,
    projectId,
    importance:
      typeof data.importance === 'number'
        ? Math.max(1, Math.min(10, Math.round(data.importance)))
        : 5,
    source:
      typeof data.source === 'string'
        ? data.source.trim().slice(0, 100)
        : 'conversation',
    tags: Array.isArray(data.tags)
      ? data.tags
          .filter(tag => typeof tag === 'string')
          .map(tag => tag.trim().toLowerCase())
          .filter(Boolean)
          .slice(0, 20)
      : [],
    createdAt: now,
    updatedAt: now
  };

  memory.memories.push(newMemory);
  writeMemory(userId, memory);

  return newMemory;
}

// Actualiza un recuerdo existente sin cambiar su identificador original.
function updateMemory(userId, memoryId, changes) {
  if (
    typeof memoryId !== 'string' ||
    !memoryId.trim() ||
    !changes ||
    typeof changes !== 'object' ||
    Array.isArray(changes)
  ) {
    throw new Error('Los datos para actualizar el recuerdo no son válidos.');
  }

  const memory = readMemory(userId);

  const item = memory.memories.find(
    entry => entry.id === memoryId
  );

  if (!item) {
    return null;
  }

  if (typeof changes.content === 'string') {
    const content = changes.content.trim();

    if (!content || content.length > 5000) {
      throw new Error('El contenido del recuerdo no es válido.');
    }

    item.content = content;
  }

  if (typeof changes.category === 'string' && changes.category.trim()) {
    item.category = changes.category.trim().toLowerCase();
  }

  if (typeof changes.projectId === 'string' || changes.projectId === null) {
    item.projectId = changes.projectId;
  }

  if (typeof changes.importance === 'number') {
    item.importance = Math.max(
      1,
      Math.min(10, Math.round(changes.importance))
    );
  }

  if (Array.isArray(changes.tags)) {
    item.tags = changes.tags
      .filter(tag => typeof tag === 'string')
      .map(tag => tag.trim().toLowerCase())
      .filter(Boolean)
      .slice(0, 20);
  }

  item.updatedAt = new Date().toISOString();

  writeMemory(userId, memory);

  return item;
}

module.exports = {
  readMemory,
  writeMemory,
  addProject,
  addNote,
  addMemory,
  updateMemory
};
