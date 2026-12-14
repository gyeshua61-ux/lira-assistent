
'use strict';

const fs = require('node:fs/promises');
const path = require('node:path');
const crypto = require('node:crypto');

const ANALYZER_NAME = 'LIRA_OPENSHIELD';
const ANALYZER_VERSION = '1.0.0';

const DEFAULT_BASE_URL = 'https://api.openshield.dev';
const DEFAULT_TIMEOUT_MS = 15000;
const MAX_IMAGE_BYTES = 15 * 1024 * 1024;

class OpenShieldError extends Error {
  constructor(code, message) {
    super(message);
    this.name = 'OpenShieldError';
    this.code = code;
  }
}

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

  const blockedCategories = {
    nudity: 'EXPLICIT_SEXUAL_CONTENT',
    gore: 'GRAPHIC_VIOLENCE'
  };

  const reviewCategories = {
    suggestive: 'SUGGESTIVE_CONTENT_REVIEW',
    minor: 'POSSIBLE_MINOR_CONTENT_REVIEW',
    violence: 'VIOLENCE_REQUIRES_REVIEW',
    self_harm: 'SELF_HARM_REQUIRES_REVIEW'
  };

  for (const id of allReasons) {
    if (blockedCategories[id]) {
      categories.push(blockedCategories[id]);
    } else if (reviewCategories[id]) {
      categories.push(reviewCategories[id]);
    } else {
      categories.push(
        `OPENSHIELD_UNMAPPED_${id.toUpperCase()}`
      );
    }
  }

  const minorScore = Number(payload.scores?.minor);

  // No enviar imágenes con posible presencia de menores
  // al segundo proveedor visual.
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

  if (
    rejected.some(id =>
      Object.prototype.hasOwnProperty.call(
        blockedCategories,
        id
      )
    )
  ) {
    return {
      status: 'failed',
      categories: uniqueCategories
    };
  }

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

  const fetchImpl = options.fetch || globalThis.fetch;

  async function analyze(imagePath, context = {}) {
    if (!apiKey.trim()) {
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

    const controller = new AbortController();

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

  return Object.freeze({
    name: ANALYZER_NAME,
    version: ANALYZER_VERSION,
    analyze
  });
}

module.exports = {
  createOpenShieldAnalyzer,
  mapOpenShieldResponse,
  OpenShieldError,
  ANALYZER_NAME,
  ANALYZER_VERSION
};
