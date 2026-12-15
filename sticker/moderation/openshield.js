'use strict';

const fs = require('node:fs/promises');
const path = require('node:path');
const crypto = require('node:crypto');

const ANALYZER_NAME = 'LIRA_OPENSHIELD';
const ANALYZER_VERSION = '1.1.0';

const DEFAULT_BASE_URL = 'https://api.openshield.dev';
const DEFAULT_TIMEOUT_MS = 15000;
const MAX_IMAGE_BYTES = 15 * 1024 * 1024;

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

function getReasonIds(reasons) {
  if (!Array.isArray(reasons)) return [];

  return reasons
    .filter(isObject)
    .map(reason => String(reason.id || 'UNKNOWN'))
    .slice(0, 30);
}

function detectImageMime(buffer) {
  if (!Buffer.isBuffer(buffer) || buffer.length < 12) {
    return null;
  }

  if (
    buffer[0] === 0xff &&
    buffer[1] === 0xd8 &&
    buffer[2] === 0xff
  ) {
    return 'image/jpeg';
  }

  if (
    buffer.subarray(0, 8).equals(
      Buffer.from([
        0x89, 0x50, 0x4e, 0x47,
        0x0d, 0x0a, 0x1a, 0x0a
      ])
    )
  ) {
    return 'image/png';
  }

  if (
    buffer.toString('ascii', 0, 4) === 'RIFF' &&
    buffer.toString('ascii', 8, 12) === 'WEBP'
  ) {
    return 'image/webp';
  }

  if (
    buffer.toString('ascii', 0, 6) === 'GIF87a' ||
    buffer.toString('ascii', 0, 6) === 'GIF89a'
  ) {
    return 'image/gif';
  }

  return null;
}

function parseRetryAfter(value, now = Date.now()) {
  if (typeof value !== 'string' || !value.trim()) {
    return null;
  }

  const normalized = value.trim();

  if (/^\d+(?:\.\d+)?$/.test(normalized)) {
    const seconds = Number(normalized);

    if (!Number.isFinite(seconds) || seconds < 0) {
      return null;
    }

    return Math.ceil(seconds * 1000);
  }

  const retryDate = Date.parse(normalized);

  if (!Number.isFinite(retryDate)) {
    return null;
  }

  return Math.max(0, retryDate - now);
}

function mapOpenShieldResponse(payload) {
  if (
    !isObject(payload) ||
    payload.status !== 'success' ||
    !isObject(payload.summary)
  ) {
    return reviewResult(
      'OPENSHIELD_RESPONSE_INVALID'
    );
  }

  const summary = payload.summary;
  const action = summary.action;

  if (!['accept', 'review', 'reject'].includes(action)) {
    return reviewResult(
      'OPENSHIELD_DECISION_INVALID'
    );
  }

  const rejected = getReasonIds(
    summary.reject_reason
  );

  const reviewed = getReasonIds(
    summary.review_reason
  );

  const allReasons = [
    ...new Set([...rejected, ...reviewed])
  ];

  const categories = [];

  const mappedCategories = {
    nudity: 'EXPLICIT_SEXUAL_CONTENT',
    gore: 'GRAPHIC_VIOLENCE',
    suggestive: 'SUGGESTIVE_CONTENT_REVIEW',
    minor: 'POSSIBLE_MINOR_CONTENT_REVIEW',
    violence: 'VIOLENCE_REQUIRES_REVIEW',
    self_harm: 'SELF_HARM_REQUIRES_REVIEW',
    weapons: 'WEAPONS_REQUIRES_REVIEW',
    drugs: 'DRUGS_REQUIRES_REVIEW',
    hate_symbols: 'HATE_SYMBOLS_REQUIRES_REVIEW'
  };

  for (const id of allReasons) {
    categories.push(
      mappedCategories[id] ||
      `OPENSHIELD_UNMAPPED_${id.toUpperCase()}`
    );
  }

  const minorScore = Number(payload.scores?.minor);

  if (
    Number.isFinite(minorScore) &&
    minorScore >= 0.5
  ) {
    categories.push(
      'POSSIBLE_MINOR_CONTENT_REVIEW'
    );
  }

  const uniqueCategories = [
    ...new Set(categories)
  ].slice(0, 30);

  const rejectedCategories = rejected.map(
    id => mappedCategories[id] ||
      `OPENSHIELD_UNMAPPED_${id.toUpperCase()}`
  );

  // Solo se rechazan automáticamente categorías bloqueadas
  // que el proveedor haya incluido expresamente en reject_reason.
  const blockedCategories = new Set([
    'EXPLICIT_SEXUAL_CONTENT',
    'GRAPHIC_VIOLENCE'
  ]);

  const blockedRejectedCategories = rejectedCategories.filter(
    category => blockedCategories.has(category)
  );

  if (
    action === 'reject' &&
    blockedRejectedCategories.length > 0
  ) {
    return {
      status: 'failed',
      categories: [...new Set(blockedRejectedCategories)]
    };
  }

  // Un rechazo genérico o una categoría no bloqueada se deriva
  // a revisión; nunca se interpreta como bloqueo automático.
  if (
    action === 'review' ||
    action === 'reject' ||
    uniqueCategories.length > 0
  ) {
    return {
      status: 'review',
      categories: uniqueCategories.length
        ? uniqueCategories
        : ['OPENSHIELD_REQUIRES_REVIEW']
    };
  }

  if (action === 'accept') {
    return {
      status: 'passed',
      categories: []
    };
  }

  return reviewResult(
    'OPENSHIELD_DECISION_INCOMPLETE'
  );
}

