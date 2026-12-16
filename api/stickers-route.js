'use strict';

const express = require('express');
const path = require('node:path');
const { createReadStream } = require('node:fs');

const { requireAuth } = require('./auth');
const { createQuarantine } = require('../sticker/quarantine/quarantine');

const router = express.Router();

const MAX_UPLOAD_BYTES = 100 * 1024 * 1024;

const VIDEO_TYPES = new Set([
  'video/mp4',
  'video/quicktime',
  'video/webm',
  'video/3gpp',
  'video/x-matroska'
]);

const dataRoot = path.resolve(process.env.LIRA_DATA_ROOT || '/data');

const quarantineRoot =
  process.env.STICKER_QUARANTINE_DIR ||
  path.join(dataRoot, 'sticker-quarantine');

const quarantine = createQuarantine({
  rootDir: quarantineRoot,
  maxFileBytes: MAX_UPLOAD_BYTES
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
    contentType: job.contentType,
    createdAt: job.createdAt,
    updatedAt: job.updatedAt,
    expiresAt: job.expiresAt,
    error: job.error || null
  };
}

function getErrorStatus(error) {
  if (
    error?.code === 'ROOT_CONFIG_REQUIRED' ||
    error?.code === 'NOT_INITIALIZED' ||
    error?.code === 'UNSAFE_DIRECTORY_PARENT' ||
    error?.code === 'UNSAFE_DIRECTORY' ||
    error?.code === 'UNSAFE_DIRECTORY_PERMISSIONS'
  ) {
    return 503;
  }

  if (Number.isInteger(error?.status)) {
    return error.status;
  }

  if (Number.isInteger(error?.statusCode)) {
    return error.statusCode;
  }

  if (error?.code === 'FILE_SIZE_LIMIT') return 413;
  if (error?.code === 'INVALID_CONTENT_TYPE') return 415;
  if (error?.code === 'JOB_NOT_FOUND') return 404;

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

  const message = {
    400: 'La solicitud de stickers no es válida.',
    404: 'No existe ese sticker o no tienes acceso a él.',
    409: 'El archivo cambió o está ocupado. Inténtalo de nuevo.',
    413: 'El vídeo supera el límite de 100 MB.',
    415: 'El formato del vídeo no está permitido.',
    503: 'El almacenamiento privado de stickers no está disponible.'
  };

  return res.status(status).json({
    success: false,
    error: message[status] || 'No se pudo completar la operación de stickers.'
  });
}

/*
 * POST /api/stickers/drafts
 * Guarda el vídeo como borrador privado.
 * No inicia inspección ni moderación.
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
      contentType
    });

    return res.status(201).json({
      success: true,
      published: false,
      job: serializeJob(draft)
    });
  } catch (error) {
    req.resume();
    return serializeError(res, error);
  }
});

/*
 * GET /api/stickers/drafts
 * Devuelve los borradores privados del usuario autenticado.
 */
router.get('/stickers/drafts', async (req, res) => {
  try {
    await ensureInitialized();

    const limit = Number(req.query.limit ?? 50);
    const offset = Number(req.query.offset ?? 0);

    const result = await quarantine.listJobs(req.user.uid, {
      limit,
      offset
    });

    return res.json({
      success: true,
      items: result.items.map(serializeJob),
      total: result.total,
      limit: result.limit,
      offset: result.offset,
      hasMore: result.hasMore
    });
  } catch (error) {
    return serializeError(res, error);
  }
});

/*
 * GET /api/stickers/jobs/:jobId
 * Consulta un borrador del propietario.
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
 * GET /api/stickers/jobs/:jobId/media
 * Entrega el vídeo original solamente a su propietario.
 */
router.get('/stickers/jobs/:jobId/media', async (req, res) => {
  try {
    await ensureInitialized();

    const media = await quarantine.getOriginalFile(
      req.params.jobId,
      req.user.uid
    );

    const stream = createReadStream(media.filePath);

    stream.once('error', error => {
      if (res.headersSent) {
        res.destroy(error);
        return;
      }

      serializeError(res, error);
    });

    res.status(200);
    res.set({
      'Content-Type': media.contentType,
      'Content-Length': String(media.sizeBytes),
      'Content-Disposition': `inline; filename="${req.params.jobId}.media"`,
      'Cache-Control': 'private, no-store, max-age=0',
      'X-Content-Type-Options': 'nosniff'
    });

    return stream.pipe(res);
  } catch (error) {
    return serializeError(res, error);
  }
});

/*
 * DELETE /api/stickers/jobs/:jobId
 * Elimina el archivo y conserva el registro de eliminación.
 */
router.delete('/stickers/jobs/:jobId', async (req, res) => {
  try {
    await ensureInitialized();

    const deleted = await quarantine.deleteJob(
      req.params.jobId,
      req.user.uid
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
