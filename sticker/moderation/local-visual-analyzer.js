'use strict';

const fs = require('node:fs/promises');
const path = require('node:path');

const MAX_FRAME_BYTES = 128 * 1024;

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

function normalizeResult(result) {
  if (
    !isObject(result) ||
    !['passed', 'failed', 'review'].includes(result.status)
  ) {
    return reviewResult('LOCAL_VISUAL_RESULT_INVALID');
  }

  const categories = Array.isArray(result.categories)
    ? result.categories
        .filter(item =>
          typeof item === 'string' && item.trim()
        )
        .map(item => item.trim().slice(0, 100))
        .slice(0, 50)
    : [];

  return {
    status: result.status,
    categories
  };
}

function createLocalVisualAnalyzer(options = {}) {
  const classifier = isObject(options.classifier) &&
    typeof options.classifier.analyzeImage === 'function'
      ? options.classifier
      : null;

  return async function analyzeLocalVisual(
    imagePath,
    context = {}
  ) {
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
      return reviewResult(
        'LOCAL_VISUAL_MODEL_NOT_CONFIGURED'
      );
    }

    try {
      const result = await classifier.analyzeImage(
        imagePath,
        context
      );

      return normalizeResult(result);
    } catch {
      return reviewResult(
        'LOCAL_VISUAL_CLASSIFIER_FAILED'
      );
    }
  };
}

module.exports = {
  createLocalVisualAnalyzer,
  MAX_FRAME_BYTES
};
