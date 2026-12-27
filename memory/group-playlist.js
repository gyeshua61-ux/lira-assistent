'use strict';

const { getFirestore } = require('firebase-admin/firestore');
const { getFirebaseApp } = require('../api/auth');
const groupsStore = require('./groups');
const libraryStore = require('./playlist');

const COLLECTION = 'groupPlaylists';
const MAX_QUEUE_SIZE = 200;
const MAX_HISTORY_SIZE = 50;
const MAX_TRACK_ID_LENGTH = 80;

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

// Identificador interno: carpeta: canción.
// Nunca contiene una URL ni datos de audio.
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
  const position = Math.max(0, Number(state.positionMs) || 0);

  if (
    state.status !== 'playing' ||
    !Number.isFinite(Number(state.startedAtMs))
  ) {
    return Math.floor(position);
  }

  return Math.floor(
    position + Math.max(0, now - Number(state.startedAtMs))
  );
}

function normalizeTrackKey(value) {
  try {
    const parsed = parseTrackKey(value);
    return createTrackKey(parsed.folderId, parsed.trackId);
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
    positionMs: Math.max(0, Number(data.positionMs) || 0),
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

  const member = members.find(item => item.userId === cleanUid);

  if (!member) {
    throw createError('No perteneces a esta comunidad.', 403);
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

  return Array.isArray(authorized) && authorized.includes(uid);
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

  return Array.isArray(authorized) && authorized.includes(uid);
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
    throw createError('El permiso solicitado no es válido.');
  }

  if (typeof enabled !== 'boolean') {
    throw createError('El estado del permiso no es válido.');
  }

  await requireManager(managerId, cleanGroupId);
  await requireMember(targetId, cleanGroupId);

  const rootRef = getRootRef(cleanGroupId);
  const field = permission === 'controller'
    ? 'controllerIds'
    : 'uploaderIds';

  await getDb().runTransaction(async transaction => {
    const snapshot = await transaction.get(rootRef);
    const data = snapshot.exists ? snapshot.data() || {} : {};

    const current = Array.isArray(data[field])
      ? data[field].filter(id => typeof id === 'string')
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

// La biblioteca global es la única fuente de carpetas.
// La membresía del grupo autoriza escuchar, no modificar.
async function listFolders(uid, groupId, limit = 100) {
  await requireMember(uid, groupId);

  if (
    !Number.isInteger(limit) ||
    limit < 1 ||
    limit > 200
  ) {
    throw createError('El límite de carpetas no es válido.');
  }

  return libraryStore.listFolders(limit);
}

async function listFolderTracks(uid, groupId, folderId, limit = 200) {
  await requireMember(uid, groupId);

  const cleanFolderId = validateFolderId(folderId);

  if (
    !Number.isInteger(limit) ||
    limit < 1 ||
    limit > 500
  ) {
    throw createError('El límite de canciones no es válido.');
  }

  const folder = await libraryStore.getFolder(cleanFolderId);

  if (folder.status !== 'active') {
    throw createError('Esta carpeta no está disponible.', 409);
  }

  const tracks = await libraryStore.listTracks(
    cleanFolderId,
    limit
  );

  return tracks.map(track => ({
    ...track,
    id: createTrackKey(cleanFolderId, track.id),
    trackId: track.id,
    folderId: cleanFolderId,
    folderName: folder.name,
    source: 'library'
  }));
}

// Compatibilidad para consumidores que todavía consultan
// una lista plana. La navegación por carpetas usa listFolders.
async function listTracks(uid, groupId, limit = 100) {
  await requireMember(uid, groupId);

  if (
    !Number.isInteger(limit) ||
    limit < 1 ||
    limit > 200
  ) {
    throw createError('El límite de canciones no es válido.');
  }

  const folders = await libraryStore.listFolders(200);
  const result = [];

  for (const folder of folders) {
    if (result.length >= limit) break;

    const remaining = limit - result.length;
    const tracks = await libraryStore.listTracks(
      folder.id,
      Math.min(remaining, 200)
    );

    for (const track of tracks) {
      result.push({
        ...track,
        id: createTrackKey(folder.id, track.id),
        trackId: track.id,
        folderId: folder.id,
        folderName: folder.name,
        source: 'library'
      });

      if (result.length >= limit) break;
    }
  }

  return result;
}

// Resuelve la referencia contra Firestore.
// No se aceptan direcciones de audio del cliente.
async function getTrack(groupId, trackKey) {
  validateGroupId(groupId);

  const { folderId, trackId } = parseTrackKey(trackKey);
  const folder = await libraryStore.getFolder(folderId);

  if (folder.status !== 'active') {
    throw createError('Esta carpeta no está disponible.', 409);
  }

  const track = await libraryStore.getTrack(folderId, trackId);

  return {
    ...track,
    id: createTrackKey(folderId, trackId),
    trackId,
    folderId,
    folderName: folder.name,
    source: 'library'
  };
}

// Las canciones pertenecen a sus propietarios en Playlist.
// El grupo no puede crear ni borrar canciones de la biblioteca.
async function createTrack() {
  throw createError(
    'Las canciones se agregan desde Bibliotecas musicales.',
    403
  );
}

async function deleteTrack(uid, groupId, trackKey) {
  await requireMember(uid, groupId);
  await getTrack(groupId, trackKey);

  throw createError(
    'Las canciones compartidas solo pueden eliminarse desde su biblioteca por su propietario.',
    403
  );
}

async function getPlaybackState(uid, groupId) {
  const cleanUid = validateUid(uid);
  const cleanGroupId = validateGroupId(groupId);

  await requireMember(cleanUid, cleanGroupId);

  const snapshot = await getRootRef(cleanGroupId).get();
  const state = normalizePlaybackState(
    snapshot.exists ? snapshot.data() : {}
  );

  return {
    ...state,
    positionMs: calculatePosition(state),
    serverTimeMs: Date.now()
  };
}

async function setListeningPreference(uid, groupId, preference) {
  const cleanUid = validateUid(uid);
  const cleanGroupId = validateGroupId(groupId);

  await requireMember(cleanUid, cleanGroupId);

  if (!LISTENING_PREFERENCES.includes(preference)) {
    throw createError('La preferencia de escucha no es válida.');
  }

  const now = Date.now();

  await getPreferencesRef(cleanGroupId)
    .doc(cleanUid)
    .set({
      userId: cleanUid,
      groupId: cleanGroupId,
      preference,
      updatedAtMs: now
    }, { merge: true });

  return {
    groupId: cleanGroupId,
    userId: cleanUid,
    preference,
    updatedAtMs: now
  };
}

async function getListeningPreference(uid, groupId) {
  const cleanUid = validateUid(uid);
  const cleanGroupId = validateGroupId(groupId);

  await requireMember(cleanUid, cleanGroupId);

  const snapshot = await getPreferencesRef(cleanGroupId)
    .doc(cleanUid)
    .get();

  const data = snapshot.exists ? snapshot.data() : {};

  return {
    groupId: cleanGroupId,
    userId: cleanUid,
    preference: LISTENING_PREFERENCES.includes(data.preference)
      ? data.preference
      : 'IN_GROUP'
  };
}
async function updatePlayback(uid, groupId, command, payload = {}) {
  const actorId = validateUid(uid);
  const cleanGroupId = validateGroupId(groupId);

  // Cualquier miembro puede controlar la reproducción compartida.
  // Esto no concede permisos para modificar la biblioteca global.
  await requireMember(actorId, cleanGroupId);

  const allowedCommands = [
    'play',
    'pause',
    'resume',
    'seek',
    'next',
    'previous',
    'stop',
    'enqueue',
    'clear_queue'
  ];

  if (!allowedCommands.includes(command)) {
    throw createError('La orden de reproducción no es válida.');
  }

  if (
    !payload ||
    typeof payload !== 'object' ||
    Array.isArray(payload)
  ) {
    throw createError('Los datos de reproducción no son válidos.');
  }

  const rootRef = getRootRef(cleanGroupId);
  const now = Date.now();

  let requestedTrack = null;

  if (command === 'play' || command === 'enqueue') {
    if (
      typeof payload.folderId !== 'string' ||
      typeof payload.trackId !== 'string'
    ) {
      throw createError(
        'Debes indicar la carpeta y la canción.'
      );
    }

    const trackKey = createTrackKey(
      payload.folderId,
      payload.trackId
    );

    requestedTrack = await getTrack(
      cleanGroupId,
      trackKey
    );
  }

  const result = await getDb().runTransaction(async transaction => {
    const snapshot = await transaction.get(rootRef);
    const state = normalizePlaybackState(
      snapshot.exists ? snapshot.data() : {}
    );

    if (command === 'play') {
      state.currentTrackId = requestedTrack.id;
      state.status = 'playing';
      state.positionMs = 0;
      state.startedAtMs = now;
      state.previousQueue = [];
    }

    if (command === 'pause') {
      if (state.status === 'playing') {
        state.positionMs = calculatePosition(state, now);
      }

      state.status = 'paused';
      state.startedAtMs = null;
    }

    if (command === 'resume') {
      if (!state.currentTrackId) {
        throw createError('No hay ninguna canción seleccionada.');
      }

      state.status = 'playing';
      state.startedAtMs = now;
    }

    if (command === 'seek') {
      const positionMs = Number(payload.positionMs);

      if (
        !Number.isFinite(positionMs) ||
        positionMs < 0 ||
        positionMs > 4 * 60 * 60 * 1000
      ) {
        throw createError('La posición solicitada no es válida.');
      }

      state.positionMs = Math.floor(positionMs);

      if (state.status === 'playing') {
        state.startedAtMs = now;
      }
    }

    if (command === 'next') {
      if (state.currentTrackId) {
        state.previousQueue.push(state.currentTrackId);

        state.previousQueue = state.previousQueue.slice(
          -MAX_HISTORY_SIZE
        );
      }

      const nextTrackId = state.queue.shift() || null;

      state.currentTrackId = nextTrackId;
      state.positionMs = 0;
      state.startedAtMs = nextTrackId ? now : null;
      state.status = nextTrackId ? 'playing' : 'stopped';
    }

    if (command === 'previous') {
      const previousTrackId = state.previousQueue.pop();

      if (!previousTrackId) {
        throw createError(
          'No hay una canción anterior en el historial.'
        );
      }

      if (state.currentTrackId) {
        state.queue.unshift(state.currentTrackId);
        state.queue = state.queue.slice(0, MAX_QUEUE_SIZE);
      }

      state.currentTrackId = previousTrackId;
      state.positionMs = 0;
      state.startedAtMs = now;
      state.status = 'playing';
    }

    if (command === 'stop') {
      state.currentTrackId = null;
      state.status = 'stopped';
      state.positionMs = 0;
      state.startedAtMs = null;
    }

    if (command === 'enqueue') {
      if (state.queue.length >= MAX_QUEUE_SIZE) {
        throw createError('La cola de reproducción está llena.');
      }

      state.queue.push(requestedTrack.id);
    }

    if (command === 'clear_queue') {
      state.queue = [];
    }

    state.revision += 1;
    state.updatedAtMs = now;
    state.updatedBy = actorId;

    transaction.set(rootRef, state, { merge: true });

    return {
      ...state,
      positionMs: calculatePosition(state, now),
      serverTimeMs: now
    };
  });

  return result;
}

module.exports = {
  LISTENING_PREFERENCES,
  PLAYBACK_STATUSES,
  createTrack,
  listTracks,
  listFolders,
  listFolderTracks,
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
