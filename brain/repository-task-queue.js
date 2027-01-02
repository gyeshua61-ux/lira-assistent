
'use strict';

const fs = require('node:fs/promises');
const path = require('node:path');
const crypto = require('node:crypto');

const STORAGE_DIR = path.resolve(
  process.env.LIRA_REPOSITORY_TASKS_DIR ||
  '/data/repository-tasks'
);

const STORAGE_FILE = path.join(
  STORAGE_DIR,
  'queue.json'
);

const LOCK_DIR = `${STORAGE_FILE}.lock`;

const MAX_USER_ID_LENGTH = 128;
const MAX_TASKS = 1000;
const MAX_LIST_LIMIT = 50;
const MAX_PAYLOAD_BYTES = 32 * 1024;
const MAX_RESULT_BYTES = 512 * 1024;
const MAX_ATTEMPTS = 3;

const POLL_INTERVAL_MS = 1500;
const LEASE_DURATION_MS = 120000;
const LOCK_TIMEOUT_MS = 15000;
const LOCK_STALE_MS = 120000;
const TERMINAL_RETENTION_MS = 7 * 24 * 60 * 60 * 1000;

const ALLOWED_TYPES = new Set([
  'inspect_repository',
  'read_file'
]);

function sleep(ms) {
  return new Promise(resolve => setTimeout(resolve, ms));
}

function validateUserId(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.length > MAX_USER_ID_LENGTH
  ) {
    throw new Error('Se necesita un usuario autenticado.');
  }

  return userId.trim();
}

function validateTaskId(taskId) {
  if (
    typeof taskId !== 'string' ||
    !taskId.trim() ||
    taskId.length > 128
  ) {
    throw new Error('El identificador de tarea no es válido.');
  }

  return taskId.trim();
}

function validateTaskType(type) {
  if (!ALLOWED_TYPES.has(type)) {
    throw new Error('El tipo de tarea no está permitido.');
  }

  return type;
}

function serialize(value, maxBytes, label) {
  let result;

  try {
    result = JSON.stringify(value);
  } catch {
    throw new Error(`No se pudo serializar ${label}.`);
  }

  if (
    typeof result !== 'string' ||
    Buffer.byteLength(result, 'utf8') > maxBytes
  ) {
    throw new Error(`${label} supera el tamaño permitido.`);
  }

  return result;
}

function createEmptyState() {
  return {
    version: 1,
    tasks: [],
    updatedAt: new Date().toISOString()
  };
}

async function ensureStorage() {
  await fs.mkdir(STORAGE_DIR, {
    recursive: true
  });

  const stats = await fs.stat(STORAGE_DIR);

  if (!stats.isDirectory()) {
    throw new Error(
      'El almacenamiento de tareas no es un directorio válido.'
    );
  }

  try {
    await fs.writeFile(
      STORAGE_FILE,
      JSON.stringify(createEmptyState(), null, 2),
      {
        encoding: 'utf8',
        flag: 'wx'
      }
    );
  } catch (error) {
    if (error.code !== 'EEXIST') {
      throw error;
    }
  }
}

async function readStateUnlocked() {
  await ensureStorage();

  const content = await fs.readFile(
    STORAGE_FILE,
    'utf8'
  );

  let state;

  try {
    state = JSON.parse(content);
  } catch {
    throw new Error(
      'La cola de tareas contiene datos inválidos. No se sobrescribirá.'
    );
  }

  if (
    !state ||
    state.version !== 1 ||
    !Array.isArray(state.tasks)
  ) {
    throw new Error(
      'La estructura de la cola de tareas no es válida.'
    );
  }

  return state;
}

async function writeStateUnlocked(state) {
  state.updatedAt = new Date().toISOString();

  const temporaryFile = path.join(
    STORAGE_DIR,
    `queue-${crypto.randomUUID()}.tmp`
  );

  try {
    await fs.writeFile(
      temporaryFile,
      JSON.stringify(state, null, 2),
      {
        encoding: 'utf8',
        flag: 'wx'
      }
    );

    await fs.rename(
      temporaryFile,
      STORAGE_FILE
    );
  } catch (error) {
    await fs.rm(temporaryFile, {
      force: true
    }).catch(() => {});

    throw error;
  }
}

async function acquireLock() {
  await ensureStorage();

  const startedAt = Date.now();

  while (true) {
    try {
      await fs.mkdir(LOCK_DIR);

      await fs.writeFile(
        path.join(LOCK_DIR, 'owner.json'),
        JSON.stringify({
          pid: process.pid,
          createdAt: Date.now()
        }),
        'utf8'
      );

      return;
    } catch (error) {
      if (error.code !== 'EEXIST') {
        throw error;
      }
    }

    try {
      const stats = await fs.stat(LOCK_DIR);

      if (Date.now() - stats.mtimeMs > LOCK_STALE_MS) {
        await fs.rm(LOCK_DIR, {
          recursive: true,
          force: true
        });

        continue;
      }
    } catch (error) {
      if (error.code === 'ENOENT') {
        continue;
      }

      throw error;
    }

    if (Date.now() - startedAt >= LOCK_TIMEOUT_MS) {
      const error = new Error(
        'Tiempo de espera agotado al acceder a la cola.'
      );

      error.code = 'TASK_QUEUE_LOCK_TIMEOUT';

      throw error;
    }

    await sleep(50);
  }
}

