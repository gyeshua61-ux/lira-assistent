'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');

const {
  createRepositoryAgent
} = require('../brain/repository-agent');

function createMockQueue() {
  const calls = {
    enqueue: [],
    getTask: [],
    listTasks: [],
    startWorker: [],
    stopWorker: []
  };

  const queue = {
    async enqueue(task) {
      calls.enqueue.push(task);

      return {
        id: 'task-123',
        status: 'queued',
        type: task.type
      };
    },

    async getTask(userId, taskId) {
      calls.getTask.push({ userId, taskId });

      return {
        id: taskId,
        userId,
        status: 'queued'
      };
    },

    async listTasks(userId, options) {
      calls.listTasks.push({ userId, options });

      return [];
    },

    async startWorker(handler) {
      calls.startWorker.push(handler);
      return true;
    },

    async stopWorker() {
      calls.stopWorker.push(true);
      return true;
    }
  };

  return { queue, calls };
}

function createMockReader() {
  const calls = {
    exploreRepository: [],
    readGitHubFile: []
  };

  const reader = {
    async exploreRepository(
      owner,
      repo,
      branch,
      userId
    ) {
      calls.exploreRepository.push({
        owner,
        repo,
        branch,
        userId
      });

      return {
        owner,
        repo,
        branch: branch || 'main',
        truncated: false,
        files: [
          {
            path: 'index.js',
            name: 'index.js'
          }
        ]
      };
    },

    async readGitHubFile(
      owner,
      repo,
      filePath,
      branch,
      userId
    ) {
      calls.readGitHubFile.push({
        owner,
        repo,
        filePath,
        branch,
        userId
      });

      return {
        path: filePath,
        name: filePath.split('/').pop(),
        sha: 'abc123',
        size: 100,
        content: 'contenido de prueba'
      };
    }
  };

  return { reader, calls };
}

function createAgent() {
  const mockQueue = createMockQueue();
  const mockReader = createMockReader();

  const agent = createRepositoryAgent({
    queue: mockQueue.queue,
    repositoryReader: mockReader.reader
  });

  return {
    agent,
    ...mockQueue,
    ...mockReader,
    calls: {
      ...mockQueue.calls,
      ...mockReader.calls
    }
  };
}

test('Repository Agent exige una cola válida', () => {
  const { reader } = createMockReader();

  assert.throws(
    () => createRepositoryAgent({
      queue: {},
      repositoryReader: reader
    }),
    /cola de tareas no implementa/
  );
});

test('Repository Agent exige un lector de repositorios válido', () => {
  const { queue } = createMockQueue();

  assert.throws(
    () => createRepositoryAgent({
      queue,
      repositoryReader: {}
    }),
    /lector de repositorios no está configurado/
  );
});

test('Envía una inspección a la cola del usuario autenticado', async () => {
  const { agent, calls } = createAgent();

  const result = await agent.submitRepositoryInspection({
    userId: 'user-1',
    owner: 'owner',
    repo: 'repository',
    branch: 'main'
  });

  assert.equal(result.id, 'task-123');
  assert.equal(result.status, 'queued');

  assert.deepEqual(calls.enqueue[0], {
    userId: 'user-1',
    type: 'inspect_repository',
    payload: {
      owner: 'owner',
      repo: 'repository',
      branch: 'main'
    }
  });
});

test('Envía la lectura de un archivo a la cola', async () => {
  const { agent, calls } = createAgent();

  await agent.submitFileRead({
    userId: 'user-2',
    owner: 'owner',
    repo: 'repository',
    filePath: 'src/index.js',
    branch: 'main'
  });

  assert.deepEqual(calls.enqueue[0], {
    userId: 'user-2',
    type: 'read_file',
    payload: {
      owner: 'owner',
      repo: 'repository',
      filePath: 'src/index.js',
      branch: 'main'
    }
  });
});

test('Rechaza inspecciones sin usuario autenticado', async () => {
  const { agent } = createAgent();

  await assert.rejects(
    agent.submitRepositoryInspection({
      owner: 'owner',
      repo: 'repository'
    }),
    /usuario autenticado/
  );
});

test('Rechaza nombres de repositorio inválidos', async () => {
  const { agent } = createAgent();

  await assert.rejects(
    agent.submitRepositoryInspection({
      userId: 'user-1',
      owner: '../owner',
      repo: 'repository'
    }),
    /campo owner no es válido/
  );

  await assert.rejects(
    agent.submitRepositoryInspection({
      userId: 'user-1',
      owner: 'owner',
      repo: '../repository'
    }),
    /campo repo no es válido/
  );
});

test('Rechaza rutas inseguras al solicitar un archivo', async () => {
  const { agent } = createAgent();

  for (const filePath of [
    '',
    '/etc/passwd',
    '../secret.txt',
    'src/../secret.js',
    'src//index.js',
    'src/./index.js',
    'src\\index.js'
  ]) {
    await assert.rejects(
      agent.submitFileRead({
        userId: 'user-1',
        owner: 'owner',
        repo: 'repository',
        filePath
      }),
      /ruta del archivo no es válida/
    );
  }
});

