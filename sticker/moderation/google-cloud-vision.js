'use strict';

const path = require('node:path');

const ANALYZER_NAME = 'LIRA_GOOGLE_CLOUD_VISION';
const ANALYZER_VERSION = '1.0.2';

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

/**
 * Construye las opciones del cliente sin imprimir ni exponer
 * el contenido de las credenciales.
 *
 * Si existe GOOGLE_CLOUD_CREDENTIALS_JSON, se utiliza esa
 * cuenta de servicio. Si no existe, el SDK puede recurrir
 * a Application Default Credentials.
 */
function buildClientOptions(
  env = process.env,
  clientOptions = {}
) {
  const rawCredentials = env.GOOGLE_CLOUD_CREDENTIALS_JSON;

  if (
    typeof rawCredentials !== 'string' ||
    rawCredentials.trim() === ''
  ) {
    return { ...clientOptions };
  }

  let parsed;

  try {
    parsed = JSON.parse(rawCredentials);
  } catch {
    throw new GoogleVisionError(
      'GOOGLE_VISION_CREDENTIALS_JSON_INVALID',
      'La variable de credenciales JSON no contiene JSON válido.'
    );
  }

  if (
    !parsed ||
    typeof parsed !== 'object' ||
    Array.isArray(parsed) ||
    typeof parsed.client_email !== 'string' ||
    parsed.client_email.trim() === '' ||
    typeof parsed.private_key !== 'string' ||
    !parsed.private_key.includes('BEGIN PRIVATE KEY')
  ) {
    throw new GoogleVisionError(
      'GOOGLE_VISION_CREDENTIALS_FIELDS_INVALID',
      'La credencial JSON no contiene los campos requeridos.'
    );
  }

  const credentials = {
    client_email: parsed.client_email,
    private_key: parsed.private_key
  };

  const projectId =
    typeof parsed.project_id === 'string' &&
    parsed.project_id.trim() !== ''
      ? parsed.project_id
      : undefined;

  return {
    ...clientOptions,
    ...(projectId ? { projectId } : {}),
    credentials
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

      const clientOptions = buildClientOptions(
        process.env,
        options.clientOptions || {}
      );

      client = new vision.ImageAnnotatorClient(clientOptions);
    } catch (error) {
      clientError = error;
      client = null;
    }
  }

  async function analyze(imagePath) {
    if (!client) {
      return reviewResult(
        clientError?.code ===
          'GOOGLE_VISION_CREDENTIALS_JSON_INVALID'
          ? 'GOOGLE_VISION_CREDENTIALS_JSON_INVALID'
          : clientError?.code ===
              'GOOGLE_VISION_CREDENTIALS_FIELDS_INVALID'
            ? 'GOOGLE_VISION_CREDENTIALS_FIELDS_INVALID'
            : clientError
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
  buildClientOptions,
  GoogleVisionError,
  ANALYZER_NAME,
  ANALYZER_VERSION
};
