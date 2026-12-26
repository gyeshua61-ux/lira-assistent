
'use strict';

const crypto = require('node:crypto');
const { getFirestore } = require('firebase-admin/firestore');

const { getFirebaseApp } = require('../api/auth');
const groupsStore = require('./groups');

const COLLECTION = 'groupPlaylists';
const MAX_QUEUE_SIZE = 200;
const MAX_TRACK_TITLE = 160;
const MAX_TRACK_ARTIST = 160;
const MAX_TRACK_ALBUM = 160;
const MAX_TRACK_BYTES = 100 * 1024 * 1024;
const MAX_TRACK_DURATION_SECONDS = 60 * 60 * 4;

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

function validateTrackId(trackId) {
  if (
    typeof trackId !== 'string' ||
    !/^[a-f0-9-]{36}$/i.test(trackId)
  ) {
    throw createError('La canción solicitada no es válida.');
  }

  return trackId;
}

function cleanText(value, maxLength, fieldName, required = false) {
  if (typeof value !== 'string') {
    if (required) {
      throw createError(`${fieldName} no es válido.`);
    }

    return '';
  }

  const result = value.trim();

  if (required && !result) {
    throw createError(`${fieldName} es obligatorio.`);
  }

  if (result.length > maxLength) {
    throw createError(`${fieldName} es demasiado largo.`);
  }

  return result;
}

function getRootRef(groupId) {
  return getDb()
    .collection(COLLECTION)
    .doc(validateGroupId(groupId));
}

function getTracksRef(groupId) {
  return getRootRef(groupId).collection('tracks');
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

  const elapsed = Math.max(
    0,
    now - Number(state.startedAtMs)
  );

  return Math.floor(position + elapsed);
}

function normalizePlaybackState(data = {}) {
  const status = PLAYBACK_STATUSES.includes(data.status)
    ? data.status
    : 'stopped';

  return {
    currentTrackId: data.currentTrackId || null,
    status,
    positionMs: Math.max(0, Number(data.positionMs) || 0),
    startedAtMs: Number.isFinite(Number(data.startedAtMs))
      ? Number(data.startedAtMs)
      : null,
    queue: Array.isArray(data.queue)
      ? data.queue.filter(id =>
          typeof id === 'string' &&
          /^[a-f0-9-]{36}$/i.test(id)
        ).slice(0, MAX_QUEUE_SIZE)
      : [],
    revision: Math.max(0, Number(data.revision) || 0),
    updatedAtMs: Number(data.updatedAtMs) || Date.now(),
    updatedBy: typeof data.updatedBy === 'string'
      ? data.updatedBy
      : null
  };
}

async function requireMember(uid, groupId) {
  const members = await groupsStore.listGroupMembers(
    validateUid(uid),
    validateGroupId(groupId)
  );

  const member = members.find(item => item.userId === uid);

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

  const data = snapshot.data() || {};
  const authorized = Array.isArray(data.controllerIds)
    ? data.controllerIds
    : [];

  return authorized.includes(uid);
}

