'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');
const { Readable } = require('node:stream');

const {
  createQuarantine,
  QuarantineError,
  STATES
} = require('../quarantine');

async function harness(t, options = {}) {
  const base = await fs.mkdtemp(path.join(os.tmpdir(), 'lira-quarantine-'));
  const rootDir = path.join(base, 'quarantine');
  const outputRoot = path.join(base, 'inspection-output');
  const destinationRoot = path.join(base, 'published');

  let clock = 1_800_000_000_000;

  const quarantine = createQuarantine({
    rootDir,
    maxFileBytes: options.maxFileBytes,
    retentionMs: options.retentionMs,
    now: () => clock
  });

  await quarantine.init();

  t.after(async () => {
    await fs.rm(base, { recursive: true, force: true });
  });

  return {
    base,
    rootDir,
    outputRoot,
    destinationRoot,
    quarantine,
    setTime(value) {
      clock = value;
    },
    advanceTime(milliseconds) {
      clock += milliseconds;
    }
  };
}

function streamOf(value) {
  return Readable.from([Buffer.from(value)]);
}

async function receive(h, content = 'contenido multimedia de prueba') {
  return h.quarantine.receiveFile({
    ownerId: 'user-test-001',
    source: streamOf(content)
  });
}

async function validInspection(file, options) {
  const directory = path.join(
    options.outputRoot,
    `artifacts-${options.jobId}`
  );

  await fs.mkdir(directory, {
    recursive: true,
    mode: 0o700
  });
  await fs.chmod(directory, 0o700);

  const snapshot = path.join(directory, 'source.media');
  await fs.copyFile(file, snapshot);
  await fs.chmod(snapshot, 0o600);

  const frame = path.join(directory, 'frame-0001.jpg');
  await fs.writeFile(frame, 'fotograma de prueba');
  await fs.chmod(frame, 0o600);

  const fileStat = await fs.stat(file);

  return {
    inspector: 'LIRA_TEST_INSPECTOR',
    version: 1,
    jobId: options.jobId,
    state: 'valid',
    sha256: await hashForTest(file),
    fileSizeBytes: fileStat.size,
    metadata: {
      durationSeconds: 2,
      videoStreams: [{ codec: 'h264' }],
      audioStreams: []
    },
    artifacts: {
      directory,
      snapshot,
      frames: [],
      audioSegments: [],
      extractedBytes: 0
    },
    validation: {
      signatureVerified: true,
      metadataVerified: true,
      decodingVerified: true,
      integrityVerified: true,
      framesExtracted: true,
      audioExtracted: true
    }
  };
}

async function hashForTest(file) {
  const crypto = require('node:crypto');
  const content = await fs.readFile(file);
  return crypto.createHash('sha256').update(content).digest('hex');
}

async function inspectJob(h, job, customInspector) {
  return h.quarantine.runInspection(job.id, {
    inspectorOutputRoot: h.outputRoot,
    inspect: customInspector || validInspection
  });
}

async function prepareModeration(h, job, customInspector) {
  const inspected = await inspectJob(h, job, customInspector);
  assert.equal(inspected.state, STATES.INSPECTED);

  return h.quarantine.beginModeration(job.id);
}

function approvedModeration(sha256, overrides = {}) {
  return {
    sha256,
    complete: true,
    decision: 'approved',
    engine: 'LIRA_TEST_MODERATION',
    engineVersion: '1.0.0',
    checks: {
      visual: 'passed',
      secondaryVisual: 'passed',
      audio: 'not_applicable',
      context: 'passed'
    },
    ...overrides
  };
}

test('createQuarantine exige una ruta absoluta', () => {
  assert.throws(
    () => createQuarantine({ rootDir: 'relative/quarantine' }),
    error => error instanceof QuarantineError &&
      error.code === 'ROOT_CONFIG_REQUIRED'
  );
});

test('init crea los directorios privados requeridos', async t => {
  const h = await harness(t);

  for (const name of ['incoming', 'records', 'locks']) {
    const stat = await fs.stat(path.join(h.rootDir, name));
    assert.equal(stat.isDirectory(), true);
  }
});

