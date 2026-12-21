'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

// ============================================================
// ENTORNO TEMPORAL AISLADO
// ============================================================

const TEMP_ROOT = fs.mkdtempSync(
  path.join(os.tmpdir(), 'lira-group-memory-isolation-')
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
// MÓDULOS BAJO PRUEBA
// ============================================================

const {
  createGroupAssistant,
  getGroupMemoryId
} = require('../lira-group-assistant');

const {
  createNote,
  getNotes,
  searchNotes
} = require('../memory/notes');

const {
  addMemory,
  readMemory,
  updateMemory
} = require('../memory/store');

// ============================================================
// AUTORIZACIÓN FICTICIA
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

function prepareEnvironment() {
  fs.rmSync(GROUP_ASSISTANT_DIR, {
    recursive: true,
    force: true
  });

  fs.rmSync(MEMORY_DIR, {
    recursive: true,
    force: true
  });

  fs.mkdirSync(GROUP_ASSISTANT_DIR, {
    recursive: true
  });

  fs.mkdirSync(MEMORY_DIR, {
    recursive: true
  });

  roles.clear();

  setRole('grupo-a', 'owner-a', {
    isMember: true,
    isAdmin: true
  });

  setRole('grupo-a', 'member-a', {
    isMember: true,
    isAdmin: false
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
  prepareEnvironment();
});

test.after(() => {
  fs.rmSync(TEMP_ROOT, {
    recursive: true,
    force: true
  });
});

// ============================================================
// AISLAMIENTO COMPLETO ENTRE COMUNIDADES
// ============================================================

test(
  'mantiene notas, recuerdos, tareas y proyectos aislados entre grupos',
  async () => {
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

    const memoryIdA = getGroupMemoryId('grupo-a');
    const memoryIdB = getGroupMemoryId('grupo-b');

    assert.notEqual(memoryIdA, memoryIdB);

    // --------------------------------------------------------
    // NOTAS
    // --------------------------------------------------------

    createNote(
      memoryIdA,
      'Nota privada del Grupo A'
    );

    createNote(
      memoryIdB,
      'Nota privada del Grupo B'
    );

    assert.equal(getNotes(memoryIdA).length, 1);
    assert.equal(getNotes(memoryIdB).length, 1);

    assert.equal(
      searchNotes(memoryIdA, 'Grupo B').length,
      0
    );

    assert.equal(
      searchNotes(memoryIdB, 'Grupo A').length,
      0
    );

    // --------------------------------------------------------
    // RECUERDOS
    // --------------------------------------------------------

    const memoryA = addMemory(memoryIdA, {
      category: 'comunidad',
      content: 'Recuerdo exclusivo del Grupo A',
      importance: 8,
      source: 'test'
    });

    const memoryB = addMemory(memoryIdB, {
      category: 'comunidad',
      content: 'Recuerdo exclusivo del Grupo B',
      importance: 7,
      source: 'test'
    });

    assert.ok(memoryA.id);
    assert.ok(memoryB.id);
    assert.notEqual(memoryA.id, memoryB.id);

    const updatedA = updateMemory(
      memoryIdA,
      memoryA.id,
      {
        content: 'Recuerdo actualizado del Grupo A'
      }
    );

    assert.equal(
      updatedA.content,
      'Recuerdo actualizado del Grupo A'
    );

    assert.equal(
      updateMemory(memoryIdB, memoryA.id, {
        content: 'Intento de modificación cruzada'
      }),
      null
    );

    // --------------------------------------------------------
    // TAREAS Y PROYECTOS
    // --------------------------------------------------------

    const projectA = await assistant.createGroupProject({
      groupId: 'grupo-a',
      actorId: 'member-a',
      name: 'Proyecto exclusivo A'
    });

    const projectB = await assistant.createGroupProject({
      groupId: 'grupo-b',
      actorId: 'member-b',
      name: 'Proyecto exclusivo B'
    });

    const taskA = await assistant.createGroupTask({
      groupId: 'grupo-a',
      actorId: 'member-a',
      title: 'Tarea exclusiva A',
      projectId: projectA.id
    });

    const taskB = await assistant.createGroupTask({
      groupId: 'grupo-b',
      actorId: 'member-b',
      title: 'Tarea exclusiva B',
      projectId: projectB.id
    });

    assert.notEqual(projectA.id, projectB.id);
    assert.notEqual(taskA.id, taskB.id);

    // --------------------------------------------------------
    // ESPACIOS DE TRABAJO
    // --------------------------------------------------------

    const workspaceA = await assistant.getGroupWorkspace({
      groupId: 'grupo-a',
      actorId: 'member-a'
    });

    const workspaceB = await assistant.getGroupWorkspace({
      groupId: 'grupo-b',
      actorId: 'member-b'
    });

    assert.equal(workspaceA.notes.length, 1);
    assert.equal(workspaceB.notes.length, 1);

    assert.equal(workspaceA.memories.length, 1);
    assert.equal(workspaceB.memories.length, 1);

    assert.equal(workspaceA.projects.length, 1);
    assert.equal(workspaceB.projects.length, 1);

    assert.equal(workspaceA.tasks.length, 1);
    assert.equal(workspaceB.tasks.length, 1);

    assert.equal(
      workspaceA.notes[0].text,
      'Nota privada del Grupo A'
    );

    assert.equal(
      workspaceB.notes[0].text,
      'Nota privada del Grupo B'
    );

    assert.equal(
      workspaceA.memories[0].content,
      'Recuerdo actualizado del Grupo A'
    );

    assert.equal(
      workspaceB.memories[0].content,
      'Recuerdo exclusivo del Grupo B'
    );

    assert.equal(
      workspaceA.projects[0].name,
      'Proyecto exclusivo A'
    );

    assert.equal(
      workspaceB.projects[0].name,
      'Proyecto exclusivo B'
    );

    assert.equal(
      workspaceA.tasks[0].title,
      'Tarea exclusiva A'
    );

    assert.equal(
      workspaceB.tasks[0].title,
      'Tarea exclusiva B'
    );

    // --------------------------------------------------------
    // VERIFICACIÓN NEGATIVA DE FILTRACIÓN
    // --------------------------------------------------------

    const serializedA = JSON.stringify(workspaceA);
    const serializedB = JSON.stringify(workspaceB);

    assert.equal(
      serializedA.includes('Grupo B'),
      false
    );

    assert.equal(
      serializedB.includes('Grupo A'),
      false
    );

    const storedA = readMemory(memoryIdA);
    const storedB = readMemory(memoryIdB);

    assert.equal(storedA.notes.length, 1);
    assert.equal(storedB.notes.length, 1);

    assert.equal(storedA.memories.length, 1);
    assert.equal(storedB.memories.length, 1);
  }
);
