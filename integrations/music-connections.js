'use strict';

const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');

const CONNECTIONS_DIR = path.resolve(
  process.env.LIRA_MUSIC_CONNECTIONS_DIR ||
  '/data/music-connections'
);

const SUPPORTED_PROVIDERS = new Set([
  'spotify',
  'soundcloud'
]);

const MAX_TOKEN_LENGTH = 16384;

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

function validateProvider(provider) {
  if (
    typeof provider !== 'string' ||
    !SUPPORTED_PROVIDERS.has(provider)
  ) {
    throw new Error('El proveedor musical no está admitido.');
  }

  return provider;
}

function getEncryptionKey() {
  const encodedKey = process.env.LIRA_MUSIC_CONNECTIONS_KEY;

  if (!encodedKey) {
    throw new Error(
      'La clave de cifrado de conexiones musicales no está configurada.'
    );
  }

  const key = Buffer.from(encodedKey, 'base64');

  if (
    key.length !== 32 ||
    key.toString('base64') !== encodedKey
  ) {
    throw new Error(
      'La clave musical debe ser una clave Base64 válida de 32 bytes.'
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

function getConnectionFile(userId, provider) {
  const userHash = getUserHash(userId);
  const safeProvider = validateProvider(provider);

  return path.join(
    CONNECTIONS_DIR,
    `${userHash}-${safeProvider}.json`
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
      'El almacenamiento de conexiones musicales no es válido.'
    );
  }

  fs.chmodSync(CONNECTIONS_DIR, 0o700);
}

function validateToken(value, field, required = false) {
  if (
    value === undefined ||
    value === null ||
    value === ''
  ) {
    if (required) {
      throw new Error(`Falta el campo ${field}.`);
    }

    return null;
  }

  if (
    typeof value !== 'string' ||
    value.length > MAX_TOKEN_LENGTH
  ) {
    throw new Error(`El campo ${field} no es válido.`);
  }

  return value;
}

function validateConnection(connection) {
  if (
    !connection ||
    typeof connection !== 'object' ||
    Array.isArray(connection)
  ) {
    throw new Error('La conexión musical no es válida.');
  }

  const accessToken = validateToken(
    connection.accessToken,
    'accessToken',
    true
  );

  const refreshToken = validateToken(
    connection.refreshToken,
    'refreshToken'
  );

  const expiresAt = connection.expiresAt === null ||
    connection.expiresAt === undefined
      ? null
      : Number(connection.expiresAt);

  if (
    expiresAt !== null &&
    (!Number.isSafeInteger(expiresAt) || expiresAt <= 0)
  ) {
    throw new Error('La expiración del token no es válida.');
  }

  const scope = Array.isArray(connection.scope)
    ? connection.scope
        .filter(item => typeof item === 'string')
        .slice(0, 100)
    : typeof connection.scope === 'string'
      ? connection.scope
          .split(/\s+/)
          .filter(Boolean)
          .slice(0, 100)
      : [];

  const accountId =
    typeof connection.accountId === 'string'
      ? connection.accountId.slice(0, 200)
      : null;

  const accountName =
    typeof connection.accountName === 'string'
      ? connection.accountName.trim().slice(0, 200)
      : null;

  const tokenType =
    typeof connection.tokenType === 'string'
      ? connection.tokenType.slice(0, 40)
      : 'Bearer';

  const connectedAt =
    typeof connection.connectedAt === 'string' &&
    !Number.isNaN(Date.parse(connection.connectedAt))
      ? connection.connectedAt
      : new Date().toISOString();

  return {
    version: 1,
    accessToken,
    refreshToken,
    expiresAt,
    scope,
    accountId,
    accountName,
    tokenType,
    connectedAt,
    updatedAt: new Date().toISOString()
  };
}

function encryptConnection(userHash, provider, connection) {
  const key = getEncryptionKey();
  const iv = crypto.randomBytes(12);

  const cipher = crypto.createCipheriv(
    'aes-256-gcm',
    key,
    iv
  );

  cipher.setAAD(
    Buffer.from(
      `lira-music-connection:v1:${userHash}:${provider}`
    )
  );

  const encrypted = Buffer.concat([
    cipher.update(
      JSON.stringify(connection),
      'utf8'
    ),
    cipher.final()
  ]);

  return {
    version: 1,
    iv: iv.toString('base64'),
    tag: cipher.getAuthTag().toString('base64'),
    data: encrypted.toString('base64')
  };
}

function decryptConnection(userHash, provider, envelope) {
  if (
    !envelope ||
    envelope.version !== 1 ||
    typeof envelope.iv !== 'string' ||
    typeof envelope.tag !== 'string' ||
    typeof envelope.data !== 'string'
  ) {
    throw new Error('El registro musical no es válido.');
  }

  const iv = Buffer.from(envelope.iv, 'base64');
  const tag = Buffer.from(envelope.tag, 'base64');
  const encrypted = Buffer.from(envelope.data, 'base64');

  if (
    iv.length !== 12 ||
    tag.length !== 16 ||
    !encrypted.length
  ) {
    throw new Error('El registro musical está dañado.');
  }

  const decipher = crypto.createDecipheriv(
    'aes-256-gcm',
    getEncryptionKey(),
    iv
  );

  decipher.setAAD(
    Buffer.from(
      `lira-music-connection:v1:${userHash}:${provider}`
    )
  );

  decipher.setAuthTag(tag);

  const decrypted = Buffer.concat([
    decipher.update(encrypted),
    decipher.final()
  ]);

  return validateConnection(
    JSON.parse(decrypted.toString('utf8'))
  );
}

function saveMusicConnection(userId, provider, connection) {
  const userHash = getUserHash(userId);
  const safeProvider = validateProvider(provider);
  const file = getConnectionFile(userId, safeProvider);

  ensureDirectory();

  const safeConnection = validateConnection(connection);

  const encrypted = encryptConnection(
    userHash,
    safeProvider,
    safeConnection
  );

  const temporaryFile = path.join(
    CONNECTIONS_DIR,
    `${userHash}-${safeProvider}-${crypto.randomUUID()}.tmp`
  );

  try {
    fs.writeFileSync(
      temporaryFile,
      JSON.stringify(encrypted),
      {
        encoding: 'utf8',
        flag: 'wx',
        mode: 0o600
      }
    );

    fs.renameSync(temporaryFile, file);
    fs.chmodSync(file, 0o600);

    return {
      connected: true,
      provider: safeProvider,
      accountName: safeConnection.accountName,
      connectedAt: safeConnection.connectedAt
    };
  } catch (_) {
    try {
      if (fs.existsSync(temporaryFile)) {
        fs.unlinkSync(temporaryFile);
      }
    } catch {
      // Se conserva el error original.
    }

    throw new Error(
      'No se pudo guardar la conexión musical.'
    );
  }
}

function getMusicConnection(userId, provider) {
  const userHash = getUserHash(userId);
  const safeProvider = validateProvider(provider);
  const file = getConnectionFile(userId, safeProvider);

  ensureDirectory();

  if (!fs.existsSync(file)) {
    return null;
  }

  try {
    const stats = fs.lstatSync(file);

    if (
      stats.isSymbolicLink() ||
      !stats.isFile()
    ) {
      throw new Error('Archivo musical no válido.');
    }

    const envelope = JSON.parse(
      fs.readFileSync(file, 'utf8')
    );

    return decryptConnection(
      userHash,
      safeProvider,
      envelope
    );
  } catch (_) {
    throw new Error(
      'No se pudo recuperar la conexión musical.'
    );
  }
}

function deleteMusicConnection(userId, provider) {
  const safeProvider = validateProvider(provider);
  const file = getConnectionFile(userId, safeProvider);

  ensureDirectory();

  if (!fs.existsSync(file)) {
    return {
      disconnected: true,
      provider: safeProvider
    };
  }

  const stats = fs.lstatSync(file);

  if (
    stats.isSymbolicLink() ||
    !stats.isFile()
  ) {
    throw new Error('El registro musical no es válido.');
  }

  fs.unlinkSync(file);

  return {
    disconnected: true,
    provider: safeProvider
  };
}

function getMusicConnectionStatus(userId, provider) {
  const safeProvider = validateProvider(provider);
  const connection = getMusicConnection(
    userId,
    safeProvider
  );

  if (!connection) {
    return {
      provider: safeProvider,
      connected: false,
      accountName: null,
      connectedAt: null,
      expiresAt: null,
      scopes: []
    };
  }

  return {
    provider: safeProvider,
    connected: true,
    accountName: connection.accountName,
    connectedAt: connection.connectedAt,
    expiresAt: connection.expiresAt,
    scopes: connection.scope
  };
}

function listMusicConnectionStatuses(userId) {
  validateUserId(userId);

  return Array.from(SUPPORTED_PROVIDERS).map(provider =>
    getMusicConnectionStatus(userId, provider)
  );
}

module.exports = {
  saveMusicConnection,
  getMusicConnection,
  deleteMusicConnection,
  getMusicConnectionStatus,
  listMusicConnectionStatuses
};
