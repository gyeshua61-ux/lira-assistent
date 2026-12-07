'use strict';

const MAX_CONTENT_LENGTH = 50000;

function createKnowledgeEvaluator({
  evaluator
} = {}) {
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
    metadata = {}
  } = {}) {
    if (
      typeof userId !== 'string' ||
      !userId.trim() ||
      userId.length > 128
    ) {
      throw new Error('A valid userId is required.');
    }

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
      throw new Error('Knowledge metadata must be an object.');
    }

    const result = await evaluator.evaluate({
      topic: topic.trim(),
      source: source.trim(),
      content: content.trim(),
      metadata
    });

    if (
      !result ||
      typeof result.approved !== 'boolean'
    ) {
      throw new Error(
        'Knowledge evaluator returned an invalid result.'
      );
    }

    return {
      approved: result.approved,
      score: Number.isFinite(result.score)
        ? Math.max(0, Math.min(100, result.score))
        : null,
      reasons: Array.isArray(result.reasons)
        ? result.reasons.filter(
            reason => typeof reason === 'string'
          ).slice(0, 20)
        : [],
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
