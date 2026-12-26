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

function sendError(res, error) {
  const status = Number.isInteger(error.statusCode) &&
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

async function execute(res, operation, successStatus = 200) {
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

function getGroupId(req) {
  return req.params.groupId;
}

function getUserId(req) {
  return req.user.uid;
}

// ============================================================
// BIBLIOTECA MUSICAL COMPARTIDA
// ============================================================

// Consultar biblioteca, reproducción y preferencia individual.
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

    return execute(res, async () => {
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

// Consultar únicamente el estado de reproducción.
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

// Ejecutar una orden autorizada sobre la reproducción del grupo.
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

// Consultar la modalidad de escucha del miembro.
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

// Guardar una modalidad sin modificar la reproducción grupal.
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

// Autorizar o retirar permiso para controlar la reproducción.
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

// Autorizar o retirar permiso para subir música.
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

// La recepción multipart se conectará con Cloudinary
// durante la integración del archivo 3/10.
// No se acepta una URL enviada directamente por el cliente.
router.post(
  '/groups/:groupId/playlist/tracks',
  async (req, res) => {
    try {
      const members = await requirePlaylistUploader(
        getUserId(req),
        getGroupId(req)
      );

      if (!members) {
        return res.status(403).json({
          success: false,
          error: 'No tienes autorización para subir música.'
        });
      }

      return res.status(501).json({
        success: false,
        error: 'La subida segura de música se habilitará al conectar el almacenamiento.'
      });
    } catch (error) {
      return sendError(res, error);
    }
  }
);

// ============================================================
// CONECTORES EXTERNOS
// ============================================================

// Consultar qué conectores están disponibles.
// No se afirma que exista una cuenta vinculada.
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

// Iniciar conexión externa.
// OAuth se implementará cuando se auditen sus APIs y permisos.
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

// ============================================================
// AUTORIZACIÓN DE SUBIDA
// ============================================================

async function requirePlaylistUploader(uid, groupId) {
  const members = await requireGroupMembership(
    uid,
    groupId
  );

  return members;
}

async function requireGroupMembership(uid, groupId) {
  const groupsStore = require('../memory/groups');

  const members = await groupsStore.listGroupMembers(
    uid,
    groupId
  );

  const member = members.find(item =>
    item.userId === uid
  );

  if (!member) {
    const error = new Error(
      'No perteneces a esta comunidad.'
    );

    error.statusCode = 403;
    throw error;
  }

  return members;
}

module.exports = router;
