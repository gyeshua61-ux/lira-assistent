'use strict';

const fs = require('node:fs/promises');
const path = require('node:path');

const ANALYZER_NAME = 'LIRA_GOOGLE_CLOUD_VISION';
const ANALYZER_VERSION = '1.1.0';

const DEFAULT_TIMEOUT_MS = 10000;
const MIN_TIMEOUT_MS = 1000;
const MAX_TIMEOUT_MS = 60000;
const MAX_BATCH_SIZE = 16;
const MAX_IMAGE_BYTES = 1024 * 1024;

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

function sanitizeDiagnosticText(value) {
  if (typeof value !== 'string' || value.trim() === '') {
    return undefined;
  }

  const safe = value
    .replace(
      /-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----/gi,
      '[REDACTED_PRIVATE_KEY]'
    )
    .replace(/\bBearer\s+[A-Za-z0-9._~+/=-]+/gi, 'Bearer [REDACTED]')
    .replace(
      /(["']?(?:private[_-]?key|client[_-]?secret|access[_-]?token|refresh[_-]?token|api[_-]?key|authorization|token)["']?\s*[:=]\s*)(?:"(?:\\.|[^"])*"|'[^']*'|[^\s,;]+)/gi,
      '$1[REDACTED]'
    )
    .replace(
      /([?&](?:access_token|refresh_token|api_key|token)=)[^&\s]+/gi,
      '$1[REDACTED]'
    )
    .replace(/[A-Za-z0-9+/]{120,}={0,2}/g, '[REDACTED_LONG_VALUE]')
    .replace(/[\r\n\t]+/g, ' ')
    .replace(/[\u0000-\u001f\u007f]/g, ' ')
    .replace(/\s{2,}/g, ' ')
    .trim();

  if (!safe) return undefined;
  return safe.slice(0, 500);
}

function safeDiagnosticCode(value) {
  if (Number.isSafeInteger(value)) {
    return value;
  }

  if (
    typeof value === 'string' &&
    /^[A-Za-z0-9_.-]{1,64}$/.test(value)
  ) {
    return value;
  }

  return undefined;
}

function logGoogleVisionError(stage, error, logger) {
  if (!logger || typeof logger.error !== 'function') {
    return;
  }

  const diagnostic = { stage };
  const code = safeDiagnosticCode(error?.code);
  const status = safeDiagnosticCode(error?.status);
  const message = sanitizeDiagnosticText(error?.message);
  const details = sanitizeDiagnosticText(error?.details);

  if (code !== undefined) diagnostic.code = code;
  if (status !== undefined) diagnostic.status = status;
  if (message) diagnostic.message = message;
  if (details && details !== message) {
    diagnostic.details = details;
  }

  try {
    logger.error('[GOOGLE_VISION_DIAGNOSTIC]', diagnostic);
  } catch {
    // El registro nunca debe interrumpir la moderación.
  }
}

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

function getClientErrorCategory(error) {
  if (
    error?.code ===
    'GOOGLE_VISION_CREDENTIALS_JSON_INVALID'
  ) {
    return 'GOOGLE_VISION_CREDENTIALS_JSON_INVALID';
  }

  if (
    error?.code ===
    'GOOGLE_VISION_CREDENTIALS_FIELDS_INVALID'
  ) {
    return 'GOOGLE_VISION_CREDENTIALS_FIELDS_INVALID';
  }

  if (error) {
    return 'GOOGLE_VISION_SDK_OR_CREDENTIALS_UNAVAILABLE';
  }

  return 'GOOGLE_VISION_CLIENT_NOT_CONFIGURED';
}

function createTimeoutPromise(timeoutMs) {
  let timer;

  const promise = new Promise((resolve, reject) => {
    timer = setTimeout(() => {
      reject(
        new GoogleVisionError(
          'GOOGLE_VISION_TIMEOUT',
          'Google Cloud Vision superó el tiempo máximo de respuesta.'
        )
      );
    }, timeoutMs);
  });

  return {
    promise,
    clear: () => clearTimeout(timer)
  };
}

async function readImageFile(imagePath) {
  if (
    typeof imagePath !== 'string' ||
    imagePath.trim() === '' ||
    !path.isAbsolute(imagePath)
  ) {
    throw new GoogleVisionError(
      'GOOGLE_VISION_IMAGE_PATH_INVALID',
      'La ruta de imagen no es absoluta.'
    );
  }

  const stat = await fs.lstat(imagePath);

  if (
    !stat.isFile() ||
    stat.isSymbolicLink() ||
    stat.size <= 0 ||
    stat.size > MAX_IMAGE_BYTES
  ) {
    throw new GoogleVisionError(
      'GOOGLE_VISION_IMAGE_FILE_INVALID',
      'El fotograma no es un archivo regular válido o supera el límite.'
    );
  }

  return fs.readFile(imagePath);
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
  const logger = options.logger || console;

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
        options.env || process.env,
        options.clientOptions || {}
      );

      client = new vision.ImageAnnotatorClient(clientOptions);
    } catch (error) {
      clientError = error;
      client = null;
      logGoogleVisionError('CLIENT_INITIALIZATION_ERROR', error, logger);
    }
  }

  async function analyzeSingle(imagePath) {
    if (!client) {
      return reviewResult(getClientErrorCategory(clientError));
    }

    if (typeof client.safeSearchDetection !== 'function') {
      return reviewResult('GOOGLE_VISION_CLIENT_METHOD_INVALID');
    }

    let timeout;

    try {
      await readImageFile(imagePath);

      const request = client.safeSearchDetection(imagePath);

      if (
        !request ||
        typeof request.then !== 'function'
      ) {
        return reviewResult('GOOGLE_VISION_REQUEST_INVALID');
      }

      timeout = createTimeoutPromise(timeoutMs);

      const responseTuple = await Promise.race([
        request,
        timeout.promise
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
      if (
        error?.code === 'GOOGLE_VISION_IMAGE_PATH_INVALID' ||
        error?.code === 'GOOGLE_VISION_IMAGE_FILE_INVALID'
      ) {
        return reviewResult(error.code);
      }

      logGoogleVisionError('SINGLE_REQUEST_ERROR', error, logger);

      return reviewResult(
        error?.code === 'GOOGLE_VISION_TIMEOUT'
          ? 'GOOGLE_VISION_TIMEOUT'
          : 'GOOGLE_VISION_REQUEST_FAILED'
      );
    } finally {
      timeout?.clear();
    }
    }
        await readImageFile(imagePath);

      const request = client.safeSearchDetection(imagePath);

      if (
        !request ||
        typeof request.then !== 'function'
      ) {
        return reviewResult('GOOGLE_VISION_REQUEST_INVALID');
      }

      timeout = createTimeoutPromise(timeoutMs);

      const responseTuple = await Promise.race([
        request,
        timeout.promise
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
      if (
        error?.code === 'GOOGLE_VISION_IMAGE_PATH_INVALID' ||
        error?.code === 'GOOGLE_VISION_IMAGE_FILE_INVALID'
      ) {
        return reviewResult(error.code);
      }

      logGoogleVisionError('SINGLE_REQUEST_ERROR', error, logger);

      return reviewResult(
        error?.code === 'GOOGLE_VISION_TIMEOUT'
          ? 'GOOGLE_VISION_TIMEOUT'
          : 'GOOGLE_VISION_REQUEST_FAILED'
      );
    } finally {
      timeout?.clear();
    }
  }

  async function analyzeBatch(imagePaths) {
    if (!Array.isArray(imagePaths)) {
      return [];
    }

    if (imagePaths.length === 0) {
      return [];
    }

    if (!client) {
      const category = getClientErrorCategory(clientError);

      return imagePaths.map(() => reviewResult(category));
    }

    /*
     * Compatibilidad con clientes simulados o versiones
     * que solo implementan safeSearchDetection().
     */
    if (typeof client.batchAnnotateImages !== 'function') {
      return Promise.all(
        imagePaths.map(imagePath => analyzeSingle(imagePath))
      );
    }

    const results = new Array(imagePaths.length);

    /*
     * Leer y enviar un máximo de 16 imágenes por iteración.
     * No conservar buffers de lotes anteriores.
     */
    for (
      let offset = 0;
      offset < imagePaths.length;
      offset += MAX_BATCH_SIZE
    ) {
      const batchIndexes = [];
      const batchRequests = [];

      for (
        let index = offset;
        index < Math.min(offset + MAX_BATCH_SIZE, imagePaths.length);
        index += 1
      ) {
        try {
          const content = await readImageFile(imagePaths[index]);

          batchIndexes.push(index);
          batchRequests.push({
            image: { content },
            features: [{
              type: 'SAFE_SEARCH_DETECTION'
            }]
          });
        } catch (error) {
          results[index] = reviewResult(
            error?.code === 'GOOGLE_VISION_IMAGE_PATH_INVALID' ||
            error?.code === 'GOOGLE_VISION_IMAGE_FILE_INVALID'
              ? error.code
              : 'GOOGLE_VISION_IMAGE_READ_FAILED'
          );
        }
      }

      if (batchRequests.length === 0) {
        continue;
      }

      let timeout;

      try {
        const request = client.batchAnnotateImages({
          requests: batchRequests
        });

        if (
          !request ||
          typeof request.then !== 'function'
        ) {
          throw new GoogleVisionError(
            'GOOGLE_VISION_BATCH_REQUEST_INVALID',
            'Google Vision no devolvió una solicitud válida.'
          );
        }

        timeout = createTimeoutPromise(timeoutMs);

        const responseTuple = await Promise.race([
          request,
          timeout.promise
        ]);

        const response = Array.isArray(responseTuple)
          ? responseTuple[0]
          : null;

        if (
          !response ||
          !Array.isArray(response.responses) ||
          response.responses.length !== batchRequests.length
        ) {
          for (const originalIndex of batchIndexes) {
            results[originalIndex] = reviewResult(
              'GOOGLE_VISION_BATCH_RESPONSE_INVALID'
            );
          }

          continue;
        }

        response.responses.forEach((item, batchIndex) => {
          const originalIndex = batchIndexes[batchIndex];

          results[originalIndex] = mapSafeSearchResponse(item);
        });
      } catch (error) {
        logGoogleVisionError('BATCH_REQUEST_ERROR', error, logger);

        const category =
          error?.code === 'GOOGLE_VISION_TIMEOUT'
            ? 'GOOGLE_VISION_TIMEOUT'
            : 'GOOGLE_VISION_BATCH_REQUEST_FAILED';

        for (const originalIndex of batchIndexes) {
          results[originalIndex] = reviewResult(category);
        }
      } finally {
        timeout?.clear();
      }

      /*
       * Al terminar esta iteración, los buffers del lote
       * dejan de estar referenciados por esta función.
       */
    }

    return results.map(
      result => result || reviewResult(
        'GOOGLE_VISION_BATCH_RESULT_MISSING'
      )
    );
  }

  async function analyze(imagePath) {
    if (
      client &&
      typeof client.safeSearchDetection !== 'function' &&
      typeof client.batchAnnotateImages === 'function'
    ) {
      const results = await analyzeBatch([imagePath]);
      return results[0] || reviewResult(
        'GOOGLE_VISION_BATCH_RESULT_MISSING'
      );
    }

    return analyzeSingle(imagePath);
  }

  return Object.freeze({
    name: ANALYZER_NAME,
    version: ANALYZER_VERSION,
    batchSize: MAX_BATCH_SIZE,
    analyze,
    analyzeBatch
  });
}

module.exports = {
  createGoogleCloudVisionAnalyzer,
  mapSafeSearchResponse,
  normalizeLikelihood,
  buildClientOptions,
  GoogleVisionError,
  ANALYZER_NAME,
  ANALYZER_VERSION,
  MAX_BATCH_SIZE,
  MAX_IMAGE_BYTES
};

