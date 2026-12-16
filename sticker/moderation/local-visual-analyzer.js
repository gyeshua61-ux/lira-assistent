'use strict';

const fs = require('node:fs/promises');
const path = require('node:path');

const MAX_FRAME_BYTES = 128 * 1024;
const MAX_CATEGORIES = 50;
const MAX_CATEGORY_LENGTH = 100;
const ALLOWED_LABELS = new Set(['NSFL', 'NSFW', 'SFW']);

function isObject(value) {
  return Boolean(value) &&
    typeof value === 'object' &&
    !Array.isArray(value);
}

function reviewResult(category) {
  return {
    status: 'review',
    categories: [category]
  };
}

function normalizeCategories(value) {
  return Array.isArray(value)
    ? value
        .filter(item => typeof item === 'string' && item.trim())
        .map(item => item.trim().slice(0, MAX_CATEGORY_LENGTH))
        .slice(0, MAX_CATEGORIES)
    : [];
}

function createVisualDiagnostic(result, imagePath) {
  if (
    !ALLOWED_LABELS.has(result.label) ||
    !Number.isFinite(result.confidence) ||
    result.confidence < 0 ||
    result.confidence > 1
  ) {
    return null;
  }

  const frameName = path.basename(imagePath)
    .replace(/[^a-zA-Z0-9._-]/g, '_')
    .slice(-28);

  // Se conserva en categories porque ese campo ya atraviesa
  // moderation.js, cuarentena y la respuesta de la API.
  return `VISUAL_SCORE:${frameName}:${result.label}:${result.confidence.toFixed(4)}`
    .slice(0, MAX_CATEGORY_LENGTH);
}

function normalizeResult(result, imagePath) {
  if (
    !isObject(result) ||
    !['passed', 'failed', 'review'].includes(result.status)
  ) {
    return reviewResult('LOCAL_VISUAL_RESULT_INVALID');
  }

  const categories = normalizeCategories(result.categories);
  const diagnostic = createVisualDiagnostic(result, imagePath);

  if (diagnostic && !categories.includes(diagnostic)) {
    categories.push(diagnostic);
  }

  return {
    status: result.status,
    categories: categories.slice(0, MAX_CATEGORIES)
  };
}

function createLocalVisualAnalyzer(options = {}) {
  const classifier = isObject(options.classifier) &&
    typeof options.classifier.analyzeImage === 'function'
      ? options.classifier
      : null;

  return async function analyzeLocalVisual(imagePath, context = {}) {
    if (
      typeof imagePath !== 'string' ||
      !path.isAbsolute(imagePath)
    ) {
      return reviewResult('LOCAL_VISUAL_PATH_INVALID');
    }

    let stat;

    try {
      stat = await fs.lstat(imagePath);
    } catch {
      return reviewResult('LOCAL_VISUAL_FILE_UNAVAILABLE');
    }

    if (
      !stat.isFile() ||
      stat.isSymbolicLink() ||
      stat.size <= 0 ||
      stat.size > MAX_FRAME_BYTES
    ) {
      return reviewResult('LOCAL_VISUAL_FILE_INVALID');
    }

    if (!classifier) {
      return reviewResult('LOCAL_VISUAL_MODEL_NOT_CONFIGURED');
    }

    try {
      const result = await classifier.analyzeImage(imagePath, context);
      return normalizeResult(result, imagePath);
    } catch {
      return reviewResult('LOCAL_VISUAL_CLASSIFIER_FAILED');
    }
  };
}

module.exports = {
  createLocalVisualAnalyzer,
  MAX_FRAME_BYTES
};

