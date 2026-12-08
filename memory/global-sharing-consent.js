'use strict';

const fs = require('fs').promises;
const path = require('path');
const crypto = require('crypto');

const CONSENT_DIR = path.resolve(
  process.env.LIRA_CONSENT_DIR ||
  path.join(process.cwd(), 'data', 'global-sharing-consent')
);

const MAX_USER_ID_LENGTH = 128;
const writeQueues = new Map();

function validateUserId(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.length > MAX_USER_ID_LENGTH
  ) {
    throw new Error('A valid userId is required.');
  }
}

function getUserFile(userId) {
  validateUserId(userId);

  const userHash = crypto
    .createHash('sha256')
    .update(userId.trim())
    .digest('hex');

  return path.join(
    CONSENT_DIR,
    userHash,
    'consent.json'
  );
}

async function readConsent(userId) {
  const filePath = getUserFile(userId);

  try {
    const content = await fs.readFile(filePath, 'utf8');
    const record = JSON.parse(content);

    if (
      !record ||
      typeof record !== 'object' ||
      typeof record.globalSharing !== 'boolean'
    ) {
      throw new Error('Consent storage is invalid.');
    }

    return record;
  } catch (error) {
    if (error.code === 'ENOENT') {
      return {
        globalSharing: false,
        grantedAt: null,
        revokedAt: null,
        updatedAt: null
      };
    }

    throw error;
  }
}

async function writeConsent(userId, record) {
  const filePath = getUserFile(userId);
  const directory = path.dirname(filePath);
  const temporaryPath =
    `${filePath}.${crypto.randomUUID()}.tmp`;

  await fs.mkdir(directory, { recursive: true });

  try {
    await fs.writeFile(
      temporaryPath,
      JSON.stringify(record, null, 2),
      {
        encoding: 'utf8',
        mode: 0o600
      }
    );

    await fs.rename(temporaryPath, filePath);
  } catch (error) {
    await fs.rm(temporaryPath, { force: true }).catch(() => {});
    throw error;
  }
}

// Todas las operaciones del mismo usuario utilizan
// esta cola compartida.
function enqueueWrite(userId, operation) {
  validateUserId(userId);

  const key = crypto
    .createHash('sha256')
    .update(userId.trim())
    .digest('hex');

  const previous = writeQueues.get(key) || Promise.resolve();

  const current = previous
    .catch(() => {})
    .then(operation);

  writeQueues.set(key, current);

  return current.finally(() => {
    if (writeQueues.get(key) === current) {
      writeQueues.delete(key);
    }
  });
}

async function hasGlobalSharingConsent(userId) {
  validateUserId(userId);

  const record = await readConsent(userId);

  return record.globalSharing === true;
}

// Comprueba el consentimiento y ejecuta el guardado
// dentro de la misma cola que las revocaciones.
async function runWithGlobalSharingConsent(userId, operation) {
  validateUserId(userId);

  if (typeof operation !== 'function') {
    throw new Error('A valid operation is required.');
  }

  return enqueueWrite(userId, async () => {
    const record = await readConsent(userId);

    if (record.globalSharing !== true) {
      return {
        authorized: false,
        result: null
      };
    }

    const result = await operation();

    return {
      authorized: true,
      result
    };
  });
}

async function grantGlobalSharing(userId) {
  validateUserId(userId);

  return enqueueWrite(userId, async () => {
    const previous = await readConsent(userId);
    const now = new Date().toISOString();

    const record = {
      globalSharing: true,
      grantedAt: previous.grantedAt || now,
      revokedAt: null,
      updatedAt: now
    };

    await writeConsent(userId, record);

    return {
      success: true,
      consent: record
    };
  });
}

async function revokeGlobalSharing(userId) {
  validateUserId(userId);

  return enqueueWrite(userId, async () => {
    const previous = await readConsent(userId);
    const now = new Date().toISOString();

    const record = {
      globalSharing: false,
      grantedAt: previous.grantedAt,
      revokedAt: now,
      updatedAt: now
    };

    await writeConsent(userId, record);

    return {
      success: true,
      consent: record
    };
  });
}

async function getGlobalSharingConsent(userId) {
  validateUserId(userId);

  const record = await readConsent(userId);

  return {
    enabled: record.globalSharing === true,
    grantedAt: record.grantedAt,
    revokedAt: record.revokedAt,
    updatedAt: record.updatedAt
  };
}

module.exports = {
  readConsent,
  hasGlobalSharingConsent,
  runWithGlobalSharingConsent,
  getGlobalSharingConsent,
  grantGlobalSharing,
  revokeGlobalSharing
};
