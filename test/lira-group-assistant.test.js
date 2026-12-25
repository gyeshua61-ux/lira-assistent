'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');

// ============================================================
// ENTORNO AISLADO
// ============================================================

const TEMP_ROOT = fs.mkdtempSync(
  path.join(os.tmpdir(), 'lira-groups-tests-')
);

const GROUP_ASSISTANT_DIR = path.join(
  TEMP_ROOT,
  'group-assistant'
);

const MEMORY_DIR = path.join(
  TEMP_ROOT,
  'memory'
);

process.env.LIRA_GROUP_ASSISTANT_DIR = GROUP_ASSISTANT_DIR;
process.env.LIRA_MEMORY_DIR = MEMORY_DIR;

// ============================================================
// IA SIMULADA
// No se realizan llamadas a Gemini, Groq ni OpenRouter.
// ============================================================

const aiClientPath = require.resolve('../brain/ai-client');
const aiCalls = [];

async function fakeAskAI(message, history, memoryId, options) {
  aiCalls.push({
    message,
    history: structuredClone(history),
    memoryId,
    options: structuredClone(options)
  });

  return `Respuesta simulada: ${message}`;
}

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

// ============================================================
// DATOS FICTICIOS Y AUTORIZACIÓN
// ============================================================

const roles = new Map();

function roleKey(groupId, actorId) {
  return `${groupId}:${actorId}`;
}

function setRole(groupId, actorId, role) {
  roles.set(roleKey(groupId, actorId), role);
}

function authorize({ groupId, actorId }) {
  return roles.get(roleKey(groupId, actorId)) || {
    isMember: false,
    isAdmin: false
  };
}

function createAssistant() {
  return createGroupAssistant({ authorize });
}

function resetEnvironment() {
  fs.rmSync(GROUP_ASSISTANT_DIR, {
    recursive: true,
    force: true
  });

  fs.rmSync(MEMORY_DIR, {
    recursive: true,
    force: true
  });

  roles.clear();
  aiCalls.length = 0;

  fs.mkdirSync(GROUP_ASSISTANT_DIR, { recursive: true });
  fs.mkdirSync(MEMORY_DIR, { recursive: true });

  setRole('grupo-a', 'owner-a', {
    isMember: true,
    isAdmin: true
  });

  setRole('grupo-a', 'member-a', {
    isMember: true,
    isAdmin: false
  });

  setRole('grupo-a', 'admin-a', {
    isMember: true,
    isAdmin: true
  });

  setRole('grupo-b', 'owner-b', {
    isMember: true,
    isAdmin: true
  });

  setRole('grupo-b', 'member-b', {
    isMember: true,
    isAdmin: false
  });
}

test.beforeEach(() => {
  resetEnvironment();
});

test.after(() => {
  fs.rmSync(TEMP_ROOT, {
    recursive: true,
    force: true
  });
});

// ============================================================
// 1. INICIALIZACIÓN INDEPENDIENTE
// ============================================================

test('inicializa LIRA de forma independiente en dos grupos', async () => {
  const assistant = createAssistant();

  const groupA = await assistant.initializeGroup({
    groupId: 'grupo-a',
    groupName: 'Grupo A',
    actorId: 'owner-a'
  });

  const groupB = await assistant.initializeGroup({
    groupId: 'grupo-b',
    groupName: 'Grupo B',
    actorId: 'owner-b'
  });

  assert.equal(groupA.enabled, true);
  assert.equal(groupB.enabled, true);

  assert.equal(groupA.name, 'Grupo A');
  assert.equal(groupB.name, 'Grupo B');

  assert.notEqual(groupA.groupId, groupB.groupId);
});

// ============================================================
// 2. CONTROL DE MEMBRESÍA
// ============================================================

test('rechaza a usuarios que no pertenecen al grupo', async () => {
  const assistant = createAssistant();

  await assistant.initializeGroup({
    groupId: 'grupo-a',
    groupName: 'Grupo A',
    actorId: 'owner-a'
  });

  await assert.rejects(
    assistant.processMessage({
      groupId: 'grupo-a',
      actorId: 'usuario-externo',
      message: 'Hola LIRA'
    }),
    /pertenecer al grupo/
  );

  assert.equal(aiCalls.length, 0);
});

