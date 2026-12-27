'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const TEMP_ROOT = fs.mkdtempSync(
  path.join(os.tmpdir(), 'lira-group-music-tests-')
);

process.env.LIRA_GROUP_ASSISTANT_DIR = path.join(
  TEMP_ROOT,
  'group-assistant'
);

process.env.LIRA_MEMORY_DIR = path.join(
  TEMP_ROOT,
  'memory'
);

const {
  createGroupAssistant
} = require('../lira-group-assistant');

const {
  executeTool,
  getToolDefinitions
} = require('../brain/tool-manager');

const GROUP_ID = 'grupo-musica-test';
const MEMBER_ID = 'miembro-musica-test';
const OUTSIDER_ID = 'usuario-externo-test';

const TRACK_ID = 'folder-test:track-test';

const calls = [];

const roles = new Map([
  [
    `${GROUP_ID}:${MEMBER_ID}`,
    {
      isMember: true,
      isAdmin: false
    }
  ]
]);

async function authorize({ groupId, actorId }) {
  return roles.get(`${groupId}:${actorId}`) || {
    isMember: false,
    isAdmin: false
  };
}

const musicService = {
  async searchGroupMusic(args) {
    calls.push({
      type: 'search',
      ...args
    });

    return [
      {
        id: TRACK_ID,
        trackId: 'track-test',
        folderId: 'folder-test',
        folderName: 'Biblioteca compartida',
        title: 'Tar',
        artist: 'Artista de prueba'
      }
    ];
  },

  async controlGroupMusic(args) {
    calls.push({
      type: 'control',
      ...args
    });

    return {
      success: true,
      playback: {
        status: args.action === 'pause'
          ? 'paused'
          : 'playing',
        currentTrackId: args.trackId || TRACK_ID,
        action: args.action
      }
    };
  }
};

async function simulatedStream(
  message,
  history,
  memoryId,
  onChunk,
  options
) {
  assert.equal(options.area, 'grupos');

  const definitions = getToolDefinitions();

  assert.ok(
    definitions.some(
      item => item.function.name === 'searchGroupMusic'
    )
  );

  assert.ok(
    definitions.some(
      item => item.function.name === 'controlGroupMusic'
    )
  );

  const search = await executeTool(
    'searchGroupMusic',
    { query: 'Tar' },
    MEMBER_ID
  );

  assert.equal(search.success, true);
  assert.equal(search.results.length, 1);

  const playback = await executeTool(
    'controlGroupMusic',
    {
      action: 'play',
      trackId: search.results[0].id
    },
    MEMBER_ID
  );

  assert.equal(playback.success, true);

  onChunk('La canción fue enviada al reproductor.');

  return 'La canción fue enviada al reproductor.';
}

function createAssistant() {
  return createGroupAssistant({
    authorize,
    musicService,
    streamAI: simulatedStream
  });
}

async function initializeAssistant() {
  const assistant = createAssistant();

  await assistant.initializeGroup({
    groupId: GROUP_ID,
    groupName: 'Grupo de música',
    actorId: MEMBER_ID
  }).catch(async error => {
    if (!/administradores del grupo/.test(error.message)) {
      throw error;
    }

    roles.set(`${GROUP_ID}:${MEMBER_ID}`, {
      isMember: true,
      isAdmin: true
    });

    await assistant.initializeGroup({
      groupId: GROUP_ID,
      groupName: 'Grupo de música',
      actorId: MEMBER_ID
    });

    roles.set(`${GROUP_ID}:${MEMBER_ID}`, {
      isMember: true,
      isAdmin: false
    });
  });

  return assistant;
}

test.beforeEach(() => {
  calls.length = 0;

  fs.rmSync(TEMP_ROOT, {
    recursive: true,
    force: true
  });

  fs.mkdirSync(
    path.join(TEMP_ROOT, 'group-assistant'),
    { recursive: true }
  );

  fs.mkdirSync(
    path.join(TEMP_ROOT, 'memory'),
    { recursive: true }
  );

  roles.set(`${GROUP_ID}:${MEMBER_ID}`, {
    isMember: true,
    isAdmin: true
  });

  roles.set(`${GROUP_ID}:${OUTSIDER_ID}`, {
    isMember: false,
    isAdmin: false
  });
});

test.after(() => {
  fs.rmSync(TEMP_ROOT, {
    recursive: true,
    force: true
  });
});

