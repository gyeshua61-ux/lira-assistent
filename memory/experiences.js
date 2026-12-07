'use strict';

const fs = require('fs').promises;
const path = require('path');
const crypto = require('crypto');

const EXPERIENCE_DIR = path.resolve(
  process.env.LIRA_EXPERIENCE_DIR ||
  path.join(process.cwd(), 'data', 'experiences')
);

const MAX_RECORDS = 10000;
const MAX_CONTENT_LENGTH = 20000;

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
    EXPERIENCE_DIR,
    userHash,
    'experiences.json'
  );
}

async function readExperiences(userId) {
  const filePath = getUserFile(userId);

  try {
    const content = await fs.readFile(filePath, 'utf8');
    const records = JSON.parse(content);

    if (!Array.isArray(records)) {
      throw new Error('Experience storage is invalid.');
    }

    return records;
  } catch (error) {
    if (error.code === 'ENOENT') {
      return [];
    }

    throw error;
  }
}

async function writeRecords(userId, records) {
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
}

async function saveExperience({
  userId,
  content,
  source = 'application',
  metadata = {}
} = {}) {
  validateUserId(userId);

  if (
    typeof content !== 'string' ||
    !content.trim() ||
    content.length > MAX_CONTENT_LENGTH
  ) {
    throw new Error('Invalid experience content.');
  }

  if (
    typeof source !== 'string' ||
    !source.trim() ||
    source.length > 100
  ) {
    throw new Error('Invalid experience source.');
  }

  if (
    !metadata ||
    typeof metadata !== 'object' ||
    Array.isArray(metadata)
  ) {
    throw new Error('Invalid experience metadata.');
  }

  const cleanUserId = userId.trim();

  const previousWrite =
    writeQueues.get(cleanUserId) || Promise.resolve();

  const currentWrite = previousWrite
    .catch(() => {})
    .then(async () => {
      const records = await readExperiences(cleanUserId);

      if (records.length >= MAX_RECORDS) {
        throw new Error('Experience storage limit reached.');
      }

      const record = {
        id: crypto.randomUUID(),
        content: content.trim(),
        source: source.trim(),
        metadata,
        createdAt: new Date().toISOString()
      };

      records.push(record);

      await writeRecords(cleanUserId, records);

      return {
        id: record.id,
        createdAt: record.createdAt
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

async function searchExperiences({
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

  const records = await readExperiences(userId);
  const searchTerm = query.trim().toLowerCase();

  return records
    .filter(record =>
      record &&
      typeof record.content === 'string' &&
      (
        record.content.toLowerCase().includes(searchTerm) ||
        record.source.toLowerCase().includes(searchTerm)
      )
    )
    .slice(-limit)
    .reverse();
}

module.exports = {
  saveExperience,
  readExperiences,
  searchExperiences,
  save: saveExperience
};
