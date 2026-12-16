'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { Readable } = require('node:stream');

const {
  createQuarantine,
  QuarantineError,
  STATES
} = require('../quarantine');

async function createHarness(t, options = {}) {
  const base = await fs.mkdtemp(path.join(os.tmpdir(), 'lira-quarantine-'));
  await fs.chmod(base, 0o700);

  const rootDir = path.join(base, 'storage');
  let clock = 1_800_000_000_000;
  const quarantine = createQuarantine({
    rootDir,
    maxFileBytes: options.maxFileBytes,
    now: () => clock
  });

  await quarantine.init();
  t.after(() => fs.rm(base, { recursive: true, force: true }));

  return {
    base,
    rootDir,
    quarantine,
    setTime(value) { clock = value; }
  };
}

function sourceOf(value) {
  return Readable.from([Buffer.isBuffer(value) ? value : Buffer.from(value)]);
}

async function upload(h, value = 'video-fixture-data', ownerId = 'user-001', contentType = 'video/mp4') {
  return h.quarantine.receiveFile({
    ownerId,
    source: sourceOf(value),
    contentType
  });
}

function sha256(value) {
  return crypto.createHash('sha256').update(value).digest('hex');
}

test('createQuarantine exige una ruta absoluta', () => {
  assert.throws(
    () => createQuarantine({ rootDir: 'relative/storage' }),
    error => error instanceof QuarantineError && error.code === 'ROOT_CONFIG_REQUIRED'
  );
});

test('no permite consultar el almacenamiento antes de init()', async t => {
  const base = await fs.mkdtemp(path.join(os.tmpdir(), 'lira-quarantine-'));
  await fs.chmod(base, 0o700);
  const quarantine = createQuarantine({ rootDir: path.join(base, 'storage') });
  t.after(() => fs.rm(base, { recursive: true, force: true }));

  await assert.rejects(
    quarantine.listJobs('user-001'),
    error => error.code === 'NOT_INITIALIZED'
  );
});

test('guarda un borrador privado y no expone ownerId ni datos internos', async t => {
  const h = await createHarness(t);
  const bytes = Buffer.from('contenido de prueba');
  const draft = await upload(h, bytes);

  assert.equal(draft.state, STATES.DRAFT);
  assert.equal(draft.sha256, sha256(bytes));
  assert.equal(draft.sizeBytes, bytes.length);
  assert.equal(draft.contentType, 'video/mp4');
  assert.equal(draft.expiresAt, null);
  assert.equal(Object.hasOwn(draft, 'ownerId'), false);
  assert.equal(Object.hasOwn(draft, 'filePath'), false);

  const stored = await h.quarantine.getJob(draft.id, 'user-001');
  assert.equal(stored.id, draft.id);
  assert.equal(stored.state, STATES.DRAFT);
  assert.equal(Object.hasOwn(stored, 'ownerId'), false);
});

test('recupera el archivo original y verifica su hash', async t => {
  const h = await createHarness(t);
  const bytes = Buffer.from('video-original');
  const draft = await upload(h, bytes);
  const original = await h.quarantine.getOriginalFile(draft.id, 'user-001');

  assert.equal(original.sizeBytes, bytes.length);
  assert.equal(original.sha256, sha256(bytes));
  assert.equal(original.contentType, 'video/mp4');
  assert.deepEqual(await fs.readFile(original.filePath), bytes);
});

test('lista solamente los borradores del propietario y pagina por fecha', async t => {
  const h = await createHarness(t);
  const first = await upload(h, 'primero', 'user-001');
  h.setTime(1_800_000_001_000);
  const second = await upload(h, 'segundo', 'user-001');
  await upload(h, 'privado de otro usuario', 'user-002');

  const pageOne = await h.quarantine.listJobs('user-001', { limit: 1, offset: 0 });
  const pageTwo = await h.quarantine.listJobs('user-001', { limit: 1, offset: 1 });

  assert.equal(pageOne.total, 2);
  assert.equal(pageOne.items.length, 1);
  assert.equal(pageOne.items[0].id, second.id);
  assert.equal(pageOne.hasMore, true);
  assert.equal(pageTwo.items[0].id, first.id);
  assert.equal(pageTwo.hasMore, false);
});

