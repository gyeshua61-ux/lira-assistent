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
const SUPPORTED_APPS = ['assistant', 'repositoryAgent'];

function validateUserId(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.length > 128
  ) {
    throw new Error('Se necesita un usuario autenticado.');
  }

  return userId.trim();
}

function validateAppKey(appKey = DEFAULT_APP) {
  if (!SUPPORTED_APPS.includes(appKey)) {
    throw new Error('La aplicación GitHub seleccionada no es válida.');
  }

  return appKey;
}

function getEncryptionKey() {
  const encodedKey = process.env.LIRA_GITHUB_CONNECTIONS_KEY;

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

  if (stats.isSymbolicLink() || !stats.isDirectory()) {
    throw new Error('El almacenamiento GitHub no es válido.');
  }

  fs.chmodSync(CONNECTIONS_DIR, 0o700);
}

function validateConnection(connection) {
  if (
    !connection ||
    typeof connection !== 'object' ||
    !/^\d{1,20}$/.test(String(connection.installationId || ''))
  ) {
    throw new Error('La conexión GitHub no es válida.');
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
    throw new Error('La cuenta GitHub no es válida.');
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

function encryptPayload(userHash, payload) {
  const key = getEncryptionKey();
  const iv = crypto.randomBytes(12);

  const cipher = crypto.createCipheriv(
    'aes-256-gcm',
    key,
    iv
  );

  cipher.setAAD(
    Buffer.from(`lira-github-connections:v2:${userHash}`)
  );

  const encrypted = Buffer.concat([
    cipher.update(JSON.stringify(payload), 'utf8'),
    cipher.final()
  ]);

  return {
    version: 2,
    iv: iv.toString('base64'),
    tag: cipher.getAuthTag().toString('base64'),
    data: encrypted.toString('base64')
  };
}

function decryptPayload(userHash, envelope) {
  if (
    !envelope ||
    envelope.version !== 2 ||
    typeof envelope.iv !== 'string' ||
    typeof envelope.tag !== 'string' ||
    typeof envelope.data !== 'string'
  ) {
    throw new Error('El registro GitHub no es válido.');
  }

  const iv = Buffer.from(envelope.iv, 'base64');
  const tag = Buffer.from(envelope.tag, 'base64');
  const encrypted = Buffer.from(envelope.data, 'base64');

  if (
    iv.length !== 12 ||
    tag.length !== 16 ||
    !encrypted.length
  ) {
    throw new Error('El registro GitHub está dañado.');
  }

  const decipher = crypto.createDecipheriv(
    'aes-256-gcm',
    getEncryptionKey(),
    iv
  );

  decipher.setAAD(
    Buffer.from(`lira-github-connections:v2:${userHash}`)
  );

  decipher.setAuthTag(tag);

  const decrypted = Buffer.concat([
    decipher.update(encrypted),
    decipher.final()
  ]);

  const payload = JSON.parse(decrypted.toString('utf8'));

  if (
    !payload ||
    typeof payload !== 'object' ||
    !payload.connections ||
    typeof payload.connections !== 'object' ||
    Array.isArray(payload.connections)
  ) {
    throw new Error('El contenido de conexiones GitHub no es válido.');
  }

  const connections = {};

  for (const appKey of SUPPORTED_APPS) {
    if (payload.connections[appKey]) {
      connections[appKey] = validateConnection(
        payload.connections[appKey]
      );
    }
  }

  return connections;
}
function decryptLegacyConnection(userHash, envelope) {
  if (
    !envelope ||
    envelope.version !== 1 ||
    typeof envelope.iv !== 'string' ||
    typeof envelope.tag !== 'string' ||
    typeof envelope.data !== 'string'
  ) {
    throw new Error('El registro GitHub no es válido.');
  }

  const iv = Buffer.from(envelope.iv, 'base64');
  const tag = Buffer.from(envelope.tag, 'base64');
  const encrypted = Buffer.from(envelope.data, 'base64');

  if (
    iv.length !== 12 ||
    tag.length !== 16 ||
    !encrypted.length
  ) {
    throw new Error('El registro GitHub está dañado.');
  }

  const decipher = crypto.createDecipheriv(
    'aes-256-gcm',
    getEncryptionKey(),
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

  return {
    assistant: validateConnection(
      JSON.parse(decrypted.toString('utf8'))
    )
  };
}

function readConnections(userId) {
  const userHash = getUserHash(userId);
  const file = getConnectionFile(userId);

  ensureDirectory();

  if (!fs.existsSync(file)) {
    return {};
  }

  const stats = fs.lstatSync(file);

  if (stats.isSymbolicLink() || !stats.isFile()) {
    throw new Error('El archivo de conexión no es válido.');
  }

  const envelope = JSON.parse(
    fs.readFileSync(file, 'utf8')
  );

  if (envelope.version === 1) {
    return decryptLegacyConnection(userHash, envelope);
  }

  if (envelope.version === 2) {
    return decryptPayload(userHash, envelope);
  }

  throw new Error('La versión del registro GitHub no es compatible.');
}

function writeConnections(userId, connections) {
  const userHash = getUserHash(userId);
  const file = getConnectionFile(userId);

  ensureDirectory();

  const envelope = encryptPayload(userHash, {
    connections
  });

  const temporaryFile = path.join(
    CONNECTIONS_DIR,
    `${userHash}-${crypto.randomUUID()}.tmp`
  );

  try {
    fs.writeFileSync(
      temporaryFile,
      JSON.stringify(envelope),
      {
        encoding: 'utf8',
        flag: 'wx',
        mode: 0o600
      }
    );

    fs.renameSync(temporaryFile, file);
    fs.chmodSync(file, 0o600);
  } catch (_) {
    try {
      if (fs.existsSync(temporaryFile)) {
        fs.unlinkSync(temporaryFile);
      }
    } catch (_) {
      // Se conserva el error de escritura.
    }

    throw new Error('No se pudieron guardar las conexiones GitHub.');
  }
}

function saveGitHubConnection(
  userId,
  connection,
  appKey = DEFAULT_APP
) {
  const selectedApp = validateAppKey(appKey);
  const safeConnection = validateConnection(connection);
  const connections = readConnections(userId);

  connections[selectedApp] = safeConnection;

  writeConnections(userId, connections);

  return {
    connected: true,
    appKey: selectedApp,
    accountLogin: safeConnection.accountLogin,
    connectedAt: safeConnection.connectedAt
  };
}

function getGitHubConnection(
  userId,
  appKey = DEFAULT_APP
) {
  const selectedApp = validateAppKey(appKey);

  try {
    const connections = readConnections(userId);

    return connections[selectedApp] || null;
  } catch (_) {
    throw new Error(
      'No se pudo recuperar la conexión GitHub.'
    );
  }
}

function deleteGitHubConnection(
  userId,
  appKey = DEFAULT_APP
) {
  const selectedApp = validateAppKey(appKey);
  const connections = readConnections(userId);

  if (!connections[selectedApp]) {
    return { disconnected: true };
  }

  delete connections[selectedApp];

  if (Object.keys(connections).length === 0) {
    const file = getConnectionFile(userId);

    if (fs.existsSync(file)) {
      fs.unlinkSync(file);
    }
  } else {
    writeConnections(userId, connections);
  }

  return {
    disconnected: true,
    appKey: selectedApp
  };
}

module.exports = {
  saveGitHubConnection,
  getGitHubConnection,
  deleteGitHubConnection
};
