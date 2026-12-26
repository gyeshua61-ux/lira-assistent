'use strict';

const express = require('express');

const { requireAuth } = require('./auth');

const playlistStore = require('../memory/playlist');

const {
  uploadPlaylistTrack,
  deletePlaylistTrack
} = require('./cloudinary-service');

const router = express.Router();

router.use(requireAuth);

const MAX_LIMIT = 200;
const MAX_TRACK_BYTES = 100 * 1024 * 1024;

const AUDIO_TYPES = new Set([
  'audio/mp4',
  'audio/m4a',
  'audio/x-m4a',
  'audio/mpeg',
  'audio/aac',
  'audio/ogg',
  'audio/webm',
  'audio/wav',
  'audio/x-wav',
  'audio/flac'
]);

function getUserId(req) {
  return req.user.uid;
}

function getBody(req) {
  if (
    !req.body ||
    typeof req.body !== 'object' ||
    Array.isArray(req.body)
  ) {
    return null;
  }

  return req.body;
}

function getContentType(req) {
  return String(
    req.headers['content-type'] || ''
  )
    .split(';')[0]
    .trim()
    .toLowerCase();
}

function parseLimit(value, defaultValue = 100, maximum = MAX_LIMIT) {
  if (value === undefined) {
    return defaultValue;
  }

  if (
    typeof value !== 'string' ||
    !/^\d+$/.test(value)
  ) {
    return null;
  }

  const limit = Number(value);

  if (
    !Number.isInteger(limit) ||
    limit < 1 ||
    limit > maximum
  ) {
    return null;
  }

  return limit;
}

function sendError(res, error) {
  const status = (
    Number.isInteger(error.statusCode) &&
    error.statusCode >= 400 &&
    error.statusCode < 600
  )
    ? error.statusCode
    : 500;

  if (status >= 500) {
    console.error('[PLAYLIST_API_ERROR]', {
      code: error.code || 'PLAYLIST_ERROR',
      message: error.message
    });
  }

  return res.status(status).json({
    success: false,
    error: status >= 500
      ? 'No se pudo completar la operación de Playlist.'
      : error.message
  });
}

async function execute(
  res,
  operation,
  successStatus = 200
) {
  try {
    const result = await operation();

    return res.status(successStatus).json({
      success: true,
      result
    });
  } catch (error) {
    return sendError(res, error);
  }
}

function createRouteError(message, statusCode) {
  const error = new Error(message);
  error.statusCode = statusCode;
  return error;
}

function validateAudioRequest(req, res) {
  const contentType = getContentType(req);

  if (!AUDIO_TYPES.has(contentType)) {
    res.status(415).json({
      success: false,
      error: 'El formato de audio no está permitido.'
    });

    return null;
  }

  if (
    !Buffer.isBuffer(req.body) ||
    req.body.length === 0
  ) {
    res.status(400).json({
      success: false,
      error: 'No se recibió un archivo de audio válido.'
    });

    return null;
  }

  if (req.body.length > MAX_TRACK_BYTES) {
    res.status(413).json({
      success: false,
      error: 'El audio no puede superar los 100 MB.'
    });

    return null;
  }

  return contentType;
}

// ============================================================
// CARPETAS COMPARTIDAS
// ============================================================

// Consultar la biblioteca musical compartida.
router.get('/playlist/folders', (req, res) => {
  const limit = parseLimit(req.query.limit);

  if (limit === null) {
    return res.status(400).json({
      success: false,
      error: 'El límite de carpetas no es válido.'
    });
  }

  return execute(res, () =>
    playlistStore.listFolders(limit)
  );
});

// Crear una carpeta musical propia.
router.post('/playlist/folders', (req, res) => {
  const body = getBody(req);

  if (!body) {
    return res.status(400).json({
      success: false,
      error: 'Los datos de la carpeta no son válidos.'
    });
  }

  return execute(
    res,
    () => playlistStore.createFolder(
      getUserId(req),
      {
        name: body.name
      }
    ),
    201
  );
});

// Consultar una carpeta compartida.
router.get(
  '/playlist/folders/:folderId',
  (req, res) =>
    execute(res, async () => {
      const folder = await playlistStore.getFolder(
        req.params.folderId
      );

      if (folder.status !== 'active') {
        throw createRouteError(
          'Esta carpeta no está disponible.',
          409
        );
      }

      return folder;
    })
);

// ============================================================
// CANCIONES DE LAS CARPETAS
// ============================================================

// Consultar las canciones de una carpeta.
router.get(
  '/playlist/folders/:folderId/tracks',
  (req, res) => {
    const limit = parseLimit(
      req.query.limit,
      200,
      500
    );

    if (limit === null) {
      return res.status(400).json({
        success: false,
        error: 'El límite de canciones no es válido.'
      });
    }

    return execute(res, () =>
      playlistStore.listTracks(
        req.params.folderId,
        limit
      )
    );
  }
);
// ============================================================
// SUBIR CANCIONES
// ============================================================

