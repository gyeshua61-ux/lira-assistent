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

const TRANSITIONS = Object.freeze({
  RECEIVED: new Set(['QUARANTINED', 'FAILED', 'DELETING', 'EXPIRED']),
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
  maxRecordBytes: 1024 * 1024
});

const NOFOLLOW = fsNative.constants.O_NOFOLLOW || 0;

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
    throw new QuarantineError(`INVALID_${field.toUpperCase()}`, `El campo ${field} no es válido.`);
  }
  return value.trim();
}

function safeId(value) {
  return typeof value === 'string' &&
    /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value);
}

function validHash(value) {
  return typeof value === 'string' && /^[a-f0-9]{64}$/i.test(value);
}

function isInside(root, target) {
  const relative = path.relative(root, target);
  return relative === '' ||
    (!relative.startsWith(`..${path.sep}`) && relative !== '..' && !path.isAbsolute(relative));
}

function pathsOverlap(first, second) {
  return isInside(first, second) || isInside(second, first);
}

async function ensurePrivateDirectory(directory) {
  await fs.mkdir(directory, { recursive: true, mode: 0o700 });
  const before = await fs.lstat(directory);
  if (!before.isDirectory() || before.isSymbolicLink()) {
    throw new QuarantineError('UNSAFE_DIRECTORY', 'Se requiere un directorio real, no un enlace simbólico.', 500);
  }
  const real = await fs.realpath(directory);
  const after = await fs.lstat(real);
  if (!after.isDirectory() || after.isSymbolicLink()) {
    throw new QuarantineError('UNSAFE_DIRECTORY', 'El directorio privado no es válido.', 500);
  }
  await fs.chmod(real, 0o700);
  return real;
}

