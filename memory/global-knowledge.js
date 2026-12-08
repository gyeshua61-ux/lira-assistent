'use strict';

const fs = require('fs').promises;
const path = require('path');
const crypto = require('crypto');

const KNOWLEDGE_DIR = path.resolve(
  process.env.LIRA_GLOBAL_KNOWLEDGE_DIR ||
  path.join(process.cwd(), 'data', 'global-knowledge')
);

const KNOWLEDGE_FILE = path.join(
  KNOWLEDGE_DIR,
  'knowledge.json'
);

const MAX_RECORDS = 20000;
const MAX_CONTENT_LENGTH = 50000;
const MAX_TOPIC_LENGTH = 500;
const MAX_TAGS = 20;

let writeQueue = Promise.resolve();

const ALLOWED_SOURCES = new Set([
  'tutors',
  'external-research',
  'general-learning'
]);

function validateText(value, maxLength, field) {
  if (
    typeof value !== 'string' ||
    !value.trim() ||
    value.length > maxLength
  ) {
    throw new Error(`Invalid ${field}.`);
  }

  return value.trim();
}

function validateEvaluation(evaluation) {
  if (
    !evaluation ||
    typeof evaluation !== 'object' ||
    Array.isArray(evaluation) ||
    evaluation.approved !== true ||
    evaluation.privacySafe !== true
  ) {
    throw new Error(
      'Global knowledge requires approved and privacy-safe evaluation.'
    );
  }
}

function cleanMetadata(metadata = {}) {
  if (
    !metadata ||
    typeof metadata !== 'object' ||
    Array.isArray(metadata)
  ) {
    throw new Error('Invalid knowledge metadata.');
  }

  const tags = Array.isArray(metadata.tags)
    ? metadata.tags
        .filter(tag =>
          typeof tag === 'string' &&
          tag.trim() &&
          tag.length <= 50
        )
        .slice(0, MAX_TAGS)
        .map(tag => tag.trim())
    : [];

  const category =
    typeof metadata.category === 'string' &&
    metadata.category.length <= 100
      ? metadata.category.trim()
      : null;

  const language =
    typeof metadata.language === 'string' &&
    metadata.language.length <= 20
      ? metadata.language.trim()
      : null;

  return {
    category,
    language,
    tags
  };
}

async function readRecords() {
  try {
    const content = await fs.readFile(
      KNOWLEDGE_FILE,
      'utf8'
    );

    const records = JSON.parse(content);

    if (!Array.isArray(records)) {
      throw new Error(
        'Global knowledge storage is invalid.'
      );
    }

    return records;
  } catch (error) {
    if (error.code === 'ENOENT') {
      return [];
    }

    throw error;
  }
}

async function writeRecords(records) {
  await fs.mkdir(KNOWLEDGE_DIR, {
    recursive: true
  });

  const temporaryPath =
    `${KNOWLEDGE_FILE}.${crypto.randomUUID()}.tmp`;

  try {
    await fs.writeFile(
      temporaryPath,
      JSON.stringify(records, null, 2),
      'utf8'
    );

    await fs.rename(
      temporaryPath,
      KNOWLEDGE_FILE
    );
  } catch (error) {
    await fs.rm(
      temporaryPath,
      { force: true }
    ).catch(() => {});

    throw error;
  }
}

async function saveGlobalKnowledge({
  topic,
  content,
  source,
  evaluation,
  metadata = {}
} = {}) {
  const cleanTopic = validateText(
    topic,
    MAX_TOPIC_LENGTH,
    'knowledge topic'
  );

  const cleanContent = validateText(
    content,
    MAX_CONTENT_LENGTH,
    'knowledge content'
  );

  if (
    typeof source !== 'string' ||
    !ALLOWED_SOURCES.has(source)
  ) {
    throw new Error('Invalid knowledge source.');
  }

  validateEvaluation(evaluation);

  const cleanMetadataValue = cleanMetadata(metadata);

  const previousWrite = writeQueue;

  const currentWrite = previousWrite
    .catch(() => {})
    .then(async () => {
      const records = await readRecords();

      if (records.length >= MAX_RECORDS) {
        throw new Error(
          'Global knowledge storage limit reached.'
        );
      }

      const record = {
        id: crypto.randomUUID(),
        topic: cleanTopic,
        content: cleanContent,
        source,
        metadata: cleanMetadataValue,
        evaluation: {
          approved: true,
          privacySafe: true,
          score: Number.isFinite(evaluation.score)
            ? evaluation.score
            : null,
          evaluatedAt:
            typeof evaluation.evaluatedAt === 'string'
              ? evaluation.evaluatedAt
              : new Date().toISOString()
        },
        createdAt: new Date().toISOString()
      };

      records.push(record);

      await writeRecords(records);

      return {
        id: record.id,
        topic: record.topic,
        createdAt: record.createdAt
      };
    });

  writeQueue = currentWrite;

  return currentWrite;
}

async function readGlobalKnowledge({
  limit = 100
} = {}) {
  if (
    !Number.isInteger(limit) ||
    limit < 1 ||
    limit > 500
  ) {
    throw new Error('Invalid knowledge limit.');
  }

  const records = await readRecords();

  return records
    .slice(-limit)
    .reverse();
}

async function searchGlobalKnowledge({
  query,
  limit = 20
} = {}) {
  const cleanQuery = validateText(
    query,
    500,
    'search query'
  ).toLowerCase();

  if (
    !Number.isInteger(limit) ||
    limit < 1 ||
    limit > 100
  ) {
    throw new Error('Invalid search limit.');
  }

  const records = await readRecords();

  return records
    .filter(record => {
      if (
        !record ||
        typeof record.topic !== 'string' ||
        typeof record.content !== 'string'
      ) {
        return false;
      }

      return (
        record.topic.toLowerCase().includes(cleanQuery) ||
        record.content.toLowerCase().includes(cleanQuery) ||
        (record.metadata?.tags || []).some(tag =>
          typeof tag === 'string' &&
          tag.toLowerCase().includes(cleanQuery)
        )
      );
    })
    .slice(-limit)
    .reverse();
}

module.exports = {
  saveGlobalKnowledge,
  save: saveGlobalKnowledge,
  readGlobalKnowledge,
  searchGlobalKnowledge
};
