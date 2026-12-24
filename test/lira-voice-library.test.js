'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');

const {
  createVoiceLibraryStore,
  EMBEDDING_BYTES
} = require('../voice/lira-voice-library-store');

async function createTestLibrary() {
  const rootDir = await fs.mkdtemp(
    path.join(os.tmpdir(), 'lira-voice-library-')
  );

  const store = createVoiceLibraryStore({ rootDir });

  return {
    rootDir,
    store,
    cleanup: () => fs.rm(rootDir, {
      recursive: true,
      force: true
    })
  };
}

function createEmbedding(value = 0.25) {
  const embedding = Buffer.alloc(EMBEDDING_BYTES);

  for (let offset = 0; offset < EMBEDDING_BYTES; offset += 4) {
    embedding.writeFloatLE(value, offset);
  }

  return embedding;
}

test('inicializa la biblioteca privada', async t => {
  const library = await createTestLibrary();
  t.after(library.cleanup);

  await library.store.initialize();

  const info = await fs.stat(library.rootDir);

  assert.equal(info.isDirectory(), true);
});

test('crea y recupera un perfil vocal completo', async t => {
  const library = await createTestLibrary();
  t.after(library.cleanup);

  const embedding = createEmbedding();

  const created = await library.store.create({
    name: 'Voz de prueba',
    language: 'es',
    embedding
  });

  assert.match(
    created.id,
    /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i
  );

  assert.equal(created.name, 'Voz de prueba');
  assert.equal(created.language, 'es');
  assert.equal(created.engine, 'lira-openvoice-v2-onnx');

  const recovered = await library.store.get(created.id);

  assert.equal(recovered.metadata.id, created.id);
  assert.equal(recovered.metadata.voiceFile, 'voice.bin');
  assert.deepEqual(recovered.embedding, embedding);
});

test('normaliza nombres e idiomas permitidos', async t => {
  const library = await createTestLibrary();
  t.after(library.cleanup);

  const created = await library.store.create({
    name: '  Mi   voz   personal  ',
    language: 'ES',
    embedding: createEmbedding()
  });

  assert.equal(created.name, 'Mi voz personal');
  assert.equal(created.language, 'es');
});

test('lista los perfiles sin exponer sus embeddings', async t => {
  const library = await createTestLibrary();
  t.after(library.cleanup);

  await library.store.create({
    name: 'Primera voz',
    language: 'es',
    embedding: createEmbedding(0.1)
  });

  await library.store.create({
    name: 'Segunda voz',
    language: 'en',
    embedding: createEmbedding(0.2)
  });

  const voices = await library.store.list();

  assert.equal(voices.length, 2);

  const names = voices.map(voice => voice.name).sort();

  assert.deepEqual(names, [
    'Primera voz',
    'Segunda voz'
  ]);

  for (const voice of voices) {
    assert.equal(
      Object.hasOwn(voice, 'embedding'),
      false
    );
  }
});

test('rechaza embeddings con tamaño incorrecto', async t => {
  const library = await createTestLibrary();
  t.after(library.cleanup);

  await assert.rejects(
    library.store.create({
      name: 'Voz inválida',
      language: 'es',
      embedding: Buffer.alloc(32)
    }),
    error => error.code === 'INVALID_EMBEDDING'
  );
});

test('rechaza embeddings con valores no finitos', async t => {
  const library = await createTestLibrary();
  t.after(library.cleanup);

  const embedding = createEmbedding();
  embedding.writeFloatLE(Number.NaN, 0);

  await assert.rejects(
    library.store.create({
      name: 'Voz inválida',
      language: 'es',
      embedding
    }),
    error => error.code === 'INVALID_EMBEDDING'
  );
});

test('rechaza nombres e idiomas no permitidos', async t => {
  const library = await createTestLibrary();
  t.after(library.cleanup);

  await assert.rejects(
    library.store.create({
      name: ' ',
      language: 'es',
      embedding: createEmbedding()
    }),
    error => error.code === 'INVALID_NAME'
  );

  await assert.rejects(
    library.store.create({
      name: 'Voz válida',
      language: 'xx',
      embedding: createEmbedding()
    }),
    error => error.code === 'INVALID_LANGUAGE'
  );
});

test('elimina perfiles y devuelve 404 al recuperarlos', async t => {
  const library = await createTestLibrary();
  t.after(library.cleanup);

  const created = await library.store.create({
    name: 'Voz para eliminar',
    language: 'es',
    embedding: createEmbedding()
  });

  const result = await library.store.remove(created.id);

  assert.equal(result.deleted, true);
  assert.equal(result.id, created.id);

  await assert.rejects(
    library.store.get(created.id),
    error => error.code === 'VOICE_NOT_FOUND'
  );
});

test('rechaza identificadores de voz manipulados', async t => {
  const library = await createTestLibrary();
  t.after(library.cleanup);

  await assert.rejects(
    library.store.get('../otra-carpeta'),
    error => error.code === 'INVALID_VOICE_ID'
  );
});