async function fsyncDirectory(directory) {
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
    if (!before.isFile()) throw new QuarantineError('UNSAFE_FILE', 'El recurso no es un archivo regular.', 409);
    const digest = crypto.createHash('sha256');
    for await (const chunk of handle.createReadStream({ autoClose: false })) digest.update(chunk);
    const after = await handle.stat();
    if (before.size !== after.size || before.ino !== after.ino || before.mtimeMs !== after.mtimeMs) {
      throw new QuarantineError('FILE_CHANGED_DURING_HASH', 'El archivo cambió durante la verificación SHA-256.', 409);
    }
    return digest.digest('hex');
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
        throw new QuarantineError('DIRECTORY_LAYOUT_INVALID', 'La estructura de almacenamiento no es segura.', 500);
      }
    }

    directories = { root, incoming, records, locks };
    initialized = true;
    return Object.freeze({ initialized: true });
  }

  function assertInitialized() {
    if (!initialized) {
      throw new QuarantineError('NOT_INITIALIZED', 'Debe inicializarse la cuarentena antes de utilizarla.', 500);
    }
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
    let handle;
    try {
      handle = await fs.open(recordPath(id), fsNative.constants.O_RDONLY | NOFOLLOW);
      const stat = await handle.stat();
      if (!stat.isFile() || stat.size <= 0 || stat.size > DEFAULTS.maxRecordBytes) {
        throw new QuarantineError('UNSAFE_RECORD', 'El registro no es un archivo regular válido.', 500);
      }
      const record = JSON.parse(await handle.readFile('utf8'));
      if (!record || record.id !== id || !safeId(record.id) || !validHash(record.sha256) ||
          !Object.values(STATES).includes(record.state) || typeof record.ownerId !== 'string' || !record.ownerId ||
          !Number.isSafeInteger(record.sizeBytes) || record.sizeBytes <= 0 ||
          !Number.isFinite(Date.parse(record.expiresAt)) || !Array.isArray(record.history)) {
        throw new QuarantineError('RECORD_INVALID', 'El registro de cuarentena no superó la validación.', 500);
      }
      return record;
    } catch (error) {
      if (error.code === 'ENOENT') {
        throw new QuarantineError('JOB_NOT_FOUND', 'No existe ese trabajo de cuarentena.', 404);
      }
      if (error instanceof QuarantineError) throw error;
      throw new QuarantineError('RECORD_CORRUPT', 'El registro de cuarentena no se puede leer.', 500);
    } finally {
      await handle?.close().catch(() => {});
    }
  }
    async function writeRecord(record) {
    const target = recordPath(record.id);
    const temporary = path.join(directories.records, `.${record.id}.${crypto.randomUUID()}.tmp`);
    let handle;
    try {
      handle = await fs.open(temporary, 'wx', 0o600);
      await handle.writeFile(`${JSON.stringify(record, null, 2)}\n`, 'utf8');
      await handle.sync();
      await handle.close();
      handle = null;
      await fs.rename(temporary, target);
      await fsyncDirectory(directories.records);
    } catch (error) {
      await handle?.close().catch(() => {});
      await fs.rm(temporary, { force: true }).catch(() => {});
      throw error;
    }
  }

  // Los bloqueos abandonados nunca se roban automáticamente. El worker debe operar
  // como escritor único por volumen y un operador debe revisar cualquier bloqueo obsoleto.
  async function withLock(id, operation) {
    assertInitialized();
    if (!safeId(id)) throw new QuarantineError('INVALID_JOB_ID', 'El identificador del trabajo no es válido.');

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
          'El trabajo está bloqueado. El bloqueo requiere revisión del proceso propietario.',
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
      await fsyncDirectory(directories.locks).catch(() => {});
    }
  }

  async function verifyOriginal(record) {
    const filePath = originalPath(record.id);
    let stat;
    try {
      stat = await fs.lstat(filePath);
    } catch (error) {
      if (error.code === 'ENOENT') {
        throw new QuarantineError('ORIGINAL_MISSING', 'El archivo original ya no existe.', 409);
      }
      throw error;
    }

    if (!stat.isFile() || stat.isSymbolicLink() || stat.size !== record.sizeBytes) {
      throw new QuarantineError('ORIGINAL_CHANGED', 'El archivo original cambió o no es seguro.', 409);
    }
    if (await hashFile(filePath) !== record.sha256) {
      throw new QuarantineError('HASH_MISMATCH', 'La integridad del archivo original no coincide.', 409);
    }
    return filePath;
  }

  async function transitionLocked(record, nextState, patch = {}) {
    if (!TRANSITIONS[record.state]?.has(nextState)) {
      throw new QuarantineError(
        'INVALID_STATE_TRANSITION',
        `No se permite pasar de ${record.state} a ${nextState}.`,
        409
      );
    }
    const timestamp = new Date(now()).toISOString();
    const updated = {
      ...record,
      ...patch,
      state: nextState,
      updatedAt: timestamp,
      history: [...record.history, { state: nextState, at: timestamp }]
    };
    await writeRecord(updated);
    return updated;
  }

  async function receiveFile({ ownerId, source } = {}) {
    assertInitialized();
    const owner = requireString(ownerId, 'ownerId', DEFAULTS.maxOwnerIdLength);
    if (!source || typeof source.pipe !== 'function' || typeof source[Symbol.asyncIterator] !== 'function') {
      throw new QuarantineError('INVALID_STREAM', 'El archivo debe recibirse mediante un flujo legible.');
    }

    const id = crypto.randomUUID();
    const destination = originalPath(id);
    const digest = crypto.createHash('sha256');
    let receivedBytes = 0;
    const limiter = new Transform({
      transform(chunk, encoding, callback) {
        receivedBytes += chunk.length;
        if (receivedBytes > maxFileBytes) {
          callback(new QuarantineError('FILE_SIZE_LIMIT', 'El archivo supera el tamaño máximo permitido.', 413));
          return;
        }
        digest.update(chunk);
        callback(null, chunk);
      }
    });

    try {
      await pipeline(source, limiter, fsNative.createWriteStream(destination, { flags: 'wx', mode: 0o600 }));
      const fileHandle = await fs.open(destination, 'r+');
      try {
        await fileHandle.sync();
      } finally {
        await fileHandle.close();
      }
      if (receivedBytes <= 0) throw new QuarantineError('EMPTY_FILE', 'No se puede recibir un archivo vacío.');
      const stat = await fs.lstat(destination);
      if (!stat.isFile() || stat.isSymbolicLink() || stat.size !== receivedBytes) {
        throw new QuarantineError('RECEIVE_INTEGRITY_FAILED', 'La copia recibida no superó la verificación.', 500);
      }

      const timestamp = new Date(now()).toISOString();
      const record = {
        id,
        ownerId: owner,
        state: STATES.QUARANTINED,
        sha256: digest.digest('hex'),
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
    if (safe.inspection) {
      safe.inspection = { ...safe.inspection };
      delete safe.inspection.artifactsDirectory;
      delete safe.inspection.artifactsRoot;
    }
    return safe;
  }

  async function getJob(id, ownerId) {
    const owner = requireString(ownerId, 'ownerId', DEFAULTS.maxOwnerIdLength);
    const record = await readRecord(id);
    if (record.ownerId !== owner) {
      throw new QuarantineError('JOB_NOT_FOUND', 'No existe ese trabajo de cuarentena.', 404);
    }
    return sanitizeRecord(record);
  }

  function compactInspection(report, artifactsDirectory, artifactsRoot) {
    return {
      inspector: report.inspector || null,
      version: report.version || null,
      inspectedAt: report.inspectedAt || null,
      sha256: report.sha256,
      fileSizeBytes: report.fileSizeBytes,
      metadata: report.metadata || null,
      validation: report.validation || null,
      artifactsDirectory,
      artifactsRoot,
      error: report.error || null
    };
  }
    async function runInspection(id, runOptions = {}) {
    const inspect = runOptions.inspect || inspector || require('../inspector/inspector').inspectMediaFile;
    if (typeof inspect !== 'function') {
      throw new QuarantineError('INSPECTOR_UNAVAILABLE', 'No está disponible el inspector multimedia.', 500);
    }

    return withLock(id, async () => {
      let record = await readRecord(id);
      if (record.state !== STATES.QUARANTINED) {
        throw new QuarantineError('INVALID_INSPECTION_STATE', 'El archivo no está disponible para inspección.', 409);
      }

      let filePath;
      try {
        filePath = await verifyOriginal(record);
      } catch (error) {
        record = await transitionLocked(record, STATES.FAILED, {
          error: {
            code: error.code || 'ORIGINAL_INTEGRITY_FAILED',
            message: String(error.message || 'No se pudo verificar el archivo original.').slice(0, 500)
          }
        });
        return sanitizeRecord(record);
      }

      record = await transitionLocked(record, STATES.INSPECTING);

      const outputSetting = runOptions.inspectorOutputRoot || process.env.STICKER_INSPECTOR_OUTPUT_DIR;
      let outputRoot;
      try {
        if (typeof outputSetting !== 'string' || !path.isAbsolute(outputSetting)) {
          throw new QuarantineError('INSPECTOR_OUTPUT_CONFIG_REQUIRED', 'STICKER_INSPECTOR_OUTPUT_DIR debe ser una ruta absoluta.', 500);
        }
        if (pathsOverlap(directories.root, path.resolve(outputSetting))) {
          throw new QuarantineError('INSPECTOR_OUTPUT_OVERLAP', 'El directorio de resultados debe estar separado de la cuarentena.', 500);
        }
        outputRoot = await ensurePrivateDirectory(outputSetting);
        if (pathsOverlap(directories.root, outputRoot)) {
          throw new QuarantineError('INSPECTOR_OUTPUT_OVERLAP', 'El directorio de resultados debe estar separado de la cuarentena.', 500);
        }
      } catch (error) {
        record = await transitionLocked(record, STATES.FAILED, {
          error: { code: error.code || 'INSPECTOR_OUTPUT_INVALID', message: String(error.message).slice(0, 500) }
        });
        return sanitizeRecord(record);
      }

      let report;
      try {
        report = await inspect(filePath, {
          ...(runOptions.inspectorOptions || {}),
          jobId: id,
          inputRoot: directories.incoming,
          outputRoot
        });
      } catch (error) {
        record = await transitionLocked(record, STATES.FAILED, {
          error: {
            code: 'INSPECTOR_EXCEPTION',
            message: String(error.message || 'Inspector error').slice(0, 500)
          }
        });
        return sanitizeRecord(record);
      }

      if (!report || report.jobId !== id || report.sha256 !== record.sha256) {
        record = await transitionLocked(record, STATES.FAILED, {
          error: {
            code: 'INSPECTION_REPORT_MISMATCH',
            message: 'El informe no corresponde al archivo original.'
          }
        });
        return sanitizeRecord(record);
      }

      const validation = report.validation || {};
      const metadataValid = report.metadata && typeof report.metadata === 'object' &&
        !Array.isArray(report.metadata) && Array.isArray(report.metadata.audioStreams);
      const technicallyValid = metadataValid && report.state === 'valid' &&
        report.fileSizeBytes === record.sizeBytes &&
        validation.signatureVerified === true &&
        validation.metadataVerified === true &&
        validation.integrityVerified === true &&
        validation.decodingVerified === true &&
        validation.framesExtracted === true &&
        validation.audioExtracted === true;

      if (!technicallyValid) {
        const rejected = ['invalid', 'unsupported', 'corrupted'].includes(report.state);
        record = await transitionLocked(record, rejected ? STATES.REJECTED : STATES.FAILED, {
          inspection: compactInspection(report, null, null),
          error: {
            code: report.error?.code || 'INSPECTION_NOT_VALID',
            message: 'El archivo no superó la inspección técnica.'
          }
        });
        return sanitizeRecord(record);
      }

      try {
        if (!report.artifacts?.directory || !path.isAbsolute(report.artifacts.directory)) {
          throw new QuarantineError('INSPECTION_ARTIFACTS_INVALID', 'El inspector no devolvió una ubicación privada válida.', 409);
        }
        const artifactInputStat = await fs.lstat(report.artifacts.directory);
        if (artifactInputStat.isSymbolicLink() || !artifactInputStat.isDirectory()) {
          throw new QuarantineError('INSPECTION_ARTIFACTS_INVALID', 'Los resultados del inspector deben ser un directorio real.', 409);
        }
        const artifactsDirectory = await fs.realpath(report.artifacts.directory);
        const artifactStat = await fs.lstat(artifactsDirectory);
        if (!artifactStat.isDirectory() || artifactStat.isSymbolicLink() ||
            artifactsDirectory === outputRoot || !isInside(outputRoot, artifactsDirectory)) {
          throw new QuarantineError('INSPECTION_ARTIFACTS_INVALID', 'Los resultados del inspector están fuera del directorio autorizado.', 409);
        }
        await verifyOriginal(record);
        record = await transitionLocked(record, STATES.INSPECTED, {
          inspection: compactInspection(report, artifactsDirectory, outputRoot),
          error: null
        });
      } catch (error) {
        record = await transitionLocked(record, STATES.FAILED, {
          error: { code: error.code || 'ARTIFACT_VALIDATION_FAILED', message: String(error.message).slice(0, 500) }
        });
      }
      return sanitizeRecord(record);
    });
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

  function validateModerationResult(record, result) {
    if (!result || result.sha256 !== record.sha256 || result.complete !== true ||
        !['approved', 'rejected'].includes(result.decision) ||
        typeof result.engine !== 'string' || !result.engine.trim() ||
        typeof result.engineVersion !== 'string' || !result.engineVersion.trim() ||
        !result.checks || typeof result.checks !== 'object' || Array.isArray(result.checks)) {
      return false;
    }

    const audioStreams = record.inspection?.metadata?.audioStreams;
    if (!Array.isArray(audioStreams)) return false;
    const visual = result.checks.visual === 'passed';
    const context = result.checks.context === 'passed';
    const hasAudio = audioStreams.length > 0;
    const audio = hasAudio
      ? result.checks.audio === 'passed'
      : result.checks.audio === 'not_applicable';

    if (result.decision === 'approved') return visual && context && audio;

    return ['passed', 'failed', 'review'].includes(result.checks.visual) &&
      ['passed', 'failed', 'review'].includes(result.checks.context) &&
      (hasAudio
        ? ['passed', 'failed', 'review'].includes(result.checks.audio)
        : result.checks.audio === 'not_applicable');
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

      if (!validateModerationResult(record, result)) {
        record = await transitionLocked(record, STATES.FAILED, {
          moderation: {
            decision: 'incomplete',
            complete: false,
            receivedAt: new Date(now()).toISOString()
          },
          error: {
            code: 'MODERATION_INCOMPLETE_OR_INVALID',
            message: 'La moderación no presentó todas las verificaciones obligatorias.'
          }
        });
        return sanitizeRecord(record);
      }

      const moderation = {
        decision: result.decision,
        complete: true,
        sha256: result.sha256,
        engine: result.engine.slice(0, 120),
        engineVersion: result.engineVersion.slice(0, 80),
        checks: {
          visual: result.checks.visual,
          audio: result.checks.audio,
          context: result.checks.context
        },
        categories: Array.isArray(result.categories)
          ? result.categories.slice(0, 50).map(value => String(value).slice(0, 100))
          : [],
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

      record = await transitionLocked(record,
        result.decision === 'approved' ? STATES.APPROVED : STATES.REJECTED,
        {
          moderation,
          error: result.decision === 'rejected'
            ? { code: 'CONTENT_REJECTED', message: 'El contenido no superó la moderación.' }
            : null
        }
      );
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
      if (record.state !== STATES.APPROVED || !validateModerationResult(record, record.moderation)) {
        throw new QuarantineError('NOT_APPROVED', 'Solo se pueden transferir archivos aprobados con moderación íntegra.', 409);
      }
      if (record.release) {
        throw new QuarantineError('ALREADY_RELEASED', 'El archivo ya fue transferido al almacenamiento definitivo.', 409);
      }

      const source = await verifyOriginal(record);
      const requested = path.resolve(destinationRoot);
      if (pathsOverlap(directories.root, requested)) {
        throw new QuarantineError('DESTINATION_OVERLAP', 'El destino debe estar separado de la cuarentena.');
      }
      const destinationDirectory = await ensurePrivateDirectory(requested);
      if (pathsOverlap(directories.root, destinationDirectory)) {
        throw new QuarantineError('DESTINATION_OVERLAP', 'El destino debe estar separado de la cuarentena.');
      }

      const destination = path.join(destinationDirectory, `${id}.media`);
      const temporary = path.join(destinationDirectory, `.${id}.${crypto.randomUUID()}.tmp`);
      let input;
      let output;
      let temporaryCreated = false;
      let destinationPublished = false;
      try {
        input = await fs.open(source, fsNative.constants.O_RDONLY | NOFOLLOW);
        output = await fs.open(temporary, 'wx', 0o600);
        temporaryCreated = true;

        const sourceBefore = await input.stat();
        if (!sourceBefore.isFile() || sourceBefore.size !== record.sizeBytes) {
          throw new QuarantineError('RELEASE_SOURCE_CHANGED', 'El archivo original cambió antes de transferirse.', 409);
        }

        const buffer = Buffer.allocUnsafe(1024 * 1024);
        const digest = crypto.createHash('sha256');
        let position = 0;
        while (position < record.sizeBytes) {
          const { bytesRead } = await input.read(
            buffer, 0, Math.min(buffer.length, record.sizeBytes - position), position
          );
          if (!bytesRead) {
            throw new QuarantineError('RELEASE_COPY_FAILED', 'La transferencia terminó antes de tiempo.', 500);
          }
          const chunk = buffer.subarray(0, bytesRead);
          digest.update(chunk);
          let offset = 0;
          while (offset < bytesRead) {
            const written = await output.write(buffer, offset, bytesRead - offset, position + offset);
            if (!written.bytesWritten) {
              throw new QuarantineError('RELEASE_COPY_FAILED', 'No se pudo completar la transferencia.', 500);
            }
            offset += written.bytesWritten;
          }
          position += bytesRead;
        }

        const sourceAfter = await input.stat();
        if (sourceBefore.size !== sourceAfter.size || sourceBefore.ino !== sourceAfter.ino ||
            sourceBefore.mtimeMs !== sourceAfter.mtimeMs || digest.digest('hex') !== record.sha256) {
          throw new QuarantineError('RELEASE_HASH_MISMATCH', 'La copia no conserva la integridad original.', 500);
        }
        await output.sync();
        await output.close();
        output = null;
        // link() publica el archivo completo de forma atómica y falla si el destino existe.
        await fs.link(temporary, destination);
        destinationPublished = true;
        await fs.unlink(temporary);
        temporaryCreated = false;
        await fsyncDirectory(destinationDirectory);
      } catch (error) {
        if (temporaryCreated) await fs.rm(temporary, { force: true }).catch(() => {});
        if (destinationPublished) await fs.rm(destination, { force: true }).catch(() => {});
        throw error;
      } finally {
        await input?.close().catch(() => {});
        await output?.close().catch(() => {});
      }

      record = {
        ...record,
        release: {
          fileId: id,
          sha256: record.sha256,
          releasedAt: new Date(now()).toISOString()
        },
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

  async function removeInspectionArtifacts(record, configuredRoot) {
    const artifactsPath = record.inspection?.artifactsDirectory;
    const rootSetting = configuredRoot || record.inspection?.artifactsRoot || process.env.STICKER_INSPECTOR_OUTPUT_DIR;
    if (!artifactsPath || !rootSetting || !path.isAbsolute(rootSetting)) return;

    const root = await fs.realpath(rootSetting).catch(() => null);
    if (!root) return;
    const originalStat = await fs.lstat(artifactsPath).catch(() => null);
    if (!originalStat?.isDirectory() || originalStat.isSymbolicLink()) return;
    const artifact = await fs.realpath(artifactsPath).catch(() => null);
    if (!artifact || artifact === root || !isInside(root, artifact)) return;
    const stat = await fs.lstat(artifact).catch(() => null);
    if (stat?.isDirectory() && !stat.isSymbolicLink()) {
      await fs.rm(artifact, { recursive: true, force: true });
    }
  }

  async function deleteJob(id) {
    return withLock(id, async () => {
      let record = await readRecord(id);
      if (record.state === STATES.DELETED) return sanitizeRecord(record);
      if (record.state !== STATES.DELETING) {
        record = await transitionLocked(record, STATES.DELETING);
      }

      await fs.rm(originalPath(id), { force: true });
      await removeInspectionArtifacts(record);
      record = await transitionLocked(record, STATES.DELETED, {
        deletedAt: new Date(now()).toISOString()
      });
      return sanitizeRecord(record);
    });
  }

  async function purgeExpired() {
    assertInitialized();
    const names = (await fs.readdir(directories.records))
      .filter(name => /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\.json$/i.test(name));
    const results = [];

    for (const name of names) {
      const id = name.slice(0, -5);
      try {
        await withLock(id, async () => {
          let record = await readRecord(id);
          if (record.state === STATES.DELETED) return;
          if (record.state !== STATES.DELETING && Date.parse(record.expiresAt) > now()) return;

          if (record.state !== STATES.DELETING && record.state !== STATES.EXPIRED) {
            if (!TRANSITIONS[record.state]?.has(STATES.EXPIRED)) return;
            record = await transitionLocked(record, STATES.EXPIRED);
          }
          if (record.state === STATES.EXPIRED) {
            record = await transitionLocked(record, STATES.DELETING);
          }
          if (record.state === STATES.DELETING) {
            await fs.rm(originalPath(id), { force: true });
                        await removeInspectionArtifacts(record);
            record = await transitionLocked(record, STATES.DELETED, {
              deletedAt: new Date(now()).toISOString()
            });
          }
          results.push(sanitizeRecord(record));
        });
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
