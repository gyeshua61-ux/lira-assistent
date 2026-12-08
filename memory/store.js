'use strict';

const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const MEMORY_DIR = path.resolve(
  process.env.LIRA_MEMORY_DIR ||
  path.join(process.cwd(), 'data')
);

const LOCK_TIMEOUT_MS = 10000;
const LOCK_STALE_MS = 120000;

function validateUserId(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.length > 128
  ) {
    throw new Error(
      'Se necesita un usuario autenticado para acceder a la memoria.'
    );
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

function readMemoryUnlocked(userId) {
  const memoryFile = ensureMemory(userId);

  try {
    const content = fs.readFileSync(memoryFile, 'utf8');
    const memory = JSON.parse(content);

    return validateMemory(memory);
  } catch (error) {
    console.error('[MEMORY_READ_FAILED]', {
      code: error.code || 'MEMORY_READ_ERROR',
      message: error.message,
      fileExists: fs.existsSync(memoryFile)
    });

    const wrappedError = new Error(
      'No se pudo leer la memoria de esta cuenta.',
      { cause: error }
    );

    wrappedError.code = error.code || 'MEMORY_READ_ERROR';

    throw wrappedError;
  }
}

function acquireMemoryLock(userId) {
  const memoryFile = ensureMemory(userId);
  const lockDirectory = `${memoryFile}.lock`;

  const startTime = Date.now();

  while (true) {
    try {
      fs.mkdirSync(lockDirectory);

      fs.writeFileSync(
        path.join(lockDirectory, 'owner.json'),
        JSON.stringify({
          pid: process.pid,
          createdAt: Date.now()
        }),
        'utf8'
      );

      return lockDirectory;

    } catch (error) {
      if (error.code !== 'EEXIST') {
        throw error;
      }
    }

    try {
      const stats = fs.statSync(lockDirectory);
      const lockAge = Date.now() - stats.mtimeMs;

      if (lockAge > LOCK_STALE_MS) {
        fs.rmSync(lockDirectory, {
          recursive: true,
          force: true
        });

        continue;
      }
    } catch (error) {
      if (error.code === 'ENOENT') {
        continue;
      }

      throw error;
    }

    if (Date.now() - startTime >= LOCK_TIMEOUT_MS) {
      const error = new Error(
        'Tiempo de espera agotado al acceder a la memoria.'
      );

      error.code = 'MEMORY_LOCK_TIMEOUT';

      console.error('[MEMORY_LOCK_TIMEOUT]', {
        userFolder: path.basename(path.dirname(memoryFile))
      });

      throw error;
    }

    Atomics.wait(
      new Int32Array(new SharedArrayBuffer(4)),
      0,
      0,
      25
    );
  }
}

function releaseMemoryLock(lockDirectory) {
  try {
    fs.rmSync(lockDirectory, {
      recursive: true,
      force: true
    });
  } catch (error) {
    console.error('[MEMORY_LOCK_RELEASE_FAILED]', {
      code: error.code || 'LOCK_RELEASE_ERROR',
      message: error.message
    });
  }
}

function withMemoryLock(userId, operation) {
  const lockDirectory = acquireMemoryLock(userId);

  try {
    return operation();
  } finally {
    releaseMemoryLock(lockDirectory);
  }
}

function readMemory(userId) {
  return readMemoryUnlocked(userId);
}

function writeMemoryUnlocked(userId, memory) {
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
    } catch (cleanupError) {
      console.error('[MEMORY_TEMP_CLEANUP_FAILED]', {
        code: cleanupError.code || 'CLEANUP_ERROR',
        message: cleanupError.message
      });
    }

    console.error('[MEMORY_WRITE_FAILED]', {
      code: error.code || 'MEMORY_WRITE_ERROR',
      message: error.message
    });

    const wrappedError = new Error(
      'No se pudo guardar la memoria de esta cuenta.',
      { cause: error }
    );

    wrappedError.code = error.code || 'MEMORY_WRITE_ERROR';

    throw wrappedError;
  }
}

