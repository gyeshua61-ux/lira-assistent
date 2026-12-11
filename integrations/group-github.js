'use strict';

const fs = require('fs').promises;
const path = require('path');
const crypto = require('crypto');

const groupsStore = require('../memory/groups');

const {
  getGitHubConnection
} = require('./github-connections');

const STORAGE_DIR = path.resolve(
  process.env.LIRA_GROUP_GITHUB_DIR ||
  '/data/group-github'
);

const STORAGE_FILE = path.join(
  STORAGE_DIR,
  'integrations.json'
);

let writeQueue = Promise.resolve();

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

function validateGroupId(groupId) {
  if (
    typeof groupId !== 'string' ||
    !/^[a-f0-9-]{36}$/i.test(groupId)
  ) {
    throw new Error('La comunidad solicitada no es válida.');
  }

  return groupId;
}

function validateRepositoryName(owner, repo) {
  if (
    typeof owner !== 'string' ||
    typeof repo !== 'string'
  ) {
    throw new Error('El repositorio solicitado no es válido.');
  }

  const fullName = `${owner.trim()}/${repo.trim()}`;

  if (
    !/^[a-zA-Z0-9_.-]{1,100}\/[a-zA-Z0-9_.-]{1,100}$/.test(
      fullName
    )
  ) {
    throw new Error('El identificador del repositorio no es válido.');
  }

  return fullName;
}

async function ensureStorage() {
  await fs.mkdir(STORAGE_DIR, {
    recursive: true,
    mode: 0o700
  });

  const stats = await fs.lstat(STORAGE_DIR);

  if (stats.isSymbolicLink() || !stats.isDirectory()) {
    throw new Error(
      'El almacenamiento GitHub de comunidades no es válido.'
    );
  }

  await fs.chmod(STORAGE_DIR, 0o700);
}

async function readStore() {
  await ensureStorage();

  try {
    const stats = await fs.lstat(STORAGE_FILE);

    if (stats.isSymbolicLink() || !stats.isFile()) {
      throw new Error(
        'El registro GitHub de comunidades no es válido.'
      );
    }

    const content = await fs.readFile(
      STORAGE_FILE,
      'utf8'
    );

    const store = JSON.parse(content);

    if (
      !store ||
      store.version !== 1 ||
      !Array.isArray(store.integrations)
    ) {
      throw new Error(
        'El almacenamiento GitHub de comunidades está dañado.'
      );
    }

    return store;
  } catch (error) {
    if (error.code === 'ENOENT') {
      return {
        version: 1,
        integrations: []
      };
    }

    throw error;
  }
}

