'use strict';

const fs = require('fs').promises;
const path = require('path');
const crypto = require('crypto');

const EVENTS_DIR = path.resolve(
  process.env.LIRA_EVENTS_DIR ||
  path.join(process.cwd(), 'data', 'app-events')
);

const MAX_RECORDS = 10000;
const MAX_DESCRIPTION_LENGTH = 5000;
const writeQueues = new Map();

function validateUserId(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.length > 128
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
    EVENTS_DIR,
    userHash,
    'events.json'
  );
}

async function readEvents(userId) {
  const filePath = getUserFile(userId);

  try {
    const content = await fs.readFile(filePath, 'utf8');
    const records = JSON.parse(content);

    if (!Array.isArray(records)) {
      throw new Error('Event storage is invalid.');
    }

    return records;
  } catch (error) {
    if (error.code === 'ENOENT') {
      return [];
    }

    throw error;
  }
}

async function writeEvents(userId, records) {
  const filePath = getUserFile(userId);
  const directory = path.dirname(filePath);
  const temporaryPath =
    `${filePath}.${crypto.randomUUID()}.tmp`;

  await fs.mkdir(directory, { recursive: true });

  try {
    await fs.writeFile(
      temporaryPath,
      JSON.stringify(records, null, 2),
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

async function saveEvent({
  userId,
  type,
  description,
  metadata = {},
  anomaly = false,
  severity = 'unknown',
  analysis = null
} = {}) {
  validateUserId(userId);

  if (
    typeof type !== 'string' ||
    !type.trim() ||
    type.length > 100
  ) {
    throw new Error('Invalid event type.');
  }

  if (
    typeof description !== 'string' ||
    !description.trim() ||
    description.length > MAX_DESCRIPTION_LENGTH
  ) {
    throw new Error('Invalid event description.');
  }

  if (
    !metadata ||
    typeof metadata !== 'object' ||
    Array.isArray(metadata)
  ) {
    throw new Error('Invalid event metadata.');
  }

  if (typeof anomaly !== 'boolean') {
    throw new Error('Invalid anomaly status.');
  }

  if (
    typeof severity !== 'string' ||
    severity.length > 50
  ) {
    throw new Error('Invalid event severity.');
  }

  const cleanUserId = userId.trim();

  const previousWrite =
    writeQueues.get(cleanUserId) || Promise.resolve();

  const currentWrite = previousWrite
    .catch(() => {})
    .then(async () => {
      const records = await readEvents(cleanUserId);

      if (records.length >= MAX_RECORDS) {
        throw new Error('Event storage limit reached.');
      }

      const record = {
        id: crypto.randomUUID(),
        type: type.trim(),
        description: description.trim(),
        metadata,
        anomaly,
        severity,
        analysis,
        recordedAt: new Date().toISOString()
      };

      records.push(record);

      await writeEvents(cleanUserId, records);

      return {
        id: record.id,
        recordedAt: record.recordedAt
      };
    });

  writeQueues.set(cleanUserId, currentWrite);

  try {
    return await currentWrite;
  } finally {
    if (writeQueues.get(cleanUserId) === currentWrite) {
      writeQueues.delete(cleanUserId);
    }
  }
}

async function searchEvents({
  userId,
  query,
  limit = 50
} = {}) {
  validateUserId(userId);

  if (
    typeof query !== 'string' ||
    !query.trim()
  ) {
    throw new Error('A valid search query is required.');
  }

  if (
    !Number.isInteger(limit) ||
    limit < 1 ||
    limit > 100
  ) {
    throw new Error('Invalid search limit.');
  }

  const records = await readEvents(userId);
  const term = query.trim().toLowerCase();

  return records
    .filter(record =>
      record &&
      (
        record.type.toLowerCase().includes(term) ||
        record.description.toLowerCase().includes(term)
      )
    )
    .slice(-limit)
    .reverse();
}

module.exports = {
  saveEvent,
  readEvents,
  searchEvents,
  save: saveEvent
};
