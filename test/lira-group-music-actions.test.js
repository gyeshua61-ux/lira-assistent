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
  getToolDefinitions,
  runWithToolContext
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
      isAdmin: true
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
          : args.action === 'stop'
            ? 'stopped'
            : 'playing',
        currentTrackId: args.trackId || TRACK_ID,
        action: args.action
      }
    };
  }
};

function resolveAction(message) {
  const value = String(message).toLowerCase();

  if (/pausa|pausar/.test(value)) return 'pause';
  if (/reanuda|reanudar|contin[uú]a/.test(value)) return 'resume';
  if (/siguiente|avanza|adelante/.test(value)) return 'next';
  if (/anterior|retrocede|atr[aá]s/.test(value)) return 'previous';
  if (/limpia.*cola|vac[ií]a.*cola/.test(value)) return 'clear_queue';
  if (/agrega.*cola|a[nñ]ade.*cola|encola/.test(value)) return 'enqueue';
  if (/busca|buscar/.test(value)) return 'search';

  return 'play';
}

async function simulatedStream(
  message,
  history,
  memoryId,
  onChunk,
  options
) {
  assert.equal(options.area, 'grupos');
  assert.ok(options.allowedTools.includes('searchGroupMusic'));
  assert.ok(options.allowedTools.includes('controlGroupMusic'));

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

  const action = resolveAction(message);
  let trackId;

  if (action === 'play' || action === 'enqueue' || action === 'search') {
    const search = await executeTool(
      'searchGroupMusic',
      {
        query: 'Tar',
        folderId: undefined
      },
      MEMBER_ID
    );

    assert.equal(search.success, true);
    assert.equal(search.results.length, 1);

    trackId = search.results[0].id;
  }

  if (action !== 'search') {
    const playback = await executeTool(
      'controlGroupMusic',
      {
        action,
        ...(trackId ? { trackId } : {})
      },
      MEMBER_ID
    );

    assert.equal(playback.success, true);
  }

  const reply = action === 'search'
    ? 'Encontré una canción.'
    : `Acción musical confirmada: ${action}.`;

  onChunk(reply);

  return reply;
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
  });

  roles.set(`${GROUP_ID}:${MEMBER_ID}`, {
    isMember: true,
    isAdmin: false
  });

  return assistant;
}

function createDirectToolContext() {
  return {
    async searchGroupMusic(args) {
      return musicService.searchGroupMusic({
        actorId: MEMBER_ID,
        groupId: GROUP_ID,
        ...args
      });
    },

    async controlGroupMusic(args) {
      return musicService.controlGroupMusic({
        actorId: MEMBER_ID,
        groupId: GROUP_ID,
        ...args
      });
    }
  };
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
  'un miembro puede buscar y reproducir una canción',
  async () => {
    const assistant = await initializeAssistant();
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
      'Acción musical confirmada: play.'
    );

    assert.equal(calls.length, 2);
    assert.equal(calls[0].type, 'search');
    assert.equal(calls[0].query, 'Tar');
    assert.equal(calls[0].groupId, GROUP_ID);
    assert.equal(calls[0].actorId, MEMBER_ID);

    assert.equal(calls[1].type, 'control');
    assert.equal(calls[1].action, 'play');
    assert.equal(calls[1].trackId, TRACK_ID);

    assert.deepEqual(chunks, [
      'Acción musical confirmada: play.'
    ]);
  }
);

test(
  'un miembro puede buscar sin modificar la reproducción',
  async () => {
    const assistant = await initializeAssistant();

    const result = await assistant.processMessageStream({
      groupId: GROUP_ID,
      actorId: MEMBER_ID,
      message: 'LIRA, busca Tar',
      onChunk: () => {}
    });

    assert.equal(result.enabled, true);
    assert.equal(result.reply, 'Encontré una canción.');
    assert.equal(calls.length, 1);
    assert.equal(calls[0].type, 'search');
  }
);

test(
  'un miembro puede pausar, reanudar, avanzar y retroceder',
  async () => {
    const assistant = await initializeAssistant();

    const actions = [
      ['pausa la música', 'pause'],
      ['reanuda la música', 'resume'],
      ['pasa a la siguiente canción', 'next'],
      ['vuelve a la canción anterior', 'previous'],
      ['limpia la cola', 'clear_queue']
    ];

    for (const [message, expectedAction] of actions) {
      const result = await assistant.processMessageStream({
        groupId: GROUP_ID,
        actorId: MEMBER_ID,
        message: `LIRA, ${message}`,
        onChunk: () => {}
      });

      assert.equal(result.enabled, true);

      const control = calls.findLast(
        item => item.type === 'control'
      );

      assert.ok(control);
      assert.equal(control.action, expectedAction);
    }

    assert.equal(
      calls.filter(item => item.type === 'search').length,
      0
    );

    assert.equal(
      calls.filter(item => item.type === 'control').length,
      actions.length
    );
  }
);

test(
  'un miembro puede agregar una canción a la cola',
  async () => {
    const assistant = await initializeAssistant();

    const result = await assistant.processMessageStream({
      groupId: GROUP_ID,
      actorId: MEMBER_ID,
      message: 'LIRA, agrega Tar a la cola',
      onChunk: () => {}
    });

    assert.equal(result.enabled, true);
    assert.equal(calls.length, 2);
    assert.equal(calls[0].type, 'search');
    assert.equal(calls[1].type, 'control');
    assert.equal(calls[1].action, 'enqueue');
    assert.equal(calls[1].trackId, TRACK_ID);
  }
);

test(
  'un usuario ajeno al grupo no puede controlar su música',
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
  'la búsqueda recibe el grupo y el miembro autenticados',
  async () => {
    const assistant = await initializeAssistant();

    await assistant.processMessageStream({
      groupId: GROUP_ID,
      actorId: MEMBER_ID,
      message: 'LIRA, busca Tar',
      onChunk: () => {}
    });

    const search = calls.find(
      item => item.type === 'search'
    );

    assert.ok(search);
    assert.equal(search.groupId, GROUP_ID);
    assert.equal(search.actorId, MEMBER_ID);
  }
);

test(
  'el control rechaza acciones no admitidas',
  async () => {
    await initializeAssistant();

    await assert.rejects(
      runWithToolContext(
        createDirectToolContext(),
        () => executeTool(
          'controlGroupMusic',
          { action: 'delete_library' },
          MEMBER_ID
        )
      ),
      /no está permitida/
    );

    assert.equal(calls.length, 0);
  }
);

test(
  'play y enqueue requieren un identificador de canción',
  async () => {
    await initializeAssistant();

    for (const action of ['play', 'enqueue']) {
      await assert.rejects(
        runWithToolContext(
          createDirectToolContext(),
          () => executeTool(
            'controlGroupMusic',
            { action },
            MEMBER_ID
          )
        ),
        /indicar una canción/
      );
    }

    assert.equal(calls.length, 0);
  }
);