test('init rechaza un directorio raíz existente con permisos amplios sin modificarlos', async t => {
  const base = await fs.mkdtemp(path.join(os.tmpdir(), 'lira-quarantine-permissions-'));
  t.after(async () => {
    await fs.rm(base, { recursive: true, force: true });
  });

  const rootDir = path.join(base, 'quarantine');
  await fs.mkdir(rootDir);
  await fs.chmod(rootDir, 0o755);

  const quarantine = createQuarantine({ rootDir });

  await assert.rejects(
    quarantine.init(),
    error => error.code === 'UNSAFE_DIRECTORY_PERMISSIONS'
  );

  const mode = (await fs.stat(rootDir)).mode & 0o777;
  assert.equal(mode, 0o755);
});

test('init puede ejecutarse más de una vez', async t => {
  const h = await harness(t);

  const result = await h.quarantine.init();
  assert.deepEqual(result, { initialized: true });
});

test('receiveFile guarda el archivo y calcula SHA-256', async t => {
  const h = await harness(t);
  const content = 'video de prueba';

  const job = await receive(h, content);
  const stored = await fs.readFile(
    path.join(h.rootDir, 'incoming', `${job.id}.media`)
  );

  assert.equal(job.state, STATES.QUARANTINED);
  assert.equal(job.sizeBytes, Buffer.byteLength(content));
  assert.match(job.sha256, /^[a-f0-9]{64}$/);
  assert.equal(stored.toString(), content);
});

test('receiveFile no devuelve ownerId en el registro público', async t => {
  const h = await harness(t);
  const job = await receive(h);

  assert.equal(Object.hasOwn(job, 'ownerId'), false);
});

test('receiveFile rechaza un archivo vacío', async t => {
  const h = await harness(t);

  await assert.rejects(
    h.quarantine.receiveFile({
      ownerId: 'user-test-001',
      source: Readable.from([])
    }),
    error => error.code === 'EMPTY_FILE'
  );
});

test('receiveFile rechaza archivos por encima del límite', async t => {
  const h = await harness(t, { maxFileBytes: 3 });

  await assert.rejects(
    h.quarantine.receiveFile({
      ownerId: 'user-test-001',
      source: streamOf('1234')
    }),
    error => error.code === 'FILE_SIZE_LIMIT'
  );

  const incoming = await fs.readdir(path.join(h.rootDir, 'incoming'));
  assert.equal(incoming.length, 0);
});

test('receiveFile exige ownerId válido', async t => {
  const h = await harness(t);

  await assert.rejects(
    h.quarantine.receiveFile({
      ownerId: '',
      source: streamOf('contenido')
    }),
    error => error.code === 'INVALID_OWNERID'
  );
});

test('getJob permite consultar al propietario correcto', async t => {
  const h = await harness(t);
  const job = await receive(h);

  const found = await h.quarantine.getJob(job.id, 'user-test-001');

  assert.equal(found.id, job.id);
  assert.equal(found.state, STATES.QUARANTINED);
});

test('getJob oculta el trabajo a otro propietario', async t => {
  const h = await harness(t);
  const job = await receive(h);

  await assert.rejects(
    h.quarantine.getJob(job.id, 'otro-usuario'),
    error => error.code === 'JOB_NOT_FOUND' && error.status === 404
  );
});

test('getJob rechaza identificadores inválidos', async t => {
  const h = await harness(t);

  await assert.rejects(
    h.quarantine.getJob('../registro', 'user-test-001'),
    error => error.code === 'INVALID_JOB_ID'
  );
});
test('runInspection exige un trabajo en estado QUARANTINED', async t => {
  const h = await harness(t);
  const job = await receive(h);

  await assert.rejects(
    h.quarantine.runInspection('no-es-un-uuid', {
      inspectorOutputRoot: h.outputRoot,
      inspect: validInspection
    }),
    error => error.code === 'INVALID_JOB_ID'
  );

  await inspectJob(h, job);

  await assert.rejects(
    h.quarantine.runInspection(job.id, {
      inspectorOutputRoot: h.outputRoot,
      inspect: validInspection
    }),
    error => error.code === 'INVALID_INSPECTION_STATE'
  );
});

test('runInspection acepta un informe técnico íntegro', async t => {
  const h = await harness(t);
  const job = await receive(h);

  const result = await inspectJob(h, job);

  assert.equal(result.state, STATES.INSPECTED);
  assert.equal(result.inspection.sha256, job.sha256);
  assert.equal(result.inspection.validation.decodingVerified, true);
});

