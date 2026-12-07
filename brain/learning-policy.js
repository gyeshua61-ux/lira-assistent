'use strict';

const ALLOWED_SOURCES = new Set([
  'tutors',
  'external-research',
  'experience'
]);

function createLearningPolicy({
  permissionChecker
} = {}) {
  if (
    !permissionChecker ||
    typeof permissionChecker.canLearn !== 'function'
  ) {
    throw new Error(
      'permissionChecker must implement canLearn().'
    );
  }

  async function canLearn({
    userId,
    source,
    data
  } = {}) {
    if (
      typeof userId !== 'string' ||
      !userId.trim() ||
      userId.length > 128
    ) {
      return false;
    }

    if (
      typeof source !== 'string' ||
      !ALLOWED_SOURCES.has(source)
    ) {
      return false;
    }

    if (
      !data ||
      typeof data !== 'object' ||
      Array.isArray(data)
    ) {
      return false;
    }

    try {
      const permitted = await permissionChecker.canLearn({
        userId: userId.trim(),
        source,
        data
      });

      return permitted === true;
    } catch {
      return false;
    }
  }

  return {
    canLearn
  };
}

module.exports = {
  createLearningPolicy
};
