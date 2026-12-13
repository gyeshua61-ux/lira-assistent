'use strict';

const fs = require('node:fs/promises');
const fsNative = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { Transform } = require('node:stream');
const { pipeline } = require('node:stream/promises');

const STATES = Object.freeze({
  RECEIVED: 'RECEIVED',
  QUARANTINED: 'QUARANTINED',
  INSPECTING: 'INSPECTING',
  INSPECTED: 'INSPECTED',
  MODERATING: 'MODERATING',
  APPROVED: 'APPROVED',
  REJECTED: 'REJECTED',
  FAILED: 'FAILED',
  EXPIRED: 'EXPIRED',
  DELETING: 'DELETING',
  DELETED: 'DELETED'
});

const ALLOWED_TRANSITIONS = Object.freeze({
  RECEIVED: new Set(['QUARANTINED', 'FAILED', 'DELETING']),
  QUARANTINED: new Set(['INSPECTING', 'FAILED', 'DELETING', 'EXPIRED']),
  INSPECTING: new Set(['INSPECTED', 'REJECTED', 'FAILED', 'DELETING', 'EXPIRED']),
  INSPECTED: new Set(['MODERATING', 'FAILED', 'DELETING', 'EXPIRED']),
  MODERATING: new Set(['APPROVED', 'REJECTED', 'FAILED', 'DELETING', 'EXPIRED']),
  APPROVED: new Set(['FAILED', 'DELETING', 'EXPIRED']),
  REJECTED: new Set(['DELETING', 'EXPIRED']),
  FAILED: new Set(['DELETING', 'EXPIRED']),
  EXPIRED: new Set(['DELETING']),
  DELETING: new Set(['DELETED']),
  DELETED: new Set()
});

const DEFAULTS = Object.freeze({
  maxFileBytes: 100 * 1024 * 1024,
  retentionMs: 7 * 24 * 60 * 60 * 1000,
  maxOwnerIdLength: 128,
  lockWaitMs: 5000,
  lockStaleMs: 10 * 60 * 1000
});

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
    throw new QuarantineError('INVALID_' + field.toUpperCase(), `El campo ${field} no es válido.`);
  }
  return value.trim();
}

function safeId(value) {
  return typeof value === 'string' && /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value);
}

function validHash(value) {
  return typeof value === 'string' && /^[a-f0-9]{64}$/i.test(value);
}

function isInside(root, target) {
  const relative = path.relative(root, target);
  return relative === '' || (!relative.startsWith(`..${path.sep}`) && relative !== '..' && !path.isAbsolute(relative));
}

async function ensurePrivateDirectory(directory) {
  await fs.mkdir(directory, { recursive: true, mode: 0o700 });
  const requestedStat = await fs.lstat(directory);
  if (!requestedStat.isDirectory() || requestedStat.isSymbolicLink()) {
    throw new QuarantineError('UNSAFE_DIRECTORY', 'El almacenamiento de cuarentena no es un directorio seguro.', 500);
  }
  const real = await fs.realpath(directory);
  const stat = await fs.lstat(real);
  if (!stat.isDirectory() || stat.isSymbolicLink()) {
    throw new QuarantineError('UNSAFE_DIRECTORY', 'El almacenamiento de cuarentena no es un directorio seguro.', 500);
  }
  await fs.chmod(real, 0o700);
  return real;
}

async function hashFile(filePath) {
  const noFollow = fsNative.constants.O_NOFOLLOW || 0;
  const handle = await fs.open(filePath, fsNative.constants.O_RDONLY | noFollow);
  try {
    const before = await handle.stat();
    if (!before.isFile()) throw new QuarantineError('UNSAFE_FILE', 'El recurso no es un archivo regular.', 409);
    const hash = crypto.createHash('sha256');
    for await (const chunk of handle.createReadStream({ autoClose: false })) hash.update(chunk);
    const after = await handle.stat();
    if (before.size !== after.size || before.ino !== after.ino || before.mtimeMs !== after.mtimeMs) {
      throw new QuarantineError('FILE_CHANGED_DURING_HASH', 'El archivo cambió durante la comprobación de integridad.', 409);
    }
    return hash.digest('hex');
  } finally {
    await handle.close().catch(() => {});
  }
}