test('un usuario no puede leer, descargar ni eliminar el borrador de otro', async t => {
  const h = await createHarness(t);
  const draft = await upload(h, 'privado', 'owner-001');

  await assert.rejects(h.quarantine.getJob(draft.id, 'owner-002'), error => error.code === 'JOB_NOT_FOUND');
  await assert.rejects(h.quarantine.getOriginalFile(draft.id, 'owner-002'), error => error.code === 'JOB_NOT_FOUND');
  await assert.rejects(h.quarantine.deleteJob(draft.id, 'owner-002'), error => error.code === 'JOB_NOT_FOUND');

  const stillThere = await h.quarantine.getJob(draft.id, 'owner-001');
  assert.equal(stillThere.state, STATES.DRAFT);
});

test('rechaza tipos MIME no permitidos y flujos inválidos', async t => {
  const h = await createHarness(t);

  await assert.rejects(
    h.quarantine.receiveFile({ ownerId: 'user-001', source: sourceOf('x'), contentType: 'image/png' }),
    error => error.code === 'INVALID_CONTENT_TYPE' && error.status === 415
  );
  await assert.rejects(
    h.quarantine.receiveFile({ ownerId: 'user-001', source: 'no-es-un-stream', contentType: 'video/mp4' }),
    error => error.code === 'INVALID_STREAM'
  );
  await assert.rejects(
    h.quarantine.receiveFile({ ownerId: 'user-001', source: sourceOf(''), contentType: 'video/mp4' }),
    error => error.code === 'EMPTY_FILE'
  );
});

test('limita el tamaño del archivo y limpia una carga incompleta', async t => {
  const h = await createHarness(t, { maxFileBytes: 4 });

  await assert.rejects(
    upload(h, 'demasiado grande'),
    error => error.code === 'FILE_SIZE_LIMIT' && error.status === 413
  );

  assert.deepEqual(await fs.readdir(path.join(h.rootDir, 'incoming')), []);
  assert.deepEqual(await fs.readdir(path.join(h.rootDir, 'records')), []);
});

test('detecta cambios posteriores en el archivo original', async t => {
  const h = await createHarness(t);
  const draft = await upload(h, 'contenido-original');
  const originalPath = path.join(h.rootDir, 'incoming', `${draft.id}.media`);

  const altered = Buffer.from('contenido-original');
  altered[0] = altered[0] === 0x58 ? 0x59 : 0x58;
  await fs.writeFile(originalPath, altered);

  await assert.rejects(
    h.quarantine.getOriginalFile(draft.id, 'user-001'),
    error => error.code === 'HASH_MISMATCH' && error.status === 409
  );
});

test('deleteJob elimina el medio, conserva el tombstone y es idempotente', async t => {
  const h = await createHarness(t);
  const draft = await upload(h, 'contenido-a-eliminar');
  const originalPath = path.join(h.rootDir, 'incoming', `${draft.id}.media`);

  const deleted = await h.quarantine.deleteJob(draft.id, 'user-001');
  assert.equal(deleted.state, STATES.DELETED);
  await assert.rejects(fs.stat(originalPath), error => error.code === 'ENOENT');

  const tombstone = await h.quarantine.getJob(draft.id, 'user-001');
  assert.equal(tombstone.state, STATES.DELETED);
  assert.equal((await h.quarantine.deleteJob(draft.id, 'user-001')).state, STATES.DELETED);

  const listing = await h.quarantine.listJobs('user-001');
  assert.equal(listing.total, 0);
});

test('un bloqueo existente impide eliminar el trabajo', async t => {
  const h = await createHarness(t);
  const draft = await upload(h);
  const lockPath = path.join(h.rootDir, 'locks', `${draft.id}.lock`);
  await fs.writeFile(lockPath, 'test-lock', { flag: 'wx', mode: 0o600 });

  await assert.rejects(
    h.quarantine.deleteJob(draft.id, 'user-001'),
    error => error.code === 'JOB_BUSY_OR_STALE_LOCK' && error.status === 409
  );
});

  
