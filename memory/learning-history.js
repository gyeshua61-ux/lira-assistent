'use strict';

const fs = require('fs').promises;
const path = require('path');
const crypto = require('crypto');

const HISTORY_DIR = path.resolve(
  process.env.LIRA_HISTORY_DIR ||
  path.join(process.cwd(), 'data', 'learning-history')
);

const MAX_RECORDS = 5000;

// Cola independiente para cada usuario.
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
    HISTORY_DIR,
    userHash,
    'history.json'
  );
}

async function withUserQueue(userId, operation) {
  const filePath = getUserFile(userId);
  const previous = writeQueues.get(filePath) || Promise.resolve();

  const current = previous
    .catch(() => {})
    .then(operation);

  writeQueues.set(filePath, current);

  try {
    return await current;
  } finally {
    if (writeQueues.get(filePath) === current) {
      writeQueues.delete(filePath);
    }
  }
}

async function readLearningHistory(userId) {
  const filePath = getUserFile(userId);

  try {
    const content = await fs.readFile(filePath, 'utf8');
    const records = JSON.parse(content);

    if (!Array.isArray(records)) {
      throw new Error('Learning history storage is invalid.');
    }

    return records;
  } catch (error) {
    if (error.code === 'ENOENT') {
      return [];
    }

    throw error;
  }
}

async function recordLearning({
  userId,
  topic,
  source,
  status = 'approved',
  knowledgeId = null,
  evaluation = {},
  metadata = {}
} = {}) {
  validateUserId(userId);

  if (
    typeof topic !== 'string' ||
    !topic.trim() ||
    topic.length > 500
  ) {
    throw new Error('Invalid learning topic.');
  }

  const allowedSources = [
    'tutors',
    'external-research',
    'experience'
  ];

  if (!allowedSources.includes(source)) {
    throw new Error('Invalid learning source.');
  }

  const allowedStatuses = [
    'pending',
    'approved',
    'rejected',
    'failed'
  ];

  if (!allowedStatuses.includes(status)) {
    throw new Error('Invalid learning status.');
  }

  if (
    knowledgeId !== null &&
    (
      typeof knowledgeId !== 'string' ||
      knowledgeId.length > 200
    )
  ) {
    throw new Error('Invalid knowledgeId.');
  }

  if (
    !evaluation ||
    typeof evaluation !== 'object' ||
    Array.isArray(evaluation)
  ) {
    throw new Error('Invalid evaluation data.');
  }

  if (
    !metadata ||
    typeof metadata !== 'object' ||
    Array.isArray(metadata)
  ) {
    throw new Error('Invalid learning metadata.');
  }

  return withUserQueue(userId, async () => {
    const records = await readLearningHistory(userId);

    if (records.length >= MAX_RECORDS) {
      throw new Error('Learning history limit reached.');
    }

    const record = {
      id: crypto.randomUUID(),
      topic: topic.trim(),
      source,
      status,
      knowledgeId,
      evaluation,
      metadata,
      createdAt: new Date().toISOString()
    };

    records.push(record);

    const filePath = getUserFile(userId);
    const directory = path.dirname(filePath);
    const temporaryPath =
      `${filePath}.${crypto.randomUUID()}.tmp`;

    await fs.mkdir(directory, { recursive: true });

    try {
      await fs.writeFile(
        temporaryPath,
        JSON.stringify(records, null, 2),
        'utf8'
      );

      await fs.rename(temporaryPath, filePath);
    } catch (error) {
      await fs.rm(temporaryPath, { force: true }).catch(() => {});
      throw error;
    }

    return {
      id: record.id,
      createdAt: record.createdAt
    };
  });
}

async function searchLearningHistory({
  userId,
  query,
  limit = 20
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

  const records = await readLearningHistory(userId);
  const searchTerm = query.trim().toLowerCase();

  return records
    .filter(record =>
      record &&
      typeof record.topic === 'string' &&
      typeof record.source === 'string' &&
      typeof record.status === 'string' &&
      (
        record.topic.toLowerCase().includes(searchTerm) ||
        record.source.toLowerCase().includes(searchTerm) ||
        record.status.toLowerCase().includes(searchTerm)
      )
    )
    .slice(-limit)
    .reverse();
}

module.exports = {
  recordLearning,
  readLearningHistory,
  searchLearningHistory
};

