'use strict';

const fs = require('fs').promises;
const path = require('path');
const crypto = require('crypto');

const KNOWLEDGE_DIR = path.resolve(
  process.env.LIRA_KNOWLEDGE_DIR ||
  path.join(process.cwd(), 'data', 'knowledge')
);

const MAX_CONTENT_LENGTH = 50000;
const MAX_RECORDS = 10000;

// Cola de escrituras independiente para cada usuario.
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
    KNOWLEDGE_DIR,
    userHash,
    'knowledge.json'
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

async function readKnowledge(userId) {
  const filePath = getUserFile(userId);

  try {
    const content = await fs.readFile(filePath, 'utf8');
    const records = JSON.parse(content);

    if (!Array.isArray(records)) {
      throw new Error('Knowledge storage is invalid.');
    }

    return records;
  } catch (error) {
    if (error.code === 'ENOENT') {
      return [];
    }

    throw error;
  }
}

async function saveKnowledge({
  userId,
  topic,
  source,
  content,
  metadata = {},
  evaluation = {}
} = {}) {
  validateUserId(userId);

  if (
    typeof topic !== 'string' ||
    !topic.trim() ||
    topic.length > 500
  ) {
    throw new Error('Invalid knowledge topic.');
  }

  if (
    typeof source !== 'string' ||
    !source.trim() ||
    source.length > 100
  ) {
    throw new Error('Invalid knowledge source.');
  }

  if (
    typeof content !== 'string' ||
    !content.trim() ||
    content.length > MAX_CONTENT_LENGTH
  ) {
    throw new Error('Invalid knowledge content.');
  }

  if (
    !metadata ||
    typeof metadata !== 'object' ||
    Array.isArray(metadata)
  ) {
    throw new Error('Invalid knowledge metadata.');
  }

  if (
    !evaluation ||
    typeof evaluation !== 'object' ||
    Array.isArray(evaluation) ||
    evaluation.approved !== true
  ) {
    throw new Error(
      'Knowledge must be approved before saving.'
    );
  }

  return withUserQueue(userId, async () => {
    const records = await readKnowledge(userId);

    if (records.length >= MAX_RECORDS) {
      throw new Error('Knowledge storage limit reached.');
    }

    const record = {
      id: crypto.randomUUID(),
      topic: topic.trim(),
      source: source.trim(),
      content: content.trim(),
      metadata,
      evaluation,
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

async function searchKnowledge({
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

  const records = await readKnowledge(userId);
  const searchTerm = query.trim().toLowerCase();

  return records
    .filter(record =>
      record &&
      typeof record.topic === 'string' &&
      typeof record.content === 'string' &&
      (
        record.topic.toLowerCase().includes(searchTerm) ||
        record.content.toLowerCase().includes(searchTerm)
      )
    )
    .slice(-limit)
    .reverse();
}

module.exports = {
  readKnowledge,
  saveKnowledge,
  save: saveKnowledge,
  searchKnowledge
};