test('runInspection falla si el informe pertenece a otro trabajo', async t => {
  const h = await harness(t);
  const job = await receive(h);

  const result = await inspectJob(h, job, async (file, options) => {
    const report = await validInspection(file, options);
    report.jobId = '00000000-0000-4000-8000-000000000000';
    return report;
  });

  assert.equal(result.state, STATES.FAILED);
  assert.equal(result.error.code, 'INSPECTION_REPORT_MISMATCH');
});

test('runInspection falla si cambia el SHA-256 informado', async t => {
  const h = await harness(t);
  const job = await receive(h);

  const result = await inspectJob(h, job, async (file, options) => {
    const report = await validInspection(file, options);
    report.sha256 = 'a'.repeat(64);
    return report;
  });

  assert.equal(result.state, STATES.FAILED);
  assert.equal(result.error.code, 'INSPECTION_REPORT_MISMATCH');
});

test('runInspection falla de forma cerrada ante una excepción', async t => {
  const h = await harness(t);
  const job = await receive(h);

  const result = await inspectJob(h, job, async () => {
    throw new Error('fallo simulado del inspector');
  });

  assert.equal(result.state, STATES.FAILED);
  assert.equal(result.error.code, 'INSPECTOR_EXCEPTION');
});

test('runInspection no cambia permisos amplios del directorio de salida', async t => {
  const h = await harness(t);
  const job = await receive(h);

  await fs.mkdir(h.outputRoot);
  await fs.chmod(h.outputRoot, 0o755);

  const result = await inspectJob(h, job);

  assert.equal(result.state, STATES.FAILED);
  assert.equal(result.error.code, 'UNSAFE_DIRECTORY_PERMISSIONS');
  assert.equal((await fs.stat(h.outputRoot)).mode & 0o777, 0o755);
});

test('runInspection falla si falta el directorio de salida', async t => {
  const h = await harness(t);
  const job = await receive(h);

  const result = await h.quarantine.runInspection(job.id, {
    inspect: validInspection
  });

  assert.equal(result.state, STATES.FAILED);
  assert.equal(result.error.code, 'INSPECTOR_OUTPUT_CONFIG_REQUIRED');
});

test('runInspection rechaza informes sin extracción de audio verificada', async t => {
  const h = await harness(t);
  const job = await receive(h);

  const result = await inspectJob(h, job, async (file, options) => {
    const report = await validInspection(file, options);
    report.validation.audioExtracted = false;
    return report;
  });

  assert.equal(result.state, STATES.FAILED);
  assert.equal(result.error.code, 'INSPECTION_NOT_VALID');
});

test('runInspection rechaza artefactos fuera del directorio autorizado', async t => {
  const h = await harness(t);
  const job = await receive(h);
  const outside = path.join(h.base, 'outside-artifacts');

  const result = await inspectJob(h, job, async (file, options) => {
    await fs.mkdir(outside);
    const report = await validInspection(file, options);
    report.artifacts.directory = outside;
    return report;
  });

  assert.equal(result.state, STATES.FAILED);
  assert.equal(result.error.code, 'INSPECTION_ARTIFACTS_INVALID');
});

test('beginModeration solo acepta trabajos INSPECTED', async t => {
  const h = await harness(t);
  const job = await receive(h);

  await assert.rejects(
    h.quarantine.beginModeration(job.id),
    error => error.code === 'INVALID_MODERATION_STATE'
  );
});

test('beginModeration falla si un artefacto de inspección fue modificado', async t => {
  const h = await harness(t);
  const job = await receive(h);
  let artifactPath;

  const inspected = await inspectJob(h, job, async (file, options) => {
    const report = await validInspection(file, options);
    artifactPath = path.join(report.artifacts.directory, 'frame-0001.jpg');
    await fs.writeFile(artifactPath, 'fotograma original');
    return report;
  });

  assert.equal(inspected.state, STATES.INSPECTED);

  await fs.writeFile(artifactPath, 'fotograma sustituido');

  const result = await h.quarantine.beginModeration(job.id);

  assert.equal(result.state, STATES.FAILED);
  assert.equal(result.error.code, 'INSPECTION_ARTIFACT_CHANGED');
});

test('beginModeration inicia la moderación tras verificar integridad', async t => {
  const h = await harness(t);
  const job = await receive(h);

  const result = await prepareModeration(h, job);

  assert.equal(result.state, STATES.MODERATING);
});

