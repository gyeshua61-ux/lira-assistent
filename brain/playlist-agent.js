'use strict';

const playlistStore = require('../memory/playlist');

const MAX_RESULTS = 30;
const MAX_QUERY_LENGTH = 120;
const MAX_FOLDER_ID_LENGTH = 128;
const MAX_FOLDER_NAME_LENGTH = 60;

const PLAYLIST_TOOL_DEFINITIONS = Object.freeze([
  {
    type: 'function',
    function: {
      name: 'listPlaylistFolders',
      description: 'Explora las carpetas musicales disponibles. Puede consultar la biblioteca pública o la biblioteca de un grupo.',
      parameters: {
        type: 'object',
        properties: {
          scope: {
            type: 'string',
            enum: ['public', 'group']
          },
          limit: {
            type: 'integer',
            minimum: 1,
            maximum: MAX_RESULTS
          }
        },
        required: ['scope'],
        additionalProperties: false
      }
    }
  },
  {
    type: 'function',
    function: {
      name: 'createPlaylistFolder',
      description: 'Crea una carpeta musical en la biblioteca pública del usuario autenticado. No crea carpetas dentro de bibliotecas de grupos.',
      parameters: {
        type: 'object',
        properties: {
          name: {
            type: 'string',
            description: 'Nombre de la carpeta musical.'
          }
        },
        required: ['name'],
        additionalProperties: false
      }
    }
  },
  {
    type: 'function',
    function: {
      name: 'searchPlaylistTracks',
      description: 'Busca canciones por título, artista, álbum o palabras relacionadas dentro de la biblioteca correspondiente.',
      parameters: {
        type: 'object',
        properties: {
          scope: {
            type: 'string',
            enum: ['public', 'group']
          },
          query: {
            type: 'string',
            description: 'Descripción, título, artista o palabras relacionadas con la música que se busca.'
          },
          folderId: {
            type: 'string',
            description: 'Identificador opcional de una carpeta.'
          },
          limit: {
            type: 'integer',
            minimum: 1,
            maximum: MAX_RESULTS
          }
        },
        required: ['scope', 'query'],
        additionalProperties: false
      }
    }
  },
  {
    type: 'function',
    function: {
      name: 'listPlaylistTracks',
      description: 'Consulta las canciones de una carpeta musical concreta.',
      parameters: {
        type: 'object',
        properties: {
          scope: {
            type: 'string',
            enum: ['public', 'group']
          },
          folderId: {
            type: 'string'
          },
          limit: {
            type: 'integer',
            minimum: 1,
            maximum: MAX_RESULTS
          }
        },
        required: ['scope', 'folderId'],
        additionalProperties: false
      }
    }
  }
]);

function createError(message, statusCode = 400) {
  const error = new Error(message);
  error.statusCode = statusCode;
  return error;
}

function validateObject(value) {
  if (
    !value ||
    typeof value !== 'object' ||
    Array.isArray(value)
  ) {
    throw createError('Los argumentos de Playlist no son válidos.');
  }
}

function validateFields(args, allowedFields) {
  validateObject(args);

  for (const key of Object.keys(args)) {
    if (!allowedFields.includes(key)) {
      throw createError(
        `El argumento ${key} no está permitido.`
      );
    }
  }
}

function validateText(value, field, maxLength) {
  if (
    typeof value !== 'string' ||
    !value.trim() ||
    value.trim().length > maxLength
  ) {
    throw createError(
      `El campo ${field} no es válido.`
    );
  }

  return value.trim();
}

function validateOptionalText(value, field, maxLength) {
  if (
    value === undefined ||
    value === null ||
    value === ''
  ) {
    return undefined;
  }

  return validateText(value, field, maxLength);
}

function validateLimit(value, defaultValue = 20) {
  if (value === undefined) {
    return defaultValue;
  }

  if (
    !Number.isInteger(value) ||
    value < 1 ||
    value > MAX_RESULTS
  ) {
    throw createError(
      'El límite de resultados no es válido.'
    );
  }

  return value;
}

function validateScope(value) {
  if (!['public', 'group'].includes(value)) {
    throw createError(
      'La biblioteca musical solicitada no es válida.'
    );
  }

  return value;
}

function requireUserId(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.length > 128
  ) {
    throw createError(
      'Se necesita una cuenta autenticada para acceder a Playlist.',
      401
    );
  }

  return userId.trim();
}

function sanitizeFolder(folder) {
  return {
    id: folder.id,
    name: folder.name,
    ownerName: folder.ownerName || '',
    ownerLiraId: folder.ownerLiraId || '',
    trackCount: Number(folder.trackCount) || 0,
    createdAtMs: folder.createdAtMs || null,
    updatedAtMs: folder.updatedAtMs || null
  };
}

