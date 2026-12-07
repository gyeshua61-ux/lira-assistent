'use strict';

const MAX_EXPERIENCE_LENGTH = 20000;

function createExperienceCollector({
  experienceStore
} = {}) {
  if (
    !experienceStore ||
    typeof experienceStore.save !== 'function'
  ) {
    throw new Error(
      'An experienceStore with a save() method is required.'
    );
  }

  function validateInput({ userId, experience }) {
    if (
      typeof userId !== 'string' ||
      !userId.trim() ||
      userId.length > 128
    ) {
      throw new Error('A valid userId is required.');
    }

    if (
      typeof experience !== 'string' ||
      !experience.trim() ||
      experience.length > MAX_EXPERIENCE_LENGTH
    ) {
      throw new Error('Invalid experience content.');
    }
  }

  async function collect({
    userId,
    experience,
    source = 'application',
    metadata = {}
  } = {}) {
    validateInput({ userId, experience });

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
      throw new Error('Experience metadata must be an object.');
    }

    const record = {
      userId: userId.trim(),
      content: experience.trim(),
      source: source.trim(),
      metadata,
      collectedAt: new Date().toISOString()
    };

    const saved = await experienceStore.save(record);

    if (!saved) {
      throw new Error('Experience could not be saved.');
    }

    return {
      success: true,
      experienceId: saved.id || null,
      collectedAt: record.collectedAt
    };
  }

  return {
    collect
  };
}

module.exports = {
  createExperienceCollector
};