// ============================================================
// 3. PERMISOS DE ADMINISTRACIÓN
// ============================================================

test('impide que un miembro normal cambie la configuración', async () => {
  const assistant = createAssistant();

  await assistant.initializeGroup({
    groupId: 'grupo-a',
    groupName: 'Grupo A',
    actorId: 'owner-a'
  });

  await assert.rejects(
    assistant.updateGroupSettings({
      groupId: 'grupo-a',
      actorId: 'member-a',
      changes: {
        instructions: 'Instrucciones no autorizadas'
      }
    }),
    /administradores del grupo/
  );
});

test('permite que el administrador configure LIRA', async () => {
  const assistant = createAssistant();

  await assistant.initializeGroup({
    groupId: 'grupo-a',
    groupName: 'Grupo A',
    actorId: 'owner-a'
  });

  const result = await assistant.updateGroupSettings({
    groupId: 'grupo-a',
    actorId: 'admin-a',
    changes: {
      instructions: 'Priorizar los proyectos del grupo.'
    }
  });

  assert.equal(
    result.instructions,
    'Priorizar los proyectos del grupo.'
  );
});

// ============================================================
// 4. AISLAMIENTO DE INSTRUCCIONES E HISTORIAL
// ============================================================

test('separa instrucciones, memoria e historial entre grupos', async () => {
  const assistant = createAssistant();

  await assistant.initializeGroup({
    groupId: 'grupo-a',
    groupName: 'Grupo A',
    actorId: 'owner-a'
  });

  await assistant.initializeGroup({
    groupId: 'grupo-b',
    groupName: 'Grupo B',
    actorId: 'owner-b'
  });

  await assistant.updateGroupSettings({
    groupId: 'grupo-a',
    actorId: 'owner-a',
    changes: {
      instructions: 'Instrucciones privadas del Grupo A.'
    }
  });

  await assistant.updateGroupSettings({
    groupId: 'grupo-b',
    actorId: 'owner-b',
    changes: {
      instructions: 'Instrucciones privadas del Grupo B.'
    }
  });

  await assistant.processMessage({
    groupId: 'grupo-a',
    actorId: 'member-a',
    message: 'Mensaje exclusivo A'
  });

  await assistant.processMessage({
    groupId: 'grupo-b',
    actorId: 'member-b',
    message: 'Mensaje exclusivo B'
  });

  await assistant.processMessage({
    groupId: 'grupo-a',
    actorId: 'member-a',
    message: 'Segundo mensaje A'
  });

  assert.equal(aiCalls.length, 3);

  const callA1 = aiCalls[0];
  const callB = aiCalls[1];
  const callA2 = aiCalls[2];

  assert.notEqual(callA1.memoryId, callB.memoryId);

  // Todas las conversaciones deben utilizar el matiz de Grupos.
  assert.equal(callA1.options.area, 'grupos');
  assert.equal(callB.options.area, 'grupos');
  assert.equal(callA2.options.area, 'grupos');

  assert.match(
    callA1.options.systemContext,
    /Instrucciones privadas del Grupo A/
  );

  assert.match(
    callB.options.systemContext,
    /Instrucciones privadas del Grupo B/
  );

  assert.equal(callA1.history.length, 0);
  assert.equal(callB.history.length, 0);

  assert.equal(callA2.history.length, 2);

  assert.ok(
    callA2.history.every(item =>
      !item.content.includes('Mensaje exclusivo B')
    )
  );

  // LIRA recibe las herramientas compartidas autorizadas.
  assert.deepEqual(
    callA1.options.allowedTools,
    [...GROUP_ALLOWED_TOOLS]
  );

  assert.deepEqual(
    callB.options.allowedTools,
    [...GROUP_ALLOWED_TOOLS]
  );

  // No se habilitan herramientas privadas ni de GitHub.
  assert.equal(
    callA1.options.allowedTools.includes('getMyRepositories'),
    false
  );

  assert.equal(
    callA1.options.allowedTools.includes('readTextFile'),
    false
  );
});

