'use strict';

const { randomUUID } = require('node:crypto');
const { getFirestore } = require('firebase-admin/firestore');
const { getFirebaseApp } = require('../api/auth');
const groupsStore = require('./groups');

const COLLECTION = 'groupPlaylists';
const MAX_QUEUE_SIZE = 200;
const MAX_HISTORY_SIZE = 50;
const MAX_TRACK_ID_LENGTH = 80;
const MAX_FOLDER_NAME_LENGTH = 80;
const MAX_TRACK_TITLE_LENGTH = 200;
const MAX_TRACK_ARTIST_LENGTH = 160;
const MAX_TRACK_ALBUM_LENGTH = 160;
const MAX_TRACK_BYTES = 100 * 1024 * 1024;
const MAX_TRACK_DURATION_SECONDS = 4 * 60 * 60;

const LISTENING_PREFERENCES = Object.freeze([
  'IN_GROUP',
  'GENERAL',
  'MUTED'
]);

const PLAYBACK_STATUSES = Object.freeze([
  'stopped',
  'playing',
  'paused'
]);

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
    !uid.trim() ||
    uid.trim().length > 128
  ) {
    throw createError('La cuenta LIRA no es válida.');
  }

  return uid.trim();
}

function validateGroupId(groupId) {
  if (
    typeof groupId !== 'string' ||
    !/^[a-f0-9-]{36}$/i.test(groupId)
  ) {
    throw createError('La comunidad solicitada no es válida.');
  }

  return groupId;
}

function validateFolderId(folderId) {
  if (
    typeof folderId !== 'string' ||
    !/^[a-f0-9-]{36}$/i.test(folderId)
  ) {
    throw createError('La carpeta solicitada no es válida.');
  }

  return folderId;
}

function validateTrackId(trackId) {
  if (
    typeof trackId !== 'string' ||
    !/^[a-f0-9-]{36}$/i.test(trackId)
  ) {
    throw createError('La canción solicitada no es válida.');
  }

  return trackId;
}

function validateText(value, field, maxLength) {
  if (
    typeof value !== 'string' ||
    !value.trim() ||
    value.trim().length > maxLength
  ) {
    throw createError(`El campo ${field} no es válido.`);
  }

  return value.trim();
}

function createTrackKey(folderId, trackId) {
  return `${validateFolderId(folderId)}:${validateTrackId(trackId)}`;
}

function parseTrackKey(value) {
  if (
    typeof value !== 'string' ||
    value.length > MAX_TRACK_ID_LENGTH
  ) {
    throw createError('La referencia musical no es válida.');
  }

  const parts = value.split(':');

  if (parts.length !== 2) {
    throw createError('La referencia musical no es válida.');
  }

  return {
    folderId: validateFolderId(parts[0]),
    trackId: validateTrackId(parts[1])
  };
}

function getRootRef(groupId) {
  return getDb()
    .collection(COLLECTION)
    .doc(validateGroupId(groupId));
}

function getFoldersRef(groupId) {
  return getRootRef(groupId).collection('folders');
}

function getFolderRef(groupId, folderId) {
  return getFoldersRef(groupId).doc(
    validateFolderId(folderId)
  );
}

function getTracksRef(groupId, folderId) {
  return getFolderRef(groupId, folderId).collection('tracks');
}

function getTrackRef(groupId, folderId, trackId) {
  return getTracksRef(groupId, folderId).doc(
    validateTrackId(trackId)
  );
}

function getPreferencesRef(groupId) {
  return getRootRef(groupId).collection('preferences');
}

function defaultPlaybackState() {
  return {
    currentTrackId: null,
    status: 'stopped',
    positionMs: 0,
    startedAtMs: null,
    queue: [],
    previousQueue: [],
    revision: 0,
    updatedAtMs: Date.now(),
    updatedBy: null
  };
}

function calculatePosition(state, now = Date.now()) {
  const position = Math.max(
    0,
    Number(state.positionMs) || 0
  );

  if (
    state.status !== 'playing' ||
    !Number.isFinite(Number(state.startedAtMs))
  ) {
    return Math.floor(position);
  }

  return Math.floor(
    position + Math.max(
      0,
      now - Number(state.startedAtMs)
    )
  );
}

