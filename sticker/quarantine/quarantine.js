'use strict';

const fs = require('node:fs/promises');
const fsNative = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { Transform } = require('node:stream');
const { pipeline } = require('node:stream/promises');

const MAX_RECORD_BYTES = 1024 * 1024;
const MAX_OWNER_ID_LENGTH = 128;
const MAX_FILE_BYTES = 100 * 1024 * 1024;
const NOFOLLOW = fsNative.constants.O_NOFOLLOW || 0;

// Los estados antiguos se reconocen para poder recuperar borradores previos.
// Ninguno de estos estados inicia o ejecuta moderación en esta versión.
const STATES = Object.freeze({
  RECEIVED: 'RECEIVED',
  DRAFT: 'DRAFT',
  QUARANTINED: 'QUARANTINED',
  INSPECTING: 'INSPECTING',
  INSPECTED: 'INSPECTED',
  MODERATING: 'MODERATING',
  PENDING_REVIEW: 'PENDING_REVIEW',
  APPROVED: 'APPROVED',
  REJECTED: 'REJECTED',
  FAILED: 'FAILED',
  EXPIRED: 'EXPIRED',
  DELETING: 'DELETING',
  DELETED: 'DELETED'
});

const VALID_STATES = new Set(Object.values(STATES));
const VIDEO_TYPES = new Set([
  'video/mp4',
  'video/quicktime',
  'video/webm',
  'video/3gpp',
  'video/x-matroska'
]);

class QuarantineError extends Error {
  constructor(code, message, status = 400) {
    super(message);
    this.name = 'QuarantineError';
    this.code = code;
    this.status = status;
  }
}

function requireString(value, field, maximum = 256) {
  if (typeof value !== 'string' || !value.trim() || value.length > maximum) {
    throw new QuarantineError(
      `INVALID_${field.toUpperCase()}`,
      `El campo ${field} no es válido.`
    );
  }
  return value.trim();
}

function isSafeId(value) {
  return typeof value === 'string' &&
    /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value);
}

function isValidHash(value) {
  return typeof value === 'string' && /^[a-f0-9]{64}$/i.test(value);
}

function isInside(root, target) {
  const relative = path.relative(root, target);
  return relative === '' ||
    (!relative.startsWith(`..${path.sep}`) && relative !== '..' && !path.isAbsolute(relative));
}

async function ensurePrivateDirectory(directory) {
  const resolved = path.resolve(directory);
  let stat;

  try {
    stat = await fs.lstat(resolved);
  } catch (error) {
    if (error.code !== 'ENOENT') throw error;

    const parent = path.dirname(resolved);
    let parentStat;
    try {
      parentStat = await fs.lstat(parent);
    } catch {
      throw new QuarantineError(
        'UNSAFE_DIRECTORY_PARENT',
        'El directorio padre del almacenamiento no existe.',
        503
      );
    }

    const parentReal = await fs.realpath(parent);
    if (
      !parentStat.isDirectory() ||
      parentStat.isSymbolicLink() ||
      parentReal !== parent ||
      (parentStat.mode & 0o022) !== 0 ||
      (parentStat.mode & 0o700) !== 0o700
    ) {
      throw new QuarantineError(
        'UNSAFE_DIRECTORY_PARENT',
        'El directorio padre no cumple los permisos privados requeridos.',
        503
      );
    }

    try {
      await fs.mkdir(resolved, { mode: 0o700 });
    } catch (mkdirError) {
      if (mkdirError.code !== 'EEXIST') throw mkdirError;
    }
    stat = await fs.lstat(resolved);
  }

  if (!stat.isDirectory() || stat.isSymbolicLink()) {
    throw new QuarantineError(
      'UNSAFE_DIRECTORY',
      'El almacenamiento debe ser un directorio real.',
      503
    );
  }

  const real = await fs.realpath(resolved);
  if (real !== resolved) {
    throw new QuarantineError(
      'UNSAFE_DIRECTORY',
      'La ruta del almacenamiento contiene una resolución no autorizada.',
      503
    );
  }

  const finalStat = await fs.lstat(real);
  if (
    !finalStat.isDirectory() ||
    finalStat.isSymbolicLink() ||
    (finalStat.mode & 0o077) !== 0 ||
    (finalStat.mode & 0o700) !== 0o700
  ) {
    throw new QuarantineError(
      'UNSAFE_DIRECTORY_PERMISSIONS',
      'El directorio privado debe tener permisos 0700.',
      503
    );
  }

  return real;
}

