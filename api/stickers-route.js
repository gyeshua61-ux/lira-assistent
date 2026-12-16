'use strict';

const express = require('express');
const path = require('node:path');

const {
  requireAuth
} = require('./auth');

const {
  createQuarantine,
  STATES
} = require('../sticker/quarantine/quarantine');

const {
  createStickerModerationPipeline,
  createDefaultModerationEngine
} = require('../sticker/moderation/pipeline');

const router = express.Router();

const MAX_UPLOAD_BYTES = 100 * 1024 * 1024;

const VIDEO_TYPES = new Set([
  'video/mp4',
  'video/quicktime',
  'video/webm',
  'video/3gpp',
  'video/x-matroska'
]);

const dataRoot = path.resolve(
  process.env.LIRA_DATA_ROOT || '/data'
);

const quarantineRoot =
  process.env.STICKER_QUARANTINE_DIR ||
  path.join(dataRoot, 'sticker-quarantine');

const inspectorOutputRoot =
  process.env.STICKER_INSPECTOR_OUTPUT_DIR ||
  path.join(dataRoot, 'sticker-inspector');

const quarantine = createQuarantine({
  rootDir: quarantineRoot,
  maxFileBytes: MAX_UPLOAD_BYTES
});

const moderationEngine = createDefaultModerationEngine();

const moderationPipeline = createStickerModerationPipeline({
  quarantine,
  moderationEngine,
  inspectorOutputRoot
});

let initializationPromise = null;

router.use(requireAuth);

function ensureInitialized() {
  if (!initializationPromise) {
    initializationPromise = quarantine.init().catch(error => {
      initializationPromise = null;
      throw error;
    });
  }

  return initializationPromise;
}

function serializeJob(job) {
  return {
    id: job.id,
    state: job.state,
    sha256: job.sha256,
    sizeBytes: job.sizeBytes,
    createdAt: job.createdAt,
    updatedAt: job.updatedAt,
    expiresAt: job.expiresAt,
    moderation: job.moderation || null,
    error: job.error || null
  };
}

function getErrorStatus(error) {
  if (
    error?.code === 'ROOT_CONFIG_REQUIRED' ||
    error?.code === 'NOT_INITIALIZED' ||
    error?.code === 'UNSAFE_DIRECTORY_PARENT' ||
    error?.code === 'INSPECTOR_OUTPUT_CONFIG_REQUIRED'
  ) {
    return 503;
  }

  if (Number.isInteger(error?.status)) {
    return error.status;
  }

  if (Number.isInteger(error?.statusCode)) {
    return error.statusCode;
  }

  if (error?.code === 'FILE_SIZE_LIMIT') {
    return 413;
  }

  if (error?.code === 'JOB_NOT_FOUND') {
    return 404;
  }

  return 500;
}

function getContentType(req) {
  return String(req.headers['content-type'] || '')
    .split(';')[0]
    .trim()
    .toLowerCase();
}

function serializeError(res, error) {
  const status = getErrorStatus(error);

  console.error('[STICKER_API_ERROR]', {
    code: error?.code || 'STICKER_API_ERROR',
    status
  });

  return res.status(status).json({
    success: false,
    error: status === 503
      ? 'El servicio de moderación no está disponible.'
      : status === 413
        ? 'El vídeo supera el límite de 100 MB.'
        : status === 415
          ? 'El formato del vídeo no está permitido.'
          : status === 404
            ? 'No existe ese trabajo de stickers.'
            : 'No se pudo procesar el vídeo.'
  });
}

/*
 * POST /api/stickers/drafts
 *
 * Guarda el vídeo como borrador privado. No ejecuta inspección ni moderación.
 */
router.post('/stickers/drafts', async (req, res) => {
  const contentType = getContentType(req);
  if (!VIDEO_TYPES.has(contentType)) {
    req.resume();
    return res.status(415).json({
      success: false,
      error: 'El formato del vídeo no está permitido.'
    });
  }

  const contentLength = Number(req.headers['content-length']);
  if (Number.isFinite(contentLength) && contentLength > MAX_UPLOAD_BYTES) {
    req.resume();
    return res.status(413).json({
      success: false,
      error: 'El vídeo supera el límite de 100 MB.'
    });
  }

  try {
    await ensureInitialized();
    const draft = await quarantine.receiveFile({
      ownerId: req.user.uid,
      source: req,
      draft: true
    });

    return res.status(201).json({
      success: true,
      published: false,
      job: serializeJob(draft)
    });
  } catch (error) {
    return serializeError(res, error);
  }
});