async function writeStore(store) {
  const temporaryFile = path.join(
    STORAGE_DIR,
    `${crypto.randomUUID()}.tmp`
  );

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

    await fs.rename(
      temporaryFile,
      STORAGE_FILE
    );

    await fs.chmod(STORAGE_FILE, 0o600);
  } catch (error) {
    await fs.rm(
      temporaryFile,
      { force: true }
    ).catch(() => {});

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

async function requireMember(userId, groupId) {
  const members = await groupsStore.listGroupMembers(
    userId,
    groupId
  );

  const member = members.find(
    item => item.userId === userId
  );

  if (!member) {
    throw new Error(
      'No perteneces a esta comunidad.'
    );
  }

  return member;
}

async function requireManager(userId, groupId) {
  const member = await requireMember(
    userId,
    groupId
  );

  if (!['OWNER', 'ADMIN'].includes(member.role)) {
    throw new Error(
      'No tienes permisos para administrar esta comunidad.'
    );
  }

  return member;
}

function findIntegration(store, groupId) {
  return store.integrations.find(
    item => item.groupId === groupId
  ) || null;
}

function cloneIntegration(integration) {
  if (!integration) {
    return null;
  }

  return JSON.parse(
    JSON.stringify(integration)
  );
}

function normalizeRepositories(repositories) {
  if (!Array.isArray(repositories)) {
    throw new Error(
      'La lista de repositorios no es válida.'
    );
  }

  if (repositories.length > 100) {
    throw new Error(
      'No puedes autorizar más de 100 repositorios.'
    );
  }

  const normalized = [];
  const seen = new Set();

  for (const repository of repositories) {
    if (
      !repository ||
      typeof repository !== 'object' ||
      typeof repository.fullName !== 'string'
    ) {
      throw new Error(
        'Uno de los repositorios seleccionados no es válido.'
      );
    }

    const fullName = repository.fullName.trim();

    if (
      !/^[a-zA-Z0-9_.-]{1,100}\/[a-zA-Z0-9_.-]{1,100}$/.test(
        fullName
      )
    ) {
      throw new Error(
        'El identificador de un repositorio no es válido.'
      );
    }

    if (seen.has(fullName.toLowerCase())) {
      continue;
    }

    seen.add(fullName.toLowerCase());

    normalized.push({
      name: String(repository.name || '').slice(0, 100),
      fullName,
      private: repository.private === true,
      defaultBranch: String(
        repository.defaultBranch || ''
      ).slice(0, 200),
      url: String(repository.url || '').slice(0, 500)
    });
  }

  return normalized;
}
async function getGroupGitHubIntegration(
  userId,
  groupId
) {
  const cleanUserId = validateUserId(userId);
  const cleanGroupId = validateGroupId(groupId);

  await requireMember(
    cleanUserId,
    cleanGroupId
  );

  return readOperation(store => {
    const integration = findIntegration(
      store,
      cleanGroupId
    );

    return cloneIntegration(integration);
  });
}

/**
 * Devuelve un repositorio únicamente cuando:
 * 1. El usuario pertenece a la comunidad.
 * 2. Existe una integración GitHub para esa comunidad.
 * 3. El repositorio está seleccionado expresamente.
 *
 * Esta comprobación debe ejecutarse antes de cualquier
 * lectura de ramas, archivos o commits.
 */
async function getSelectedGroupGitHubRepository(
  userId,
  groupId,
  owner,
  repo
) {
  const cleanUserId = validateUserId(userId);
  const cleanGroupId = validateGroupId(groupId);

  const requestedFullName = validateRepositoryName(
    owner,
    repo
  );

  await requireMember(
    cleanUserId,
    cleanGroupId
  );

  return readOperation(store => {
    const integration = findIntegration(
      store,
      cleanGroupId
    );

    if (!integration) {
      throw new Error(
        'GitHub no está conectado a esta comunidad.'
      );
    }

    const selectedRepositories =
      integration.selectedRepositories || [];

    const selectedRepository = selectedRepositories.find(
      item =>
        typeof item.fullName === 'string' &&
        item.fullName.toLowerCase() ===
          requestedFullName.toLowerCase()
    );

    if (!selectedRepository) {
      throw new Error(
        'Este repositorio no está autorizado para la comunidad.'
      );
    }

    return {
      repository: JSON.parse(
        JSON.stringify(selectedRepository)
      ),
      installationId: integration.installationId
    };
  });
}

async function connectGroupGitHub(
  userId,
  groupId
) {
  const cleanUserId = validateUserId(userId);
  const cleanGroupId = validateGroupId(groupId);

  await requireManager(
    cleanUserId,
    cleanGroupId
  );

  // La cuenta debe estar conectada previamente
  // mediante el flujo oficial de GitHub de LIRA.
  const connection = getGitHubConnection(cleanUserId);

  if (
    !connection ||
    !connection.installationId ||
    !connection.accountLogin
  ) {
    throw new Error(
      'Primero debes conectar tu cuenta GitHub con LIRA.'
    );
  }

  const installationId = String(
    connection.installationId
  );

  if (!/^\d{1,20}$/.test(installationId)) {
    throw new Error(
      'La instalación GitHub no es válida.'
    );
  }

  const accountId = Number(connection.accountId);

  if (
    !Number.isSafeInteger(accountId) ||
    accountId <= 0
  ) {
    throw new Error(
      'No se pudo verificar la cuenta GitHub.'
    );
  }

  const accountLogin = connection.accountLogin.trim();

  if (!/^[a-zA-Z0-9-]{1,100}$/.test(accountLogin)) {
    throw new Error(
      'La cuenta GitHub no es válida.'
    );
  }

  const now = new Date().toISOString();

  return updateStore(store => {
    const existing = findIntegration(
      store,
      cleanGroupId
    );

    if (
      existing &&
      existing.installationId !== installationId
    ) {
      throw new Error(
        'Esta comunidad ya tiene otra instalación GitHub vinculada. Desconéctala antes de cambiarla.'
      );
    }

    const sameInstallation = Boolean(existing);

    const integration = {
      groupId: cleanGroupId,
      connectedBy: sameInstallation
        ? existing.connectedBy
        : cleanUserId,
      installationId,
      accountId,
      accountLogin,
      selectedRepositories: sameInstallation
        ? existing.selectedRepositories
        : [],
      connectedAt: sameInstallation
        ? existing.connectedAt
        : now,
      updatedAt: now
    };

    if (existing) {
      Object.assign(existing, integration);
    } else {
      store.integrations.push(integration);
    }

    return cloneIntegration(integration);
  });
}

async function saveGroupGitHubRepositories(
  userId,
  groupId,
  repositories
) {
  const cleanUserId = validateUserId(userId);
  const cleanGroupId = validateGroupId(groupId);

  // Cualquier OWNER o ADMIN puede administrar
  // los repositorios de la integración comunitaria.
  await requireManager(
    cleanUserId,
    cleanGroupId
  );

  const normalized = normalizeRepositories(
    repositories
  );

  return updateStore(store => {
    const integration = findIntegration(
      store,
      cleanGroupId
    );

    if (!integration) {
      throw new Error(
        'Primero debes conectar GitHub con esta comunidad.'
      );
    }

    // La ruta debe comprobar previamente que cada
    // repositorio pertenece realmente a la instalación.
    // Este módulo conserva únicamente la selección autorizada.
    integration.selectedRepositories = normalized;
    integration.updatedAt = new Date().toISOString();

    return cloneIntegration(integration);
  });
}

async function disconnectGroupGitHub(
  userId,
  groupId
) {
  const cleanUserId = validateUserId(userId);
  const cleanGroupId = validateGroupId(groupId);

  await requireManager(
    cleanUserId,
    cleanGroupId
  );

  return updateStore(store => {
    const index = store.integrations.findIndex(
      item => item.groupId === cleanGroupId
    );

    if (index !== -1) {
      store.integrations.splice(index, 1);
    }

    return {
      disconnected: true,
      groupId: cleanGroupId
    };
  });
}

module.exports = {
  getGroupGitHubIntegration,
  getSelectedGroupGitHubRepository,
  connectGroupGitHub,
  saveGroupGitHubRepositories,
  disconnectGroupGitHub
};
