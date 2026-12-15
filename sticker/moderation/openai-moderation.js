'use strict';

const fs = require('node:fs/promises');
const path = require('node:path');

const ANALYZER_NAME = 'LIRA_OPENAI_IMAGE_MODERATION';
const ANALYZER_VERSION = '1.0.0';
const MODEL = 'omni-moderation-latest';
const DEFAULT_ENDPOINT = 'https://api.openai.com/v1/moderations';
const DEFAULT_TIMEOUT_MS = 15000;
const MAX_IMAGE_BYTES = 20 * 1024 * 1024;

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

function normalizeCategory(value) {
  return String(value)
    .replace(/[^a-z0-9]+/gi, '_')
    .replace(/^_+|_+$/g, '')
    .toUpperCase()
    .slice(0, 80);
}

function createOpenAIModerationAnalyzer(options = {}) {
  const env = isObject(options.env)
    ? options.env
    : process.env;

  const apiKey = options.apiKey || env.OPENAI_API_KEY || '';

  const requestedEndpoint = options.endpoint || DEFAULT_ENDPOINT;

  let endpoint = null;

  try {
    const parsed = new URL(requestedEndpoint);

    if (parsed.protocol === 'https:') {
      endpoint = parsed.toString();
    }
  } catch {
    endpoint = null;
  }

  const requestedTimeout = options.timeoutMs;

  const timeoutMs = Number.isSafeInteger(requestedTimeout)
    ? Math.min(Math.max(requestedTimeout, 1000), 30000)
    : DEFAULT_TIMEOUT_MS;

  const fetchImpl = options.fetch || globalThis.fetch;

  async function analyze(imagePath) {
    if (
      typeof apiKey !== 'string' ||
      !apiKey.trim()
    ) {
      return reviewResult('OPENAI_API_KEY_MISSING');
    }

    if (!endpoint) {
      return reviewResult('OPENAI_MODERATION_URL_INVALID');
    }

    if (typeof fetchImpl !== 'function') {
      return reviewResult('OPENAI_FETCH_UNAVAILABLE');
    }

    if (
      typeof imagePath !== 'string' ||
      !path.isAbsolute(imagePath)
    ) {
      return reviewResult('OPENAI_IMAGE_PATH_INVALID');
    }

    let imageBuffer;

    try {
      const stat = await fs.lstat(imagePath);

      if (
        !stat.isFile() ||
        stat.isSymbolicLink() ||
        stat.size < 3 ||
        stat.size > MAX_IMAGE_BYTES
      ) {
        return reviewResult('OPENAI_IMAGE_SIZE_INVALID');
      }

      imageBuffer = await fs.readFile(imagePath);

      if (
        imageBuffer.length !== stat.size ||
        imageBuffer[0] !== 0xff ||
        imageBuffer[1] !== 0xd8 ||
        imageBuffer[2] !== 0xff
      ) {
        return reviewResult('OPENAI_IMAGE_JPEG_INVALID');
      }
    } catch {
      return reviewResult('OPENAI_IMAGE_READ_FAILED');
    }

    const imageDataUrl =
      `data:image/jpeg;base64,${imageBuffer.toString('base64')}`;

    const controller = new AbortController();

    const timer = setTimeout(
      () => controller.abort(),
      timeoutMs
    );

    timer.unref?.();

    try {
      const response = await fetchImpl(endpoint, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${apiKey}`,
          Accept: 'application/json',
          'Content-Type': 'application/json'
        },
        body: JSON.stringify({
          model: MODEL,
          input: [
            {
              type: 'image_url',
              image_url: {
                url: imageDataUrl
              }
            }
          ]
        }),
        signal: controller.signal
      });

      if (!response.ok) {
        const status = Number(response.status) || 0;

        if (status === 401) {
          return reviewResult('OPENAI_AUTH_FAILED');
        }

        if (status === 403) {
          return reviewResult('OPENAI_PERMISSION_DENIED');
        }

        if (status === 413) {
          return reviewResult('OPENAI_IMAGE_REJECTED_SIZE');
        }

        if (status === 429) {
          return reviewResult('OPENAI_RATE_LIMIT');
        }

        return reviewResult(`OPENAI_HTTP_${status || 'ERROR'}`);
      }

      let payload;

      try {
        payload = await response.json();
      } catch {
        return reviewResult('OPENAI_JSON_INVALID');
      }

      if (
        !isObject(payload) ||
        !Array.isArray(payload.results) ||
        !isObject(payload.results[0])
      ) {
        return reviewResult('OPENAI_RESPONSE_INVALID');
      }

      const result = payload.results[0];

      if (
        typeof result.flagged !== 'boolean' ||
        !isObject(result.categories)
      ) {
        return reviewResult('OPENAI_RESULT_INVALID');
      }

      const categoryEntries = Object.entries(
        result.categories
      );

      if (
        !categoryEntries.every(
          ([, value]) => typeof value === 'boolean'
        )
      ) {
        return reviewResult('OPENAI_CATEGORIES_INVALID');
      }

      const flaggedCategories = categoryEntries
        .filter(([, flagged]) => flagged === true)
        .map(([category]) => {
          return `OPENAI_${normalizeCategory(category)}`;
        })
        .slice(0, 30);

      if (result.flagged === true) {
        return {
          status: 'failed',
          categories: flaggedCategories.length
            ? flaggedCategories
            : ['OPENAI_CONTENT_FLAGGED']
        };
      }

      if (flaggedCategories.length > 0) {
        return reviewResult(
          'OPENAI_CATEGORY_RESPONSE_CONFLICT'
        );
      }

      return {
        status: 'passed',
        categories: []
      };
    } catch (error) {
      return reviewResult(
        error?.name === 'AbortError'
          ? 'OPENAI_TIMEOUT'
          : 'OPENAI_REQUEST_FAILED'
      );
    } finally {
      clearTimeout(timer);
    }
  }

  return Object.freeze({
    name: ANALYZER_NAME,
    version: ANALYZER_VERSION,
    model: MODEL,
    analyze
  });
}

module.exports = {
  createOpenAIModerationAnalyzer,
  ANALYZER_NAME,
  ANALYZER_VERSION,
  MODEL,
  MAX_IMAGE_BYTES
};
