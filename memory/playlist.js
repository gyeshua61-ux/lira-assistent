'use strict';

const crypto = require('node:crypto');
const { getFirestore } = require('firebase-admin/firestore');
const { getFirebaseApp } = require('../api/auth');

const COLLECTION = 'playlistFolders';
const MAX_FOLDERS_PER_USER = 100;
const MAX_TRACKS_PER_FOLDER = 500;
const MAX_TRACK_BYTES = 100 * 1024 * 1024;
const MAX_TRACK_DURATION_SECONDS = 4 * 60 * 60;
const MAX_FOLDER_NAME = 60;
const MAX_TRACK_TITLE = 160;
const MAX_TRACK_ARTIST = 160;
const MAX_TRACK_ALBUM = 160;
const MAX_SEARCH_RESULTS = 30;
const MAX_SEARCH_QUERY = 120;

function createError(message, statusCode = 400) {
  const error = new Error(message);
  error.statusCode = statusCode;
  return error;
}

function getDb() {
  return getFirestore(getFirebaseApp());
}

function validateUid(uid) {
  if (
    typeof uid !== 'string' ||
    !/^[a-zA-Z0-9_-]{1,128}$/.test(uid)
  ) {
    throw createError('La cuenta LIRA no es válida.', 400);
  }

  return uid;
}

function validateFolderId(folderId) {
  if (
    typeof folderId !== 'string' ||
    !/^[a-f0-9-]{36}$/i.test(folderId)
  ) {
    throw createError('La carpeta solicitada no es válida.', 400);
  }

  return folderId;
}

function validateTrackId(trackId) {
  if (
    typeof trackId !== 'string' ||
    !/^[a-f0-9-]{36}$/i.test(trackId)
  ) {
    throw createError('La canción solicitada no es válida.', 400);
  }

  return trackId;
}

