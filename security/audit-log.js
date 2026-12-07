'use strict';

const fs = require('fs/promises');
const path = require('path');
const crypto = require('crypto');

const SECURITY_DIR = path.resolve(
  process.env.LIRA_SECURITY_DIR ||
  path.join(
    process.env.LIRA_MEMORY_DIR || path.join(process.cwd(), 'data'),
    '..',
    'security'
  )
);

const LOG_FILE = path.join(SECURITY_DIR, 'audit.jsonl');

const SEVERITIES = ['low', 'medium', 'high', 'critical'];

const ALLOWED_DETAILS = [
  'action',
  'resourceType',
  'reason',
  'route',
  'statusCode'
];

function cleanText(value, maxLength = 300) {
  if (typeof value !== 'string') return null;

  return value
    .replace(/[\r\n\t]/g, ' ')
    .replace(/[\x00-\x1F\x7F]/g, '')
    .slice(0, maxLength);
}

function hashUserId(userId) {
  if (typeof userId !== 'string' || !userId.trim()) {
    return null;
  }

  return crypto
    .createHash('sha256')
    .update(userId.trim())
    .digest('hex');
}

function sanitizeDetails(details = {}) {
  if (!details || typeof details !== 'object' || Array.isArray(details)) {
    return {};
  }

  const safe = {};

  for (const key of ALLOWED_DETAILS) {
    if (details[key] === undefined) continue;

    if (key === 'statusCode') {
      const code = Number(details[key]);

      if (Number.isInteger(code) && code >= 100 && code <= 599) {
        safe.statusCode = code;
      }

      continue;
    }

    const value = cleanText(details[key]);

    if (value) {
      safe[key] = value;
    }
  }

  return safe;
}

async function ensureSecurityDirectory() {
  await fs.mkdir(SECURITY_DIR, {
    recursive: true,
    mode: 0o700
  });

  await fs.chmod(SECURITY_DIR, 0o700);
}

async function recordSecurityEvent({
  type,
  severity = 'medium',
  userId = null,
  details = {}
} = {}) {
  const safeType = cleanText(type, 80);

  if (!safeType || !/^[a-zA-Z0-9_.-]+$/.test(safeType)) {
    throw new Error('Tipo de incidente inválido.');
  }

  if (!SEVERITIES.includes(severity)) {
    throw new Error('Nivel de gravedad inválido.');
  }

  const event = {
    id: crypto.randomUUID(),
    timestamp: new Date().toISOString(),
    type: safeType,
    severity,
    user: hashUserId(userId),
    details: sanitizeDetails(details)
  };

  await ensureSecurityDirectory();

  await fs.appendFile(
    LOG_FILE,
    JSON.stringify(event) + '\n',
    {
      encoding: 'utf8',
      mode: 0o600,
      flag: 'a'
    }
  );

  await fs.chmod(LOG_FILE, 0o600);

  return {
    id: event.id,
    timestamp: event.timestamp,
    type: event.type,
    severity: event.severity
  };
}

async function getSecurityEvents(limit = 50) {
  const safeLimit = Math.min(
    200,
    Math.max(1, Number.parseInt(limit, 10) || 50)
  );

  try {
    const content = await fs.readFile(LOG_FILE, 'utf8');

    return content
      .split('\n')
      .filter(Boolean)
      .slice(-safeLimit)
      .map(line => {
        try {
          return JSON.parse(line);
        } catch {
          return null;
        }
      })
      .filter(Boolean)
      .reverse();
  } catch (error) {
    if (error.code === 'ENOENT') {
      return [];
    }

    throw error;
  }
}

module.exports = {
  recordSecurityEvent,
  getSecurityEvents
};
