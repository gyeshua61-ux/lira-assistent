'use strict';

const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const CONNECTIONS_DIR = path.resolve(
  process.env.LIRA_GITHUB_CONNECTIONS_DIR ||
  path.join(
    process.env.LIRA_MEMORY_DIR || '/data/memory',
    '..',
    'github-connections'
  )
);

const DEFAULT_APP = 'assistant';

const SUPPORTED_APPS = [
  'assistant',
  'repositoryAgent'
];

function validateUserId(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.length > 128
  ) {
    throw new Error(
      'Se necesita un usuario autenticado.'
    );
  }

  return userId.trim();
}

function validateAppKey(appKey = DEFAULT_APP) {
  const value = String(appKey || DEFAULT_APP).trim();

  if (!SUPPORTED_APPS.includes(value)) {
    throw new Error(
      'La aplicación GitHub solicitada no es válida.'
    );
  }

  return value;
}

function getEncryptionKey() {
  const encodedKey =
    process.env.LIRA_GITHUB_CONNECTIONS_KEY;

  if (!encodedKey) {
    throw new Error(
      'La clave de cifrado de conexiones GitHub no está configurada.'
    );
  }

  const key = Buffer.from(encodedKey, 'base64');

  if (key.length !== 32) {
    throw new Error(
      'La clave de cifrado GitHub debe contener 32 bytes en base64.'
    );
  }

  return key;
}

function getUserHash(userId) {
  return crypto
    .createHash('sha256')
    .update(validateUserId(userId))
    .digest('hex');
}

function getConnectionFile(userId) {
  return path.join(
    CONNECTIONS_DIR,
    `${getUserHash(userId)}.json`
  );
}

function ensureDirectory() {
  fs.mkdirSync(CONNECTIONS_DIR, {
    recursive: true,
    mode: 0o700
  });

  const stats = fs.lstatSync(CONNECTIONS_DIR);

  if (
    stats.isSymbolicLink() ||
    !stats.isDirectory()
  ) {
    throw new Error(
      'El almacenamiento GitHub no es válido.'
    );
  }

  fs.chmodSync(CONNECTIONS_DIR, 0o700);
}

function validateConnection(connection) {
  if (
    !connection ||
    typeof connection !== 'object' ||
    !/^\d{1,20}$/.test(
      String(connection.installationId || '')
    )
  ) {
    throw new Error(
      'La conexión GitHub no es válida.'
    );
  }

  const accountLogin =
    typeof connection.accountLogin === 'string'
      ? connection.accountLogin.trim().slice(0, 100)
      : null;

  const accountId =
    connection.accountId === null ||
    connection.accountId === undefined
      ? null
      : Number(connection.accountId);

  if (
    accountId !== null &&
    (!Number.isSafeInteger(accountId) || accountId <= 0)
  ) {
    throw new Error(
      'La cuenta GitHub no es válida.'
    );
  }

  return {
    version: 1,
    installationId: String(connection.installationId),
    accountId,
    accountLogin,
    connectedAt:
      typeof connection.connectedAt === 'string'
        ? connection.connectedAt
        : new Date().toISOString()
  };
}

function createEmptyConnections() {
  return {
    version: 2,
    apps: {}
  };
}

function normalizeConnections(data) {
  if (
    data &&
    data.version === 2 &&
    data.apps &&
    typeof data.apps === 'object'
  ) {
    const normalized = createEmptyConnections();

    for (const appKey of SUPPORTED_APPS) {
      if (data.apps[appKey]) {
        normalized.apps[appKey] =
          validateConnection(data.apps[appKey]);
      }
    }

    return normalized;
  }

  // Compatibilidad con el formato anterior:
  // una conexión directa por usuario.
  const legacy = validateConnection(data);

  const normalized = createEmptyConnections();

  normalized.apps[DEFAULT_APP] = legacy;

  return normalized;
}

function encryptConnections(userId, connections) {
  const key = getEncryptionKey();
  const userHash = getUserHash(userId);
  const iv = crypto.randomBytes(12);

  const cipher = crypto.createCipheriv(
    'aes-256-gcm',
    key,
    iv
  );

  cipher.setAAD(
    Buffer.from(`lira-github-connection:v1:${userHash}`)
  );

  const encrypted = Buffer.concat([
    cipher.update(JSON.stringify(connections), 'utf8'),
    cipher.final()
  ]);

  return {
    version: 1,
    iv: iv.toString('base64'),
    tag: cipher.getAuthTag().toString('base64'),
    data: encrypted.toString('base64')
  };
}

