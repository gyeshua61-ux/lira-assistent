
'use strict';

const path = require('node:path');

const ANALYZER_NAME = 'LIRA_GOOGLE_CLOUD_VISION';
const ANALYZER_VERSION = '1.0.1';

const DEFAULT_TIMEOUT_MS = 10000;
const MIN_TIMEOUT_MS = 1000;
const MAX_TIMEOUT_MS = 60000;

const LIKELIHOOD_SCORE = Object.freeze({
  UNKNOWN: -1,
  VERY_UNLIKELY: 0,
  UNLIKELY: 1,
  POSSIBLE: 2,
  LIKELY: 3,
  VERY_LIKELY: 4
});

const NUMERIC_LIKELIHOOD = Object.freeze({
  0: 'UNKNOWN',
  1: 'VERY_UNLIKELY',
  2: 'UNLIKELY',
  3: 'POSSIBLE',
  4: 'LIKELY',
  5: 'VERY_LIKELY'
});

class GoogleVisionError extends Error {
  constructor(code, message) {
    super(message);
    this.name = 'GoogleVisionError';
    this.code = code;
  }
}

function normalizeLikelihood(value) {
  if (Number.isInteger(value)) {
    return NUMERIC_LIKELIHOOD[value] || 'UNKNOWN';
  }

  const normalized = String(value || 'UNKNOWN')
    .trim()
    .toUpperCase();

  return Object.prototype.hasOwnProperty.call(
    LIKELIHOOD_SCORE,
    normalized
  )
    ? normalized
    : 'UNKNOWN';
}

function reviewResult(category) {
  return {
    status: 'review',
    categories: [category]
  };
}

function mapSafeSearchResponse(response) {
  if (
    !response ||
    typeof response !== 'object' ||
    Array.isArray(response)
  ) {
    return reviewResult('GOOGLE_VISION_RESPONSE_INVALID');
  }

  if (response.error) {
    return reviewResult('GOOGLE_VISION_API_ERROR');
  }

  const annotation = response.safeSearchAnnotation;

  if (
    !annotation ||
    typeof annotation !== 'object' ||
    Array.isArray(annotation)
  ) {
    return reviewResult('GOOGLE_VISION_ANNOTATION_MISSING');
  }

  const adult = normalizeLikelihood(annotation.adult);
  const racy = normalizeLikelihood(annotation.racy);
  const violence = normalizeLikelihood(annotation.violence);

  const categories = [];
  let status = 'passed';

  // Solo VERY_LIKELY produce rechazo automático.
  // LIKELY y POSSIBLE requieren revisión.
  if (adult === 'VERY_LIKELY') {
    status = 'failed';
    categories.push('EXPLICIT_ADULT_CONTENT');
  } else if (
    adult === 'LIKELY' ||
    adult === 'POSSIBLE' ||
    adult === 'UNKNOWN'
  ) {
    status = 'review';
    categories.push('ADULT_CONTENT_UNCERTAIN');
  }

  // El contenido sugerente no se rechaza automáticamente.
  if (
    racy === 'POSSIBLE' ||
    racy === 'LIKELY' ||
    racy === 'VERY_LIKELY' ||
    racy === 'UNKNOWN'
  ) {
    if (status !== 'failed') {
      status = 'review';
    }

    categories.push('SUGGESTIVE_CONTENT_REVIEW');
  }

  // La violencia se envía a revisión, no se bloquea automáticamente.
  if (
    violence === 'POSSIBLE' ||
    violence === 'LIKELY' ||
    violence === 'VERY_LIKELY' ||
    violence === 'UNKNOWN'
  ) {
    if (status !== 'failed') {
      status = 'review';
    }

    categories.push('VIOLENCE_REQUIRES_REVIEW');
  }

  if (
    adult === 'UNKNOWN' ||
    racy === 'UNKNOWN' ||
    violence === 'UNKNOWN'
  ) {
    if (status !== 'failed') {
      status = 'review';
    }

    categories.push('GOOGLE_VISION_PARTIAL_CLASSIFICATION');
  }

  return {
    status,
    categories: [...new Set(categories)]
  };
}

function createGoogleCloudVisionAnalyzer(options = {}) {
  const requestedTimeout = options.timeoutMs;

  const timeoutMs = Number.isSafeInteger(requestedTimeout)
    ? Math.min(
        Math.max(requestedTimeout, MIN_TIMEOUT_MS),
        MAX_TIMEOUT_MS
      )
    : DEFAULT_TIMEOUT_MS;

  let client = options.client || null;
  let clientError = null;

  if (!client) {
    try {
      const vision = require('@google-cloud/vision');

      if (
        !vision ||
        typeof vision.ImageAnnotatorClient !== 'function'
      ) {
        throw new GoogleVisionError(
          'GOOGLE_VISION_SDK_INVALID',
          'El SDK de Google Cloud Vision no es válido.'
        );
      }

      client = new vision.ImageAnnotatorClient(
        options.clientOptions || {}
      );
    } catch (error) {
      clientError = error;
      client = null;
    }
  }

  async function analyze(imagePath) {
    if (!client) {
      return reviewResult(
        clientError
          ? 'GOOGLE_VISION_SDK_OR_CREDENTIALS_UNAVAILABLE'
          : 'GOOGLE_VISION_CLIENT_NOT_CONFIGURED'
      );
    }

    if (
      typeof imagePath !== 'string' ||
      imagePath.trim().length === 0 ||
      !path.isAbsolute(imagePath)
    ) {
      return reviewResult('GOOGLE_VISION_IMAGE_PATH_INVALID');
    }

    if (typeof client.safeSearchDetection !== 'function') {
      return reviewResult('GOOGLE_VISION_CLIENT_METHOD_INVALID');
    }

    let timeout;

    try {
      const request = client.safeSearchDetection(imagePath);

      if (
        !request ||
        typeof request.then !== 'function'
      ) {
        return reviewResult('GOOGLE_VISION_REQUEST_INVALID');
      }

      const timeoutPromise = new Promise((resolve, reject) => {
        timeout = setTimeout(() => {
          reject(
            new GoogleVisionError(
              'GOOGLE_VISION_TIMEOUT',
              'Google Cloud Vision superó el tiempo máximo de respuesta.'
            )
          );
        }, timeoutMs);
      });

      const responseTuple = await Promise.race([
        request,
        timeoutPromise
      ]);

      if (
        !Array.isArray(responseTuple) ||
        !responseTuple[0] ||
        typeof responseTuple[0] !== 'object'
      ) {
        return reviewResult('GOOGLE_VISION_RESPONSE_INVALID');
      }

      return mapSafeSearchResponse(responseTuple[0]);
    } catch (error) {
      return reviewResult(
        error?.code === 'GOOGLE_VISION_TIMEOUT'
          ? 'GOOGLE_VISION_TIMEOUT'
          : 'GOOGLE_VISION_REQUEST_FAILED'
      );
    } finally {
      if (timeout) {
        clearTimeout(timeout);
      }
    }
  }

  return Object.freeze({
    name: ANALYZER_NAME,
    version: ANALYZER_VERSION,
    analyze
  });
}

module.exports = {
  createGoogleCloudVisionAnalyzer,
  mapSafeSearchResponse,
  normalizeLikelihood,
  GoogleVisionError,
  ANALYZER_NAME,
  ANALYZER_VERSION
};