test('Consulta una tarea usando usuario e identificador', async () => {
  const { agent, calls } = createAgent();

  const task = await agent.getTask({
    userId: 'user-3',
    taskId: 'task-123'
  });

  assert.equal(task.id, 'task-123');

  assert.deepEqual(calls.getTask[0], {
    userId: 'user-3',
    taskId: 'task-123'
  });
});

test('Lista las tareas del usuario con límite configurado', async () => {
  const { agent, calls } = createAgent();

  const tasks = await agent.listTasks({
    userId: 'user-4',
    limit: 10
  });

  assert.deepEqual(tasks, []);

  assert.deepEqual(calls.listTasks[0], {
    userId: 'user-4',
    options: {
      limit: 10
    }
  });
});

test('Rechaza límites de tareas fuera del rango permitido', async () => {
  const { agent } = createAgent();

  for (const limit of [
    0,
    -1,
    51,
    1.5,
    '10'
  ]) {
    await assert.rejects(
      agent.listTasks({
        userId: 'user-1',
        limit
      }),
      /límite de tareas no es válido/
    );
  }
});

test('Ejecuta una inspección y devuelve los archivos', async () => {
  const { agent, calls } = createAgent();

  const result = await agent.executeTask({
    userId: 'user-5',
    type: 'inspect_repository',
    payload: {
      owner: 'owner',
      repo: 'repository',
      branch: 'main'
    }
  });

  assert.equal(result.success, true);
  assert.equal(result.type, 'inspect_repository');
  assert.equal(result.owner, 'owner');
  assert.equal(result.repo, 'repository');
  assert.equal(result.totalFiles, 1);
  assert.equal(result.files[0].path, 'index.js');

  assert.deepEqual(calls.exploreRepository[0], {
    owner: 'owner',
    repo: 'repository',
    branch: 'main',
    userId: 'user-5'
  });
});

test('Ejecuta una lectura y devuelve el contenido', async () => {
  const { agent, calls } = createAgent();

  const result = await agent.executeTask({
    userId: 'user-6',
    type: 'read_file',
    payload: {
      owner: 'owner',
      repo: 'repository',
      filePath: 'src/index.js',
      branch: 'main'
    }
  });

  assert.equal(result.success, true);
  assert.equal(result.type, 'read_file');
  assert.equal(result.path, 'src/index.js');
  assert.equal(result.content, 'contenido de prueba');

  assert.deepEqual(calls.readGitHubFile[0], {
    owner: 'owner',
    repo: 'repository',
    filePath: 'src/index.js',
    branch: 'main',
    userId: 'user-6'
  });
});

test('Rechaza tareas con usuario inválido', async () => {
  const { agent } = createAgent();

  await assert.rejects(
    agent.executeTask({
      type: 'inspect_repository',
      payload: {
        owner: 'owner',
        repo: 'repository'
      }
    }),
    /usuario autenticado/
  );
});

test('Rechaza tipos de tarea desconocidos', async () => {
  const { agent } = createAgent();

  await assert.rejects(
    agent.executeTask({
      userId: 'user-1',
      type: 'delete_repository',
      payload: {}
    }),
    /tipo de tarea solicitado no está permitido/
  );
});

test('Rechaza resultados de inspección inválidos', async () => {
  const { queue } = createMockQueue();

  const reader = {
    async exploreRepository() {
      return {
        files: null
      };
    },

    async readGitHubFile() {
      return {
        content: ''
      };
    }
  };

  const agent = createRepositoryAgent({
    queue,
    repositoryReader: reader
  });

  await assert.rejects(
    agent.executeTask({
      userId: 'user-1',
      type: 'inspect_repository',
      payload: {
        owner: 'owner',
        repo: 'repository'
      }
    }),
    /lista válida de archivos/
  );
});

test('Rechaza archivos sin contenido de texto', async () => {
  const { queue } = createMockQueue();

  const reader = {
    async exploreRepository() {
      return {
        files: []
      };
    },

    async readGitHubFile() {
      return {
        content: null
      };
    }
  };

  const agent = createRepositoryAgent({
    queue,
    repositoryReader: reader
  });

  await assert.rejects(
    agent.executeTask({
      userId: 'user-1',
      type: 'read_file',
      payload: {
        owner: 'owner',
        repo: 'repository',
        filePath: 'src/index.js'
      }
    }),
    /contenido de archivo válido/
  );
});

test('Inicia el worker una sola vez', async () => {
  const { agent, calls } = createAgent();

  assert.equal(await agent.startWorker(), true);
  assert.equal(await agent.startWorker(), false);

  assert.equal(calls.startWorker.length, 1);
  assert.equal(typeof calls.startWorker[0], 'function');
});

test('Detiene el worker iniciado', async () => {
  const { agent, calls } = createAgent();

  await agent.startWorker();

  assert.equal(await agent.stopWorker(), true);
  assert.equal(await agent.stopWorker(), false);

  assert.equal(calls.stopWorker.length, 1);
});
