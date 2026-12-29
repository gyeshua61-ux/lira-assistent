'use strict';

const playlistStore = require('../memory/playlist');

const MAX_RESULTS = 30;
const MAX_QUERY_LENGTH = 120;
const MAX_FOLDER_ID_LENGTH = 128;
const MAX_FOLDER_NAME_LENGTH = 60;
const MAX_LIBRARY_FOLDERS = 200;
const MAX_TRACKS_PER_FOLDER = 500;

const PLAYLIST_TOOL_DEFINITIONS = Object.freeze([
  {
    type: 'function',
    function: {
      name: 'listPlaylistFolders',
      description: 'Explora las carpetas activas de la biblioteca musical pública de LIRA. Devuelve los resultados reales y avisa si la consulta puede estar limitada.',
      parameters: {
        type: 'object',
        properties: {
          limit: {
            type: 'integer',
            minimum: 1,
            maximum: MAX_RESULTS
          }
        },
        additionalProperties: false
      }
    }
  },
  {
    type: 'function',
    function: {
      name: 'createPlaylistFolder',
      description: 'Crea una carpeta musical en la biblioteca pública del usuario autenticado. La operación exige una cuenta válida.',
      parameters: {
        type: 'object',
        properties: {
          name: {
            type: 'string',
            description: 'Nombre de la nueva carpeta musical.'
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
      description: 'Busca canciones reales por título, artista, álbum o nombre de carpeta. Puede limitar la búsqueda a una carpeta concreta. Nunca debe afirmar que una canción no existe si la cobertura fue parcial.',
      parameters: {
        type: 'object',
        properties: {
          query: {
            type: 'string',
            description: 'Título, artista, álbum o palabras relacionadas con la canción.'
          },
          folderId: {
            type: 'string',
            description: 'Identificador opcional de la carpeta donde buscar.'
          },
          limit: {
            type: 'integer',
            minimum: 1,
            maximum: MAX_RESULTS
          }
        },
        required: ['query'],
        additionalProperties: false
      }
    }
  },
  {
    type: 'function',
    function: {
      name: 'listPlaylistTracks',
      description: 'Consulta las canciones almacenadas en una carpeta pública concreta. Devuelve datos reales y señala si el resultado está limitado.',
      parameters: {
        type: 'object',
        properties: {
          folderId: {
            type: 'string',
            description: 'Identificador de la carpeta musical.'
          },
          limit: {
            type: 'integer',
            minimum: 1,
            maximum: MAX_RESULTS
          }
        },
        required: ['folderId'],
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
    throw createError(
      'Los argumentos de Playlist no son válidos.'
    );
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

function normalizeSearchText(value) {
  return String(value || '')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .toLocaleLowerCase()
    .replace(/[^a-z0-9]+/g, ' ')
    .trim();
}

function getSearchTerms(value) {
  return normalizeSearchText(value)
    .split(/\s+/)
    .filter(term => term.length > 1);
}

function scoreTrack(track, query) {
  const normalizedQuery = normalizeSearchText(query);

  const title = normalizeSearchText(track.title);
  const artist = normalizeSearchText(track.artist);
  const album = normalizeSearchText(track.album);
  const folderName = normalizeSearchText(track.folderName);

  const fields = [
    title,
    artist,
    album,
    folderName
  ].filter(Boolean);

  const combined = fields.join(' ');
  const terms = getSearchTerms(normalizedQuery);

  const matchedTerms = terms.filter(term =>
    combined.includes(term)
  );

  const exactMatch = combined.includes(normalizedQuery);
  const allTermsMatch =
    terms.length > 0 &&
    matchedTerms.length === terms.length;

  if (!exactMatch && !allTermsMatch) {
    return 0;
  }

  return (
    (title === normalizedQuery ? 100 : 0) +
    (title.includes(normalizedQuery) ? 60 : 0) +
    (artist.includes(normalizedQuery) ? 45 : 0) +
    (album.includes(normalizedQuery) ? 25 : 0) +
    (folderName.includes(normalizedQuery) ? 15 : 0) +
    matchedTerms.length * 5
  );
}

async function listPlaylistFolders(args, context) {
  validateFields(args, ['limit']);

  const limit = validateLimit(args.limit);

  const folders = await playlistStore.listFolders(
    limit + 1
  );

  if (!Array.isArray(folders)) {
    throw createError(
      'La biblioteca no devolvió una lista válida.'
    );
  }

  const hasMore = folders.length > limit;
  const results = folders
    .slice(0, limit)
    .map(sanitizeFolder);

  return {
    success: true,
    scope: 'public',
    count: results.length,
    hasMore,
    coverage: hasMore
      ? 'limited'
      : 'complete_within_returned_query',
    folders: results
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
    'query',
    'folderId',
    'limit'
  ]);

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

  let matches = [];
  let coverage;

  if (folderId) {
    const folder = await playlistStore.getFolder(
      folderId
    );

    if (folder.status !== 'active') {
      throw createError(
        'La carpeta no está disponible.',
        409
      );
    }

    const tracks = await playlistStore.listTracks(
      folderId,
      MAX_TRACKS_PER_FOLDER
    );

    if (!Array.isArray(tracks)) {
      throw createError(
        'No se pudo comprobar el contenido de la carpeta.'
      );
    }

    matches = tracks
      .map(track => ({
        ...track,
        folderId,
        folderName: folder.name,
        score: scoreTrack(
          {
            ...track,
            folderName: folder.name
          },
          query
        )
      }))
      .filter(track => track.score > 0)
      .sort((a, b) =>
        b.score - a.score ||
        String(a.title).localeCompare(String(b.title))
      );

    coverage = {
      complete: tracks.length < MAX_TRACKS_PER_FOLDER,
      tracksScanned: tracks.length,
      maximumTracksPerFolder: MAX_TRACKS_PER_FOLDER
    };
  } else {
    matches = await playlistStore.searchTracks(
      query,
      { limit: MAX_RESULTS }
    );

    if (!Array.isArray(matches)) {
      throw createError(
        'La búsqueda musical no devolvió resultados válidos.'
      );
    }

    coverage = {
      complete: false,
      reason: 'La búsqueda interna tiene límites de exploración y no confirma la ausencia global de coincidencias.'
    };
  }

  const results = matches
    .slice(0, limit)
    .map(sanitizeTrack);

  return {
    success: true,
    scope: 'public',
    query,
    folderId: folderId || null,
    count: results.length,
    hasMore: matches.length > limit,
    noMatchConfirmed: false,
    coverage,
    searchStatus: results.length > 0
      ? 'matches_found'
      : 'no_match_in_checked_results',
    results
  };
}

async function listPlaylistTracks(args, context) {
  validateFields(args, [
    'folderId',
    'limit'
  ]);

  const folderId = validateText(
    args.folderId,
    'folderId',
    MAX_FOLDER_ID_LENGTH
  );

  const limit = validateLimit(args.limit);

  const folder = await playlistStore.getFolder(
    folderId
  );

  if (folder.status !== 'active') {
    throw createError(
      'Esta carpeta no está disponible.',
      409
    );
  }

  const tracks = await playlistStore.listTracks(
    folderId,
    limit + 1
  );

  if (!Array.isArray(tracks)) {
    throw createError(
      'La carpeta no devolvió una lista válida de canciones.'
    );
  }

  const hasMore = tracks.length > limit;
  const results = tracks
    .slice(0, limit)
    .map(track => ({
      ...sanitizeTrack(track),
      folderName: folder.name
    }));

  return {
    success: true,
    scope: 'public',
    folderId,
    folderName: folder.name,
    count: results.length,
    hasMore,
    coverage: hasMore
      ? 'limited'
      : 'complete_within_returned_query',
    tracks: results
  };
}

async function executePlaylistTool(
  name,
  args,
  context = {}
) {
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
