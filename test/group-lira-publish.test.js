'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const TEMP_ROOT = fs.mkdtempSync(
  path.join(os.tmpdir(), 'lira-group-publish-')
);

const GROUP_ASSISTANT_DIR = path.join(
  TEMP_ROOT,
  'assistant'
);

const MEMORY_DIR = path.join(
  TEMP_ROOT,
  'memory'
);

const GROUPS_DIR = path.join(
  TEMP_ROOT,
  'groups'
);

process.env.LIRA_GROUP_ASSISTANT_DIR = GROUP_ASSISTANT_DIR;
process.env.LIRA_MEMORY_DIR = MEMORY_DIR;
process.env.LIRA_GROUPS_DIR = GROUPS_DIR;

const GROUP_ID = '550e8400-e29b-41d4-a716-446655440000';

const roles = new Map();
const aiCalls = [];

let aiResponder = null;

function roleKey(groupId, actorId) {
  return `${groupId}:${actorId}`;
}

function setRole(groupId, actorId, role) {
  roles.set(roleKey(groupId, actorId), role);
}

async function fakeAskAI(message, history, memoryId, options) {
  aiCalls.push({
    message,
    history: structuredClone(history),
    memoryId,
    options: structuredClone(options)
  });

  if (typeof aiResponder === 'function') {
    return aiResponder({
      message,
      history,
      memoryId,
      options
    });
  }

  return `Respuesta simulada: ${message}`;
}

const aiClientPath = require.resolve('../brain/ai-client');

require.cache[aiClientPath] = {
  id: aiClientPath,
  filename: aiClientPath,
  loaded: true,
  exports: {
    askAI: fakeAskAI
  }
};

const {
  createGroupAssistant,
  getGroupMemoryId,
  GROUP_ALLOWED_TOOLS
} = require('../lira-group-assistant');

const {
  getToolDefinitions,
  executeTool
} = require('../brain/tool-manager');

const {
  listMessages
} = require('../memory/group-messages');

function authorize({ groupId, actorId }) {
  return roles.get(roleKey(groupId, actorId)) || {
    isMember: false,
    isAdmin: false
  };
}

function createAssistant() {
  return createGroupAssistant({
    authorize
  });
}

async function prepareEnvironment() {
  await Promise.all([
    fs.promises.rm(GROUP_ASSISTANT_DIR, {
      recursive: true,
      force: true
    }),
    fs.promises.rm(MEMORY_DIR, {
      recursive: true,
      force: true
    }),
    fs.promises.rm(GROUPS_DIR, {
      recursive: true,
      force: true
    })
  ]);

  await Promise.all([
    fs.promises.mkdir(GROUP_ASSISTANT_DIR, {
      recursive: true
    }),
    fs.promises.mkdir(MEMORY_DIR, {
      recursive: true
    }),
    fs.promises.mkdir(GROUPS_DIR, {
      recursive: true
    })
  ]);

  roles.clear();
  aiCalls.length = 0;
  aiResponder = null;

  setRole(GROUP_ID, 'owner-a', {
    isMember: true,
    isAdmin: true
  });

  setRole(GROUP_ID, 'member-a', {
    isMember: true,
    isAdmin: false
  });
}

test.beforeEach(async () => {
  await prepareEnvironment();
});

test.after(async () => {
  await fs.promises.rm(TEMP_ROOT, {
    recursive: true,
    force: true
  });
});

// ============================================================
// 1. PUBLICACIÓN REAL DESDE EL PANEL ADMINISTRATIVO
// ============================================================

test(
  'permite al administrador publicar un mensaje LIRA en general',
  async () => {
    const assistant = createAssistant();

    await assistant.initializeGroup({
      groupId: GROUP_ID,
      groupName: 'Grupo de prueba',
      actorId: 'owner-a'
    });

    aiResponder = async ({ options }) => {
      const definitions = getToolDefinitions();

      const publicationTool = definitions.find(
        item =>
          item.function &&
          item.function.name === 'publishGroupMessage'
      );

      assert.ok(
        publicationTool,
        'La herramienta debe estar disponible para el administrador.'
      );

      assert.ok(
        options.allowedTools.includes('publishGroupMessage'),
        'La herramienta debe estar autorizada en allowedTools.'
      );

      return executeTool(
        'publishGroupMessage',
        {
          message: 'Aviso oficial publicado por LIRA.'
        },
        getGroupMemoryId(GROUP_ID)
      ).then(result => {
        assert.equal(result.success, true);
        assert.equal(result.published, true);
        assert.ok(result.messageId);

        return 'El aviso fue publicado en el chat general.';
      });
    };

    const response = await assistant.processAdminMessage({
      groupId: GROUP_ID,
      actorId: 'owner-a',
      message: 'Publica el aviso en el chat general.'
    });

    assert.equal(
      response.reply,
      'El aviso fue publicado en el chat general.'
    );

    const messages = await listMessages(
      GROUP_ID,
      'general'
    );

    assert.equal(messages.length, 1);

    assert.equal(
      messages[0].message,
      'Aviso oficial publicado por LIRA.'
    );

    assert.equal(messages[0].author, 'LIRA');
    assert.equal(messages[0].userId, 'lira-assistant');
    assert.equal(messages[0].liraId, 'lira');
    assert.ok(messages[0].id);
  }
);

// ============================================================
// 2. LOS MIEMBROS NO RECIBEN LA HERRAMIENTA ADMINISTRATIVA
// ============================================================

test(
  'no habilita publishGroupMessage en conversaciones de miembros',
  async () => {
    const assistant = createAssistant();

    await assistant.initializeGroup({
      groupId: GROUP_ID,
      groupName: 'Grupo de prueba',
      actorId: 'owner-a'
    });

    aiResponder = async ({ options }) => {
      const definitions = getToolDefinitions();

      const publicationTool = definitions.find(
        item =>
          item.function &&
          item.function.name === 'publishGroupMessage'
      );

      assert.equal(
        publicationTool,
        undefined,
        'Un miembro no debe recibir la definición de publicación.'
      );

      assert.equal(
        options.allowedTools.includes('publishGroupMessage'),
        false
      );

      return 'Hola, puedo responder tus preguntas.';
    };

    const response = await assistant.processMessage({
      groupId: GROUP_ID,
      actorId: 'member-a',
      message: 'Hola LIRA.'
    });

    assert.equal(
      response.reply,
      'Hola, puedo responder tus preguntas.'
    );

    assert.equal(aiCalls.length, 1);

    assert.deepEqual(
      aiCalls[0].options.allowedTools,
      [...GROUP_ALLOWED_TOOLS]
    );

    const messages = await listMessages(
      GROUP_ID,
      'general'
    );

    assert.equal(
      messages.length,
      0,
      'La conversación de un miembro no debe publicar mensajes generales.'
    );
  }
);
