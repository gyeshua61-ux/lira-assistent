'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const express = require('express');

const authModule = require('../api/auth');
const playlistStore = require('../memory/playlist');
const cloudinaryService = require('../api/cloudinary-service');

// Autenticación simulada: no consulta Firebase real.
const originalRequireAuth = authModule.requireAuth;

authModule.requireAuth = (req, res, next) => {
  req.user = { uid: 'playlist-test-user' };
  next();
};

// Simular Cloudinary antes de cargar el router.
const originalUpload = cloudinaryService.uploadPlaylistTrack;
const originalDelete = cloudinaryService.deletePlaylistTrack;

// La variable permite comprobar si Cloudinary fue llamado.
let uploadCalled = false;

cloudinaryService.uploadPlaylistTrack = async () => {
  uploadCalled = true;

  return {
    secureUrl: 'https://example.com/audio.mp3',
    publicId: 'lira/playlists/playlist-test-user/test-audio',
    bytes: 4000000,
    duration: 185,
    format: 'mp3'
  };
};

cloudinaryService.deletePlaylistTrack = async () => ({
  success: true
});

const playlistRoute = require('../api/playlist-route');

authModule.requireAuth = originalRequireAuth;
cloudinaryService.uploadPlaylistTrack = originalUpload;
cloudinaryService.deletePlaylistTrack = originalDelete;

const STORE_METHODS = [
  'listFolders',
  'createFolder',
  'getFolder',
  'listTracks',
  'listTracksForOwner',
  'createTrack',
  'getTrack',
  'deleteTrack',
  'beginFolderDeletion',
  'finishFolderDeletion'
];

const originalMethods = {};

for (const name of STORE_METHODS) {
  originalMethods[name] = playlistStore[name];
}

const app = express();

app.use(express.json());
app.use('/api', playlistRoute);

let server;
let baseUrl;

const USER_ID = 'playlist-test-user';
const OTHER_USER_ID = 'another-user';

const FOLDER_ID = '12345678-1234-4234-8234-123456789012';
const TRACK_ID = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';

function restoreStore() {
  for (const name of STORE_METHODS) {
    playlistStore[name] = originalMethods[name];
  }
}

function mockStore(overrides = {}) {
  restoreStore();

  for (const [name, implementation] of Object.entries(overrides)) {
    assert.ok(
      STORE_METHODS.includes(name),
      `Método desconocido: ${name}`
    );

    playlistStore[name] = implementation;
  }
}

async function request(path, options = {}) {
  const response = await fetch(`${baseUrl}${path}`, {
    ...options,
    headers: {
      ...(options.headers || {})
    }
  });

  let body;

  try {
    body = await response.json();
  } catch {
    body = null;
  }

  return {
    status: response.status,
    body
  };
}

function jsonBody(value) {
  return JSON.stringify(value);
}

function createFolder(overrides = {}) {
  return {
    id: FOLDER_ID,
    name: 'Música de prueba',
    ownerUid: USER_ID,
    status: 'active',
    trackCount: 1,
    ...overrides
  };
}

function createTrack(overrides = {}) {
  return {
    id: TRACK_ID,
    ownerUid: USER_ID,
    folderId: FOLDER_ID,
    title: 'Canción de prueba',
    artist: 'Artista',
    album: 'Álbum',
    publicId: 'lira/playlists/playlist-test-user/test-audio',
    secureUrl: 'https://example.com/audio.mp3',
    bytes: 4000000,
    duration: 185,
    format: 'mp3',
    ...overrides
  };
}

test.before(async () => {
  server = http.createServer(app);

  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(0, '127.0.0.1', resolve);
  });

  baseUrl = `http://127.0.0.1:${server.address().port}`;
});

test.after(async () => {
  restoreStore();

  if (server) {
    await new Promise((resolve, reject) => {
      server.close(error => {
        if (error) reject(error);
        else resolve();
      });
    });
  }
});

test.beforeEach(() => {
  uploadCalled = false;
});

test.afterEach(() => {
  restoreStore();
  uploadCalled = false;
});