function normalizeTrackKey(value) {
  try {
    const parsed = parseTrackKey(value);

    return createTrackKey(
      parsed.folderId,
      parsed.trackId
    );
  } catch {
    return null;
  }
}

function normalizePlaybackState(data = {}) {
  const status = PLAYBACK_STATUSES.includes(data.status)
    ? data.status
    : 'stopped';

  const currentTrackId = data.currentTrackId
    ? normalizeTrackKey(data.currentTrackId)
    : null;

  const queue = Array.isArray(data.queue)
    ? data.queue
        .map(normalizeTrackKey)
        .filter(Boolean)
        .slice(0, MAX_QUEUE_SIZE)
    : [];

  const previousQueue = Array.isArray(data.previousQueue)
    ? data.previousQueue
        .map(normalizeTrackKey)
        .filter(Boolean)
        .slice(-MAX_HISTORY_SIZE)
    : [];

  return {
    currentTrackId,
    status: currentTrackId ? status : 'stopped',
    positionMs: Math.max(
      0,
      Number(data.positionMs) || 0
    ),
    startedAtMs: Number.isFinite(Number(data.startedAtMs))
      ? Number(data.startedAtMs)
      : null,
    queue,
    previousQueue,
    revision: Math.max(0, Number(data.revision) || 0),
    updatedAtMs: Number(data.updatedAtMs) || Date.now(),
    updatedBy: typeof data.updatedBy === 'string'
      ? data.updatedBy
      : null
  };
}

async function requireMember(uid, groupId) {
  const cleanUid = validateUid(uid);
  const cleanGroupId = validateGroupId(groupId);

  const members = await groupsStore.listGroupMembers(
    cleanUid,
    cleanGroupId
  );

  const member = members.find(
    item => item.userId === cleanUid
  );

  if (!member) {
    throw createError(
      'No perteneces a esta comunidad.',
      403
    );
  }

  return member;
}

function isManager(member) {
  return Boolean(
    member &&
    ['OWNER', 'ADMIN'].includes(member.role)
  );
}

async function requireManager(uid, groupId) {
  const member = await requireMember(uid, groupId);

  if (!isManager(member)) {
    throw createError(
      'No tienes permisos para administrar esta comunidad.',
      403
    );
  }

  return member;
}

async function canControl(uid, groupId, member) {
  if (isManager(member)) {
    return true;
  }

  const snapshot = await getRootRef(groupId).get();

  if (!snapshot.exists) {
    return false;
  }

  const authorized = snapshot.data()?.controllerIds;

  return Array.isArray(authorized) &&
    authorized.includes(uid);
}

async function canUpload(uid, groupId, member) {
  if (isManager(member)) {
    return true;
  }

  const snapshot = await getRootRef(groupId).get();

  if (!snapshot.exists) {
    return false;
  }

  const authorized = snapshot.data()?.uploaderIds;

  return Array.isArray(authorized) &&
    authorized.includes(uid);
}

async function requireController(uid, groupId) {
  const member = await requireMember(uid, groupId);

  if (!(await canControl(uid, groupId, member))) {
    throw createError(
      'No tienes autorización para controlar la música de esta comunidad.',
      403
    );
  }

  return member;
}

async function requireUploader(uid, groupId) {
  const member = await requireMember(uid, groupId);

  if (!(await canUpload(uid, groupId, member))) {
    throw createError(
      'No tienes autorización para administrar la biblioteca musical.',
      403
    );
  }

  return member;
}

async function setUserAuthorization(
  actorId,
  groupId,
  targetUserId,
  permission,
  enabled
) {
  const managerId = validateUid(actorId);
  const cleanGroupId = validateGroupId(groupId);
  const targetId = validateUid(targetUserId);

  if (!['controller', 'uploader'].includes(permission)) {
    throw createError(
      'El permiso solicitado no es válido.'
    );
  }

  if (typeof enabled !== 'boolean') {
    throw createError(
      'El estado del permiso no es válido.'
    );
  }

  await requireManager(managerId, cleanGroupId);
  await requireMember(targetId, cleanGroupId);

  const rootRef = getRootRef(cleanGroupId);
  const field = permission === 'controller'
    ? 'controllerIds'
    : 'uploaderIds';

  await getDb().runTransaction(async transaction => {
    const snapshot = await transaction.get(rootRef);
    const data = snapshot.exists
      ? snapshot.data() || {}
      : {};

    const current = Array.isArray(data[field])
      ? data[field].filter(
          id => typeof id === 'string'
        )
      : [];

    const updated = enabled
      ? [...new Set([...current, targetId])]
      : current.filter(id => id !== targetId);

    transaction.set(rootRef, {
      [field]: updated,
      updatedAtMs: Date.now()
    }, { merge: true });
  });

  return {
    groupId: cleanGroupId,
    userId: targetId,
    permission,
    enabled
  };
}