function sanitizeTrack(track) {
  return {
    id: track.id,
    trackId: track.trackId || track.id,
    folderId: track.folderId,
    folderName: track.folderName || '',
    title: track.title || '',
    artist: track.artist || '',
    album: track.album || '',
    duration: Number(track.duration) || 0,
    format: track.format || '',
    score: Number(track.score) || 0
  };
}

function requireGroupAdapter(groupContext, method) {
  if (
    !groupContext ||
    typeof groupContext[method] !== 'function'
  ) {
    throw createError(
      'La operación solicitada no está disponible en el contexto de este grupo.',
      403
    );
  }

  return groupContext[method];
}

async function listPlaylistFolders(args, context) {
  validateFields(args, ['scope', 'limit']);

  const scope = validateScope(args.scope);
  const limit = validateLimit(args.limit);

  let folders;

  if (scope === 'public') {
    folders = await playlistStore.listFolders(limit);
  } else {
    const listGroupFolders = requireGroupAdapter(
      context.groupContext,
      'listPlaylistFolders'
    );

    folders = await listGroupFolders({ limit });
  }

  if (!Array.isArray(folders)) {
    throw createError(
      'La biblioteca no devolvió una lista válida.'
    );
  }

  return {
    success: true,
    scope,
    count: folders.length,
    folders: folders
      .slice(0, limit)
      .map(sanitizeFolder)
  };
}

async function createPlaylistFolder(args, context) {
  validateFields(args, ['name']);

  const userId = requireUserId(context.userId);
  const name = validateText(
    args.name,
    'name',
    MAX_FOLDER_NAME_LENGTH
  );

  const folder = await playlistStore.createFolder(
    userId,
    { name }
  );

  if (!folder || !folder.id) {
    throw createError(
      'No se pudo confirmar la creación de la carpeta.'
    );
  }

  return {
    success: true,
    created: true,
    folder: sanitizeFolder(folder)
  };
}

async function searchPlaylistTracks(args, context) {
  validateFields(args, [
    'scope',
    'query',
    'folderId',
    'limit'
  ]);

  const scope = validateScope(args.scope);
  const query = validateText(
    args.query,
    'query',
    MAX_QUERY_LENGTH
  );
  const folderId = validateOptionalText(
    args.folderId,
    'folderId',
    MAX_FOLDER_ID_LENGTH
  );
  const limit = validateLimit(args.limit);

  let results;

  if (scope === 'public') {
    results = await playlistStore.searchTracks(
      query,
      { limit }
    );

    if (folderId) {
      results = results.filter(
        track => track.folderId === folderId
      );
    }
  } else {
    const searchGroupTracks = requireGroupAdapter(
      context.groupContext,
      'searchPlaylistTracks'
    );

    results = await searchGroupTracks({
      query,
      folderId,
      limit
    });
  }

  if (!Array.isArray(results)) {
    throw createError(
      'La búsqueda musical no devolvió resultados válidos.'
    );
  }

  const tracks = results
    .slice(0, limit)
    .map(sanitizeTrack);

  return {
    success: true,
    scope,
    query,
    count: tracks.length,
    results: tracks
  };
}

async function listPlaylistTracks(args, context) {
  validateFields(args, [
    'scope',
    'folderId',
    'limit'
  ]);

  const scope = validateScope(args.scope);
  const folderId = validateText(
    args.folderId,
    'folderId',
    MAX_FOLDER_ID_LENGTH
  );
  const limit = validateLimit(args.limit);

  let tracks;

  if (scope === 'public') {
    tracks = await playlistStore.listTracks(
      folderId,
      limit
    );
  } else {
    const listGroupTracks = requireGroupAdapter(
      context.groupContext,
      'listPlaylistTracks'
    );

    tracks = await listGroupTracks({
      folderId,
      limit
    });
  }

  if (!Array.isArray(tracks)) {
    throw createError(
      'La carpeta no devolvió una lista válida de canciones.'
    );
  }

  const results = tracks
    .slice(0, limit)
    .map(sanitizeTrack);

  return {
    success: true,
    scope,
    folderId,
    count: results.length,
    tracks: results
  };
}

async function executePlaylistTool(name, args, context = {}) {
  switch (name) {
    case 'listPlaylistFolders':
      return listPlaylistFolders(args, context);

    case 'createPlaylistFolder':
      return createPlaylistFolder(args, context);

    case 'searchPlaylistTracks':
      return searchPlaylistTracks(args, context);

    case 'listPlaylistTracks':
      return listPlaylistTracks(args, context);

    default:
      throw createError(
        'La herramienta de Playlist solicitada no existe.',
        404
      );
  }
}

function getPlaylistToolDefinitions() {
  return [...PLAYLIST_TOOL_DEFINITIONS];
}

module.exports = {
  getPlaylistToolDefinitions,
  executePlaylistTool
};