test('recordModeration falla ante un resultado incompleto', async t => {
  const h = await harness(t);
  const job = await receive(h);

  await prepareModeration(h, job);

  const result = await h.quarantine.recordModeration(job.id, {
    sha256: job.sha256,
    decision: 'approved',
    complete: false
  });

  assert.equal(result.state, STATES.FAILED);
  assert.equal(result.error.code, 'MODERATION_INCOMPLETE_OR_INVALID');
});

test('recordModeration exige comprobación de audio si hay pista de audio', async t => {
  const h = await harness(t);
  const job = await receive(h);

  const inspected = await inspectJob(h, job, async (file, options) => {
    const report = await validInspection(file, options);
    report.metadata.audioStreams = [{ codec: 'aac' }];
    return report;
  });

  assert.equal(inspected.state, STATES.INSPECTED);
  await h.quarantine.beginModeration(job.id);

  const result = await h.quarantine.recordModeration(
    job.id,
    approvedModeration(job.sha256, {
      checks: {
        visual: 'passed',
        secondaryVisual: 'passed',
        audio: 'review',
        context: 'passed'
      }
    })
  );

  assert.equal(result.state, STATES.FAILED);
  assert.equal(result.error.code, 'MODERATION_INCOMPLETE_OR_INVALID');
});
test('recordModeration aprueba un resultado completo sin pista de audio', async t => {
  const h = await harness(t);
  const job = await receive(h);

  await prepareModeration(h, job);

  const result = await h.quarantine.recordModeration(
    job.id,
    approvedModeration(job.sha256)
  );

  assert.equal(result.state, STATES.APPROVED);
  assert.equal(result.moderation.decision, 'approved');
  assert.equal(result.moderation.complete, true);
  assert.equal(result.moderation.checks.secondaryVisual, 'passed');
});

test('recordModeration acepta audio aprobado cuando existe pista de audio', async t => {
  const h = await harness(t);
  const job = await receive(h);

  await inspectJob(h, job, async (file, options) => {
    const report = await validInspection(file, options);
    report.metadata.audioStreams = [{ codec: 'aac' }];
    return report;
  });

  await h.quarantine.beginModeration(job.id);

  const result = await h.quarantine.recordModeration(
    job.id,
    approvedModeration(job.sha256, {
      checks: {
        visual: 'passed',
        secondaryVisual: 'passed',
        audio: 'passed',
        context: 'passed'
      }
    })
  );

  assert.equal(result.state, STATES.APPROVED);
});

test('recordModeration rechaza contenido marcado como rechazado', async t => {
  const h = await harness(t);
  const job = await receive(h);

  await prepareModeration(h, job);

  const result = await h.quarantine.recordModeration(job.id, {
    sha256: job.sha256,
    complete: true,
    decision: 'rejected',
    engine: 'LIRA_TEST_MODERATION',
    engineVersion: '1.0.0',
    checks: {
      visual: 'failed',
      secondaryVisual: 'passed',
      audio: 'not_applicable',
      context: 'review'
    },
    categories: ['explicit_content']
  });

  assert.equal(result.state, STATES.REJECTED);
  assert.equal(result.error.code, 'CONTENT_REJECTED');
});

test('recordModeration conserva una revisión pendiente sin aprobarla ni rechazarla', async t => {
  const h = await harness(t);
  const job = await receive(h);

  await prepareModeration(h, job);

  const result = await h.quarantine.recordModeration(job.id, {
    sha256: job.sha256,
    complete: true,
    decision: 'review_required',
    engine: 'LIRA_TEST_MODERATION',
    engineVersion: '1.0.0',
    checks: {
      visual: 'review',
      secondaryVisual: 'passed',
      audio: 'not_applicable',
      context: 'passed'
    },
    categories: ['VISUAL_UNCERTAIN']
  });

  assert.equal(result.state, STATES.PENDING_REVIEW);
  assert.equal(result.moderation.decision, 'review_required');
  assert.equal(result.moderation.complete, true);
  assert.equal(result.moderation.checks.visual, 'review');
  assert.equal(
    result.error.code,
    'MODERATION_REVIEW_REQUIRED'
  );
});