async function syncDirectory(directory) {
  let handle;
  try {
    handle = await fs.open(directory, fsNative.constants.O_RDONLY);
    await handle.sync();
  } catch (error) {
    if (!['EINVAL', 'ENOTSUP', 'EISDIR', 'EPERM'].includes(error.code)) throw error;
  } finally {
    await handle?.close().catch(() => {});
  }
}

async function hashFile(filePath) {
  const handle = await fs.open(filePath, fsNative.constants.O_RDONLY | NOFOLLOW);
  try {
    const before = await handle.stat();
    if (!before.isFile()) {
      throw new QuarantineError('UNSAFE_FILE', 'El recurso no es un archivo regular.', 409);
    }

    const digest = crypto.createHash('sha256');
    for await (const chunk of handle.createReadStream({ autoClose: false })) {
      digest.update(chunk);
    }

    const after = await handle.stat();
    if (
      before.size !== after.size ||
      before.ino !== after.ino ||
      before.dev !== after.dev ||
      before.mtimeMs !== after.mtimeMs
    ) {
      throw new QuarantineError(
        'FILE_CHANGED_DURING_HASH',
        'El archivo cambió durante la verificación de integridad.',
        409
      );
    }

    return digest.digest('hex');
  } finally {
    await handle.close().catch(() => {});
  }
}

function sanitizeRecord(record) {
  const safe = { ...record };
  delete safe.ownerId;
  delete safe.inspection;
  delete safe.moderation;
  delete safe.release;
  delete safe.filePath;
  return safe;
}