async function setControllerAuthorization(
  actorId,
  groupId,
  targetUserId,
  enabled
) {
  return setUserAuthorization(
    actorId,
    groupId,
    targetUserId,
    'controller',
    enabled
  );
}

async function setUploaderAuthorization(
  actorId,
  groupId,
  targetUserId,
  enabled
) {
  return setUserAuthorization(
    actorId,
    groupId,
    targetUserId,
    'uploader',
    enabled
  );
}

// Las carpetas pertenecen exclusivamente a esta comunidad.
async function listFolders(uid, groupId, limit = 100) {
  await requireMember(uid, groupId);

  if (
    !Number.isInteger(limit) ||
    limit < 1 ||
    limit > 200
  ) {
    throw createError(
      'El límite de carpetas no es válido.'
    );
  }

  const snapshot = await getFoldersRef(groupId)
    .orderBy('createdAtMs', 'desc')
    .limit(limit)
    .get();

  return snapshot.docs.map(doc => ({
    id: doc.id,
    ...doc.data()
  }));
}

async function getFolder(uid, groupId, folderId) {
  await requireMember(uid, groupId);

  const cleanFolderId = validateFolderId(folderId);
  const snapshot = await getFolderRef(
    groupId,
    cleanFolderId
  ).get();

  if (!snapshot.exists) {
    throw createError(
      'La carpeta no existe en esta comunidad.',
      404
    );
  }

  return {
    id: snapshot.id,
    ...snapshot.data()
  };
}

async function createFolder(uid, groupId, input = {}) {
  const actorId = validateUid(uid);
  const cleanGroupId = validateGroupId(groupId);

  await requireManager(actorId, cleanGroupId);

  const name = validateText(
    input.name,
    'name',
    MAX_FOLDER_NAME_LENGTH
  );

  const description = typeof input.description === 'string'
    ? input.description.trim().slice(0, 300)
    : '';

  const now = Date.now();
  const folderId = randomUUID();

  const folder = {
    name,
    description,
    groupId: cleanGroupId,
    ownerUid: actorId,
    createdBy: actorId,
    createdAtMs: now,
    updatedAtMs: now,
    status: 'active',
    trackCount: 0
  };

  await getFolderRef(
    cleanGroupId,
    folderId
  ).set(folder);

  return {
    id: folderId,
    ...folder
  };
}

async function listFolderTracks(
  uid,
  groupId,
  folderId,
  limit = 200
) {
  await requireMember(uid, groupId);

  const cleanFolderId = validateFolderId(folderId);

  if (
    !Number.isInteger(limit) ||
    limit < 1 ||
    limit > 500
  ) {
    throw createError(
      'El límite de canciones no es válido.'
    );
  }

  const folderSnapshot = await getFolderRef(
    groupId,
    cleanFolderId
  ).get();

  if (!folderSnapshot.exists) {
    throw createError(
      'La carpeta no existe en esta comunidad.',
      404
    );
  }

  const folder = folderSnapshot.data();

  if (folder.status !== 'active') {
    throw createError(
      'Esta carpeta no está disponible.',
      409
    );
  }

  const snapshot = await getTracksRef(
    groupId,
    cleanFolderId
  )
    .orderBy('createdAtMs', 'desc')
    .limit(limit)
    .get();

  return snapshot.docs.map(doc => {
    const track = doc.data();

    return {
      ...track,
      id: createTrackKey(cleanFolderId, doc.id),
      trackId: doc.id,
      folderId: cleanFolderId,
      folderName: folder.name,
      source: 'library'
    };
  });
}
async function listTracks(uid, groupId, limit = 200) {
  await requireMember(uid, groupId);

  if (
    !Number.isInteger(limit) ||
    limit < 1 ||
    limit > 500
  ) {
    throw createError(
      'El límite de canciones no es válido.'
    );
  }

  const folders = await listFolders(
    uid,
    groupId,
    200
  );

  const results = [];

  for (const folder of folders) {
    if (results.length >= limit) {
      break;
    }

    const remaining = limit - results.length;

    const tracks = await listFolderTracks(
      uid,
      groupId,
      folder.id,
      Math.min(500, remaining)
    );

    results.push(...tracks);
  }

  return results.slice(0, limit);
}

