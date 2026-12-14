
'use strict';

const path = require('node:path');

const ANALYZER_NAME = 'LIRA_GOOGLE_CLOUD_VISION';
const ANALYZER_VERSION = '1.0.0';
const DEFAULT_TIMEOUT_MS = 10000;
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
  ) ? normalized : 'UNKNOWN';
}

function mapSafeSearchResponse(response) {
  const annotation = response?.safeSearchAnnotation;

  if (
    !annotation ||
    typeof annotation !== 'object' ||
    Array.isArray(annotation)
  ) {
    return {
      status: 'review',
      categories: ['GOOGLE_VISION_ANNOTATION_MISSING']
    };
  }

  const adult = normalizeLikelihood(annotation.adult);
  const racy = normalizeLikelihood(annotation.racy);
  const violence = normalizeLikelihood(annotation.violence);

  const categories = [];
  let status = 'passed';

  if (LIKELIHOOD_SCORE[adult] >= LIKELIHOOD_SCORE.LIKELY) {
    status = 'failed';
    categories.push('EXPLICIT_ADULT_CONTENT');
  } else if (
    adult === 'POSSIBLE' ||
    adult === 'UNKNOWN'
  ) {
    status = 'review';
    categories.push('ADULT_CONTENT_UNCERTAIN');
  }

  if (
    LIKELIHOOD_SCORE[racy] >= LIKELIHOOD_SCORE.POSSIBLE
  ) {
    if (status !== 'failed') status = 'review';
    categories.push('SUGGESTIVE_CONTENT_REVIEW');
  }

  if (
    LIKELIHOOD_SCORE[violence] >= LIKELIHOOD_SCORE.POSSIBLE
  ) {
    if (status !== 'failed') status = 'review';
    categories.push('VIOLENCE_REQUIRES_REVIEW');
  }

  if (
    adult === 'UNKNOWN' ||
    racy === 'UNKNOWN' ||
    violence === 'UNKNOWN'
  ) {
    if (status !== 'failed') status = 'review';
    categories.push('GOOGLE_VISION_PARTIAL_CLASSIFICATION');
  }

  return {
    status,
    categories: [...new Set(categories)]
  };
}

function createGoogleCloudVisionAnalyzer(options = {}) {
  const timeoutMs = Number.isSafeInteger(options.timeoutMs)
    ? Math.min(Math.max(options.timeoutMs, 1000), MAX_TIMEOUT_MS)
    : DEFAULT_TIMEOUT_MS;

  let client = options.client || null;
  let clientError = null;

  if (!client) {
    try {
      const vision = require('@google-cloud/vision');
      client = new vision.ImageAnnotatorClient(
        options.clientOptions || {}
      );
    } catch (error) {
      clientError = error;
    }
  }

  async function analyze(imagePath, context = {}) {
    if (!client) {
      return {
        status: 'review',
        categories: [
          clientError
            ? 'GOOGLE_VISION_SDK_OR_CREDENTIALS_UNAVAILABLE'
            : 'GOOGLE_VISION_CLIENT_NOT_CONFIGURED'
        ]
      };
    }

    if (
      typeof imagePath !== 'string' ||
      !path.isAbsolute(imagePath)
    ) {
      return {
        status: 'review',
        categories: ['GOOGLE_VISION_IMAGE_PATH_INVALID']
      };
    }

    let timeout;

    try {
      const request = client.safeSearchDetection(imagePath);

      const timeoutPromise = new Promise((resolve, reject) => {
        timeout = setTimeout(() => {
          reject(new GoogleVisionError(
            'GOOGLE_VISION_TIMEOUT',
            'Google Cloud Vision superó el tiempo máximo de respuesta.'
          ));
        }, timeoutMs);

        if (typeof timeout.unref === 'function') timeout.unref();
      });

      const [result] = await Promise.race([
        request,
        timeoutPromise
      ]);

      if (!result || typeof result !== 'object') {
        return {
          status: 'review',
          categories: ['GOOGLE_VISION_RESPONSE_INVALID']
        };
      }

      return mapSafeSearchResponse(result);
    } catch (error) {
      return {
        status: 'review',
        categories: [
          error?.code === 'GOOGLE_VISION_TIMEOUT'
            ? 'GOOGLE_VISION_TIMEOUT'
            : 'GOOGLE_VISION_REQUEST_FAILED'
        ]
      };
    } finally {
      if (timeout) clearTimeout(timeout);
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