function writeMemory(userId, memory) {
  return withMemoryLock(userId, () =>
    writeMemoryUnlocked(userId, memory)
  );
}

// Ejecuta lectura, modificación y escritura bajo un único bloqueo.
function mutateMemory(userId, mutator) {
  if (typeof mutator !== 'function') {
    throw new Error('La operación de memoria no es válida.');
  }

  return withMemoryLock(userId, () => {
    const memory = readMemoryUnlocked(userId);
    const outcome = mutator(memory);

    // Permite cancelar la escritura cuando no hubo cambios.
    if (
      outcome &&
      typeof outcome === 'object' &&
      Object.prototype.hasOwnProperty.call(outcome, 'changed')
    ) {
      if (outcome.changed) {
        writeMemoryUnlocked(userId, memory);
      }

      return outcome.value;
    }

    writeMemoryUnlocked(userId, memory);

    return outcome;
  });
}

function addProject(userId, project) {
  if (
    !project ||
    typeof project.name !== 'string' ||
    !project.name.trim()
  ) {
    throw new Error('El proyecto necesita un nombre válido.');
  }

  return withMemoryLock(userId, () => {
    const memory = readMemoryUnlocked(userId);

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

    writeMemoryUnlocked(userId, memory);

    return newProject;
  });
}

function addNote(userId, text, projectId = null) {
  if (
    typeof text !== 'string' ||
    !text.trim()
  ) {
    throw new Error('La nota no puede estar vacía.');
  }

  return withMemoryLock(userId, () => {
    const memory = readMemoryUnlocked(userId);

    const note = {
      id: crypto.randomUUID(),
      projectId,
      text: text.trim(),
      createdAt: new Date().toISOString()
    };

    memory.notes.push(note);

    writeMemoryUnlocked(userId, memory);

    return note;
  });
}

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

  return withMemoryLock(userId, () => {
    const memory = readMemoryUnlocked(userId);

    const existing = memory.memories.find(item =>
      item.category === category &&
      (item.projectId || null) === projectId &&
      typeof item.content === 'string' &&
      item.content.toLowerCase().replace(/\s+/g, ' ') ===
        normalizedContent
    );

    if (existing) {
      existing.updatedAt = new Date().toISOString();

      if (typeof data.importance === 'number') {
        existing.importance = Math.max(
          1,
          Math.min(10, Math.round(data.importance))
        );
      }

      writeMemoryUnlocked(userId, memory);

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

    writeMemoryUnlocked(userId, memory);

    return newMemory;
  });
}

function updateMemory(userId, memoryId, changes) {
  if (
    typeof memoryId !== 'string' ||
    !memoryId.trim() ||
    !changes ||
    typeof changes !== 'object' ||
    Array.isArray(changes)
  ) {
    throw new Error(
      'Los datos para actualizar el recuerdo no son válidos.'
    );
  }

  return withMemoryLock(userId, () => {
    const memory = readMemoryUnlocked(userId);

    const item = memory.memories.find(
      entry => entry.id === memoryId
    );

    if (!item) {
      return null;
    }

    if (typeof changes.content === 'string') {
      const content = changes.content.trim();

      if (!content || content.length > 5000) {
        throw new Error(
          'El contenido del recuerdo no es válido.'
        );
      }

      item.content = content;
    }

    if (
      typeof changes.category === 'string' &&
      changes.category.trim()
    ) {
      item.category = changes.category.trim().toLowerCase();
    }

    if (
      typeof changes.projectId === 'string' ||
      changes.projectId === null
    ) {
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

    writeMemoryUnlocked(userId, memory);

    return item;
  });
}

module.exports = {
  readMemory,
  writeMemory,
  mutateMemory,
  addProject,
  addNote,
  addMemory,
  updateMemory
};
