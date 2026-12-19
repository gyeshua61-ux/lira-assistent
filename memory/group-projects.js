'use strict';

const fs = require('fs').promises;
const path = require('path');
const crypto = require('crypto');

const GROUPS_DIR = path.resolve(
  process.env.LIRA_GROUPS_DIR ||
  path.join(
    process.env.LIRA_MEMORY_DIR || '/data/memory',
    '..',
    'groups'
  )
);

const PROJECTS_FILE = path.join(GROUPS_DIR, 'community-projects.json');
const MAX_TITLE_LENGTH = 100;
const MAX_DESCRIPTION_LENGTH = 3000;
const MAX_CREATOR_NAME_LENGTH = 100;

let writeQueue = Promise.resolve();

function validateGroupId(groupId) {
  if (
    typeof groupId !== 'string' ||
    !/^[a-f0-9-]{36}$/i.test(groupId)
  ) {
    throw new Error('La comunidad solicitada no es válida.');
  }

  return groupId;
}

function validateUserId(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.trim().length > 128
  ) {
    throw new Error('Se necesita una cuenta LIRA válida.');
  }

  return userId.trim();
}

function cleanText(value, maxLength, fieldName, required = false) {
  if (typeof value !== 'string') {
    if (required) throw new Error(`${fieldName} no es válido.`);
    return '';
  }

  const clean = value.trim();

  if (required && !clean) {
    throw new Error(`${fieldName} es obligatorio.`);
  }

  if (clean.length > maxLength) {
    throw new Error(`${fieldName} es demasiado largo.`);
  }

  return clean;
}

async function ensureStorage() {
  await fs.mkdir(GROUPS_DIR, {
    recursive: true,
    mode: 0o700
  });

  const stats = await fs.lstat(GROUPS_DIR);

  if (stats.isSymbolicLink() || !stats.isDirectory()) {
    throw new Error('El almacenamiento de proyectos comunitarios no es válido.');
  }

  await fs.chmod(GROUPS_DIR, 0o700);
}

async function readStore() {
  await ensureStorage();

  try {
    const content = await fs.readFile(PROJECTS_FILE, 'utf8');
    const store = JSON.parse(content);

    if (
      !store ||
      store.version !== 1 ||
      !Array.isArray(store.projects)
    ) {
      throw new Error('El almacenamiento de proyectos comunitarios está dañado.');
    }

    return store;
  } catch (error) {
    if (error.code === 'ENOENT') {
      return {
        version: 1,
        projects: []
      };
    }

    throw error;
  }
}

async function writeStore(store) {
  const temporaryFile =
    `${PROJECTS_FILE}.${crypto.randomUUID()}.tmp`;

  try {
    await fs.writeFile(
      temporaryFile,
      JSON.stringify(store, null, 2),
      {
        encoding: 'utf8',
        flag: 'wx',
        mode: 0o600
      }
    );

    await fs.rename(temporaryFile, PROJECTS_FILE);
    await fs.chmod(PROJECTS_FILE, 0o600);
  } catch (error) {
    await fs.rm(temporaryFile, { force: true }).catch(() => {});
    throw error;
  }
}

async function updateStore(operation) {
  const currentOperation = writeQueue
    .catch(() => {})
    .then(async () => {
      const store = await readStore();
      const result = await operation(store);
      await writeStore(store);
      return result;
    });

  writeQueue = currentOperation;
  return currentOperation;
}

async function readOperation(operation) {
  const currentOperation = writeQueue
    .catch(() => {})
    .then(async () => {
      const store = await readStore();
      return operation(store);
    });

  writeQueue = currentOperation;
  return currentOperation;
}

async function listProjects(groupId) {
  const cleanGroupId = validateGroupId(groupId);

  return readOperation(store =>
    store.projects
      .filter(project => project.groupId === cleanGroupId)
      .sort((a, b) => b.createdAt.localeCompare(a.createdAt))
  );
}

async function createProject({
  groupId,
  userId,
  creatorName,
  title,
  description = ''
} = {}) {
  const cleanGroupId = validateGroupId(groupId);
  const cleanUserId = validateUserId(userId);
  const cleanTitle = cleanText(
    title,
    MAX_TITLE_LENGTH,
    'El título del proyecto',
    true
  );
  const cleanDescription = cleanText(
    description,
    MAX_DESCRIPTION_LENGTH,
    'La descripción del proyecto'
  );
  const cleanCreatorName = cleanText(
    creatorName,
    MAX_CREATOR_NAME_LENGTH,
    'El nombre del creador'
  ) || 'Miembro';

  return updateStore(store => {
    const now = new Date().toISOString();
    const project = {
      id: crypto.randomUUID(),
      groupId: cleanGroupId,
      title: cleanTitle,
      description: cleanDescription,
      createdBy: cleanUserId,
      createdByName: cleanCreatorName,
      createdAt: now,
      updatedAt: now
    };

    store.projects.push(project);
    return project;
  });
}

module.exports = {
  listProjects,
  createProject
};
