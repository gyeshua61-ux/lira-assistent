'use strict';

const { createResearchAdapters } = require('./research-adapters');

function createResearchEngine({ researcher } = {}) {
  const configuredResearcher =
    researcher || createResearchAdapters();

  if (
    !configuredResearcher ||
    typeof configuredResearcher.research !== 'function'
  ) {
    throw new Error(
      'A researcher adapter with a research() method is required.'
    );
  }

  async function research({ userId, topic, context = {} } = {}) {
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
      throw new Error('A valid research topic is required.');
    }

    if (
      !context ||
      typeof context !== 'object' ||
      Array.isArray(context)
    ) {
      throw new Error('Research context must be an object.');
    }

    // El identificador del usuario nunca se envía
    // al proveedor externo de investigación.
    const response = await configuredResearcher.research({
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
      ? response.sources
          .filter(source =>
            source &&
            typeof source === 'object' &&
            !Array.isArray(source) &&
            typeof source.title === 'string' &&
            typeof source.url === 'string' &&
            source.url.startsWith('https://')
          )
          .map(source => ({
            title: source.title.slice(0, 500),
            url: source.url.slice(0, 2000)
          }))
      : [];

    return {
      content: response.content.trim(),
      metadata: {
        provider: response.provider || 'external-researcher',
        model: response.model || null,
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