/*
 * POST /api/stickers/drafts/:jobId/moderate
 *
 * Solo el propietario puede iniciar la moderación de su borrador.
 */
router.post('/stickers/drafts/:jobId/moderate', async (req, res) => {
  try {
    await ensureInitialized();

    const startedJob = await quarantine.startModeration(
      req.params.jobId,
      req.user.uid
    );

    if (startedJob.state !== STATES.QUARANTINED) {
      const failed =
        startedJob.state === STATES.FAILED ||
        startedJob.state === STATES.REJECTED;

      return res.status(failed ? 422 : 409).json({
        success: false,
        published: false,
        job: serializeJob(startedJob)
      });
    }

    await moderationPipeline.process(req.params.jobId);

    const finalJob = await quarantine.getJob(
      req.params.jobId,
      req.user.uid
    );

    const statusCode =
      finalJob.state === STATES.APPROVED
        ? 200
        : finalJob.state === STATES.PENDING_REVIEW
          ? 202
          : finalJob.state === STATES.REJECTED || finalJob.state === STATES.FAILED
            ? 422
            : 202;

    return res.status(statusCode).json({
      success: finalJob.state === STATES.APPROVED,
      published: false,
      job: serializeJob(finalJob)
    });
  } catch (error) {
    return serializeError(res, error);
  }
});

/*
 * POST /api/stickers/moderate
 *
 * Envía el vídeo como cuerpo binario.
 * Content-Type permitido: video/mp4, video/quicktime,
 * video/webm, video/3gpp o video/x-matroska.
 */
router.post('/stickers/moderate', async (req, res) => {
  const contentType = getContentType(req);

  if (!VIDEO_TYPES.has(contentType)) {
    req.resume();

    return res.status(415).json({
      success: false,
      error: 'El formato del vídeo no está permitido.'
    });
  }

  const contentLength = Number(
    req.headers['content-length']
  );

  if (
    Number.isFinite(contentLength) &&
    contentLength > MAX_UPLOAD_BYTES
  ) {
    req.resume();

    return res.status(413).json({
      success: false,
      error: 'El vídeo supera el límite de 100 MB.'
    });
  }

  let receivedJob = null;

  try {
    await ensureInitialized();

    receivedJob = await quarantine.receiveFile({
      ownerId: req.user.uid,
      source: req
    });

    await moderationPipeline.process(receivedJob.id);

    const finalJob = await quarantine.getJob(
      receivedJob.id,
      req.user.uid
    );

    const statusCode =
      finalJob.state === STATES.APPROVED
        ? 201
        : finalJob.state === STATES.PENDING_REVIEW
          ? 202
          : finalJob.state === STATES.REJECTED
            ? 422
            : finalJob.state === STATES.FAILED
              ? 422
              : 202;

    return res.status(statusCode).json({
      success: finalJob.state === STATES.APPROVED,
      published: false,
      job: serializeJob(finalJob)
    });
  } catch (error) {
    return serializeError(res, error);
  }
});

/*
 * GET /api/stickers/jobs/:jobId
 *
 * Consulta el estado del trabajo. Solo su propietario
 * puede consultar el registro.
 */
router.get('/stickers/jobs/:jobId', async (req, res) => {
  try {
    await ensureInitialized();

    const job = await quarantine.getJob(
      req.params.jobId,
      req.user.uid
    );

    return res.json({
      success: true,
      job: serializeJob(job)
    });
  } catch (error) {
    return serializeError(res, error);
  }
});

/*
 * DELETE /api/stickers/jobs/:jobId
 *
 * Verifica primero la propiedad y después elimina
 * el original y los artefactos de inspección.
 */
router.delete('/stickers/jobs/:jobId', async (req, res) => {
  try {
    await ensureInitialized();

    await quarantine.getJob(
      req.params.jobId,
      req.user.uid
    );

    const deleted = await quarantine.deleteJob(
      req.params.jobId
    );

    return res.json({
      success: true,
      job: serializeJob(deleted)
    });
  } catch (error) {
    return serializeError(res, error);
  }
});

module.exports = router;