function createQuarantine(options = {}) {
  const rootSetting = options.rootDir || process.env.STICKER_QUARANTINE_DIR;
  if (typeof rootSetting !== 'string' || !path.isAbsolute(rootSetting)) {
    throw new QuarantineError(
      'ROOT_CONFIG_REQUIRED',
      'STICKER_QUARANTINE_DIR debe ser una ruta absoluta.',
      503
    );
  }

  const maxFileBytes = Number.isSafeInteger(options.maxFileBytes) && options.maxFileBytes > 0
    ? Math.min(options.maxFileBytes, MAX_FILE_BYTES)
    : MAX_FILE_BYTES;
  const now = typeof options.now === 'function' ? options.now : () => Date.now();

  let directories = null;
  let initialized = false;

  async function init() {
    if (initialized) return Object.freeze({ initialized: true });

    const root = await ensurePrivateDirectory(path.resolve(rootSetting));
    const incoming = await ensurePrivateDirectory(path.join(root, 'incoming'));
    const records = await ensurePrivateDirectory(path.join(root, 'records'));
    const locks = await ensurePrivateDirectory(path.join(root, 'locks'));

    for (const child of [incoming, records, locks]) {
      if (!isInside(root, child) || child === root) {
        throw new QuarantineError(
          'DIRECTORY_LAYOUT_INVALID',
          'La estructura de almacenamiento no es válida.',
          503
        );
      }
    }

    directories = { root, incoming, records, locks };
    initialized = true;
    return Object.freeze({ initialized: true });
  }

  function assertInitialized() {
    if (!initialized) {
      throw new QuarantineError(
        'NOT_INITIALIZED',
        'Debe inicializarse el almacenamiento antes de utilizarlo.',
        503
      );
    }
  }

  function recordPath(id) {
    if (!isSafeId(id)) {
      throw new QuarantineError('INVALID_JOB_ID', 'El identificador del sticker no es válido.');
    }
    return path.join(directories.records, `${id}.json`);
  }

  function originalPath(id) {
    if (!isSafeId(id)) {
      throw new QuarantineError('INVALID_JOB_ID', 'El identificador del sticker no es válido.');
    }
    return path.join(directories.incoming, `${id}.media`);
  }

  async function readRecord(id) {
    assertInitialized();
    let handle;
    try {
      handle = await fs.open(recordPath(id), fsNative.constants.O_RDONLY | NOFOLLOW);
      const stat = await handle.stat();
      if (!stat.isFile() || stat.size <= 0 || stat.size > MAX_RECORD_BYTES) {
        throw new QuarantineError('UNSAFE_RECORD', 'El registro no es válido.', 500);
      }

      const record = JSON.parse(await handle.readFile('utf8'));
      if (
        !record ||
        record.id !== id ||
        !isSafeId(record.id) ||
        !isValidHash(record.sha256) ||
        !VALID_STATES.has(record.state) ||
        typeof record.ownerId !== 'string' ||
        !record.ownerId ||
        !Number.isSafeInteger(record.sizeBytes) ||
        record.sizeBytes <= 0 ||
        typeof record.createdAt !== 'string' ||
        !Number.isFinite(Date.parse(record.createdAt)) ||
        (record.expiresAt !== null && record.expiresAt !== undefined &&
          !Number.isFinite(Date.parse(record.expiresAt))) ||
        !Array.isArray(record.history)
      ) {
        throw new QuarantineError('RECORD_INVALID', 'El registro no superó la validación.', 500);
      }
      return record;
    } catch (error) {
      if (error.code === 'ENOENT') {
        throw new QuarantineError('JOB_NOT_FOUND', 'No existe ese sticker.', 404);
      }
      if (error instanceof QuarantineError) throw error;
      throw new QuarantineError('RECORD_CORRUPT', 'No se pudo leer el registro del sticker.', 500);
    } finally {
      await handle?.close().catch(() => {});
    }
  }

  async function writeRecord(record) {
    const target = recordPath(record.id);
    const temporary = path.join(
      directories.records,
      `.${record.id}.${crypto.randomUUID()}.tmp`
    );
    let handle;
    try {
      handle = await fs.open(temporary, 'wx', 0o600);
      await handle.writeFile(`${JSON.stringify(record, null, 2)}\n`, 'utf8');
      await handle.sync();
      await handle.close();
      handle = null;
      await fs.rename(temporary, target);
      await syncDirectory(directories.records);
    } catch (error) {
      await handle?.close().catch(() => {});
      await fs.rm(temporary, { force: true }).catch(() => {});
      throw error;
    }
  }

  async function withLock(id, operation) {
    assertInitialized();
    if (!isSafeId(id)) {
      throw new QuarantineError('INVALID_JOB_ID', 'El identificador del sticker no es válido.');
    }

    const lockPath = path.join(directories.locks, `${id}.lock`);
    let lockHandle;
    try {
      lockHandle = await fs.open(lockPath, 'wx', 0o600);
      await lockHandle.writeFile(JSON.stringify({ pid: process.pid, createdAt: now() }));
      await lockHandle.sync();
    } catch (error) {
      await lockHandle?.close().catch(() => {});
      if (error.code === 'EEXIST') {
        throw new QuarantineError(
          'JOB_BUSY_OR_STALE_LOCK',
          'El sticker está siendo modificado. Inténtalo de nuevo.',
          409
        );
      }
      throw error;
    }

    try {
      return await operation();
    } finally {
      await lockHandle.close().catch(() => {});
      await fs.unlink(lockPath).catch(() => {});
      await syncDirectory(directories.locks).catch(() => {});
    }
  }

  async function verifyOriginal(record) {
    const filePath = originalPath(record.id);
    let stat;
    try {
      stat = await fs.lstat(filePath);
    } catch (error) {
      if (error.code === 'ENOENT') {
        throw new QuarantineError('ORIGINAL_MISSING', 'El vídeo original ya no existe.', 404);
      }
      throw error;
    }

    if (!stat.isFile() || stat.isSymbolicLink() || stat.size !== record.sizeBytes) {
      throw new QuarantineError('ORIGINAL_CHANGED', 'El vídeo original cambió o no es seguro.', 409);
    }
    if (await hashFile(filePath) !== record.sha256) {
      throw new QuarantineError('HASH_MISMATCH', 'El vídeo no superó la verificación de integridad.', 409);
    }
    return filePath;
  }

  async function receiveFile({ ownerId, source, contentType = 'video/mp4' } = {}) {
    assertInitialized();
    const owner = requireString(ownerId, 'ownerId', MAX_OWNER_ID_LENGTH);
    const cleanType = String(contentType).split(';')[0].trim().toLowerCase();

    if (!VIDEO_TYPES.has(cleanType)) {
      throw new QuarantineError('INVALID_CONTENT_TYPE', 'El formato del vídeo no está permitido.', 415);
    }
    if (
      !source ||
      typeof source.pipe !== 'function' ||
      typeof source[Symbol.asyncIterator] !== 'function'
    ) {
      throw new QuarantineError('INVALID_STREAM', 'El vídeo debe recibirse como un flujo válido.');
    }

    const id = crypto.randomUUID();
    const destination = originalPath(id);
    const digest = crypto.createHash('sha256');
    let receivedBytes = 0;

    const limiter = new Transform({
      transform(chunk, encoding, callback) {
        receivedBytes += chunk.length;
        if (receivedBytes > maxFileBytes) {
          callback(new QuarantineError(
            'FILE_SIZE_LIMIT',
            'El vídeo supera el límite de 100 MB.',
            413
          ));
          return;
        }
        digest.update(chunk);
        callback(null, chunk);
      }
    });

    try {
      await pipeline(
        source,
        limiter,
        fsNative.createWriteStream(destination, { flags: 'wx', mode: 0o600 })
      );

      const fileHandle = await fs.open(destination, 'r+');
      try {
        await fileHandle.sync();
      } finally {
        await fileHandle.close();
      }

      if (receivedBytes <= 0) {
        throw new QuarantineError('EMPTY_FILE', 'No se puede guardar un vídeo vacío.');
      }

      const stat = await fs.lstat(destination);
      if (!stat.isFile() || stat.isSymbolicLink() || stat.size !== receivedBytes) {
        throw new QuarantineError('RECEIVE_INTEGRITY_FAILED', 'La copia recibida no superó la verificación.', 500);
      }

      const timestamp = new Date(now()).toISOString();
      const record = {
        id,
        ownerId: owner,
        state: STATES.DRAFT,
        sha256: digest.digest('hex'),
        sizeBytes: receivedBytes,
        contentType: cleanType,
        createdAt: timestamp,
        updatedAt: timestamp,
        // Los nuevos borradores permanecen hasta que el usuario los elimine.
        expiresAt: null,
        error: null,
        history: [
          { state: STATES.RECEIVED, at: timestamp },
          { state: STATES.DRAFT, at: timestamp }
        ]
      };

      await writeRecord(record);
      return sanitizeRecord(record);
    } catch (error) {
      await fs.rm(destination, { force: true }).catch(() => {});
      throw error;
    }
  }

  async function getOwnedRecord(id, ownerId) {
    const owner = requireString(ownerId, 'ownerId', MAX_OWNER_ID_LENGTH);
    const record = await readRecord(id);
        if (record.ownerId !== owner) {
      throw new QuarantineError('JOB_NOT_FOUND', 'No existe ese sticker.', 404);
    }
    return record;
  }

  async function getJob(id, ownerId) {
    return sanitizeRecord(await getOwnedRecord(id, ownerId));
  }

  async function listJobs(ownerId, options = {}) {
    assertInitialized();
    const owner = requireString(ownerId, 'ownerId', MAX_OWNER_ID_LENGTH);
    const requestedLimit = Number(options.limit);
    const requestedOffset = Number(options.offset);
    const limit = Number.isInteger(requestedLimit)
      ? Math.max(1, Math.min(requestedLimit, 100))
      : 50;
    const offset = Number.isInteger(requestedOffset)
      ? Math.max(0, requestedOffset)
      : 0;

    const names = (await fs.readdir(directories.records))
      .filter(name => /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\.json$/i.test(name));

    const owned = [];
    for (const name of names) {
      const id = name.slice(0, -5);
      try {
        const record = await readRecord(id);
        if (
          record.ownerId === owner &&
          record.state !== STATES.DELETED &&
          record.state !== STATES.DELETING
        ) {
          owned.push(record);
        }
      } catch (error) {
        if (error.code !== 'JOB_NOT_FOUND') throw error;
      }
    }

    owned.sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt));
    const items = owned.slice(offset, offset + limit).map(sanitizeRecord);
    return {
      items,
      total: owned.length,
      limit,
      offset,
      hasMore: offset + items.length < owned.length
    };
  }

  async function getOriginalFile(id, ownerId) {
    const record = await getOwnedRecord(id, ownerId);
    if (record.state === STATES.DELETED || record.state === STATES.DELETING) {
      throw new QuarantineError('JOB_NOT_FOUND', 'El sticker ya no está disponible.', 404);
    }
    const filePath = await verifyOriginal(record);
    const cleanType = VIDEO_TYPES.has(record.contentType) ? record.contentType : 'video/mp4';
    return {
      filePath,
      sizeBytes: record.sizeBytes,
      contentType: cleanType,
      sha256: record.sha256
    };
  }

  async function deleteJob(id, ownerId) {
    return withLock(id, async () => {
      let record = await getOwnedRecord(id, ownerId);
      if (record.state === STATES.DELETED) return sanitizeRecord(record);

      const timestamp = new Date(now()).toISOString();
      record = {
        ...record,
        state: STATES.DELETING,
        updatedAt: timestamp,
        history: [...record.history, { state: STATES.DELETING, at: timestamp }]
      };
      await writeRecord(record);
      await fs.rm(originalPath(id), { force: true });

      const deletedAt = new Date(now()).toISOString();
      record = {
        ...record,
        state: STATES.DELETED,
        updatedAt: deletedAt,
        deletedAt,
        history: [...record.history, { state: STATES.DELETED, at: deletedAt }]
      };
      await writeRecord(record);
      return sanitizeRecord(record);
    });
  }

  return Object.freeze({
    init,
    receiveFile,
    getJob,
    listJobs,
    getOriginalFile,
    deleteJob,
    states: STATES
  });
}

module.exports = {
  createQuarantine,
  QuarantineError,
  STATES
};