async function canUpload(uid, groupId, member) {
  if (isManager(member)) {
    return true;
  }

  const snapshot = await getRootRef(groupId).get();

  if (!snapshot.exists) {
    return false;
  }

  const data = snapshot.data() || {};
  const authorized = Array.isArray(data.uploaderIds)
    ? data.uploaderIds
    : [];

  return authorized.includes(uid);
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

async function createTrack(uid, groupId, metadata) {
  const ownerId = validateUid(uid);
  const cleanGroupId = validateGroupId(groupId);

  if (!metadata || typeof metadata !== 'object') {
    throw createError('Los datos de la canción no son válidos.');
  }

  await requireUploader(ownerId, cleanGroupId);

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

  if (
    typeof secureUrl !== 'string' ||
    !secureUrl.startsWith('https://')
  ) {
    throw createError('La dirección del archivo musical no es válida.');
  }

  const publicId = cleanText(
    metadata.publicId,
    180,
    'El identificador del archivo',
    true
  );

  if (!/^[a-zA-Z0-9_/-]+$/.test(publicId) || publicId.includes('..')) {
    throw createError('El identificador del archivo no es válido.');
  }

  const bytes = Number(metadata.bytes);
  const duration = Number(metadata.duration);

  if (
    !Number.isSafeInteger(bytes) ||
    bytes < 1 ||
    bytes > MAX_TRACK_BYTES
  ) {
    throw createError('El tamaño de la canción no está permitido.');
  }

  if (
    !Number.isFinite(duration) ||
    duration <= 0 ||
    duration > MAX_TRACK_DURATION_SECONDS
  ) {
    throw createError('La duración de la canción no es válida.');
  }

  const trackId = crypto.randomUUID();
  const now = Date.now();

  const track = {
    id: trackId,
    groupId: cleanGroupId,
    title,
    artist,
    album,
    secureUrl,
    publicId,
    resourceType: 'video',
    format: cleanText(metadata.format || '', 20, 'El formato'),
    bytes,
    duration,
    ownerId,
    createdAtMs: now,
    updatedAtMs: now
  };

  await getTracksRef(cleanGroupId)
    .doc(trackId)
    .create(track);

  return track;
}

async function listTracks(uid, groupId, limit = 100) {
  const cleanUid = validateUid(uid);
  const cleanGroupId = validateGroupId(groupId);

  await requireMember(cleanUid, cleanGroupId);

  if (
    !Number.isInteger(limit) ||
    limit < 1 ||
    limit > 200
  ) {
    throw createError('El límite de canciones no es válido.');
  }

  const snapshot = await getTracksRef(cleanGroupId)
    .orderBy('createdAtMs', 'desc')
    .limit(limit)
    .get();

  return snapshot.docs.map(document => document.data());
}

async function getTrack(groupId, trackId) {
  const cleanGroupId = validateGroupId(groupId);
  const cleanTrackId = validateTrackId(trackId);

  const snapshot = await getTracksRef(cleanGroupId)
    .doc(cleanTrackId)
    .get();

  if (!snapshot.exists) {
    throw createError('La canción no existe.', 404);
  }

  return snapshot.data();
}

async function deleteTrack(uid, groupId, trackId) {
  const ownerId = validateUid(uid);
  const cleanGroupId = validateGroupId(groupId);
  const cleanTrackId = validateTrackId(trackId);

  const member = await requireMember(ownerId, cleanGroupId);
  const trackRef = getTracksRef(cleanGroupId).doc(cleanTrackId);
  const rootRef = getRootRef(cleanGroupId);

  const trackSnapshot = await trackRef.get();

  if (!trackSnapshot.exists) {
    throw createError('La canción no existe.', 404);
  }

  const track = trackSnapshot.data();

  if (
    !isManager(member) &&
    track.ownerId !== ownerId
  ) {
    throw createError(
      'No tienes permisos para eliminar esta canción.',
      403
    );
  }

  await getDb().runTransaction(async transaction => {
    const stateSnapshot = await transaction.get(rootRef);
    const state = normalizePlaybackState(
      stateSnapshot.exists
        ? stateSnapshot.data()
        : {}
    );

    state.queue = state.queue.filter(
      id => id !== cleanTrackId
    );

    if (state.currentTrackId === cleanTrackId) {
      state.currentTrackId = null;
      state.status = 'stopped';
      state.positionMs = 0;
      state.startedAtMs = null;
    }

    state.revision += 1;
    state.updatedAtMs = Date.now();
    state.updatedBy = ownerId;

    transaction.set(rootRef, state, { merge: true });
    transaction.delete(trackRef);
  });

  return {
    success: true,
    trackId: cleanTrackId
  };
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
    throw createError(
      'La preferencia de escucha no es válida.'
    );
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

  await requireController(actorId, cleanGroupId);

  if (!['play', 'pause', 'resume', 'seek', 'next', 'stop', 'enqueue'].includes(command)) {
    throw createError('La orden de reproducción no es válida.');
  }

  const rootRef = getRootRef(cleanGroupId);
  const now = Date.now();

  let requestedTrack = null;

  if (command === 'play') {
    requestedTrack = await getTrack(
      cleanGroupId,
      payload.trackId
    );
  }

  if (command === 'enqueue') {
    requestedTrack = await getTrack(
      cleanGroupId,
      payload.trackId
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
        positionMs > MAX_TRACK_DURATION_SECONDS * 1000
      ) {
        throw createError('La posición solicitada no es válida.');
      }

      state.positionMs = Math.floor(positionMs);

      if (state.status === 'playing') {
        state.startedAtMs = now;
      }
    }

    if (command === 'next') {
      const nextTrackId = state.queue.shift() || null;

      state.currentTrackId = nextTrackId;
      state.positionMs = 0;
      state.startedAtMs = nextTrackId ? now : null;
      state.status = nextTrackId ? 'playing' : 'stopped';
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
  getTrack,
  deleteTrack,
  getPlaybackState,
  updatePlayback,
  setListeningPreference,
  getListeningPreference,
  setControllerAuthorization,
  setUploaderAuthorization
};