router.post(
  '/playlist/folders/:folderId/tracks',
  express.raw({
    type: [...AUDIO_TYPES],
    limit: '100mb'
  }),
  async (req, res) => {
    const contentType = validateAudioRequest(req, res);

    if (!contentType) {
      return;
    }

    let uploaded = null;

    try {
      const uid = getUserId(req);
      const folderId = req.params.folderId;

      const folder = await playlistStore.getFolder(
        folderId
      );

      if (folder.ownerUid !== uid) {
        throw createRouteError(
          'Solo el propietario puede agregar canciones.',
          403
        );
      }

      if (folder.status !== 'active') {
        throw createRouteError(
          'Esta carpeta no está disponible.',
          409
        );
      }

      uploaded = await uploadPlaylistTrack({
        buffer: req.body,
        contentType,
        uid
      });

      let track;

      try {
        track = await playlistStore.createTrack(
          uid,
          folderId,
          {
            title: req.query.title,
            artist: req.query.artist,
            album: req.query.album,
            secureUrl: uploaded.secureUrl,
            publicId: uploaded.publicId,
            bytes: uploaded.bytes,
            duration: uploaded.duration,
            format: uploaded.format
          }
        );
      } catch (error) {
        // Si Firestore rechaza el registro, se intenta
        // retirar el archivo que ya se subió a Cloudinary.
        try {
          await deletePlaylistTrack({
            uid,
            publicId: uploaded.publicId
          });
        } catch (cleanupError) {
          console.error(
            '[PLAYLIST_UPLOAD_CLEANUP_ERROR]',
            {
              message: cleanupError.message,
              folderId
            }
          );
        }

        throw error;
      }

      return res.status(201).json({
        success: true,
        result: track
      });
    } catch (error) {
      return sendError(res, error);
    }
  }
);

// ============================================================
// ELIMINAR UNA CANCIÓN
// ============================================================

router.delete(
  '/playlist/folders/:folderId/tracks/:trackId',
  async (req, res) => {
    try {
      const uid = getUserId(req);
      const folderId = req.params.folderId;
      const trackId = req.params.trackId;

      const track = await playlistStore.getTrack(
        folderId,
        trackId
      );

      if (track.ownerUid !== uid) {
        throw createRouteError(
          'Solo el propietario puede eliminar esta canción.',
          403
        );
      }

      // Primero se elimina el archivo multimedia.
      // Cloudinary acepta también el resultado "not found",
      // lo que permite repetir una eliminación interrumpida.
      await deletePlaylistTrack({
        uid,
        publicId: track.publicId
      });

      const deleted = await playlistStore.deleteTrack(
        uid,
        folderId,
        trackId
      );

      return res.json({
        success: true,
        result: {
          deleted: true,
          trackId: deleted.id,
          folderId
        }
      });
    } catch (error) {
      return sendError(res, error);
    }
  }
);

// ============================================================
// ELIMINAR UNA CARPETA COMPLETA
// ============================================================

router.delete(
  '/playlist/folders/:folderId',
  async (req, res) => {
    const uid = getUserId(req);
    const folderId = req.params.folderId;

    try {
      let folder = await playlistStore.getFolder(
        folderId
      );

      if (folder.ownerUid !== uid) {
        throw createRouteError(
          'Solo el propietario puede eliminar esta carpeta.',
          403
        );
      }

      // Una eliminación interrumpida puede reanudarse.
      if (folder.status === 'active') {
        folder = await playlistStore.beginFolderDeletion(
          uid,
          folderId
        );
      } else if (folder.status !== 'deleting') {
        throw createRouteError(
          'Esta carpeta no se puede eliminar.',
          409
        );
      }

      const tracks = await playlistStore.listTracksForOwner(
        uid,
        folderId
      );

      // Eliminación secuencial e idempotente.
      // Si una operación falla, la carpeta conserva
      // el estado "deleting" y puede reintentarse.
      for (const track of tracks) {
        await deletePlaylistTrack({
          uid,
          publicId: track.publicId
        });

        await playlistStore.deleteTrack(
          uid,
          folderId,
          track.id
        );
      }

      const result = await playlistStore.finishFolderDeletion(
        uid,
        folderId
      );

      return res.json({
        success: true,
        result
      });
    } catch (error) {
      return sendError(res, error);
    }
  }
);
// ============================================================
// INFORMACIÓN DEL PROPIETARIO
// ============================================================

// Consultar las canciones de una carpeta propia.
// Esta ruta permite administrar la biblioteca sin
// exponer identificadores privados de otras cuentas.
router.get(
  '/playlist/my-folders/:folderId/tracks',
  (req, res) =>
    execute(res, () =>
      playlistStore.listTracksForOwner(
        getUserId(req),
        req.params.folderId
      )
    )
);

// Consultar una carpeta propia.
router.get(
  '/playlist/my-folders/:folderId',
  (req, res) =>
    execute(res, async () => {
      const folder = await playlistStore.getFolder(
        req.params.folderId
      );

      if (folder.ownerUid !== getUserId(req)) {
        throw createRouteError(
          'No tienes permiso para consultar esta carpeta.',
          403
        );
      }

      return folder;
    })
);

// ============================================================
// EXPORTACIÓN
// ============================================================

module.exports = router;