test('consulta la biblioteca compartida', async () => {
  mockStore({
    listFolders: async limit => {
      assert.equal(limit, 100);
      return [createFolder()];
    }
  });

  const result = await request('/api/playlist/folders');

  assert.equal(result.status, 200);
  assert.equal(result.body.success, true);
  assert.equal(result.body.result.length, 1);
  assert.equal(result.body.result[0].name, 'Música de prueba');
});

test('rechaza límites de carpetas inválidos', async () => {
  let called = false;

  mockStore({
    listFolders: async () => {
      called = true;
      return [];
    }
  });

  const result = await request(
    '/api/playlist/folders?limit=999'
  );

  assert.equal(result.status, 400);
  assert.equal(result.body.success, false);
  assert.equal(called, false);
});

test('crea una carpeta vinculada al usuario autenticado', async () => {
  let received;

  mockStore({
    createFolder: async (...args) => {
      received = args;
      return createFolder();
    }
  });

  const result = await request('/api/playlist/folders', {
    method: 'POST',
    headers: {
      'content-type': 'application/json'
    },
    body: jsonBody({
      name: 'Música de prueba'
    })
  });

  assert.equal(result.status, 201);
  assert.equal(result.body.success, true);
  assert.equal(received[0], USER_ID);
  assert.equal(received[1].name, 'Música de prueba');
});

test('rechaza la creación de carpetas sin datos válidos', async () => {
  let called = false;

  mockStore({
    createFolder: async () => {
      called = true;
    }
  });

  const result = await request('/api/playlist/folders', {
    method: 'POST',
    headers: {
      'content-type': 'application/json'
    },
    body: jsonBody({})
  });

  assert.equal(result.status, 400);
  assert.equal(called, false);
});
test('consulta una carpeta activa', async () => {
  mockStore({
    getFolder: async id => {
      assert.equal(id, FOLDER_ID);
      return createFolder();
    }
  });

  const result = await request(
    `/api/playlist/folders/${FOLDER_ID}`
  );

  assert.equal(result.status, 200);
  assert.equal(result.body.result.id, FOLDER_ID);
});

test('rechaza carpetas que están siendo eliminadas', async () => {
  mockStore({
    getFolder: async () => createFolder({
      status: 'deleting'
    })
  });

  const result = await request(
    `/api/playlist/folders/${FOLDER_ID}`
  );

  assert.equal(result.status, 409);
});

test('consulta canciones de una carpeta', async () => {
  mockStore({
    listTracks: async (folderId, limit) => {
      assert.equal(folderId, FOLDER_ID);
      assert.equal(limit, 200);
      return [createTrack()];
    }
  });

  const result = await request(
    `/api/playlist/folders/${FOLDER_ID}/tracks`
  );

  assert.equal(result.status, 200);
  assert.equal(result.body.result[0].id, TRACK_ID);
});

test('rechaza límites de canciones superiores a 500', async () => {
  let called = false;

  mockStore({
    listTracks: async () => {
      called = true;
      return [];
    }
  });

  const result = await request(
    `/api/playlist/folders/${FOLDER_ID}/tracks?limit=501`
  );

  assert.equal(result.status, 400);
  assert.equal(called, false);
});

test('rechaza subidas con formatos no permitidos', async () => {
  let called = false;

  mockStore({
    getFolder: async () => {
      called = true;
      return createFolder();
    }
  });

  const result = await request(
    `/api/playlist/folders/${FOLDER_ID}/tracks`,
    {
      method: 'POST',
      headers: {
        'content-type': 'application/octet-stream'
      },
      body: Buffer.from('audio')
    }
  );

  assert.equal(result.status, 415);
  assert.equal(called, false);
  assert.equal(uploadCalled, false);
});

test('rechaza subidas sin contenido de audio', async () => {
  const result = await request(
    `/api/playlist/folders/${FOLDER_ID}/tracks`,
    {
      method: 'POST',
      headers: {
        'content-type': 'audio/mpeg'
      },
      body: Buffer.alloc(0)
    }
  );

  assert.equal(result.status, 400);
  assert.equal(uploadCalled, false);
});

