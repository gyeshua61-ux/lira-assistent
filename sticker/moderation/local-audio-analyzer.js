'use strict';

const fs = require('node:fs/promises');
const path = require('node:path');

const MAX_AUDIO_BYTES = 1024 * 1024;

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
    return reviewResult('LOCAL_AUDIO_RESULT_INVALID');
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

function createLocalAudioAnalyzer(options = {}) {
  const classifier = isObject(options.classifier) &&
    typeof options.classifier.analyzeAudioSegment === 'function'
      ? options.classifier
      : null;

  return async function analyzeLocalAudio(
    audioPath,
    context = {}
  ) {
    if (
      typeof audioPath !== 'string' ||
      !path.isAbsolute(audioPath)
    ) {
      return reviewResult('LOCAL_AUDIO_PATH_INVALID');
    }

    let stat;

    try {
      stat = await fs.lstat(audioPath);
    } catch {
      return reviewResult('LOCAL_AUDIO_FILE_UNAVAILABLE');
    }

    if (
      !stat.isFile() ||
      stat.isSymbolicLink() ||
      stat.size <= 0 ||
      stat.size > MAX_AUDIO_BYTES
    ) {
      return reviewResult('LOCAL_AUDIO_FILE_INVALID');
    }

    if (!classifier) {
      return reviewResult(
        'LOCAL_AUDIO_MODEL_NOT_CONFIGURED'
      );
    }

    try {
      const result = await classifier.analyzeAudioSegment(
        audioPath,
        context
      );

      return normalizeResult(result);
    } catch {
      return reviewResult(
        'LOCAL_AUDIO_CLASSIFIER_FAILED'
      );
    }
  };
}

module.exports = {
  createLocalAudioAnalyzer,
  MAX_AUDIO_BYTES
};
