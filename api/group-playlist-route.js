'use strict';

const express = require('express');
const { requireAuth } = require('./auth');
const playlistStore = require('../memory/group-playlist');

const router = express.Router();

router.use(requireAuth);

const MAX_LIMIT = 200;

const PLAYBACK_ACTIONS = new Set([
  'play',
  'pause',
  'resume',
  'seek',
  'next',
  'stop',
  'enqueue'
]);

const CONNECTED_PROVIDERS = new Set([
  'spotify',
  'youtube'
]);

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

function getUserId(req) {
  return req.user.uid;
}

function getGroupId(req) {
  return req.params.groupId;
}

function sendError(res, error) {
  const status =
    Number.isInteger(error.statusCode) &&
    error.statusCode >= 400 &&
    error.statusCode < 600
      ? error.statusCode
      : 500;

  if (status >= 500) {
    console.error('[GROUP_PLAYLIST_API_ERROR]', {
      code: error.code || 'PLAYLIST_ERROR',
      message: error.message
    });

    return res.status(status).json({
      success: false,
      error: status === 503
        ? 'El servicio de Playlist no está disponible.'
        : 'No se pudo completar la operación musical.'
    });
  }

  return res.status(status).json({
    success: false,
    error: error.message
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

// Respuesta directa para la interfaz de biblioteca,
// que consume tracks en el nivel principal.
async function executeLibrary(res, operation) {
  try {
    const result = await operation();
    return res.status(200).json(result);
  } catch (error) {
    return sendError(res, error);
  }
}

function parseLimit(value) {
  if (value === undefined) {
    return 100;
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
    limit > MAX_LIMIT
  ) {
    return null;
  }

  return limit;
}

// ============================================================
// BIBLIOTECA MUSICAL COMPARTIDA
// ============================================================

router.get(
  '/groups/:groupId/playlist/library',
  (req, res) => {
    const limit = parseLimit(req.query.limit);

    if (limit === null) {
      return res.status(400).json({
        success: false,
        error: 'El límite de canciones no es válido.'
      });
    }

    return executeLibrary(res, async () => {
      const uid = getUserId(req);
      const groupId = getGroupId(req);

      const [
        tracks,
        playback,
        preference
      ] = await Promise.all([
        playlistStore.listTracks(
          uid,
          groupId,
          limit
        ),
        playlistStore.getPlaybackState(
          uid,
          groupId
        ),
        playlistStore.getListeningPreference(
          uid,
          groupId
        )
      ]);

      return {
        groupId,
        tracks: tracks.map(track => ({
          id: track.id,
          name: track.title,
          title: track.title,
          artist: track.artist,
          album: track.album,
          duration: track.duration,
          format: track.format,
          bytes: track.bytes,
          source: 'library',
          url: track.secureUrl
        })),
        playback,
        preference
      };
    });
  }
);

// Consultar estado de reproducción.
router.get(
  '/groups/:groupId/playlist/playback',
  (req, res) =>
    execute(res, () =>
      playlistStore.getPlaybackState(
        getUserId(req),
        getGroupId(req)
      )
    )
);

// ============================================================
// CONTROL DE REPRODUCCIÓN COMPARTIDA
// ============================================================

router.post(
  '/groups/:groupId/playlist/control',
  (req, res) => {
    const body = getBody(req);

    if (
      !body ||
      typeof body.action !== 'string' ||
      !PLAYBACK_ACTIONS.has(body.action)
    ) {
      return res.status(400).json({
        success: false,
        error: 'La orden de reproducción no es válida.'
      });
    }

    const payload = {};

    if (body.trackId !== undefined) {
      payload.trackId = body.trackId;
    }

    if (body.positionMs !== undefined) {
      payload.positionMs = body.positionMs;
    }

    return execute(res, () =>
      playlistStore.updatePlayback(
        getUserId(req),
        getGroupId(req),
        body.action,
        payload
      )
    );
  }
);

// ============================================================
// PREFERENCIAS INDIVIDUALES DE ESCUCHA
// ============================================================

router.get(
  '/groups/:groupId/playlist/preference',
  (req, res) =>
    execute(res, () =>
      playlistStore.getListeningPreference(
        getUserId(req),
        getGroupId(req)
      )
    )
);

router.put(
  '/groups/:groupId/playlist/preference',
  (req, res) => {
    const body = getBody(req);

    if (
      !body ||
      typeof body.preference !== 'string'
    ) {
      return res.status(400).json({
        success: false,
        error: 'La preferencia de escucha no es válida.'
      });
    }

    return execute(res, () =>
      playlistStore.setListeningPreference(
        getUserId(req),
        getGroupId(req),
        body.preference
      )
    );
  }
);

// ============================================================
// PERMISOS MUSICALES DEL GRUPO
// ============================================================

router.patch(
  '/groups/:groupId/playlist/permissions/controller/:userId',
  (req, res) => {
    const body = getBody(req);

    if (
      !body ||
      typeof body.enabled !== 'boolean'
    ) {
      return res.status(400).json({
        success: false,
        error: 'El estado del permiso debe ser booleano.'
      });
    }

    return execute(res, () =>
      playlistStore.setControllerAuthorization(
        getUserId(req),
        getGroupId(req),
        req.params.userId,
        body.enabled
      )
    );
  }
);

router.patch(
  '/groups/:groupId/playlist/permissions/uploader/:userId',
  (req, res) => {
    const body = getBody(req);

    if (
      !body ||
      typeof body.enabled !== 'boolean'
    ) {
      return res.status(400).json({
        success: false,
        error: 'El estado del permiso debe ser booleano.'
      });
    }

    return execute(res, () =>
      playlistStore.setUploaderAuthorization(
        getUserId(req),
        getGroupId(req),
        req.params.userId,
        body.enabled
      )
    );
  }
);

// ============================================================
// ELIMINACIÓN DE CANCIONES
// ============================================================

router.delete(
  '/groups/:groupId/playlist/tracks/:trackId',
  (req, res) =>
    execute(res, () =>
      playlistStore.deleteTrack(
        getUserId(req),
        getGroupId(req),
        req.params.trackId
      )
    )
);

// ============================================================
// SUBIDA DE ARCHIVOS MUSICALES
// ============================================================

// La subida multipart se habilitará al integrar el
// almacenamiento seguro en el archivo 3/10.
//
// Por ahora se verifica la membresía y se rechaza
// la operación. No se acepta una URL del cliente.
router.post(
  '/groups/:groupId/playlist/tracks',
  async (req, res) => {
    try {
      await playlistStore.getPlaybackState(
        getUserId(req),
        getGroupId(req)
      );

      return res.status(501).json({
        success: false,
        error: 'La subida segura de música todavía no está habilitada.'
      });
    } catch (error) {
      return sendError(res, error);
    }
  }
);

// ============================================================
// CONECTORES EXTERNOS
// ============================================================

router.get(
  '/groups/:groupId/playlist/connectors',
  (req, res) =>
    execute(res, async () => {
      await playlistStore.getPlaybackState(
        getUserId(req),
        getGroupId(req)
      );

      return [
        {
          provider: 'spotify',
          available: false,
          connected: false,
          status: 'not_configured'
        },
        {
          provider: 'youtube',
          available: false,
          connected: false,
          status: 'not_configured'
        },
        {
          provider: 'library',
          available: false,
          connected: false,
          status: 'storage_pending'
        }
      ];
    })
);

router.post(
  '/groups/:groupId/playlist/connectors/:provider/start',
  async (req, res) => {
    try {
      await playlistStore.getPlaybackState(
        getUserId(req),
        getGroupId(req)
      );

      const provider = req.params.provider;

      if (!CONNECTED_PROVIDERS.has(provider)) {
        return res.status(400).json({
          success: false,
          error: 'El conector solicitado no está admitido.'
        });
      }

      return res.status(501).json({
        success: false,
        error: 'La conexión externa todavía no está configurada.'
      });
    } catch (error) {
      return sendError(res, error);
    }
  }
);

module.exports = router;