test('recordModeration conserva resultados incompletos en revisión pendiente', async t => {
  const h = await harness(t);
  const job = await receive(h);

  await prepareModeration(h, job);

  const result = await h.quarantine.recordModeration(job.id, {
    sha256: job.sha256,
    complete: false,
    decision: 'review_required',
    engine: 'LIRA_TEST_MODERATION',
    engineVersion: '1.0.0',
    checks: {
      visual: 'review',
      secondaryVisual: 'review',
      audio: 'not_applicable',
      context: 'passed'
    },
    categories: ['ANALYSIS_INCOMPLETE']
  });

  assert.equal(result.state, STATES.PENDING_REVIEW);
  assert.equal(result.moderation.complete, false);
  assert.equal(result.moderation.decision, 'review_required');
});

test('releaseApproved bloquea trabajos que no estén aprobados', async t => {
  const h = await harness(t);
  const job = await receive(h);

  await assert.rejects(
    h.quarantine.releaseApproved(job.id, h.destinationRoot),
    error => error.code === 'NOT_APPROVED'
  );
});

test('releaseApproved bloquea explícitamente trabajos PENDING_REVIEW', async t => {
  const h = await harness(t);
  const job = await receive(h);

  await prepareModeration(h, job);

  const pending = await h.quarantine.recordModeration(job.id, {
    sha256: job.sha256,
    complete: true,
    decision: 'review_required',
    engine: 'LIRA_TEST_MODERATION',
    engineVersion: '1.0.0',
    checks: {
      visual: 'review',
      secondaryVisual: 'passed',
      audio: 'not_applicable',
      context: 'passed'
    },
    categories: ['VISUAL_UNCERTAIN']
  });

  assert.equal(pending.state, STATES.PENDING_REVIEW);

  await assert.rejects(
    h.quarantine.releaseApproved(job.id, h.destinationRoot),
    error => error.code === 'NOT_APPROVED'
  );

  const destinationExists = await fs.access(h.destinationRoot)
    .then(() => true)
    .catch(() => false);

  assert.equal(destinationExists, false);
});

test('releaseApproved exige un destino absoluto', async t => {
  const h = await harness(t);
  const job = await receive(h);

  await assert.rejects(
    h.quarantine.releaseApproved(job.id, 'destino-relativo'),
    error => error.code === 'INVALID_DESTINATION'
  );
});

test('releaseApproved publica el archivo conservando su SHA-256', async t => {
  const h = await harness(t);
  const content = 'archivo aprobado para publicación';
  const job = await receive(h, content);

  await prepareModeration(h, job);

  const approved = await h.quarantine.recordModeration(
    job.id,
    approvedModeration(job.sha256)
  );

  assert.equal(approved.state, STATES.APPROVED);

  const released = await h.quarantine.releaseApproved(
    job.id,
    h.destinationRoot
  );

  const publishedPath = path.join(
    h.destinationRoot,
    `${job.id}.media`
  );

  const published = await fs.readFile(publishedPath);

  assert.equal(released.state, STATES.APPROVED);
  assert.equal(released.release.sha256, job.sha256);
  assert.equal(published.toString(), content);
  assert.equal(await hashForTest(publishedPath), job.sha256);
});
test('releaseApproved no sobrescribe un destino existente', async t => {
  const h = await harness(t);
  const job = await receive(h);

  await prepareModeration(h, job);

  await h.quarantine.recordModeration(
    job.id,
    approvedModeration(job.sha256)
  );

  await fs.mkdir(h.destinationRoot, { recursive: true });

  const destination = path.join(
    h.destinationRoot,
    `${job.id}.media`
  );

  await fs.writeFile(destination, 'archivo preexistente');

  await assert.rejects(
    h.quarantine.releaseApproved(job.id, h.destinationRoot)
  );

  assert.equal(
    await fs.readFile(destination, 'utf8'),
    'archivo preexistente'
  );
});

test('releaseApproved no permite una segunda transferencia', async t => {
  const h = await harness(t);
  const job = await receive(h);

  await prepareModeration(h, job);

  await h.quarantine.recordModeration(
    job.id,
    approvedModeration(job.sha256)
  );

  await h.quarantine.releaseApproved(job.id, h.destinationRoot);

  await assert.rejects(
    h.quarantine.releaseApproved(job.id, h.destinationRoot),
    error => error.code === 'NOT_APPROVED' ||
      error.code === 'ALREADY_RELEASED'
  );
});