function cleanText(value, maxLength, field, required = false) {
  if (typeof value !== 'string') {
    if (required) {
      throw createError(`${field} no es válido.`, 400);
    }

    return '';
  }

  const result = value.trim();

  if (required && !result) {
    throw createError(`${field} es obligatorio.`, 400);
  }

  if (result.length > maxLength) {
    throw createError(`${field} supera el límite permitido.`, 400);
  }

  return result;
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

function getFolderRef(folderId) {
  return getDb()
    .collection(COLLECTION)
    .doc(validateFolderId(folderId));
}

function getTracksRef(folderId) {
  return getFolderRef(folderId).collection('tracks');
}

function serializeDocument(document) {
  return {
    id: document.id,
    ...(document.data() || {})
  };
}

async function getFolder(folderId) {
  const snapshot = await getFolderRef(folderId).get();

  if (!snapshot.exists) {
    throw createError('La carpeta no existe.', 404);
  }

  return serializeDocument(snapshot);
}

async function requireFolderOwner(uid, folderId) {
  const ownerUid = validateUid(uid);
  const folder = await getFolder(folderId);

  if (folder.ownerUid !== ownerUid) {
    throw createError(
      'Solo el propietario puede modificar esta carpeta.',
      403
    );
  }

  return folder;
}

async function createFolder(uid, input) {
  const ownerUid = validateUid(uid);

  if (!input || typeof input !== 'object' || Array.isArray(input)) {
    throw createError('Los datos de la carpeta no son válidos.', 400);
  }

  const name = cleanText(
    input.name,
    MAX_FOLDER_NAME,
    'El nombre de la carpeta',
    true
  );

  const db = getDb();
  const foldersRef = db.collection(COLLECTION);

  const existing = await foldersRef
    .where('ownerUid', '==', ownerUid)
    .limit(MAX_FOLDERS_PER_USER)
    .get();

  if (existing.size >= MAX_FOLDERS_PER_USER) {
    throw createError(
      'Has alcanzado el máximo de carpetas permitidas.',
      409
    );
  }

  const profileSnapshot = await db
    .collection('users')
    .doc(ownerUid)
    .get();

  const profile = profileSnapshot.exists
    ? profileSnapshot.data() || {}
    : {};

  const now = Date.now();
  const folderId = crypto.randomUUID();

  const folder = {
    id: folderId,
    name,
    ownerUid,
    ownerName: cleanText(
      profile.displayName || '',
      80,
      'El nombre del propietario'
    ),
    ownerLiraId: cleanText(
      profile.liraId || profile.normalizedLiraId || '',
      24,
      'El identificador del propietario'
    ),
    trackCount: 0,
    status: 'active',
    createdAtMs: now,
    updatedAtMs: now
  };

  await foldersRef.doc(folderId).create(folder);

  return folder;
}

async function listFolders(limit = 100) {
  if (
    !Number.isInteger(limit) ||
    limit < 1 ||
    limit > 200
  ) {
    throw createError('El límite de carpetas no es válido.', 400);
  }

  const snapshot = await getDb()
    .collection(COLLECTION)
    .where('status', '==', 'active')
    .orderBy('createdAtMs', 'desc')
    .limit(limit)
    .get();

  return snapshot.docs.map(serializeDocument);
}

async function listTracks(folderId, limit = 200) {
  const cleanFolderId = validateFolderId(folderId);

  if (
    !Number.isInteger(limit) ||
    limit < 1 ||
    limit > MAX_TRACKS_PER_FOLDER
  ) {
    throw createError('El límite de canciones no es válido.', 400);
  }

  const folder = await getFolder(cleanFolderId);

  if (folder.status !== 'active') {
    throw createError('Esta carpeta no está disponible.', 409);
  }

  const snapshot = await getTracksRef(cleanFolderId)
    .orderBy('createdAtMs', 'asc')
    .limit(limit)
    .get();

  return snapshot.docs.map(serializeDocument);
}

async function listTracksForOwner(uid, folderId) {
  await requireFolderOwner(uid, folderId);

  const snapshot = await getTracksRef(folderId)
    .orderBy('createdAtMs', 'asc')
    .limit(MAX_TRACKS_PER_FOLDER)
    .get();

  return snapshot.docs.map(serializeDocument);
}

async function createTrack(uid, folderId, metadata) {
  const ownerUid = validateUid(uid);
  const cleanFolderId = validateFolderId(folderId);

  if (!metadata || typeof metadata !== 'object') {
    throw createError('Los datos de la canción no son válidos.', 400);
  }

  const title = cleanText(
    metadata.title,
    MAX_TRACK_TITLE,
    'El título',
    true
  );

  const artist = cleanText(
    metadata.artist || 'Artista desconocido',
    MAX_TRACK_ARTIST,
    'El artista'
  );

  const album = cleanText(
    metadata.album || '',
    MAX_TRACK_ALBUM,
    'El álbum'
  );

  const secureUrl = metadata.secureUrl;
  const publicId = cleanText(
    metadata.publicId,
    180,
    'El identificador multimedia',
    true
  );

  if (
    typeof secureUrl !== 'string' ||
    !secureUrl.startsWith('https://')
  ) {
    throw createError('La dirección de audio no es válida.', 400);
  }

  const requiredPrefix = `lira/playlists/${ownerUid}/`;

  if (
    !publicId.startsWith(requiredPrefix) ||
    !/^[a-zA-Z0-9_/-]+$/.test(publicId) ||
    publicId.includes('..')
  ) {
    throw createError(
      'El archivo no pertenece a esta biblioteca.',
      403
    );
  }

  const bytes = Number(metadata.bytes);
  const duration = Number(metadata.duration);

  if (
    !Number.isSafeInteger(bytes) ||
    bytes < 1 ||
    bytes > MAX_TRACK_BYTES
  ) {
    throw createError('El tamaño del audio no está permitido.', 400);
  }

  if (
    !Number.isFinite(duration) ||
    duration <= 0 ||
    duration > MAX_TRACK_DURATION_SECONDS
  ) {
    throw createError('La duración del audio no es válida.', 400);
  }

  const db = getDb();
  const folderRef = getFolderRef(cleanFolderId);
  const trackId = crypto.randomUUID();
  const trackRef = getTracksRef(cleanFolderId).doc(trackId);
  const now = Date.now();

  const track = {
    id: trackId,
    folderId: cleanFolderId,
    title,
    artist,
    album,
    searchTitle: normalizeSearchText(title),
    searchArtist: normalizeSearchText(artist),
    searchAlbum: normalizeSearchText(album),
    secureUrl,
    publicId,
    resourceType: 'video',
    format: cleanText(metadata.format || '', 20, 'El formato'),
    bytes,
    duration,
    ownerUid,
    createdAtMs: now
  };

  await db.runTransaction(async transaction => {
    const folderSnapshot = await transaction.get(folderRef);

    if (!folderSnapshot.exists) {
      throw createError('La carpeta no existe.', 404);
    }

    const folder = folderSnapshot.data() || {};

    if (folder.ownerUid !== ownerUid) {
      throw createError(
        'Solo el propietario puede agregar canciones.',
        403
      );
    }

    if (folder.status !== 'active') {
      throw createError('La carpeta no está disponible.', 409);
    }

    if ((Number(folder.trackCount) || 0) >= MAX_TRACKS_PER_FOLDER) {
      throw createError(
        'Esta carpeta alcanzó el máximo de canciones.',
        409
      );
    }

    transaction.create(trackRef, track);
    transaction.update(folderRef, {
      trackCount: (Number(folder.trackCount) || 0) + 1,
      updatedAtMs: now
    });
  });

  return track;
}

async function getTrack(folderId, trackId) {
  const snapshot = await getTracksRef(folderId)
    .doc(validateTrackId(trackId))
    .get();

  if (!snapshot.exists) {
    throw createError('La canción no existe.', 404);
  }

  return serializeDocument(snapshot);
}

async function searchTracks(query, options = {}) {
  const normalizedQuery = normalizeSearchText(query);

  if (!normalizedQuery) return [];

  if (normalizedQuery.length > MAX_SEARCH_QUERY) {
    throw createError('La búsqueda musical es demasiado larga.', 400);
  }

  const terms = getSearchTerms(normalizedQuery);

  if (!terms.length) return [];

  const limit = Number.isInteger(options.limit)
    ? Math.max(1, Math.min(options.limit, MAX_SEARCH_RESULTS))
    : MAX_SEARCH_RESULTS;

  const folders = await listFolders(200);
  const results = [];
  const seen = new Set();

  for (const folder of folders) {
    if (results.length >= limit) break;

    const tracks = await listTracks(
      folder.id,
      MAX_TRACKS_PER_FOLDER
    );

    for (const track of tracks) {
      const title = normalizeSearchText(
        track.searchTitle || track.title
      );
      const artist = normalizeSearchText(
        track.searchArtist || track.artist
      );
      const album = normalizeSearchText(
        track.searchAlbum || track.album
      );
      const folderName = normalizeSearchText(folder.name);

      const fields = [
        title,
        artist,
        album,
        folderName
      ].filter(Boolean);

      const combined = fields.join(' ');
      const matchedTerms = terms.filter(term =>
        combined.includes(term)
      );

      const exactMatch = combined.includes(normalizedQuery);
      const allTermsMatch = matchedTerms.length === terms.length;

      if (!exactMatch && !allTermsMatch) continue;

      const key = `${folder.id}:${track.id}`;
      if (seen.has(key)) continue;
      seen.add(key);

      const score =
        (title === normalizedQuery ? 100 : 0) +
        (title.includes(normalizedQuery) ? 60 : 0) +
        (artist.includes(normalizedQuery) ? 45 : 0) +
        (album.includes(normalizedQuery) ? 25 : 0) +
        (folderName.includes(normalizedQuery) ? 15 : 0) +
        matchedTerms.length * 5;

      results.push({
        ...track,
        folderId: folder.id,
        folderName: folder.name,
        score
      });
    }
  }

  return results
    .sort((a, b) =>
      b.score - a.score ||
      String(a.title).localeCompare(String(b.title))
    )
    .slice(0, limit);
}

async function deleteTrack(uid, folderId, trackId) {
  const ownerUid = validateUid(uid);
  const cleanFolderId = validateFolderId(folderId);
  const cleanTrackId = validateTrackId(trackId);

  const folderRef = getFolderRef(cleanFolderId);
  const trackRef = getTracksRef(cleanFolderId).doc(cleanTrackId);

  return getDb().runTransaction(async transaction => {
    const [folderSnapshot, trackSnapshot] = await Promise.all([
      transaction.get(folderRef),
      transaction.get(trackRef)
    ]);

    if (!folderSnapshot.exists || !trackSnapshot.exists) {
      throw createError('La carpeta o canción no existe.', 404);
    }

    const folder = folderSnapshot.data() || {};
    const track = trackSnapshot.data() || {};

    if (
      folder.ownerUid !== ownerUid ||
      track.ownerUid !== ownerUid
    ) {
      throw createError(
        'Solo el propietario puede eliminar esta canción.',
        403
      );
    }

    transaction.delete(trackRef);
    transaction.update(folderRef, {
      trackCount: Math.max(
        0,
        (Number(folder.trackCount) || 0) - 1
      ),
      updatedAtMs: Date.now()
    });

    return serializeDocument(trackSnapshot);
  });
}

async function beginFolderDeletion(uid, folderId) {
  const ownerUid = validateUid(uid);
  const folderRef = getFolderRef(folderId);

  return getDb().runTransaction(async transaction => {
    const snapshot = await transaction.get(folderRef);

    if (!snapshot.exists) {
      throw createError('La carpeta no existe.', 404);
    }

    const folder = snapshot.data() || {};

    if (folder.ownerUid !== ownerUid) {
      throw createError(
        'Solo el propietario puede eliminar esta carpeta.',
        403
      );
    }

    if (folder.status !== 'active') {
      throw createError('La carpeta ya está siendo eliminada.', 409);
    }

    transaction.update(folderRef, {
      status: 'deleting',
      updatedAtMs: Date.now()
    });

    return serializeDocument(snapshot);
  });
}

async function cancelFolderDeletion(uid, folderId) {
  const ownerUid = validateUid(uid);
  const folderRef = getFolderRef(folderId);

  await getDb().runTransaction(async transaction => {
    const snapshot = await transaction.get(folderRef);

    if (
      !snapshot.exists ||
      snapshot.data()?.ownerUid !== ownerUid
    ) {
      throw createError('No se pudo restaurar la carpeta.', 404);
    }

    transaction.update(folderRef, {
      status: 'active',
      updatedAtMs: Date.now()
    });
  });
}

async function finishFolderDeletion(uid, folderId) {
  const ownerUid = validateUid(uid);
  const cleanFolderId = validateFolderId(folderId);
  const folderRef = getFolderRef(cleanFolderId);

  const folder = await getFolder(cleanFolderId);

  if (
    folder.ownerUid !== ownerUid ||
    folder.status !== 'deleting'
  ) {
    throw createError('No se puede completar esta eliminación.', 403);
  }

  const db = getDb();
  const tracksRef = getTracksRef(cleanFolderId);
  let deletedTracks = 0;

  while (true) {
    const snapshot = await tracksRef
      .limit(400)
      .get();

    if (snapshot.empty) break;

    const batch = db.batch();

    snapshot.docs.forEach(document => {
      batch.delete(document.ref);
    });

    await batch.commit();
    deletedTracks += snapshot.size;
  }

  await folderRef.delete();

  return {
    success: true,
    folderId: cleanFolderId,
    deletedTracks
  };
}

module.exports = {
  createFolder,
  listFolders,
  getFolder,
  listTracks,
  listTracksForOwner,
  createTrack,
  getTrack,
  searchTracks,
  normalizeSearchText,
  getSearchTerms,
  deleteTrack,
  beginFolderDeletion,
  cancelFolderDeletion,
  finishFolderDeletion
};