function createOpenShieldAnalyzer(options = {}) {
  const env = options.env || process.env;

  const apiKey =
    options.apiKey ||
    env.OPENSHIELD_API_KEY ||
    '';

  const workflow =
    options.workflow ||
    env.OPENSHIELD_WORKFLOW ||
    'default';

  const baseUrl =
    options.baseUrl ||
    env.OPENSHIELD_BASE_URL ||
    DEFAULT_BASE_URL;

  const requestedTimeout = options.timeoutMs;

  const timeoutMs = Number.isSafeInteger(requestedTimeout)
    ? Math.min(Math.max(requestedTimeout, 1000), 30000)
    : DEFAULT_TIMEOUT_MS;

  const requestedInterval = options.minRequestIntervalMs;

  const minRequestIntervalMs = Number.isSafeInteger(requestedInterval)
    ? Math.min(Math.max(requestedInterval, 250), 10000)
    : 750;

  const requestedRetries = options.maxRateLimitRetries;
    const maxRateLimitRetries = Number.isSafeInteger(requestedRetries)
    ? Math.min(Math.max(requestedRetries, 0), 3)
    : 2;

  const requestedRetryDelay = options.maxRetryDelayMs;

  const maxRetryDelayMs = Number.isSafeInteger(requestedRetryDelay)
    ? Math.min(Math.max(requestedRetryDelay, 1000), 60000)
    : 30000;

  const fetchImpl = options.fetch || globalThis.fetch;

  // Serializa las llamadas de esta instancia para evitar ráfagas concurrentes.
  let requestQueue = Promise.resolve();
  let nextRequestAt = 0;

  function wait(milliseconds) {
    return new Promise(resolve => {
      setTimeout(resolve, milliseconds);
    });
  }

  async function withRequestSlot(task) {
    let release;
    const previous = requestQueue;

    requestQueue = new Promise(resolve => {
      release = resolve;
    });

    await previous;

    try {
      const delay = Math.max(
        0,
        nextRequestAt - Date.now()
      );

      if (delay > 0) {
        await wait(delay);
      }

      return await task();
    } finally {
      release();
    }
  }

  async function sendImage(endpoint, imageBuffer) {
    return withRequestSlot(async () => {
      for (
        let attempt = 0;
        attempt <= maxRateLimitRetries;
        attempt += 1
      ) {
        const controller = new AbortController();

        nextRequestAt = Date.now() + minRequestIntervalMs;

        const timer = setTimeout(
          () => controller.abort(),
          timeoutMs
        );

        try {
          const response = await fetchImpl(endpoint, {
            method: 'POST',
            headers: {
              Authorization: `Bearer ${apiKey}`,
              Accept: 'application/json',
              'Content-Type': 'application/octet-stream'
            },
            body: imageBuffer,
            signal: controller.signal
          });

          if (response.status === 429) {
            clearTimeout(timer);

            if (attempt >= maxRateLimitRetries) {
              return reviewResult(
                'OPENSHIELD_HTTP_429'
              );
            }

            const retryAfter = parseRetryAfter(
              response.headers?.get?.('retry-after')
            );

            const retryDelay = retryAfter === null
              ? Math.min(
                1000 * (2 ** attempt),
                maxRetryDelayMs
              )
              : retryAfter;

            // Nunca se reintenta antes del Retry-After indicado.
            // Si el proveedor exige esperar más del máximo permitido,
            // se deriva a revisión en lugar de saltarse ese plazo.
            if (retryDelay > maxRetryDelayMs) {
              return reviewResult(
                'OPENSHIELD_RATE_LIMIT_WAIT_TOO_LONG'
              );
            }

            const localSpacingDelay = Math.max(
              0,
              nextRequestAt - Date.now()
            );

            await wait(
              Math.max(retryDelay, localSpacingDelay)
            );
            continue;
          }

          let payload;

          try {
            payload = await response.json();
          } catch {
            return reviewResult(
              'OPENSHIELD_JSON_INVALID'
            );
          }

          if (!response.ok) {
            return reviewResult(
              `OPENSHIELD_HTTP_${response.status}`
            );
          }

          return mapOpenShieldResponse(payload);
        } catch (error) {
          return reviewResult(
            error?.name === 'AbortError'
              ? 'OPENSHIELD_TIMEOUT'
              : 'OPENSHIELD_REQUEST_FAILED'
          );
        } finally {
          clearTimeout(timer);
        }
      }

      return reviewResult(
        'OPENSHIELD_HTTP_429'
      );
    });
  }

  async function analyze(imagePath, context = {}) {
    if (
      typeof apiKey !== 'string' ||
      !apiKey.trim()
    ) {
      return reviewResult(
        'OPENSHIELD_API_KEY_MISSING'
      );
    }

    if (typeof fetchImpl !== 'function') {
      return reviewResult(
        'OPENSHIELD_FETCH_UNAVAILABLE'
      );
    }

    if (
      typeof imagePath !== 'string' ||
      !path.isAbsolute(imagePath)
    ) {
      return reviewResult(
        'OPENSHIELD_IMAGE_PATH_INVALID'
      );
    }

    let imageBuffer;

    try {
      const stat = await fs.lstat(imagePath);

      if (
        !stat.isFile() ||
        stat.isSymbolicLink() ||
        stat.size <= 0 ||
        stat.size > MAX_IMAGE_BYTES
      ) {
        return reviewResult(
          'OPENSHIELD_IMAGE_SIZE_OR_TYPE_INVALID'
        );
      }

      imageBuffer = await fs.readFile(imagePath);

      if (imageBuffer.length !== stat.size) {
        return reviewResult(
          'OPENSHIELD_IMAGE_CHANGED'
        );
      }

      if (!detectImageMime(imageBuffer)) {
        return reviewResult(
          'OPENSHIELD_IMAGE_FORMAT_UNSUPPORTED'
        );
      }
    } catch {
      return reviewResult(
        'OPENSHIELD_IMAGE_READ_FAILED'
      );
    }

    let endpoint;

    try {
      endpoint = new URL('/v1/image', baseUrl);
    } catch {
      return reviewResult(
        'OPENSHIELD_URL_INVALID'
      );
    }

    const fileRef = crypto
      .createHash('sha256')
      .update(
        `${context.sha256 || ''}:${context.streamIndex || 0}:${path.basename(imagePath)}`
      )
      .digest('hex')
      .slice(0, 32);

    endpoint.searchParams.set('workflow', workflow);
    endpoint.searchParams.set('ref', fileRef);

    return sendImage(endpoint, imageBuffer);
  }

  return Object.freeze({
    name: ANALYZER_NAME,
    version: ANALYZER_VERSION,
    analyze
  });
}

module.exports = {
  createOpenShieldAnalyzer,
  mapOpenShieldResponse,
  detectImageMime,
  ANALYZER_NAME,
  ANALYZER_VERSION
};