// ============================================================
// 5. CONTEXTO DEL PANEL ADMINISTRATIVO
// ============================================================

test('mantiene el matiz de Grupos y permisos en el panel administrativo', async () => {
  const assistant = createAssistant();

  await assistant.initializeGroup({
    groupId: 'grupo-a',
    groupName: 'Grupo A',
    actorId: 'owner-a'
  });

  await assistant.updateGroupSettings({
    groupId: 'grupo-a',
    actorId: 'owner-a',
    changes: {
      instructions: 'Priorizar la organización de la comunidad.'
    }
  });

  await assistant.processAdminMessage({
    groupId: 'grupo-a',
    actorId: 'admin-a',
    message: 'Prepara un anuncio para el grupo.'
  });

  assert.equal(aiCalls.length, 1);

  const adminCall = aiCalls[0];

  assert.equal(adminCall.options.area, 'grupos');

  assert.match(
    adminCall.options.systemContext,
    /PANEL RESERVADO DE ADMINISTRACIÓN/
  );

  assert.match(
    adminCall.options.systemContext,
    /Priorizar la organización de la comunidad/
  );

  assert.ok(
    adminCall.options.allowedTools.includes('publishGroupMessage')
  );

  assert.deepEqual(
    adminCall.options.allowedTools.filter(tool =>
      GROUP_ALLOWED_TOOLS.includes(tool)
    ),
    [...GROUP_ALLOWED_TOOLS]
  );

  assert.equal(
    adminCall.options.allowedTools.includes('getMyRepositories'),
    false
  );

  assert.equal(
    adminCall.options.allowedTools.includes('readTextFile'),
    false
  );
});
// ============================================================
// 6. AISLAMIENTO DE TAREAS Y PROYECTOS
// ============================================================

test('mantiene tareas y proyectos separados por grupo', async () => {
  const assistant = createAssistant();

  await assistant.initializeGroup({
    groupId: 'grupo-a',
    groupName: 'Grupo A',
    actorId: 'owner-a'
  });

  await assistant.initializeGroup({
    groupId: 'grupo-b',
    groupName: 'Grupo B',
    actorId: 'owner-b'
  });

  const projectA = await assistant.createGroupProject({
    groupId: 'grupo-a',
    actorId: 'member-a',
    name: 'Proyecto A'
  });

  const projectB = await assistant.createGroupProject({
    groupId: 'grupo-b',
    actorId: 'member-b',
    name: 'Proyecto B'
  });

  const taskA = await assistant.createGroupTask({
    groupId: 'grupo-a',
    actorId: 'member-a',
    title: 'Tarea A',
    projectId: projectA.id
  });

  const taskB = await assistant.createGroupTask({
    groupId: 'grupo-b',
    actorId: 'member-b',
    title: 'Tarea B',
    projectId: projectB.id
  });

  const workspaceA = await assistant.getGroupWorkspace({
    groupId: 'grupo-a',
    actorId: 'member-a'
  });

  const workspaceB = await assistant.getGroupWorkspace({
    groupId: 'grupo-b',
    actorId: 'member-b'
  });

  assert.equal(workspaceA.projects.length, 1);
  assert.equal(workspaceB.projects.length, 1);

  assert.equal(workspaceA.tasks.length, 1);
  assert.equal(workspaceB.tasks.length, 1);

  assert.equal(workspaceA.projects[0].name, 'Proyecto A');
  assert.equal(workspaceB.projects[0].name, 'Proyecto B');

  assert.equal(workspaceA.tasks[0].id, taskA.id);
  assert.equal(workspaceB.tasks[0].id, taskB.id);

  assert.notEqual(projectA.id, projectB.id);
});

// ============================================================
// 7. AISLAMIENTO DE IDENTIFICADORES DE MEMORIA
// ============================================================

test('genera identificadores de memoria distintos por grupo', () => {
  const memoryA = getGroupMemoryId('grupo-a');
  const memoryB = getGroupMemoryId('grupo-b');

  assert.notEqual(memoryA, memoryB);

  assert.match(memoryA, /^lira-group-/);
  assert.match(memoryB, /^lira-group-/);
});

// ============================================================
// 8. MENSAJES SIMULTÁNEOS
// ============================================================