function createQuarantine(options = {}) {
  const rootSetting = options.rootDir || process.env.STICKER_QUARANTINE_DIR;
  if (typeof rootSetting !== 'string' || !path.isAbsolute(rootSetting)) {
    throw new QuarantineError('ROOT_CONFIG_REQUIRED', 'STICKER_QUARANTINE_DIR debe ser una ruta absoluta.', 500);
  }

  const maxFileBytes = Number.isSafeInteger(options.maxFileBytes) && options.maxFileBytes > 0
    ? Math.min(options.maxFileBytes, DEFAULTS.maxFileBytes)
    : DEFAULTS.maxFileBytes;
  const retentionMs = Number.isSafeInteger(options.retentionMs) && options.retentionMs > 0
    ? options.retentionMs
    : DEFAULTS.retentionMs;
  const now = typeof options.now === 'function' ? options.now : () => Date.now();
  const inspector = options.inspector || null;
  let directories;
  let initialized = false;

  async function init() {
    if (initialized) return publicPaths();
    const root = await ensurePrivateDirectory(path.resolve(rootSetting));
    const incoming = await ensurePrivateDirectory(path.join(root, 'incoming'));
    const records = await ensurePrivateDirectory(path.join(root, 'records'));
    const locks = await ensurePrivateDirectory(path.join(root, 'locks'));
    directories = { root, incoming, records, locks };
    initialized = true;
    return publicPaths();
  }

  function assertInitialized() {
    if (!initialized) throw new QuarantineError('NOT_INITIALIZED', 'Debe inicializarse la cuarentena primero.', 500);
  }

  function publicPaths() {
    assertInitialized();
    return Object.freeze({ initialized: true });
  }

  function recordPath(id) {
    if (!safeId(id)) throw new QuarantineError('INVALID_JOB_ID', 'El identificador del trabajo no es válido.');
    return path.join(directories.records, `${id}.json`);
  }

  function originalPath(id) {
    if (!safeId(id)) throw new QuarantineError('INVALID_JOB_ID', 'El identificador del trabajo no es válido.');
    return path.join(directories.incoming, `${id}.media`);
  }

  async function readRecord(id) {
    assertInitialized();
    let data;
    const target = recordPath(id);
    let handle;
    try {
      handle = await fs.open(target, fsNative.constants.O_RDONLY | (fsNative.constants.O_NOFOLLOW || 0));
      const stat = await handle.stat();
      if (!stat.isFile()) throw new QuarantineError('UNSAFE_RECORD', 'El registro no es un archivo regular.', 500);
      data = JSON.parse(await handle.readFile('utf8'));
    } catch (error) {
      if (error.code === 'ENOENT') throw new QuarantineError('JOB_NOT_FOUND', 'No existe ese trabajo de cuarentena.', 404);
      if (error instanceof QuarantineError) throw error;
      throw new QuarantineError('RECORD_CORRUPT', 'El registro de cuarentena no se puede leer.', 500);
    } finally {
      await handle?.close().catch(() => {});
    }
    if (data.id !== id || !safeId(data.id) || !validHash(data.sha256) ||
        !Object.values(STATES).includes(data.state) ||
        typeof data.ownerId !== 'string' || !data.ownerId ||
        !Number.isSafeInteger(data.sizeBytes) || data.sizeBytes <= 0 ||
        !Number.isFinite(Date.parse(data.expiresAt))) {
      throw new QuarantineError('RECORD_INVALID', 'El registro de cuarentena no superó la validación.', 500);
    }
    return data;
  }

  async function writeRecord(record) {
    const target = recordPath(record.id);
    const temporary = path.join(directories.records, `.${record.id}.${crypto.randomUUID()}.tmp`);
    const handle = await fs.open(temporary, 'wx', 0o600);
    try {
      await handle.writeFile(`${JSON.stringify(record, null, 2)}\n`, 'utf8');
      await handle.sync();
      await handle.close();
    } catch (error) {
      await handle.close().catch(() => {});
      await fs.rm(temporary, { force: true }).catch(() => {});
      throw error;
    }
    await fs.rename(temporary, target);
  }

  async function withLock(id, operation) {
    assertInitialized();
    if (!safeId(id)) throw new QuarantineError('INVALID_JOB_ID', 'El identificador del trabajo no es válido.');
    const lockPath = path.join(directories.locks, `${id}.lock`);
    const started = now();
    let handle;
    while (!handle) {
      try {
        handle = await fs.open(lockPath, 'wx', 0o600);
        try {
          await handle.writeFile(JSON.stringify({ pid: process.pid, createdAt: now() }));
        } catch (error) {
          await handle.close().catch(() => {});
          handle = null;
          await fs.unlink(lockPath).catch(() => {});
          throw error;
        }
      } catch (error) {
        if (error.code !== 'EEXIST') throw error;
        try {
          const stat = await fs.stat(lockPath);
          if (now() - stat.mtimeMs > DEFAULTS.lockStaleMs) {
            await fs.unlink(lockPath).catch(() => {});
            continue;
          }
        } catch (statError) {
          if (statError.code === 'ENOENT') continue;
          throw statError;
        }
        if (now() - started >= DEFAULTS.lockWaitMs) {
          throw new QuarantineError('JOB_BUSY', 'El trabajo está siendo procesado por otra operación.', 409);
        }
        await new Promise(resolve => setTimeout(resolve, 40));
      }
    }
    try {
      return await operation();
    } finally {
      await handle.close().catch(() => {});
      await fs.unlink(lockPath).catch(() => {});
    }
}
    async function verifyOriginal(record) {
    const filePath = originalPath(record.id);
    let stat;
    try {
      stat = await fs.lstat(filePath);
    } catch (error) {
      if (error.code === 'ENOENT') throw new QuarantineError('ORIGINAL_MISSING', 'El archivo original ya no existe.', 409);
      throw error;
    }
    if (!stat.isFile() || stat.isSymbolicLink() || stat.size !== record.sizeBytes) {
      throw new QuarantineError('ORIGINAL_CHANGED', 'El archivo original cambió o no es seguro.', 409);
    }
    const actualHash = await hashFile(filePath);
    if (actualHash !== record.sha256) {
      throw new QuarantineError('HASH_MISMATCH', 'La integridad del archivo original no coincide.', 409);
    }
    return filePath;
  }

  async function transitionLocked(record, nextState, patch = {}) {
    const allowed = ALLOWED_TRANSITIONS[record.state];
    if (!allowed || !allowed.has(nextState)) {
      throw new QuarantineError('INVALID_STATE_TRANSITION', `No se permite pasar de ${record.state} a ${nextState}.`, 409);
    }
    const updated = {
      ...record,
      ...patch,
      state: nextState,
      updatedAt: new Date(now()).toISOString(),
      history: [...record.history, { state: nextState, at: new Date(now()).toISOString() }]
    };
    await writeRecord(updated);
    return updated;
  }

  async function receiveFile({ ownerId, source }) {
    assertInitialized();
    const owner = requireString(ownerId, 'ownerId', DEFAULTS.maxOwnerIdLength);
    if (!source || typeof source.pipe !== 'function' || typeof source[Symbol.asyncIterator] !== 'function') {
      throw new QuarantineError('INVALID_STREAM', 'El archivo debe recibirse como un flujo legible.');
    }

    const id = crypto.randomUUID();
    const destination = originalPath(id);
    const hash = crypto.createHash('sha256');
    let receivedBytes = 0;
    const limiter = new Transform({
      transform(chunk, encoding, callback) {
        receivedBytes += chunk.length;
        if (receivedBytes > maxFileBytes) {
          callback(new QuarantineError('FILE_SIZE_LIMIT', 'El archivo supera el tamaño máximo permitido.', 413));
          return;
        }
        hash.update(chunk);
        callback(null, chunk);
      }
    });

    try {
      await pipeline(source, limiter, fsNative.createWriteStream(destination, { flags: 'wx', mode: 0o600 }));
      const durableFile = await fs.open(destination, 'r+');
      try { await durableFile.sync(); } finally { await durableFile.close(); }
      if (receivedBytes <= 0) throw new QuarantineError('EMPTY_FILE', 'No se puede recibir un archivo vacío.');
      const digest = hash.digest('hex');
      const stat = await fs.lstat(destination);
      if (!stat.isFile() || stat.isSymbolicLink() || stat.size !== receivedBytes) {
        throw new QuarantineError('RECEIVE_INTEGRITY_FAILED', 'No se pudo verificar la copia recibida.', 500);
      }
      const timestamp = new Date(now()).toISOString();
      const record = {
        id,
        ownerId: owner,
        state: STATES.QUARANTINED,
        sha256: digest,
        sizeBytes: receivedBytes,
        createdAt: timestamp,
        updatedAt: timestamp,
        expiresAt: new Date(now() + retentionMs).toISOString(),
        inspection: null,
        moderation: null,
        release: null,
        error: null,
        history: [
          { state: STATES.RECEIVED, at: timestamp },
          { state: STATES.QUARANTINED, at: timestamp }
        ]
      };
      await writeRecord(record);
      return sanitizeRecord(record);
    } catch (error) {
      await fs.rm(destination, { force: true }).catch(() => {});
      throw error;
    }
  }

  function sanitizeRecord(record) {
    const { ownerId, ...safe } = record;
    if (safe.inspection?.artifactsDirectory || safe.inspection?.artifactsRoot) {
      safe.inspection = { ...safe.inspection };
      delete safe.inspection.artifactsDirectory;
      delete safe.inspection.artifactsRoot;
    }
    return safe;
  }

  async function getJob(id, ownerId) {
    const record = await readRecord(id);
    if (ownerId !== undefined && record.ownerId !== ownerId) {
      throw new QuarantineError('JOB_NOT_FOUND', 'No existe ese trabajo de cuarentena.', 404);
    }
    return sanitizeRecord(record);
  }

  async function runInspection(id, options = {}) {
    if (!safeId(id)) throw new QuarantineError('INVALID_JOB_ID', 'El identificador del trabajo no es válido.');
    let inspect = options.inspect || inspector;
    if (!inspect) inspect = require('../inspector/inspector').inspectMediaFile;
    if (typeof inspect !== 'function') {
      throw new QuarantineError('INSPECTOR_UNAVAILABLE', 'No se configuró el inspector multimedia.', 500);
    }
    return withLock(id, async () => {
      let record = await readRecord(id);
      if (record.state !== STATES.QUARANTINED) {
        throw new QuarantineError('INVALID_INSPECTION_STATE', 'El archivo no está disponible para inspección.', 409);
      }
      const filePath = await verifyOriginal(record);
      record = await transitionLocked(record, STATES.INSPECTING);
      let report;
      try {
        report = await inspect(filePath, {
          ...(options.inspectorOptions || {}),
          jobId: id,
          inputRoot: directories.incoming,
          outputRoot: options.inspectorOutputRoot || process.env.STICKER_INSPECTOR_OUTPUT_DIR
        });
      } catch (error) {
        record = await transitionLocked(record, STATES.FAILED, {
          error: { code: 'INSPECTOR_EXCEPTION', message: String(error.message || 'Inspector error').slice(0, 500) }
        });
        return sanitizeRecord(record);
      }

      const reportMatches = report && report.jobId === id && report.sha256 === record.sha256;
      if (!reportMatches) {
        record = await transitionLocked(record, STATES.FAILED, {
          error: { code: 'INSPECTION_REPORT_MISMATCH', message: 'El informe no corresponde al archivo original.' }
        });
        return sanitizeRecord(record);
      }
      if (report.state !== 'valid' || report.fileSizeBytes !== record.sizeBytes ||
          report.validation?.signatureVerified !== true ||
          report.validation?.metadataVerified !== true ||
          report.validation?.integrityVerified !== true ||
          report.validation?.decodingVerified !== true) {
        const rejected = ['invalid', 'unsupported', 'corrupted'].includes(report.state);
        record = await transitionLocked(record, rejected ? STATES.REJECTED : STATES.FAILED, {
          inspection: compactInspection(report),
          error: { code: report.error?.code || 'INSPECTION_NOT_VALID', message: 'El archivo no superó la inspección técnica.' }
        });
        return sanitizeRecord(record);
      }
      const artifactsRootSetting = options.inspectorOutputRoot || process.env.STICKER_INSPECTOR_OUTPUT_DIR;
      let artifactsDirectory = null;
      let artifactsRoot = null;
      try {
        if (!artifactsRootSetting || !path.isAbsolute(artifactsRootSetting) ||
            typeof report.artifacts?.directory !== 'string' || !path.isAbsolute(report.artifacts.directory)) {
          throw new QuarantineError('INSPECTION_ARTIFACTS_INVALID', 'El inspector no devolvió un directorio de resultados válido.', 409);
        }
        artifactsRoot = await fs.realpath(artifactsRootSetting);
        artifactsDirectory = await fs.realpath(report.artifacts.directory);
        const artifactStat = await fs.lstat(artifactsDirectory);
        if (!artifactStat.isDirectory() || artifactStat.isSymbolicLink() ||
            artifactsDirectory === artifactsRoot || !isInside(artifactsRoot, artifactsDirectory)) {
          throw new QuarantineError('INSPECTION_ARTIFACTS_INVALID', 'Los resultados del inspector están fuera del almacenamiento autorizado.', 409);
        }
        await verifyOriginal(record);
      } catch (error) {
        record = await transitionLocked(record, STATES.FAILED, {
          error: { code: error.code || 'INTEGRITY_CHECK_FAILED', message: error.message }
        });
        return sanitizeRecord(record);
      }
      report.artifacts.directory = artifactsDirectory;
      report.artifacts.root = artifactsRoot;
      record = await transitionLocked(record, STATES.INSPECTED, { inspection: compactInspection(report), error: null });
      return sanitizeRecord(record);
    });
  }

  function compactInspection(report) {
    return {
      inspector: report.inspector || null,
      version: report.version || null,
      inspectedAt: report.inspectedAt || null,
      sha256: report.sha256,
      fileSizeBytes: report.fileSizeBytes,
      metadata: report.metadata || null,
      validation: report.validation || null,
      artifactsDirectory: typeof report.artifacts?.directory === 'string' ? report.artifacts.directory : null,
            artifactsRoot: typeof report.artifacts?.root === 'string' ? report.artifacts.root : null,
      error: report.error || null
    };
  }

  async function beginModeration(id) {
    return withLock(id, async () => {
      let record = await readRecord(id);
      if (record.state !== STATES.INSPECTED) {
        throw new QuarantineError('INVALID_MODERATION_STATE', 'El archivo no está listo para moderación.', 409);
      }
      try {
        await verifyOriginal(record);
      } catch (error) {
        record = await transitionLocked(record, STATES.FAILED, {
          error: { code: error.code || 'INTEGRITY_CHECK_FAILED', message: error.message }
        });
        return sanitizeRecord(record);
      }
      record = await transitionLocked(record, STATES.MODERATING);
      return sanitizeRecord(record);
    });
  }

  async function recordModeration(id, result) {
    return withLock(id, async () => {
      let record = await readRecord(id);
      if (record.state !== STATES.MODERATING) {
        throw new QuarantineError('INVALID_MODERATION_STATE', 'El archivo no está en moderación.', 409);
      }
      try {
        await verifyOriginal(record);
      } catch (error) {
        record = await transitionLocked(record, STATES.FAILED, {
          error: { code: error.code || 'INTEGRITY_CHECK_FAILED', message: error.message }
        });
        return sanitizeRecord(record);
      }
      const hashMatches = result && result.sha256 === record.sha256;
      const complete = result?.complete === true;
      const decision = result?.decision;
      if (!hashMatches || !complete || !['approved', 'rejected'].includes(decision)) {
        record = await transitionLocked(record, STATES.FAILED, {
          moderation: { decision: 'incomplete', complete: false, receivedAt: new Date(now()).toISOString() },
          error: { code: 'MODERATION_INCOMPLETE', message: 'La moderación no produjo un resultado completo y verificable.' }
        });
        return sanitizeRecord(record);
      }
      const moderation = {
        decision,
        complete: true,
        sha256: result.sha256,
        categories: Array.isArray(result.categories) ? result.categories.slice(0, 50).map(v => String(v).slice(0, 100)) : [],
        provider: typeof result.provider === 'string' ? result.provider.slice(0, 100) : null,
        completedAt: new Date(now()).toISOString()
      };
      try {
        await verifyOriginal(record);
      } catch (error) {
        record = await transitionLocked(record, STATES.FAILED, {
          error: { code: error.code || 'INTEGRITY_CHECK_FAILED', message: error.message }
        });
        return sanitizeRecord(record);
      }
      record = await transitionLocked(record, decision === 'approved' ? STATES.APPROVED : STATES.REJECTED, {
        moderation,
        error: decision === 'rejected' ? { code: 'CONTENT_REJECTED', message: 'El contenido no superó la moderación.' } : null
      });
      return sanitizeRecord(record);
    });
  }

  async function releaseApproved(id, destinationRoot) {
    assertInitialized();
    if (typeof destinationRoot !== 'string' || !path.isAbsolute(destinationRoot)) {
      throw new QuarantineError('INVALID_DESTINATION', 'El destino definitivo debe ser una ruta absoluta.');
    }
    return withLock(id, async () => {
      let record = await readRecord(id);
      if (record.state !== STATES.APPROVED) {
        throw new QuarantineError('NOT_APPROVED', 'Solo se pueden transferir archivos aprobados.', 409);
      }
      let source;
      try {
        source = await verifyOriginal(record);
      } catch (error) {
        await transitionLocked(record, STATES.FAILED, {
          error: { code: error.code || 'INTEGRITY_CHECK_FAILED', message: error.message }
        });
        throw error;
      }
      const requestedDestination = path.resolve(destinationRoot);
      if (isInside(directories.root, requestedDestination) || isInside(requestedDestination, directories.root)) {
        throw new QuarantineError('DESTINATION_OVERLAP', 'El almacenamiento definitivo debe estar separado de la cuarentena.');
      }
      const destinationDirectory = await ensurePrivateDirectory(requestedDestination);
      if (isInside(directories.root, destinationDirectory) || isInside(destinationDirectory, directories.root)) {
        throw new QuarantineError('DESTINATION_OVERLAP', 'El almacenamiento definitivo debe estar separado de la cuarentena.');
      }
      const destination = path.join(destinationDirectory, `${id}.media`);
      let input;
      let output;
      let destinationCreated = false;
      try {
        input = await fs.open(source, fsNative.constants.O_RDONLY | (fsNative.constants.O_NOFOLLOW || 0));
        output = await fs.open(destination, 'wx', 0o600);
        destinationCreated = true;
        const buffer = Buffer.allocUnsafe(1024 * 1024);
        let position = 0;
        const hash = crypto.createHash('sha256');
        while (position < record.sizeBytes) {
          const { bytesRead } = await input.read(buffer, 0, Math.min(buffer.length, record.sizeBytes - position), position);
          if (bytesRead <= 0) throw new QuarantineError('RELEASE_COPY_FAILED', 'La transferencia terminó antes de tiempo.', 500);
          hash.update(buffer.subarray(0, bytesRead));
          let written = 0;
          while (written < bytesRead) {
            const result = await output.write(buffer, written, bytesRead - written, position + written);
            if (!result.bytesWritten) throw new QuarantineError('RELEASE_COPY_FAILED', 'No se pudo completar la transferencia.', 500);
            written += result.bytesWritten;
          }
          position += bytesRead;
        }
        await output.sync();
        if (hash.digest('hex') !== record.sha256) throw new QuarantineError('RELEASE_HASH_MISMATCH', 'La copia definitiva no conserva el hash original.', 500);
      } catch (error) {
        if (destinationCreated) await fs.rm(destination, { force: true }).catch(() => {});
        throw error;
      } finally {
        await input?.close().catch(() => {});
        await output?.close().catch(() => {});
      }
      record = {
        ...record,
        release: { fileId: id, sha256: record.sha256, releasedAt: new Date(now()).toISOString() },
        updatedAt: new Date(now()).toISOString()
      };
      try {
        await writeRecord(record);
      } catch (error) {
        await fs.rm(destination, { force: true }).catch(() => {});
        throw error;
      }
      return sanitizeRecord(record);
    });
  }

  async function deleteJob(id, options = {}) {
    return withLock(id, async () => {
      let record = await readRecord(id);
      if (record.state === STATES.DELETED) return sanitizeRecord(record);
      if (record.state !== STATES.DELETING) {
        record = await transitionLocked(record, STATES.DELETING);
      }
      await fs.rm(originalPath(id), { force: true });
      const artifactsRootSetting = options.artifactsRoot || record.inspection?.artifactsRoot || process.env.STICKER_INSPECTOR_OUTPUT_DIR;
      if (record.inspection?.artifactsDirectory && artifactsRootSetting && path.isAbsolute(artifactsRootSetting)) {
        const artifactDirectory = path.resolve(record.inspection.artifactsDirectory);
        const root = await fs.realpath(artifactsRootSetting).catch(() => null);
        if (root && artifactDirectory !== root && isInside(root, artifactDirectory)) {
          const artifactStat = await fs.lstat(artifactDirectory).catch(() => null);
          if (artifactStat?.isDirectory() && !artifactStat.isSymbolicLink()) {
            await fs.rm(artifactDirectory, { recursive: true, force: true });
          }
        }
      }
      record = await transitionLocked(record, STATES.DELETED, { deletedAt: new Date(now()).toISOString() });
      return sanitizeRecord(record);
    });
  }

  async function purgeExpired() {
    assertInitialized();
    const names = (await fs.readdir(directories.records)).filter(name => /^[0-9a-f-]{36}\.json$/i.test(name));
    const results = [];
    for (const name of names) {
      const id = name.slice(0, -5);
      try {
        const record = await readRecord(id);
        if (record.state === STATES.DELETING) {
          results.push(await deleteJob(id));
          continue;
        }
        if (record.state !== STATES.DELETED && Date.parse(record.expiresAt) <= now()) {
          await withLock(id, async () => {
            let current = await readRecord(id);
            if (current.state !== STATES.DELETED && current.state !== STATES.DELETING && Date.parse(current.expiresAt) <= now()) {
              if (ALLOWED_TRANSITIONS[current.state].has(STATES.EXPIRED)) {
                current = await transitionLocked(current, STATES.EXPIRED);
              }
            }
          });
          const latest = await readRecord(id);
          if (latest.state === STATES.EXPIRED) results.push(await deleteJob(id));
        }
      } catch (error) {
        results.push({ id, error: error.code || 'PURGE_FAILED' });
      }
    }
    return results;
  }

  return Object.freeze({
    init,
    receiveFile,
    getJob,
    runInspection,
    beginModeration,
    recordModeration,
    releaseApproved,
    deleteJob,
    purgeExpired,
    states: STATES
  });
}

module.exports = { createQuarantine, QuarantineError, STATES };