async function searchTracks(
  uid,
  groupId,
  query,
  options = {}
) {
  await requireMember(uid, groupId);

  const cleanQuery = typeof query === 'string'
    ? query.trim().toLocaleLowerCase()
    : '';

  if (!cleanQuery || cleanQuery.length > 200) {
    throw createError(
      'La búsqueda musical no es válida.'
    );
  }

  const limit = Number.isInteger(options.limit)
    ? Math.min(Math.max(options.limit, 1), 100)
    : 30;

  const requestedFolderId = options.folderId
    ? validateFolderId(options.folderId)
    : null;

  const folders = requestedFolderId
    ? [await getFolder(uid, groupId, requestedFolderId)]
    : await listFolders(uid, groupId, 200);

  const results = [];

  for (const folder of folders) {
    if (results.length >= limit) {
      break;
    }

    const tracks = await listFolderTracks(
      uid,
      groupId,
      folder.id,
      500
    );

    for (const track of tracks) {
      const searchable = [
        track.title,
        track.name,
        track.artist,
        track.album,
        track.folderName
      ]
        .filter(Boolean)
        .join(' ')
        .toLocaleLowerCase();

      if (searchable.includes(cleanQuery)) {
        results.push(track);
      }

      if (results.length >= limit) {
        break;
      }
    }
  }

  return results;
}

async function createTrack(uid, groupId, input = {}) {
  const actorId = validateUid(uid);
  const cleanGroupId = validateGroupId(groupId);
  const folderId = validateFolderId(input.folderId);

  const member = await requireMember(
    actorId,
    cleanGroupId
  );

  if (!(await canUpload(actorId, cleanGroupId, member))) {
    throw createError(
      'No tienes permiso para añadir canciones a esta biblioteca.',
      403
    );
  }

  const folderRef = getFolderRef(
    cleanGroupId,
    folderId
  );

  const folderSnapshot = await folderRef.get();

  if (!folderSnapshot.exists) {
    throw createError(
      'La carpeta no existe en esta comunidad.',
      404
    );
  }

  const folder = folderSnapshot.data();

  if (folder.status !== 'active') {
    throw createError(
      'La carpeta no está disponible.',
      409
    );
  }

  const title = validateText(
    input.title || input.name,
    'title',
    MAX_TRACK_TITLE_LENGTH
  );

  const artist = typeof input.artist === 'string'
    ? input.artist.trim().slice(0, MAX_TRACK_ARTIST_LENGTH)
    : '';

  const album = typeof input.album === 'string'
    ? input.album.trim().slice(0, MAX_TRACK_ALBUM_LENGTH)
    : '';

  const secureUrl = validateText(
    input.secureUrl || input.url,
    'secureUrl',
    2048
  );

  let parsedUrl;

  try {
    parsedUrl = new URL(secureUrl);
  } catch {
    throw createError(
      'La dirección del archivo musical no es válida.'
    );
  }

  if (
    parsedUrl.protocol !== 'https:' ||
    parsedUrl.hostname !== 'res.cloudinary.com'
  ) {
    throw createError(
      'El archivo debe estar alojado en Cloudinary.'
    );
  }

  const publicId = validateText(
    input.publicId,
    'publicId',
    512
  );

  if (!publicId.startsWith('lira/group-playlists/')) {
    throw createError(
      'El identificador del archivo no pertenece a Playlist de Grupos.'
    );
  }

  const bytes = Number(input.bytes) || 0;

  if (
    !Number.isFinite(bytes) ||
    bytes < 0 ||
    bytes > MAX_TRACK_BYTES
  ) {
    throw createError(
      'El tamaño del archivo musical no es válido.'
    );
  }

  const duration = Number(input.duration) || 0;

  if (
    !Number.isFinite(duration) ||
    duration < 0 ||
    duration > MAX_TRACK_DURATION_SECONDS
  ) {
    throw createError(
      'La duración del archivo musical no es válida.'
    );
  }

  const now = Date.now();
  const trackId = randomUUID();

  const track = {
    groupId: cleanGroupId,
    folderId,
    title,
    name: title,
    artist,
    album,
    secureUrl,
    publicId,
    resourceType: 'video',
    format: typeof input.format === 'string'
      ? input.format.slice(0, 20)
      : '',
    bytes,
    duration,
    uploadedBy: actorId,
    createdAtMs: now,
    updatedAtMs: now,
    status: 'active'
  };

  await getDb().runTransaction(async transaction => {
    const currentFolder = await transaction.get(folderRef);

    if (!currentFolder.exists) {
      throw createError(
        'La carpeta ya no existe.',
        404
      );
    }

    const currentData = currentFolder.data();

    if (currentData.status !== 'active') {
      throw createError(
        'La carpeta ya no está disponible.',
        409
      );
    }

    transaction.set(
      getTrackRef(cleanGroupId, folderId, trackId),
      track
    );

    transaction.update(folderRef, {
      trackCount: Math.max(
        0,
        Number(currentData.trackCount) || 0
      ) + 1,
      updatedAtMs: now
    });
  });

  return {
    ...track,
    id: createTrackKey(folderId, trackId),
    trackId,
    folderName: folder.name,
    source: 'library'
  };
}