async function releaseLock() {
  await fs.rm(LOCK_DIR, {
    recursive: true,
    force: true
  }).catch(error => {
    console.error('[TASK_QUEUE_LOCK_RELEASE_FAILED]', {
      code: error.code || 'LOCK_RELEASE_ERROR'
    });
  });
}

async function withLock(operation) {
  await acquireLock();

  try {
    const state = await readStateUnlocked();

    return await operation(state);
  } finally {
    await releaseLock();
  }
}

function publicTask(task) {
  const {
    userId,
    workerId,
    leaseUntil,
    ...visible
  } = task;

  return visible;
}

function pruneOldTasks(state) {
  const cutoff = Date.now() - TERMINAL_RETENTION_MS;

  state.tasks = state.tasks.filter(task => {
    if (
      task.status !== 'completed' &&
      task.status !== 'failed'
    ) {
      return true;
    }

    const finishedAt = Date.parse(
      task.completedAt || task.updatedAt || ''
    );

    return !Number.isFinite(finishedAt) ||
      finishedAt >= cutoff;
  });

  if (state.tasks.length > MAX_TASKS) {
    const terminal = state.tasks
      .filter(task =>
        task.status === 'completed' ||
        task.status === 'failed'
      )
      .sort((a, b) =>
        Date.parse(a.updatedAt) -
        Date.parse(b.updatedAt)
      );

    while (
      state.tasks.length > MAX_TASKS &&
      terminal.length
    ) {
      const oldest = terminal.shift();

      state.tasks = state.tasks.filter(
        task => task.id !== oldest.id
      );
    }
  }
}

function recoverExpiredTasks(state) {
  const now = Date.now();

  for (const task of state.tasks) {
    if (
      task.status !== 'running' ||
      !Number.isFinite(task.leaseUntil) ||
      task.leaseUntil > now
    ) {
      continue;
    }

    task.workerId = null;
    task.leaseUntil = null;
    task.updatedAt = new Date().toISOString();

    if (task.attempts >= MAX_ATTEMPTS) {
      task.status = 'failed';
      task.completedAt = task.updatedAt;
      task.error = 'La tarea agotó sus intentos de ejecución.';
    } else {
      task.status = 'queued';
      task.availableAt = now;
      task.error = 'La ejecución anterior se interrumpió.';
    }
  }
}

