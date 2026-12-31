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