function decryptConnections(userId, envelope) {
  if (
    !envelope ||
    envelope.version !== 1 ||
    typeof envelope.iv !== 'string' ||
    typeof envelope.tag !== 'string' ||
    typeof envelope.data !== 'string'
  ) {
    throw new Error('Formato de conexión GitHub no válido');
  }

  const key = getEncryptionKey();
  const userHash = getUserHash(userId);

  const iv = Buffer.from(envelope.iv, 'base64');
  const tag = Buffer.from(envelope.tag, 'base64');
  const encrypted = Buffer.from(envelope.data, 'base64');

  if (
    iv.length !== 12 ||
    tag.length !== 16 ||
    encrypted.length === 0
  ) {
    throw new Error('Datos cifrados de GitHub no válidos');
  }

  const decipher = crypto.createDecipheriv(
    'aes-256-gcm',
    key,
    iv
  );

  decipher.setAAD(
    Buffer.from(`lira-github-connection:v1:${userHash}`)
  );

  decipher.setAuthTag(tag);

  const decrypted = Buffer.concat([
    decipher.update(encrypted),
    decipher.final()
  ]);

  return normalizeConnections(
    JSON.parse(decrypted.toString('utf8'))
  );
}

async function readConnectionsFile(userId) {
  const filePath = getConnectionFile(userId);

  try {
    const stats = await fs.promises.lstat(filePath);

    if (stats.isSymbolicLink() || !stats.isFile()) {
      throw new Error('Archivo de conexiones no permitido');
    }

    const raw = await fs.promises.readFile(filePath, 'utf8');
    const envelope = JSON.parse(raw);

    return decryptConnections(userId, envelope);
  } catch (error) {
    if (error.code === 'ENOENT') {
      return createEmptyConnections();
    }

    throw error;
  }
}

async function writeConnectionsFile(userId, connections) {
  await ensureDirectory();

  const filePath = getConnectionFile(userId);
  const directory = path.dirname(filePath);

  const envelope = encryptConnections(userId, connections);
  const contents = JSON.stringify(envelope);

  const temporaryPath = path.join(
    directory,
    `.github-${getUserHash(userId)}-${crypto.randomBytes(8).toString('hex')}.tmp`
  );

  try {
    await fs.promises.writeFile(
      temporaryPath,
      contents,
      {
        encoding: 'utf8',
        mode: 0o600,
        flag: 'wx'
      }
    );

    await fs.promises.chmod(temporaryPath, 0o600);

    await fs.promises.rename(
      temporaryPath,
      filePath
    );

    await fs.promises.chmod(filePath, 0o600);
  } catch (error) {
    try {
      await fs.promises.unlink(temporaryPath);
    } catch (cleanupError) {
      if (cleanupError.code !== 'ENOENT') {
        // No reemplazar el error original.
      }
    }

    throw error;
  }
}

async function saveGitHubConnection(
  userId,
  connection,
  appKey = DEFAULT_APP
) {
  validateUserId(userId);
  validateAppKey(appKey);

  validateConnection(connection);

  const connections = await readConnectionsFile(userId);

  connections.apps[appKey] = {
    ...connection,
    version: 1,
    updatedAt: Date.now()
  };

  await writeConnectionsFile(userId, connections);

  return connections.apps[appKey];
}

async function getGitHubConnection(
  userId,
  appKey = DEFAULT_APP
) {
  validateUserId(userId);
  validateAppKey(appKey);

  const connections = await readConnectionsFile(userId);

  return connections.apps[appKey] || null;
}

async function deleteGitHubConnection(
  userId,
  appKey = DEFAULT_APP
) {
  validateUserId(userId);
  validateAppKey(appKey);

  const connections = await readConnectionsFile(userId);

  if (!connections.apps[appKey]) {
    return false;
  }

  delete connections.apps[appKey];

  if (Object.keys(connections.apps).length === 0) {
    const filePath = getConnectionFile(userId);

    try {
      const stats = await fs.promises.lstat(filePath);

      if (stats.isSymbolicLink() || !stats.isFile()) {
        throw new Error('Archivo de conexiones no permitido');
      }

      await fs.promises.unlink(filePath);
    } catch (error) {
      if (error.code !== 'ENOENT') {
        throw error;
      }
    }

    return true;
  }

  await writeConnectionsFile(userId, connections);

  return true;
}

module.exports = {
  saveGitHubConnection,
  getGitHubConnection,
  deleteGitHubConnection
};