async function getTrack(groupId, trackKey) {
  const parsed = parseTrackKey(trackKey);

  const snapshot = await getTrackRef(
    groupId,
    parsed.folderId,
    parsed.trackId
  ).get();

  if (!snapshot.exists) {
    throw createError(
      'La canción no existe en esta biblioteca.',
      404
    );
  }

  const track = snapshot.data();

  if (track.status !== 'active') {
    throw createError(
      'La canción no está disponible.',
      404
    );
  }

  return {
    ...track,
    id: createTrackKey(
      parsed.folderId,
      parsed.trackId
    ),
    trackId: parsed.trackId,
    folderId: parsed.folderId
  };
}

async function deleteTrack(uid, groupId, trackKey) {
  const actorId = validateUid(uid);
  const cleanGroupId = validateGroupId(groupId);
  const parsed = parseTrackKey(trackKey);

  const member = await requireMember(
    actorId,
    cleanGroupId
  );

  const trackRef = getTrackRef(
    cleanGroupId,
    parsed.folderId,
    parsed.trackId
  );

  let deletedTrack = null;

  await getDb().runTransaction(async transaction => {
    const trackSnapshot = await transaction.get(trackRef);

    if (!trackSnapshot.exists) {
      throw createError(
        'La canción no existe.',
        404
      );
    }

    const track = trackSnapshot.data();

    if (
      !isManager(member) &&
      track.uploadedBy !== actorId
    ) {
      throw createError(
        'No tienes permiso para eliminar esta canción.',
        403
      );
    }

    const folderRef = getFolderRef(
      cleanGroupId,
      parsed.folderId
    );

    const folderSnapshot = await transaction.get(folderRef);

    deletedTrack = {
      ...track,
      id: createTrackKey(
        parsed.folderId,
        parsed.trackId
      )
    };

    transaction.delete(trackRef);

    if (folderSnapshot.exists) {
      const folder = folderSnapshot.data();

      transaction.update(folderRef, {
        trackCount: Math.max(
          0,
          (Number(folder.trackCount) || 0) - 1
        ),
        updatedAtMs: Date.now()
      });
    }
  });

  return deletedTrack;
}

async function getPlaybackState(uid, groupId) {
  await requireMember(uid, groupId);

  const snapshot = await getRootRef(groupId).get();

  if (!snapshot.exists) {
    return defaultPlaybackState();
  }

  return normalizePlaybackState(
    snapshot.data()?.playback || {}
  );
}