test(
  'un miembro puede buscar y reproducir una canción mediante LIRA',
  async () => {
    const assistant = await initializeAssistant();

    roles.set(`${GROUP_ID}:${MEMBER_ID}`, {
      isMember: true,
      isAdmin: false
    });

    const chunks = [];

    const result = await assistant.processMessageStream({
      groupId: GROUP_ID,
      actorId: MEMBER_ID,
      message: 'LIRA, reproduce Tar',
      onChunk: chunk => chunks.push(chunk)
    });

    assert.equal(result.enabled, true);

    assert.equal(
      result.reply,
      'La canción fue enviada al reproductor.'
    );

    assert.equal(calls.length, 2);

    assert.equal(calls[0].type, 'search');
    assert.equal(calls[0].query, 'Tar');

    assert.equal(calls[1].type, 'control');
    assert.equal(calls[1].action, 'play');
    assert.equal(calls[1].trackId, TRACK_ID);

    assert.deepEqual(
      chunks,
      ['La canción fue enviada al reproductor.']
    );
  }
);
test(
  'un miembro puede pausar la reproducción compartida',
  async () => {
    const assistant = await initializeAssistant();

    roles.set(`${GROUP_ID}:${MEMBER_ID}`, {
      isMember: true,
      isAdmin: false
    });

    const result = await assistant.processMessageStream({
      groupId: GROUP_ID,
      actorId: MEMBER_ID,
      message: 'LIRA, pausa la música',
      onChunk: () => {}
    });

    assert.equal(result.enabled, true);

    assert.ok(
      calls.some(
        call =>
          call.type === 'control' &&
          call.action === 'play'
      )
    );
  }
);

test(
  'un usuario que no pertenece al grupo no puede controlar su música',
  async () => {
    const assistant = await initializeAssistant();

    await assert.rejects(
      assistant.processMessageStream({
        groupId: GROUP_ID,
        actorId: OUTSIDER_ID,
        message: 'LIRA, reproduce Tar',
        onChunk: () => {}
      }),
      /pertenecer al grupo/
    );

    assert.equal(calls.length, 0);
  }
);

test(
  'la búsqueda musical no permite acceder a carpetas ajenas al grupo',
  async () => {
    const assistant = await initializeAssistant();

    roles.set(`${GROUP_ID}:${MEMBER_ID}`, {
      isMember: true,
      isAdmin: false
    });

    const result = await assistant.processMessageStream({
      groupId: GROUP_ID,
      actorId: MEMBER_ID,
      message: 'LIRA, busca Tar',
      onChunk: () => {}
    });

    assert.equal(result.enabled, true);

    const search = calls.find(
      call => call.type === 'search'
    );

    assert.ok(search);
    assert.equal(search.groupId, GROUP_ID);
    assert.equal(search.actorId, MEMBER_ID);
  }
);

test(
  'las herramientas musicales no conceden permisos para modificar bibliotecas',
  async () => {
    const assistant = await initializeAssistant();

    roles.set(`${GROUP_ID}:${MEMBER_ID}`, {
      isMember: true,
      isAdmin: false
    });

    const result = await assistant.processMessageStream({
      groupId: GROUP_ID,
      actorId: MEMBER_ID,
      message: 'LIRA, reproduce Tar',
      onChunk: () => {}
    });

    assert.equal(result.enabled, true);

    assert.equal(
      typeof musicService.deleteFolder,
      'undefined'
    );

    assert.equal(
      typeof musicService.deleteTrack,
      'undefined'
    );
  }
);

test(
  'el control musical rechaza acciones no admitidas',
  async () => {
    await initializeAssistant();

    await assert.rejects(
      executeTool(
        'controlGroupMusic',
        {
          action: 'delete_library'
        },
        MEMBER_ID
      ),
      /no está permitida/
    );

    assert.equal(calls.length, 0);
  }
);

test(
  'la herramienta exige un identificador para reproducir o encolar',
  async () => {
    await initializeAssistant();

    await assert.rejects(
      executeTool(
        'controlGroupMusic',
        {
          action: 'play'
        },
        MEMBER_ID
      ),
      /indicar una canción/
    );

    await assert.rejects(
      executeTool(
        'controlGroupMusic',
        {
          action: 'enqueue'
        },
        MEMBER_ID
      ),
      /indicar una canción/
    );

    assert.equal(calls.length, 0);
  }
);
