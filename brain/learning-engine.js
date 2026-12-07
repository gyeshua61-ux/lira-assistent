'use strict';

function createResearchEngine({ researcher } = {}) {
  if (
    !researcher ||
    typeof researcher.research !== 'function'
  ) {
    throw new Error(
      'A researcher adapter with a research() method is required.'
    );
  }

  async function research({ userId, topic, context = {} }) {
    if (typeof userId !== 'string' || !userId.trim()) {
      throw new Error('A valid userId is required.');
    }

    if (typeof topic !== 'string' || !topic.trim()) {
      throw new Error('A valid research topic is required.');
    }

    if (
      !context ||
      typeof context !== 'object' ||
      Array.isArray(context)
    ) {
      throw new Error('Research context must be an object.');
    }

    // No compartimos el identificador del usuario
    // con el proveedor externo.
    const response = await researcher.research({
      topic: topic.trim(),
      context
    });

    if (
      !response ||
      typeof response.content !== 'string' ||
      !response.content.trim()
    ) {
      throw new Error(
        'The researcher returned an invalid or empty response.'
      );
    }

    const sources = Array.isArray(response.sources)
      ? response.sources.filter(source =>
          source &&
          typeof source === 'object' &&
          !Array.isArray(source)
        )
      : [];

    return {
      content: response.content.trim(),
      metadata: {
        provider: response.provider || 'external-researcher',
        topic: topic.trim(),
        sourceCount: sources.length,
        sources,
        researchedAt: new Date().toISOString()
      }
    };
  }

  return {
    research
  };
}

module.exports = {
  createResearchEngine
};