async function updatePlayback(
  uid,
  groupId,
  action,
  payload = {}
) {
  const actorId = validateUid(uid);
  const cleanGroupId = validateGroupId(groupId);

  await requireController(actorId, cleanGroupId);

  const rootRef = getRootRef(cleanGroupId);
  const now = Date.now();

  const result = await getDb().runTransaction(
    async transaction => {
      const snapshot = await transaction.get(rootRef);

      const data = snapshot.exists
        ? snapshot.data() || {}
        : {};

      const state = normalizePlaybackState(
        data.playback || {}
      );

      const currentPosition = calculatePosition(
        state,
        now
      );

      let next = {
        ...state,
        positionMs: currentPosition,
        startedAtMs: null
      };

      const trackId = payload.trackId
        ? normalizeTrackKey(payload.trackId)
        : null;

      if (action === 'play' || action === 'resume') {
        if (!next.currentTrackId && trackId) {
          next.currentTrackId = trackId;
        }

        if (!next.currentTrackId && next.queue.length) {
          next.currentTrackId = next.queue.shift();
          next.positionMs = 0;
        }

        if (!next.currentTrackId) {
          throw createError(
            'No hay una canción seleccionada para reproducir.'
          );
        }

        next.status = 'playing';
        next.startedAtMs = now;
      } else if (action === 'pause') {
        next.status = next.currentTrackId
          ? 'paused'
          : 'stopped';
      } else if (action === 'stop') {
        next.status = 'stopped';
        next.positionMs = 0;
        next.currentTrackId = null;
      } else if (action === 'enqueue') {
        if (!trackId) {
          throw createError(
            'Debes indicar una canción para añadir a la cola.'
          );
        }

        if (next.queue.length >= MAX_QUEUE_SIZE) {
          throw createError(
            'La cola de reproducción alcanzó su límite.'
          );
        }

        next.queue.push(trackId);
      } else if (action === 'clear_queue') {
        next.queue = [];
      } else if (action === 'next') {
        if (next.currentTrackId) {
          next.previousQueue.push(next.currentTrackId);
          next.previousQueue = next.previousQueue.slice(
            -MAX_HISTORY_SIZE
          );
        }

        next.currentTrackId = next.queue.shift() || null;
        next.positionMs = 0;
        next.status = next.currentTrackId
          ? 'playing'
          : 'stopped';
        next.startedAtMs = next.currentTrackId
          ? now
          : null;
      } else if (action === 'previous') {
        const previous = next.previousQueue.pop();

        if (!previous) {
          throw createError(
            'No hay una canción anterior disponible.'
          );
        }

        if (next.currentTrackId) {
          next.queue.unshift(next.currentTrackId);
          next.queue = next.queue.slice(0, MAX_QUEUE_SIZE);
        }

        next.currentTrackId = previous;
        next.positionMs = 0;
        next.status = 'playing';
        next.startedAtMs = now;
      } else {
        throw createError(
          'La acción de reproducción no está permitida.'
        );
      }

      next.revision += 1;
      next.updatedAtMs = now;
      next.updatedBy = actorId;

      transaction.set(rootRef, {
        playback: next,
        updatedAtMs: now
      }, { merge: true });

      return next;
    }
  );

  return normalizePlaybackState(result);
}

async function setListeningPreference(
  uid,
  groupId,
  preference
) {
  const actorId = validateUid(uid);
  const cleanGroupId = validateGroupId(groupId);

  await requireMember(actorId, cleanGroupId);

  if (!LISTENING_PREFERENCES.includes(preference)) {
    throw createError(
      'La preferencia de reproducción no es válida.'
    );
  }

  const now = Date.now();

  await getPreferencesRef(cleanGroupId)
    .doc(actorId)
    .set({
      userId: actorId,
      preference,
      updatedAtMs: now
    }, { merge: true });

  return {
    userId: actorId,
    preference,
    updatedAtMs: now
  };
}

async function getListeningPreference(uid, groupId) {
  const actorId = validateUid(uid);
  const cleanGroupId = validateGroupId(groupId);

  await requireMember(actorId, cleanGroupId);

  const snapshot = await getPreferencesRef(cleanGroupId)
    .doc(actorId)
    .get();

  if (!snapshot.exists) {
    return {
      userId: actorId,
      preference: 'IN_GROUP'
    };
  }

  return snapshot.data();
}

module.exports = {
  LISTENING_PREFERENCES,
  PLAYBACK_STATUSES,
  createTrack,
  createFolder,
  getFolder,
  listTracks,
  listFolders,
  listFolderTracks,
  searchTracks,
  getTrack,
  deleteTrack,
  getPlaybackState,
  updatePlayback,
  setListeningPreference,
  getListeningPreference,
  setControllerAuthorization,
  setUploaderAuthorization,
  createTrackKey,
  parseTrackKey
};
