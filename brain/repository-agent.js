
'use strict';

const TASK_TYPES = Object.freeze({
  INSPECT_REPOSITORY: 'inspect_repository',
  READ_FILE: 'read_file'
});

const MAX_USER_ID_LENGTH = 128;
const MAX_REPOSITORY_FILES = 200;
const MAX_TASK_LIST_LIMIT = 50;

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

function validateName(value, field) {
  if (
    typeof value !== 'string' ||
    !/^[A-Za-z0-9_.-]{1,100}$/.test(value)
  ) {
    throw new Error(`El campo ${field} no es válido.`);
  }

  return value;
}

function validateBranch(branch) {
  if (branch === undefined || branch === null || branch === '') {
    return null;
  }

  if (
    typeof branch !== 'string' ||
    !branch.trim() ||
    branch.length > 255 ||
    /[\u0000-\u001f\u007f]/.test(branch)
  ) {
    throw new Error('La rama indicada no es válida.');
  }

  return branch.trim();
}

function validateFilePath(filePath) {
  if (
    typeof filePath !== 'string' ||
    !filePath.trim() ||
    filePath.length > 1024 ||
    filePath.startsWith('/') ||
    filePath.includes('\\') ||
    /[\u0000-\u001f\u007f]/.test(filePath) ||
    filePath.split('/').some(part =>
      !part || part === '.' || part === '..'
    )
  ) {
    throw new Error('La ruta del archivo no es válida.');
  }

  return filePath.trim();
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

function validateObject(value, field) {
  if (
    !value ||
    typeof value !== 'object' ||
    Array.isArray(value)
  ) {
    throw new Error(`Los datos de ${field} no son válidos.`);
  }

  return value;
}

function validateFields(value, allowedFields) {
  for (const key of Object.keys(value)) {
    if (!allowedFields.includes(key)) {
      throw new Error(`El campo ${key} no está permitido.`);
    }
  }
}

function createRepositoryAgent({
  queue,
  repositoryReader
} = {}) {
  if (
    !queue ||
    typeof queue.enqueue !== 'function' ||
    typeof queue.getTask !== 'function' ||
    typeof queue.listTasks !== 'function' ||
    typeof queue.startWorker !== 'function' ||
    typeof queue.stopWorker !== 'function'
  ) {
    throw new Error(
      'La cola de tareas no implementa la interfaz requerida.'
    );
  }

  if (
    !repositoryReader ||
    typeof repositoryReader.exploreRepository !== 'function' ||
    typeof repositoryReader.readGitHubFile !== 'function'
  ) {
    throw new Error(
      'El lector de repositorios no está configurado correctamente.'
    );
  }

  let workerStarted = false;

  async function submitRepositoryInspection({
    userId,
    owner,
    repo,
    branch
  } = {}) {
    const authenticatedUserId = validateUserId(userId);

    const safeOwner = validateName(owner, 'owner');
    const safeRepo = validateName(repo, 'repo');
    const safeBranch = validateBranch(branch);

    return queue.enqueue({
      userId: authenticatedUserId,
      type: TASK_TYPES.INSPECT_REPOSITORY,
      payload: {
        owner: safeOwner,
        repo: safeRepo,
        branch: safeBranch
      }
    });
  }

  async function submitFileRead({
    userId,
    owner,
    repo,
    filePath,
    branch
  } = {}) {
    const authenticatedUserId = validateUserId(userId);

    const safeOwner = validateName(owner, 'owner');
    const safeRepo = validateName(repo, 'repo');
    const safePath = validateFilePath(filePath);
    const safeBranch = validateBranch(branch);

    return queue.enqueue({
      userId: authenticatedUserId,
      type: TASK_TYPES.READ_FILE,
      payload: {
        owner: safeOwner,
        repo: safeRepo,
        filePath: safePath,
        branch: safeBranch
      }
    });
  }

  async function getTask({
    userId,
    taskId
  } = {}) {
    const authenticatedUserId = validateUserId(userId);
    const safeTaskId = validateTaskId(taskId);

    return queue.getTask(
      authenticatedUserId,
      safeTaskId
    );
  }

  async function listTasks({
    userId,
    limit = 20
  } = {}) {
    const authenticatedUserId = validateUserId(userId);

    if (
      !Number.isInteger(limit) ||
      limit < 1 ||
      limit > MAX_TASK_LIST_LIMIT
    ) {
      throw new Error('El límite de tareas no es válido.');
    }

    return queue.listTasks(
      authenticatedUserId,
      { limit }
    );
  }

  async function executeTask(task) {
    validateObject(task, 'tarea');

    const userId = validateUserId(task.userId);
    const payload = validateObject(
      task.payload,
      'contenido de la tarea'
    );

    if (task.type === TASK_TYPES.INSPECT_REPOSITORY) {
      validateFields(payload, [
        'owner',
        'repo',
        'branch'
      ]);

      const owner = validateName(payload.owner, 'owner');
      const repo = validateName(payload.repo, 'repo');
      const branch = validateBranch(payload.branch);

      const inspection = await repositoryReader.exploreRepository(
        owner,
        repo,
        branch,
        userId
      );

      validateObject(inspection, 'resultado del repositorio');

      if (!Array.isArray(inspection.files)) {
        throw new Error(
          'GitHub no devolvió una lista válida de archivos.'
        );
      }

      return {
        success: true,
        type: TASK_TYPES.INSPECT_REPOSITORY,
        owner,
        repo,
        branch: inspection.branch || branch,
        truncated: inspection.truncated === true,
        totalFiles: inspection.files.length,
        files: inspection.files.slice(
          0,
          MAX_REPOSITORY_FILES
        )
      };
    }

    if (task.type === TASK_TYPES.READ_FILE) {
      validateFields(payload, [
        'owner',
        'repo',
        'filePath',
        'branch'
      ]);

      const owner = validateName(payload.owner, 'owner');
      const repo = validateName(payload.repo, 'repo');
      const filePath = validateFilePath(payload.filePath);
      const branch = validateBranch(payload.branch);

      const file = await repositoryReader.readGitHubFile(
        owner,
        repo,
        filePath,
        branch,
        userId
      );

      validateObject(file, 'archivo');

      if (typeof file.content !== 'string') {
        throw new Error(
          'GitHub no devolvió contenido de archivo válido.'
        );
      }

      return {
        success: true,
        type: TASK_TYPES.READ_FILE,
        owner,
        repo,
        branch,
        path: file.path,
        name: file.name,
        sha: file.sha,
        size: file.size,
        content: file.content
      };
    }

    throw new Error(
      'El tipo de tarea solicitado no está permitido.'
    );
  }

  async function startWorker() {
    if (workerStarted) {
      return false;
    }

    await queue.startWorker(executeTask);
    workerStarted = true;

    return true;
  }

  async function stopWorker() {
    if (!workerStarted) {
      return false;
    }

    await queue.stopWorker();
    workerStarted = false;

    return true;
  }

  return Object.freeze({
    submitRepositoryInspection,
    submitFileRead,
    getTask,
    listTasks,
    executeTask,
    startWorker,
    stopWorker
  });
}

module.exports = {
  TASK_TYPES,
  createRepositoryAgent,
  validateUserId,
  validateName,
  validateBranch,
  validateFilePath
}; 