test('conserva los mensajes cuando llegan simultáneamente', async () => {
  const assistant = createAssistant();

  await assistant.initializeGroup({
    groupId: 'grupo-a',
    groupName: 'Grupo A',
    actorId: 'owner-a'
  });

  const results = await Promise.all([
    assistant.processMessage({
      groupId: 'grupo-a',
      actorId: 'member-a',
      message: 'Mensaje simultáneo uno'
    }),
    assistant.processMessage({
      groupId: 'grupo-a',
      actorId: 'member-a',
      message: 'Mensaje simultáneo dos'
    })
  ]);

  assert.equal(results.length, 2);
  assert.equal(aiCalls.length, 2);

  assert.ok(
    aiCalls.every(call => call.options.area === 'grupos')
  );

  const settings = await assistant.getGroupSettings({
    groupId: 'grupo-a',
    actorId: 'owner-a'
  });

  // Cada mensaje debe conservar su entrada y su respuesta.
  const assistantState = await fs.promises.readFile(
    path.join(
      GROUP_ASSISTANT_DIR,
      `${require('node:crypto')
        .createHash('sha256')
        .update('grupo-a')
        .digest('hex')}.json`
    ),
    'utf8'
  );

  const savedState = JSON.parse(assistantState);

  assert.equal(savedState.history.length, 4);
  assert.equal(settings.groupId, 'grupo-a');

  const userMessages = savedState.history
    .filter(item => item.role === 'user')
    .map(item => item.content);

  assert.ok(userMessages.includes('Mensaje simultáneo uno'));
  assert.ok(userMessages.includes('Mensaje simultáneo dos'));
});

// ============================================================
// 9. PERSISTENCIA TRAS REINICIAR EL PROCESO
// ============================================================

test('conserva configuración, tareas y proyectos tras reiniciar el proceso', async () => {
  const assistant = createAssistant();

  await assistant.initializeGroup({
    groupId: 'grupo-a',
    groupName: 'Grupo A',
    actorId: 'owner-a'
  });

  await assistant.updateGroupSettings({
    groupId: 'grupo-a',
    actorId: 'owner-a',
    changes: {
      instructions: 'Configuración persistente de prueba.'
    }
  });

  await assistant.createGroupProject({
    groupId: 'grupo-a',
    actorId: 'member-a',
    name: 'Proyecto persistente'
  });

  await assistant.createGroupTask({
    groupId: 'grupo-a',
    actorId: 'member-a',
    title: 'Tarea persistente'
  });

  const childScript = `
    const { createGroupAssistant } = require(
      ${JSON.stringify(path.resolve(
        __dirname,
        '..',
        'lira-group-assistant.js'
      ))}
    );

    const assistant = createGroupAssistant({
      authorize: async () => ({
        isMember: true,
        isAdmin: true
      })
    });

    (async () => {
      const settings = await assistant.getGroupSettings({
        groupId: 'grupo-a',
        actorId: 'owner-a'
      });

      const workspace = await assistant.getGroupWorkspace({
        groupId: 'grupo-a',
        actorId: 'owner-a'
      });

      process.stdout.write(JSON.stringify({
        settings,
        workspace
      }));
    })().catch(error => {
      console.error(error);
      process.exitCode = 1;
    });
  `;

  const child = spawnSync(
    process.execPath,
    ['-e', childScript],
    {
      cwd: path.resolve(__dirname, '..'),
      encoding: 'utf8',
      env: {
        ...process.env,
        LIRA_GROUP_ASSISTANT_DIR: GROUP_ASSISTANT_DIR,
        LIRA_MEMORY_DIR: MEMORY_DIR
      }
    }
  );

  assert.equal(
    child.status,
    0,
    `El proceso nuevo falló: ${child.stderr}`
  );

  const recovered = JSON.parse(child.stdout);

  assert.equal(
    recovered.settings.instructions,
    'Configuración persistente de prueba.'
  );

  assert.equal(
    recovered.workspace.projects[0].name,
    'Proyecto persistente'
  );

  assert.equal(
    recovered.workspace.tasks[0].title,
    'Tarea persistente'
  );
});