test('deleteJob elimina el original y conserva el registro DELETED', async t => {
  const h = await harness(t);
  const job = await receive(h);

  const deleted = await h.quarantine.deleteJob(job.id);

  assert.equal(deleted.state, STATES.DELETED);

  await assert.rejects(
    fs.stat(path.join(h.rootDir, 'incoming', `${job.id}.media`)),
    error => error.code === 'ENOENT'
  );

  const tombstone = await h.quarantine.getJob(
    job.id,
    'user-test-001'
  );

  assert.equal(tombstone.state, STATES.DELETED);
});

test('deleteJob es idempotente para trabajos ya eliminados', async t => {
  const h = await harness(t);
  const job = await receive(h);

  await h.quarantine.deleteJob(job.id);

  const second = await h.quarantine.deleteJob(job.id);

  assert.equal(second.state, STATES.DELETED);
});

test('purgeExpired elimina trabajos vencidos y conserva tombstones', async t => {
  const h = await harness(t, { retentionMs: 1000 });
  const job = await receive(h);

  h.advanceTime(2000);

  const results = await h.quarantine.purgeExpired();

  assert.equal(results.length, 1);
  assert.equal(results[0].id, job.id);
  assert.equal(results[0].state, STATES.DELETED);

  const record = await h.quarantine.getJob(
    job.id,
    'user-test-001'
  );

  assert.equal(record.state, STATES.DELETED);
});

test('purgeExpired recupera un trabajo DELETING tras una interrupción', async t => {
  const h = await harness(t);
  const job = await receive(h);
  let artifactsDirectory;

  const inspected = await inspectJob(h, job, async (file, options) => {
    const report = await validInspection(file, options);
    artifactsDirectory = report.artifacts.directory;
    await fs.writeFile(path.join(artifactsDirectory, 'frame-0001.jpg'), 'fotograma');
    return report;
  });

  assert.equal(inspected.state, STATES.INSPECTED);

  const recordPath = path.join(h.rootDir, 'records', job.id + '.json');
  const record = JSON.parse(await fs.readFile(recordPath, 'utf8'));
  record.state = STATES.DELETING;
  record.history.push({
    state: STATES.DELETING,
    at: new Date().toISOString()
  });
  await fs.writeFile(recordPath, JSON.stringify(record, null, 2) + '\n');

  // Simula un proceso interrumpido después de borrar el original.
  await fs.rm(path.join(h.rootDir, 'incoming', job.id + '.media'), { force: true });

  const results = await h.quarantine.purgeExpired();

  assert.equal(results.length, 1);
  assert.equal(results[0].state, STATES.DELETED);
  await assert.rejects(fs.stat(artifactsDirectory), error => error.code === 'ENOENT');

  const tombstone = await h.quarantine.getJob(job.id, 'user-test-001');
  assert.equal(tombstone.state, STATES.DELETED);
});

test('purgeExpired no elimina trabajos cuya retención sigue vigente', async t => {
  const h = await harness(t, { retentionMs: 60_000 });
  const job = await receive(h);

  const results = await h.quarantine.purgeExpired();

  assert.equal(results.length, 0);

  const record = await h.quarantine.getJob(
    job.id,
    'user-test-001'
  );

  assert.equal(record.state, STATES.QUARANTINED);
});

test('un bloqueo existente impide operar sobre el trabajo', async t => {
  const h = await harness(t);
  const job = await receive(h);

  const lockPath = path.join(
    h.rootDir,
    'locks',
    `${job.id}.lock`
  );

  await fs.writeFile(lockPath, 'bloqueo de prueba', {
    flag: 'wx',
    mode: 0o600
  });

  await assert.rejects(
    h.quarantine.runInspection(job.id, {
      inspectorOutputRoot: h.outputRoot,
      inspect: validInspection
    }),
    error => error.code === 'JOB_BUSY_OR_STALE_LOCK' &&
      error.status === 409
  );
});

test('un archivo original modificado no puede aprobarse', async t => {
  const h = await harness(t);
  const job = await receive(h);

  const originalPath = path.join(
    h.rootDir,
    'incoming',
    `${job.id}.media`
  );

  await fs.writeFile(originalPath, 'contenido alterado');

  const result = await h.quarantine.runInspection(job.id, {
    inspectorOutputRoot: h.outputRoot,
    inspect: validInspection
  });

  assert.equal(result.state, STATES.FAILED);
  assert.equal(result.error.code, 'ORIGINAL_CHANGED');
});        