function createRepositoryTaskQueue() {
  let workerPromise = null;
  let stopping = false;
  let activeHandler = null;

  const workerId = [
    process.pid,
    crypto.randomUUID()
  ].join('-');

  async function enqueue({
    userId,
    type,
    payload
  } = {}) {
    const authenticatedUserId = validateUserId(userId);
    const safeType = validateTaskType(type);

    if (
      !payload ||
      typeof payload !== 'object' ||
      Array.isArray(payload)
    ) {
      throw new Error('El contenido de la tarea no es válido.');
    }

    serialize(
      payload,
      MAX_PAYLOAD_BYTES,
      'El contenido de la tarea'
    );

    return withLock(async state => {
      pruneOldTasks(state);

      if (state.tasks.length >= MAX_TASKS) {
        throw new Error(
          'La cola alcanzó su límite de tareas.'
        );
      }

      const now = new Date().toISOString();

      const task = {
        id: crypto.randomUUID(),
        userId: authenticatedUserId,
        type: safeType,
        payload: JSON.parse(JSON.stringify(payload)),
        status: 'queued',
        attempts: 0,
        maxAttempts: MAX_ATTEMPTS,
        createdAt: now,
        updatedAt: now,
        availableAt: Date.now(),
        startedAt: null,
        completedAt: null,
        result: null,
        error: null,
        workerId: null,
        leaseUntil: null
      };

      state.tasks.push(task);

      await writeStateUnlocked(state);

      return publicTask(task);
    });
  }

  async function getTask(userId, taskId) {
    const authenticatedUserId = validateUserId(userId);
    const safeTaskId = validateTaskId(taskId);

    return withLock(async state => {
      const task = state.tasks.find(item =>
        item.id === safeTaskId &&
        item.userId === authenticatedUserId
      );

      return task ? publicTask(task) : null;
    });
  }

  async function listTasks(
    userId,
    { limit = 20 } = {}
  ) {
    const authenticatedUserId = validateUserId(userId);

    if (
      !Number.isInteger(limit) ||
      limit < 1 ||
      limit > MAX_LIST_LIMIT
    ) {
      throw new Error('El límite de tareas no es válido.');
    }

    return withLock(async state => {
      return state.tasks
        .filter(task =>
          task.userId === authenticatedUserId
        )
        .sort((a, b) =>
          Date.parse(b.createdAt) -
          Date.parse(a.createdAt)
        )
        .slice(0, limit)
        .map(publicTask);
    });
  }

  async function claimNextTask() {
    return withLock(async state => {
      recoverExpiredTasks(state);

      const now = Date.now();

      const task = state.tasks
        .filter(item =>
          item.status === 'queued' &&
          item.availableAt <= now
        )
        .sort((a, b) =>
          Date.parse(a.createdAt) -
          Date.parse(b.createdAt)
        )[0];

      if (!task) {
        await writeStateUnlocked(state);
        return null;
      }

      task.status = 'running';
      task.attempts += 1;
      task.startedAt = new Date().toISOString();
      task.updatedAt = task.startedAt;
      task.workerId = workerId;
      task.leaseUntil = now + LEASE_DURATION_MS;
      task.error = null;

      await writeStateUnlocked(state);

      return { ...task };
    });
  }

  async function renewLease(taskId) {
    return withLock(async state => {
      const task = state.tasks.find(item =>
        item.id === taskId &&
        item.status === 'running' &&
        item.workerId === workerId
      );

      if (!task) {
        return false;
      }

      task.leaseUntil = Date.now() + LEASE_DURATION_MS;
      task.updatedAt = new Date().toISOString();

      await writeStateUnlocked(state);

      return true;
    });
  }

  async function completeTask(taskId, result) {
    const serialized = serialize(
      result,
      MAX_RESULT_BYTES,
      'El resultado de la tarea'
    );

    return withLock(async state => {
      const task = state.tasks.find(item =>
        item.id === taskId &&
        item.status === 'running' &&
        item.workerId === workerId
      );

      if (!task) {
        return false;
      }

      task.status = 'completed';
      task.result = JSON.parse(serialized);
      task.completedAt = new Date().toISOString();
      task.updatedAt = task.completedAt;
      task.workerId = null;
      task.leaseUntil = null;
      task.error = null;

      await writeStateUnlocked(state);

      return true;
    });
  }

  async function failTask(taskId, error) {
    return withLock(async state => {
      const task = state.tasks.find(item =>
        item.id === taskId &&
        item.status === 'running' &&
        item.workerId === workerId
      );

      if (!task) {
        return false;
      }

      const message = String(
        error && error.message
          ? error.message
          : error || 'Error desconocido'
      ).slice(0, 2000);

      task.error = message;
      task.updatedAt = new Date().toISOString();
      task.workerId = null;
      task.leaseUntil = null;

      if (task.attempts < MAX_ATTEMPTS) {
        task.status = 'queued';

        const delay = Math.min(
          30000,
          2000 * (2 ** (task.attempts - 1))
        );

        task.availableAt = Date.now() + delay;
      } else {
        task.status = 'failed';
        task.completedAt = task.updatedAt;
      }

      await writeStateUnlocked(state);

      return true;
    });
  }

  async function runWorker() {
    while (!stopping) {
      let task;

      try {
        task = await claimNextTask();
      } catch (error) {
        console.error('[TASK_QUEUE_CLAIM_FAILED]', {
          message: error.message
        });

        await sleep(POLL_INTERVAL_MS);
        continue;
      }

      if (!task) {
        await sleep(POLL_INTERVAL_MS);
        continue;
      }

      let heartbeatBusy = false;

      const heartbeat = setInterval(async () => {
        if (heartbeatBusy) return;

        heartbeatBusy = true;

        try {
          await renewLease(task.id);
        } catch (error) {
          console.error('[TASK_QUEUE_HEARTBEAT_FAILED]', {
            taskId: task.id,
            message: error.message
          });
        } finally {
          heartbeatBusy = false;
        }
      }, Math.floor(LEASE_DURATION_MS / 3));

      heartbeat.unref?.();

      try {
        const result = await activeHandler(task);
        await completeTask(task.id, result);
      } catch (error) {
        console.error('[REPOSITORY_TASK_FAILED]', {
          taskId: task.id,
          type: task.type,
          message: error.message
        });

        try {
          await failTask(task.id, error);
        } catch (queueError) {
          console.error('[TASK_QUEUE_FAILURE_UPDATE_FAILED]', {
            taskId: task.id,
            message: queueError.message
          });
        }
      } finally {
        clearInterval(heartbeat);
      }
    }
  }

  async function startWorker(handler) {
    if (workerPromise) {
      return false;
    }

    if (typeof handler !== 'function') {
      throw new Error(
        'El ejecutor de tareas no es válido.'
      );
    }

    stopping = false;
    activeHandler = handler;

    workerPromise = runWorker().catch(error => {
      console.error('[TASK_QUEUE_WORKER_CRASHED]', {
        message: error.message
      });
    });

    return true;
  }

  async function stopWorker() {
    if (!workerPromise) {
      return false;
    }

    stopping = true;

    await workerPromise;

    workerPromise = null;
    activeHandler = null;

    return true;
  }

  return Object.freeze({
    enqueue,
    getTask,
    listTasks,
    startWorker,
    stopWorker
  });
}

module.exports = {
  createRepositoryTaskQueue
};
