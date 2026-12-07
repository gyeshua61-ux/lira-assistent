'use strict';

const MAX_CONTENT_LENGTH = 50000;
const MAX_TOPIC_LENGTH = 500;
const MAX_SOURCE_LENGTH = 100;
const MAX_USER_ID_LENGTH = 128;

const VALID_SCOPES = new Set([
  'private',
  'global'
]);

function validateUserId(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.length > MAX_USER_ID_LENGTH
  ) {
    throw new Error('A valid userId is required.');
  }
}

function validateObject(value, field) {
  if (
    !value ||
    typeof value !== 'object' ||
    Array.isArray(value)
  ) {
    throw new Error(`${field} must be an object.`);
  }
}

function createKnowledgeEvaluator({ evaluator } = {}) {
  if (
    !evaluator ||
    typeof evaluator.evaluate !== 'function'
  ) {
    throw new Error(
      'An evaluator with an evaluate() method is required.'
    );
  }

  async function evaluate({
    userId,
    topic,
    source,
    content,
    metadata = {},
    scope = 'private'
  } = {}) {
    validateUserId(userId);

    if (
      typeof topic !== 'string' ||
      !topic.trim() ||
      topic.length > MAX_TOPIC_LENGTH
    ) {
      throw new Error('Invalid knowledge topic.');
    }

    if (
      typeof source !== 'string' ||
      !source.trim() ||
      source.length > MAX_SOURCE_LENGTH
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

    validateObject(metadata, 'Knowledge metadata');

    if (!VALID_SCOPES.has(scope)) {
      throw new Error('Invalid knowledge scope.');
    }

    const result = await evaluator.evaluate({
      topic: topic.trim(),
      source: source.trim(),
      content: content.trim(),
      metadata,
      scope
    });

    if (
      !result ||
      typeof result.approved !== 'boolean'
    ) {
      throw new Error(
        'Knowledge evaluator returned an invalid result.'
      );
    }

    const privacySafe =
      result.privacySafe === true;

    const approved =
      result.approved === true &&
      (
        scope !== 'global' ||
        privacySafe
      );

    const reasons = Array.isArray(result.reasons)
      ? result.reasons
          .filter(reason => typeof reason === 'string')
          .slice(0, 20)
      : [];

    if (
      scope === 'global' &&
      !privacySafe
    ) {
      reasons.push(
        'Global knowledge requires explicit privacy approval.'
      );
    }

    return {
      approved,
      privacySafe,
      scope,
      score: Number.isFinite(result.score)
        ? Math.max(0, Math.min(100, result.score))
        : null,
      reasons,
      evaluatedAt: new Date().toISOString()
    };
  }

  return {
    evaluate
  };
}

module.exports = {
  createKnowledgeEvaluator
};
