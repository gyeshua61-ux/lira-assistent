'use strict';

const crypto = require('node:crypto');

const MAX_DEFAULT_UPLOAD_BYTES = 50 * 1024 * 1024;
const MAX_PROFILE_IMAGE_BYTES = 5 * 1024 * 1024;
const MAX_GROUP_TRACK_BYTES = 100 * 1024 * 1024;
const MAX_GROUP_TRACK_DURATION_SECONDS = 4 * 60 * 60;
const MAX_PLAYLIST_TRACK_BYTES = 100 * 1024 * 1024;
const MAX_PLAYLIST_TRACK_DURATION_SECONDS = 4 * 60 * 60;

const GROUP_PLAYLIST_FOLDER = 'lira/group-playlists';
const PLAYLIST_FOLDER = 'lira/playlists';

const ALLOWED_IMAGE_TYPES = new Set([
  'image/jpeg',
  'image/png',
  'image/webp'
]);

const ALLOWED_VIDEO_TYPES = new Set([
  'video/mp4',
  'video/quicktime',
  'video/webm'
]);

const ALLOWED_AUDIO_TYPES = new Set([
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

const ALLOWED_FOLDERS = new Set([
  'lira/profiles',
  'lira/profile-covers',
  'lira/posts',
  'lira/private-chat-media',
  'lira/private-voice-notes',
  'lira/stickers',
  'lira/stories',
  'lira/comments',
  GROUP_PLAYLIST_FOLDER
]);

function createError(message, statusCode = 500) {
  const error = new Error(message);
  error.statusCode = statusCode;
  return error;
}

function getCloudinaryConfig() {
  const cloudName = process.env.CLOUDINARY_CLOUD_NAME;
  const apiKey = process.env.CLOUDINARY_API_KEY;
  const apiSecret = process.env.CLOUDINARY_API_SECRET;

  if (!cloudName || !apiKey || !apiSecret) {
    throw createError(
      'Cloudinary no está configurado correctamente.',
      503
    );
  }

  return {
    cloudName,
    apiKey,
    apiSecret
  };
}

function createSignature(parameters, apiSecret) {
  if (
    !parameters ||
    typeof parameters !== 'object' ||
    typeof apiSecret !== 'string' ||
    !apiSecret
  ) {
    throw createError(
      'No se pudieron preparar los datos de seguridad de Cloudinary.'
    );
  }

  const serialized = Object.keys(parameters)
    .filter(key =>
      parameters[key] !== undefined &&
      parameters[key] !== null &&
      parameters[key] !== ''
    )
    .sort()
    .map(key => `${key}=${parameters[key]}`)
    .join('&');

  return crypto
    .createHash('sha1')
    .update(serialized + apiSecret)
    .digest('hex');
}

function validateUid(uid) {
  if (
    typeof uid !== 'string' ||
    !/^[a-zA-Z0-9_-]{1,128}$/.test(uid)
  ) {
    throw createError('La cuenta no es válida.', 400);
  }

  return uid;
}

function validateBuffer(buffer) {
  if (!Buffer.isBuffer(buffer) || buffer.length === 0) {
    throw createError(
      'El archivo está vacío o no es válido.',
      400
    );
  }
}

function validateUploadType(resourceType, contentType) {
  if (typeof contentType !== 'string') {
    throw createError('El formato del archivo no es válido.', 415);
  }

  const normalizedType = contentType
    .split(';')[0]
    .trim()
    .toLowerCase();

  let allowedTypes;

  if (resourceType === 'image') {
    allowedTypes = ALLOWED_IMAGE_TYPES;
  } else if (resourceType === 'video') {
    allowedTypes = new Set([
      ...ALLOWED_VIDEO_TYPES,
      ...ALLOWED_AUDIO_TYPES
    ]);
  } else if (resourceType === 'raw') {
    allowedTypes = new Set([
      'application/pdf',
      'application/octet-stream'
    ]);
  } else {
    throw createError(
      'El tipo de recurso multimedia no está permitido.',
      400
    );
  }

  if (!allowedTypes.has(normalizedType)) {
    throw createError(
      'El formato del archivo no está permitido.',
      415
    );
  }

  return normalizedType;
}

function validateFolder(folder, uid) {
  const safeUid = validateUid(uid);
  const playlistFolder = `${PLAYLIST_FOLDER}/${safeUid}`;

  if (
    typeof folder !== 'string' ||
    (
      !ALLOWED_FOLDERS.has(folder) &&
      folder !== playlistFolder
    )
  ) {
    throw createError(
      'La carpeta de almacenamiento no está permitida.',
      400
    );
  }

  return folder;
}

function validatePublicId(publicId) {
  if (
    typeof publicId !== 'string' ||
    publicId.length < 1 ||
    publicId.length > 180 ||
    !/^[a-zA-Z0-9_/-]+$/.test(publicId) ||
    publicId.includes('..') ||
    publicId.startsWith('/') ||
    publicId.endsWith('/')
  ) {
    throw createError(
      'El identificador multimedia no es válido.',
      400
    );
  }

  return publicId;
}

function validateGroupTrackPublicId(publicId) {
  const safePublicId = validatePublicId(publicId);
  const requiredPrefix = `${GROUP_PLAYLIST_FOLDER}/`;

  if (!safePublicId.startsWith(requiredPrefix)) {
    throw createError(
      'El archivo no pertenece a la biblioteca musical de grupos.',
      403
    );
  }

  return safePublicId;
}

function validatePlaylistTrackPublicId(uid, publicId) {
  const safeUid = validateUid(uid);
  const safePublicId = validatePublicId(publicId);
  const requiredPrefix = `${PLAYLIST_FOLDER}/${safeUid}/`;

  if (!safePublicId.startsWith(requiredPrefix)) {
    throw createError(
      'El archivo no pertenece a la biblioteca de este propietario.',
      403
    );
  }

  return safePublicId;
}

async function parseCloudinaryResponse(response) {
  try {
    return await response.json();
  } catch {
    throw createError(
      'Cloudinary devolvió una respuesta no válida.',
      502
    );
  }
}

async function uploadMedia({
  buffer,
  contentType,
  uid,
  folder,
  publicId,
  resourceType,
  overwrite = false,
  maxBytes = MAX_DEFAULT_UPLOAD_BYTES,
  fileName = 'lira-media'
}) {
  validateBuffer(buffer);
  validateUid(uid);
  validateFolder(folder, uid);

  if (!Number.isSafeInteger(maxBytes) || maxBytes <= 0) {
    throw createError(
      'El límite de tamaño del archivo no es válido.',
      400
    );
  }

  if (buffer.length > maxBytes) {
    throw createError(
      'El archivo supera el tamaño máximo permitido.',
      413
    );
  }

  const normalizedType = validateUploadType(
    resourceType,
    contentType
  );

  const safePublicId = validatePublicId(
    publicId || `media_${uid}_${crypto.randomUUID()}`
  );

  if (
    typeof fileName !== 'string' ||
    fileName.length > 100 ||
    /[\\/\r\n]/.test(fileName)
  ) {
    throw createError('El nombre del archivo no es válido.', 400);
  }

  const config = getCloudinaryConfig();
  const timestamp = String(Math.floor(Date.now() / 1000));

  const parameters = {
    folder,
    public_id: safePublicId,
    timestamp
  };

  if (overwrite) {
    parameters.overwrite = 'true';
  }

  const formData = new FormData();

  formData.append(
    'file',
    new Blob([buffer], { type: normalizedType }),
    fileName
  );

  for (const [key, value] of Object.entries(parameters)) {
    formData.append(key, value);
  }

  formData.append('api_key', config.apiKey);
  formData.append(
    'signature',
    createSignature(parameters, config.apiSecret)
  );

  let response;

  try {
    response = await fetch(
      `https://api.cloudinary.com/v1_1/${config.cloudName}/${resourceType}/upload`,
      {
        method: 'POST',
        body: formData,
        signal: AbortSignal.timeout(120000)
      }
    );
  } catch (error) {
    console.error('[CLOUDINARY_UPLOAD_NETWORK_ERROR]', {
      message: error.message
    });

    throw createError(
      'No se pudo conectar con el servicio multimedia.',
      502
    );
  }

  const result = await parseCloudinaryResponse(response);

  if (
    !response.ok ||
    !result.secure_url ||
    !result.public_id
  ) {
    console.error('[CLOUDINARY_UPLOAD_ERROR]', {
      status: response.status,
      message: result.error?.message || 'Upload failed'
    });

    throw createError(
      'Cloudinary no pudo guardar el archivo multimedia.',
      response.status === 429 ? 503 : 502
    );
  }

  if (
    typeof result.secure_url !== 'string' ||
    !result.secure_url.startsWith('https://')
  ) {
    throw createError(
      'Cloudinary devolvió una dirección multimedia no segura.',
      502
    );
  }

  return {
    secureUrl: result.secure_url,
    publicId: result.public_id,
    resourceType: result.resource_type || resourceType,
    format: result.format || null,
    bytes: Number(result.bytes) || buffer.length,
    duration: Number.isFinite(Number(result.duration))
      ? Number(result.duration)
      : null,
    width: Number.isFinite(Number(result.width))
      ? Number(result.width)
      : null,
    height: Number.isFinite(Number(result.height))
      ? Number(result.height)
      : null
  };
}
async function uploadGroupTrack({
  buffer,
  contentType,
  uid
}) {
  const safeUid = validateUid(uid);

  const uploaded = await uploadMedia({
    buffer,
    contentType,
    uid: safeUid,
    folder: GROUP_PLAYLIST_FOLDER,
    publicId: `track_${safeUid}_${crypto.randomUUID()}`,
    resourceType: 'video',
    overwrite: false,
    maxBytes: MAX_GROUP_TRACK_BYTES,
    fileName: 'lira-group-audio'
  });

  const safePublicId = validateGroupTrackPublicId(
    uploaded.publicId
  );

  if (
    uploaded.resourceType !== 'video' ||
    !Number.isSafeInteger(uploaded.bytes) ||
    uploaded.bytes < 1 ||
    uploaded.bytes > MAX_GROUP_TRACK_BYTES
  ) {
    throw createError(
      'Cloudinary devolvió datos de audio no válidos.',
      502
    );
  }

  if (
    !Number.isFinite(uploaded.duration) ||
    uploaded.duration <= 0 ||
    uploaded.duration > MAX_GROUP_TRACK_DURATION_SECONDS
  ) {
    throw createError(
      'La duración del archivo musical no está permitida.',
      415
    );
  }

  return {
    secureUrl: uploaded.secureUrl,
    publicId: safePublicId,
    resourceType: 'video',
    format: uploaded.format,
    bytes: uploaded.bytes,
    duration: uploaded.duration
  };
}

async function uploadPlaylistTrack({
  buffer,
  contentType,
  uid
}) {
  const safeUid = validateUid(uid);

  const uploaded = await uploadMedia({
    buffer,
    contentType,
    uid: safeUid,
    folder: `${PLAYLIST_FOLDER}/${safeUid}`,
    publicId: `track_${safeUid}_${crypto.randomUUID()}`,
    resourceType: 'video',
    overwrite: false,
    maxBytes: MAX_PLAYLIST_TRACK_BYTES,
    fileName: 'lira-playlist-audio'
  });

  const safePublicId = validatePlaylistTrackPublicId(
    safeUid,
    uploaded.publicId
  );

  if (
    uploaded.resourceType !== 'video' ||
    !Number.isSafeInteger(uploaded.bytes) ||
    uploaded.bytes < 1 ||
    uploaded.bytes > MAX_PLAYLIST_TRACK_BYTES
  ) {
    throw createError(
      'Cloudinary devolvió datos de audio no válidos.',
      502
    );
  }

  if (
    !Number.isFinite(uploaded.duration) ||
    uploaded.duration <= 0 ||
    uploaded.duration > MAX_PLAYLIST_TRACK_DURATION_SECONDS
  ) {
    throw createError(
      'La duración del audio no está permitida.',
      415
    );
  }

  return {
    secureUrl: uploaded.secureUrl,
    publicId: safePublicId,
    resourceType: 'video',
    format: uploaded.format,
    bytes: uploaded.bytes,
    duration: uploaded.duration
  };
}

async function deleteMedia({
  publicId,
  resourceType = 'image'
}) {
  const safePublicId = validatePublicId(publicId);

  if (!['image', 'video', 'raw'].includes(resourceType)) {
    throw createError(
      'El tipo de recurso que se quiere eliminar no es válido.',
      400
    );
  }

  const config = getCloudinaryConfig();
  const timestamp = String(Math.floor(Date.now() / 1000));

  const parameters = {
    public_id: safePublicId,
    timestamp
  };

  const formData = new FormData();

  formData.append('public_id', safePublicId);
  formData.append('timestamp', timestamp);
  formData.append('api_key', config.apiKey);
  formData.append(
    'signature',
    createSignature(parameters, config.apiSecret)
  );

  let response;

  try {
    response = await fetch(
      `https://api.cloudinary.com/v1_1/${config.cloudName}/${resourceType}/destroy`,
      {
        method: 'POST',
        body: formData,
        signal: AbortSignal.timeout(30000)
      }
    );
  } catch (error) {
    console.error('[CLOUDINARY_DELETE_NETWORK_ERROR]', {
      message: error.message
    });

    throw createError(
      'No se pudo conectar para eliminar el archivo multimedia.',
      502
    );
  }

  const result = await parseCloudinaryResponse(response);

  if (
    !response.ok ||
    !['ok', 'not found'].includes(result.result)
  ) {
    console.error('[CLOUDINARY_DELETE_ERROR]', {
      status: response.status,
      result: result.result || null,
      message: result.error?.message || 'Delete failed'
    });

    throw createError(
      'No se pudo eliminar el archivo multimedia.',
      response.status === 429 ? 503 : 502
    );
  }

  return {
    success: true,
    result: result.result
  };
}

async function deleteGroupTrack({ publicId }) {
  const safePublicId = validateGroupTrackPublicId(publicId);

  return deleteMedia({
    publicId: safePublicId,
    resourceType: 'video'
  });
}

async function deletePlaylistTrack({ uid, publicId }) {
  const safePublicId = validatePlaylistTrackPublicId(
    uid,
    publicId
  );

  return deleteMedia({
    publicId: safePublicId,
    resourceType: 'video'
  });
}
async function uploadProfileImage({
  buffer,
  contentType,
  uid
}) {
  validateBuffer(buffer);

  const safeUid = validateUid(uid);

  const uploaded = await uploadMedia({
    buffer,
    contentType,
    uid: safeUid,
    folder: 'lira/profiles',
    publicId: `profile_${safeUid}`,
    resourceType: 'image',
    overwrite: true,
    maxBytes: MAX_PROFILE_IMAGE_BYTES,
    fileName: 'profile-image'
  });

  return {
    photoUrl: uploaded.secureUrl,
    publicId: uploaded.publicId
  };
}

module.exports = {
  getCloudinaryConfig,
  createSignature,
  uploadMedia,
  uploadGroupTrack,
  uploadPlaylistTrack,
  deleteMedia,
  deleteGroupTrack,
  deletePlaylistTrack,
  uploadProfileImage
};
