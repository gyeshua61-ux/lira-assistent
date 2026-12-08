'use strict';

const fs = require('fs').promises;
const path = require('path');
const crypto = require('crypto');

const ERRORS_DIR = path.resolve(
  process.env.LIRA_ERRORS_DIR ||
  path.join(process.cwd(), 'data', 'error-history')
);

const MAX_RECORDS = 5000;
const MAX_ERROR_LENGTH = 20000;
const MAX_SOLUTION_LENGTH = 30000;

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
    ERRORS_DIR,
    userHash,
    'errors.json'
  );
}

async function readErrors(userId) {
  const filePath = getUserFile(userId);

  try {
    const content = await fs.readFile(filePath, 'utf8');
    const records = JSON.parse(content);

    if (!Array.isArray(records)) {
      throw new Error('Error history storage is invalid.');
    }

    return records;
  } catch (error) {
    if (error.code === 'ENOENT') {
      return [];
    }

    throw error;
  }
}

async function writeErrors(userId, records) {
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
    await fs.rm(
      temporaryPath,
      { force: true }
    ).catch(() => {});

    throw error;
  }
}

async function saveError({
  userId,
  error,
  explanation,
  solution,
  verification,
  context = {},
  analyzedAt
} = {}) {
  validateUserId(userId);

  if (
    typeof error !== 'string' ||
    !error.trim() ||
    error.length > MAX_ERROR_LENGTH
  ) {
    throw new Error('Invalid error content.');
  }

  if (
    typeof explanation !== 'string' ||
    !explanation.trim() ||
    explanation.length > MAX_SOLUTION_LENGTH
  ) {
    throw new Error('Invalid error explanation.');
  }

  if (
    typeof solution !== 'string' ||
    !solution.trim() ||
    solution.length > MAX_SOLUTION_LENGTH
  ) {
    throw new Error('Invalid solution.');
  }

  if (
    !verification ||
    typeof verification !== 'object' ||
    Array.isArray(verification) ||
    verification.verified !== true
  ) {
    throw new Error('Only verified solutions can be saved.');
  }

  if (
    !context ||
    typeof context !== 'object' ||
    Array.isArray(context)
  ) {
    throw new Error('Invalid error context.');
  }

  const cleanUserId = userId.trim();

  const previousWrite =
    writeQueues.get(cleanUserId) || Promise.resolve();

  const currentWrite = previousWrite
    .catch(() => {})
    .then(async () => {
      const records = await readErrors(cleanUserId);

      if (records.length >= MAX_RECORDS) {
        throw new Error('Error history limit reached.');
      }

      const record = {
        id: crypto.randomUUID(),
        error: error.trim(),
        explanation: explanation.trim(),
        solution: solution.trim(),
        verification,
        context,
        analyzedAt:
          typeof analyzedAt === 'string'
            ? analyzedAt
            : new Date().toISOString(),
        savedAt: new Date().toISOString()
      };

      records.push(record);

      await writeErrors(cleanUserId, records);

      return {
        id: record.id,
        savedAt: record.savedAt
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

async function searchErrors({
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

  const records = await readErrors(userId);
  const term = query.trim().toLowerCase();

  return records
    .filter(record =>
      record &&
      (
        record.error.toLowerCase().includes(term) ||
        record.explanation.toLowerCase().includes(term) ||
        record.solution.toLowerCase().includes(term)
      )
    )
    .slice(-limit)
    .reverse();
}

module.exports = {
  saveError,
  readErrors,
  searchErrors,
  save: saveError
};