test('impide subir canciones a carpetas ajenas', async () => {
  mockStore({
    getFolder: async () => createFolder({
      ownerUid: OTHER_USER_ID
    })
  });

  const result = await request(
    `/api/playlist/folders/${FOLDER_ID}/tracks`,
    {
      method: 'POST',
      headers: {
        'content-type': 'audio/mpeg'
      },
      body: Buffer.from('audio de prueba')
    }
  );

  assert.equal(result.status, 403);
  assert.equal(uploadCalled, false);
});

test('registra una canción después de subirla', async () => {
  let received;

  mockStore({
    getFolder: async () => createFolder(),

    createTrack: async (...args) => {
      received = args;
      return createTrack();
    }
  });

  const result = await request(
    `/api/playlist/folders/${FOLDER_ID}/tracks?title=Prueba&artist=Artista`,
    {
      method: 'POST',
      headers: {
        'content-type': 'audio/mpeg'
      },
      body: Buffer.from('audio de prueba')
    }
  );

  assert.equal(result.status, 201);
  assert.equal(result.body.success, true);
  assert.equal(uploadCalled, true);
  assert.equal(received[0], USER_ID);
  assert.equal(received[1], FOLDER_ID);
  assert.equal(received[2].title, 'Prueba');
});

test('impide eliminar canciones de otro propietario', async () => {
  mockStore({
    getTrack: async () => createTrack({
      ownerUid: OTHER_USER_ID
    })
  });

  const result = await request(
    `/api/playlist/folders/${FOLDER_ID}/tracks/${TRACK_ID}`,
    {
      method: 'DELETE'
    }
  );

  assert.equal(result.status, 403);
});

test('elimina una canción propia', async () => {
  let deleted = false;

  mockStore({
    getTrack: async () => createTrack(),

    deleteTrack: async () => {
      deleted = true;
      return { id: TRACK_ID };
    }
  });

  const result = await request(
    `/api/playlist/folders/${FOLDER_ID}/tracks/${TRACK_ID}`,
    {
      method: 'DELETE'
    }
  );

  assert.equal(result.status, 200);
  assert.equal(result.body.result.deleted, true);
  assert.equal(deleted, true);
});
test('impide eliminar carpetas ajenas', async () => {
  mockStore({
    getFolder: async () => createFolder({
      ownerUid: OTHER_USER_ID
    })
  });

  const result = await request(
    `/api/playlist/folders/${FOLDER_ID}`,
    {
      method: 'DELETE'
    }
  );

  assert.equal(result.status, 403);
});

test('elimina canciones y finaliza una carpeta propia', async () => {
  const deletedTracks = [];
  let finished = false;

  mockStore({
    getFolder: async () => createFolder(),

    beginFolderDeletion: async () => createFolder({
      status: 'deleting'
    }),

    listTracksForOwner: async () => [
      createTrack(),
      createTrack({
        id: 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb',
        publicId: 'lira/playlists/playlist-test-user/second-audio'
      })
    ],

    deleteTrack: async (uid, folderId, trackId) => {
      deletedTracks.push(trackId);
      return { id: trackId };
    },

    finishFolderDeletion: async () => {
      finished = true;
      return { deleted: true };
    }
  });

  const result = await request(
    `/api/playlist/folders/${FOLDER_ID}`,
    {
      method: 'DELETE'
    }
  );

  assert.equal(result.status, 200);
  assert.equal(deletedTracks.length, 2);
  assert.equal(finished, true);
  assert.equal(result.body.result.deleted, true);
});

test('mantiene la carpeta en eliminación si falla una operación', async () => {
  let finished = false;

  mockStore({
    getFolder: async () => createFolder(),

    beginFolderDeletion: async () => createFolder({
      status: 'deleting'
    }),

    listTracksForOwner: async () => [
      createTrack()
    ],

    deleteTrack: async () => {
      throw new Error('Error simulado de Firestore');
    },

    finishFolderDeletion: async () => {
      finished = true;
      throw new Error('No debería finalizar');
    }
  });

  const result = await request(
    `/api/playlist/folders/${FOLDER_ID}`,
    {
      method: 'DELETE'
    }
  );

  assert.equal(result.status, 500);
  assert.equal(result.body.success, false);
  assert.equal(finished, false);
});
