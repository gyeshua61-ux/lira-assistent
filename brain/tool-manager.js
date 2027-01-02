'use strict';

const { AsyncLocalStorage } = require('node:async_hooks');

const tools = require('../tools');
const memory = require('../memory');
const memoryStore = require('../memory/store');
const playlistAgent = require('./playlist-agent');

const { createRepositoryAgent } = require('./repository-agent');
const { createRepositoryTaskQueue } = require('./repository-task-queue');
const repositoryReader = require('../tools/github-reader');
const repositoryTaskQueue = createRepositoryTaskQueue();
const repositoryAgent = createRepositoryAgent({ queue: repositoryTaskQueue, repositoryReader });
let repositoryWorkerStarting = null;

async function ensureRepositoryWorker() {
  if (repositoryWorkerStarting) return repositoryWorkerStarting;
  repositoryWorkerStarting = repositoryAgent.startWorker();
  try {
    return await repositoryWorkerStarting;
  } finally {
    repositoryWorkerStarting = null;
  }
}

const groupToolContext = new AsyncLocalStorage();
const playlistToolContext = new AsyncLocalStorage();
const informaticaToolContext = new AsyncLocalStorage();

const PLAYLIST_TOOL_SCHEMAS = playlistAgent.getPlaylistToolDefinitions();
const PLAYLIST_TOOL_NAMES = new Set(
  PLAYLIST_TOOL_SCHEMAS.map(item => item.function.name)
);

const GROUP_PLAYLIST_TOOL_SCHEMAS =
  playlistAgent.getGroupPlaylistToolDefinitions();

const GROUP_PLAYLIST_TOOL_NAMES = new Set(
  GROUP_PLAYLIST_TOOL_SCHEMAS.map(item => item.function.name)
);

const BLOOD_TOOL_SCHEMA = Object.freeze({
  type: 'function',
  function: {
    name: 'runBloodCommand',
    description: 'Ejecuta una comprobación controlada de un proyecto del espacio de trabajo autenticado mediante Blood. Solo permite check, test, lint y build. No ejecuta comandos de shell arbitrarios.',
    parameters: {
      type: 'object',
      properties: {
        action: {
          type: 'string',
          enum: ['check', 'test', 'lint', 'build'],
          description: 'Comprobación permitida que se ejecutará mediante Blood.'
        },
        projectPath: {
          type: 'string',
          description: 'Ruta relativa de la carpeta del proyecto dentro del espacio de trabajo privado del usuario.'
        }
      },
      required: ['action', 'projectPath'],
      additionalProperties: false
    }
  }
});

const BLOOD_TOOL_NAMES = new Set([
  'runBloodCommand'
]);

const SEARCH_GROUP_MUSIC_TOOL = Object.freeze({
  type: 'function',
  function: {
    name: 'searchGroupMusic',
    description: 'Busca canciones disponibles en las carpetas musicales compartidas de este grupo. Usa título, artista o palabras aproximadas.',
    parameters: {
      type: 'object',
      properties: {
        query: { type: 'string', description: 'Título, artista o palabras para encontrar música.' },
        folderId: { type: 'string', description: 'Identificador opcional de una carpeta concreta.' }
      },
      required: ['query'],
      additionalProperties: false
    }
  }
});

const CONTROL_GROUP_MUSIC_TOOL = Object.freeze({
  type: 'function',
  function: {
    name: 'controlGroupMusic',
    description: 'Controla la reproducción musical compartida del grupo: reproducir una canción encontrada, pausar, reanudar, avanzar, retroceder o gestionar la cola.',
    parameters: {
      type: 'object',
      properties: {
        action: {
          type: 'string',
          enum: ['play', 'pause', 'resume', 'next', 'previous', 'enqueue', 'clear_queue']
        },
        trackId: { type: 'string', description: 'ID compuesto de la canción, requerido para play y enqueue.' },
        positionMs: { type: 'integer', description: 'Posición de reproducción en milisegundos, opcional.' }
      },
      required: ['action'],
      additionalProperties: false
    }
  }
});

const PUBLISH_GROUP_MESSAGE_TOOL = Object.freeze({
  type: 'function',
  function: {
    name: 'publishGroupMessage',
    description: 'Publica un mensaje de LIRA en el canal general de esta comunidad. Solo está disponible durante una conversación autenticada del panel administrativo.',
    parameters: {
      type: 'object',
      properties: {
        message: {
          type: 'string',
          description: 'Texto exacto que LIRA debe publicar en el canal general.'
        }
      },
      required: ['message'],
      additionalProperties: false
    }
  }
});

const GITHUB_TOOL_SCHEMAS = Object.freeze([
  { type: 'function', function: { name: 'getMyRepositories', description: 'Obtiene los repositorios de GitHub del usuario autenticado dentro de Informática.', parameters: { type: 'object', properties: {}, additionalProperties: false } } },
  { type: 'function', function: { name: 'exploreRepository', description: 'Explora los archivos de un repositorio de GitHub conectado.', parameters: { type: 'object', properties: { owner: { type: 'string' }, repo: { type: 'string' }, branch: { type: 'string' } }, required: ['owner', 'repo'], additionalProperties: false } } },
  { type: 'function', function: { name: 'readGitHubFile', description: 'Lee un archivo de un repositorio de GitHub conectado.', parameters: { type: 'object', properties: { owner: { type: 'string' }, repo: { type: 'string' }, filePath: { type: 'string' }, branch: { type: 'string' } }, required: ['owner', 'repo', 'filePath'], additionalProperties: false } } },
  { type: 'function', function: { name: 'updateGitHubFile', description: 'Crea o actualiza un archivo en una rama de trabajo de GitHub.', parameters: { type: 'object', properties: { owner: { type: 'string' }, repo: { type: 'string' }, path: { type: 'string' }, content: { type: 'string' }, message: { type: 'string' }, branch: { type: 'string' } }, required: ['owner', 'repo', 'path', 'content', 'message'], additionalProperties: false } } },
  { type: 'function', function: { name: 'createRepositoryBranch', description: 'Crea una rama de trabajo nueva a partir de una rama base del repositorio.', parameters: { type: 'object', properties: { owner: { type: 'string' }, repo: { type: 'string' }, branchName: { type: 'string' }, baseBranch: { type: 'string' } }, required: ['owner', 'repo', 'branchName', 'baseBranch'], additionalProperties: false } } },
  { type: 'function', function: { name: 'listRepositoryPullRequests', description: 'Lista los Pull Requests de un repositorio conectado.', parameters: { type: 'object', properties: { owner: { type: 'string' }, repo: { type: 'string' }, state: { type: 'string', enum: ['open', 'closed', 'all'] } }, required: ['owner', 'repo'], additionalProperties: false } } },
  { type: 'function', function: { name: 'createRepositoryPullRequest', description: 'Crea un Pull Request desde una rama de trabajo hacia una rama base.', parameters: { type: 'object', properties: { owner: { type: 'string' }, repo: { type: 'string' }, title: { type: 'string' }, body: { type: 'string' }, head: { type: 'string' }, base: { type: 'string' }, draft: { type: 'boolean' } }, required: ['owner', 'repo', 'title', 'head'], additionalProperties: false } } }
]);

const GITHUB_TOOL_NAMES = new Set(GITHUB_TOOL_SCHEMAS.map(item => item.function.name));

const REPOSITORY_AGENT_TOOL_SCHEMAS = Object.freeze([
  { type: 'function', function: { name: 'submitRepositoryInspection', description: 'Envía una inspección de un repositorio a LIRA Repository Agent para ejecutarla en segundo plano.', parameters: { type: 'object', properties: { owner: { type: 'string' }, repo: { type: 'string' }, branch: { type: 'string' } }, required: ['owner', 'repo'], additionalProperties: false } } },
  { type: 'function', function: { name: 'submitRepositoryFileRead', description: 'Envía la lectura de un archivo de GitHub al agente ejecutor.', parameters: { type: 'object', properties: { owner: { type: 'string' }, repo: { type: 'string' }, filePath: { type: 'string' }, branch: { type: 'string' } }, required: ['owner', 'repo', 'filePath'], additionalProperties: false } } },
  { type: 'function', function: { name: 'getRepositoryTask', description: 'Consulta el estado y resultado de una tarea del Repository Agent.', parameters: { type: 'object', properties: { taskId: { type: 'string' } }, required: ['taskId'], additionalProperties: false } } },
  { type: 'function', function: { name: 'listRepositoryTasks', description: 'Lista las tareas recientes del Repository Agent del usuario autenticado.', parameters: { type: 'object', properties: { limit: { type: 'integer' } }, additionalProperties: false } } }
]);

const REPOSITORY_AGENT_TOOL_NAMES = new Set(REPOSITORY_AGENT_TOOL_SCHEMAS.map(item => item.function.name));

const TOOL_SCHEMAS = Object.freeze([
  {
    type: 'function',
    function: {
      name: 'readTextFile',
      description: 'Lee un archivo de texto permitido del espacio de trabajo privado del usuario.',
      parameters: {
        type: 'object',
        properties: {
          filePath: { type: 'string' }
        },
        required: ['filePath'],
        additionalProperties: false
      }
    }
  },
  {
    type: 'function',
    function: {
      name: 'listFiles',
      description: 'Muestra los archivos de una carpeta privada del usuario.',
      parameters: {
        type: 'object',
        properties: {
          directory: { type: 'string' }
        },
        additionalProperties: false
      }
    }
  },
  {
    type: 'function',
    function: {
      name: 'saveNote',
      description: 'Guarda una nota en la memoria privada del usuario.',
      parameters: {
        type: 'object',
        properties: {
          text: { type: 'string' },
          projectId: { type: 'string' }
        },
        required: ['text'],
        additionalProperties: false
      }
    }
  },
  {
    type: 'function',
    function: {
      name: 'getNotes',
      description: 'Consulta las notas guardadas por el usuario.',
      parameters: {
        type: 'object',
        properties: {
          projectId: { type: 'string' }
        },
        additionalProperties: false
      }
    }
  },
  {
    type: 'function',
    function: {
      name: 'searchNotes',
      description: 'Busca información dentro de las notas del usuario.',
      parameters: {
        type: 'object',
        properties: {
          query: { type: 'string' }
        },
        required: ['query'],
        additionalProperties: false
      }
    }
  },

  {
    type: 'function',
    function: {
      name: 'saveMemory',
      description: 'Guarda un recuerdo importante y duradero del usuario. Úsalo para preferencias estables, decisiones, datos relevantes y avances importantes de proyectos. No guardes conversaciones triviales.',
      parameters: {
        type: 'object',
        properties: {
          content: { type: 'string' },
          category: { type: 'string' },
          projectId: { type: 'string' },
          importance: { type: 'number' },
          source: { type: 'string' },
          tags: {
            type: 'array',
            items: { type: 'string' }
          }
        },
        required: ['content'],
        additionalProperties: false
      }
    }
  },
  {
    type: 'function',
    function: {
      name: 'getMemories',
      description: 'Consulta los recuerdos duraderos del usuario. Puede filtrar por categoría, proyecto o texto.',
      parameters: {
        type: 'object',
        properties: {
          category: { type: 'string' },
          projectId: { type: 'string' },
          query: { type: 'string' }
        },
        additionalProperties: false
      }
    }
  },
  {
    type: 'function',
    function: {
      name: 'updateMemory',
      description: 'Actualiza un recuerdo existente usando su identificador. Úsalo cuando un dato o decisión haya cambiado y el usuario haya confirmado la actualización.',
      parameters: {
        type: 'object',
        properties: {
          memoryId: { type: 'string' },
          content: { type: 'string' },
          category: { type: 'string' },
          importance: { type: 'number' },
          tags: {
            type: 'array',
            items: { type: 'string' }
          }
        },
        required: ['memoryId'],
        additionalProperties: false
      }
    }
  },
  {
    type: 'function',
    function: {
      name: 'createProject',
      description: 'Crea un proyecto en la memoria privada del usuario.',
      parameters: {
        type: 'object',
        properties: {
          name: { type: 'string' },
          description: { type: 'string' },
          status: { type: 'string' },
          repository: { type: 'string' }
        },
        required: ['name'],
        additionalProperties: false
      }
    }
  },
  {
    type: 'function',
    function: {
      name: 'getProjects',
      description: 'Lista los proyectos guardados por el usuario.',
      parameters: {
        type: 'object',
        properties: {},
        additionalProperties: false
      }
    }
  },
  {
    type: 'function',
    function: {
      name: 'getTasks',
      description: 'Obtiene las tareas del usuario autenticado. Puede filtrar por proyecto.',
      parameters: {
        type: 'object',
        properties: {
          projectId: { type: 'string', description: 'Identificador opcional del proyecto.' }
        },
        additionalProperties: false
      }
    }
      },
  {
    type: 'function',
    function: {
      name: 'completeTask',
      description: 'Marca como completada una tarea existente del usuario autenticado.',
      parameters: {
        type: 'object',
        properties: {
          id: { type: 'string', description: 'Identificador de la tarea que se completará.' }
        },
        required: ['id'],
        additionalProperties: false
      }
    }
  },
  {
    type: 'function',
    function: {
      name: 'searchTasks',
      description: 'Busca tareas del usuario autenticado por texto.',
      parameters: {
        type: 'object',
        properties: {
          query: { type: 'string', description: 'Texto que se desea buscar en las tareas.' }
        },
        required: ['query'],
        additionalProperties: false
      }
    }
  },
  {
    type: 'function',
    function: {
      name: 'getPendingTasks',
      description: 'Obtiene las tareas pendientes del usuario autenticado.',
      parameters: {
        type: 'object',
        properties: {},
        additionalProperties: false
      }
    }
  },
    {
    type: 'function',
    function: {
      name: 'createTask',
      description: 'Crea una tarea en la memoria privada del usuario.',
      parameters: {
        type: 'object',
        properties: {
          title: { type: 'string' },
          description: { type: 'string' },
          projectId: { type: 'string' }
        },
        required: ['title'],
        additionalProperties: false
      }
    }
  }
]);
const AVAILABLE_TOOLS = Object.freeze(
  Object.fromEntries(
    TOOL_SCHEMAS.map(item => [item.function.name, true])
  )
);

const MEMORY_TOOLS = new Set([
  'saveNote',
  'getNotes',

  'searchNotes',
  'saveMemory',
  'getMemories',
  'updateMemory',
  'createProject',
  'getProjects',
  'createTask',
  'getTasks',
  'completeTask',
  'searchTasks',
  'getPendingTasks'
]);

const USER_WORKSPACE_TOOLS = new Set([
  'readTextFile',
  'listFiles'
]);

const GITHUB_TOOLS = GITHUB_TOOL_NAMES;

function hasGroupPlaylistContext(context) {
  return Boolean(
    context &&
    typeof context === 'object' &&
    typeof context.userId === 'string' &&
    context.userId.trim() &&
    context.userId.length <= 128 &&
    typeof context.groupId === 'string' &&
    /^[a-f0-9-]{36}$/i.test(context.groupId)
  );
}

function getAvailableTools() {
  const names = Object.keys(AVAILABLE_TOOLS);

  if (playlistToolContext.getStore()) {
    names.push(...PLAYLIST_TOOL_NAMES);
  }

  const groupContext = groupToolContext.getStore();

  if (hasGroupPlaylistContext(groupContext)) {
    names.push(...GROUP_PLAYLIST_TOOL_NAMES);
  }

  const informaticaContext = informaticaToolContext.getStore();
  if (informaticaContext && informaticaContext.area === 'informatica') {
    names.push(...BLOOD_TOOL_NAMES, ...GITHUB_TOOL_NAMES, ...REPOSITORY_AGENT_TOOL_NAMES);
  }

  return names;
}

function getToolDefinitions() {
  const definitions = [...TOOL_SCHEMAS];
  const playlistContext = playlistToolContext.getStore();
  const context = groupToolContext.getStore();

  if (playlistContext) {
    definitions.push(...PLAYLIST_TOOL_SCHEMAS);
  }

  const informaticaContext = informaticaToolContext.getStore();
  if (informaticaContext && informaticaContext.area === 'informatica') {
    definitions.push(BLOOD_TOOL_SCHEMA, ...GITHUB_TOOL_SCHEMAS, ...REPOSITORY_AGENT_TOOL_SCHEMAS);
  }

  if (hasGroupPlaylistContext(context)) {
    definitions.push(...GROUP_PLAYLIST_TOOL_SCHEMAS);
  }

  if (context && typeof context.publishGroupMessage === 'function') {
    definitions.push(PUBLISH_GROUP_MESSAGE_TOOL);
  }

  if (
    context &&
    typeof context.searchGroupMusic === 'function' &&
    typeof context.controlGroupMusic === 'function'
  ) {
    definitions.push(SEARCH_GROUP_MUSIC_TOOL, CONTROL_GROUP_MUSIC_TOOL);
  }

  return definitions;
}

function runWithToolContext(context, callback) {
  const hasPublisher =
    context && typeof context.publishGroupMessage === 'function';
  const hasMusicSearch =
    context && typeof context.searchGroupMusic === 'function';
  const hasMusicControl =
    context && typeof context.controlGroupMusic === 'function';

  const hasUserId =
    context && context.userId !== undefined;
  const hasGroupId =
    context && context.groupId !== undefined;

  if (
    !context ||
    typeof context !== 'object' ||
    Array.isArray(context) ||
    (!hasPublisher && !(hasMusicSearch && hasMusicControl)) ||
    (hasMusicSearch !== hasMusicControl) ||
    (hasUserId !== hasGroupId) ||
    typeof callback !== 'function'
  ) {
    throw new Error('El contexto de herramientas del grupo no es válido.');
  }

  return groupToolContext.run(context, callback);
}

function runWithPlaylistToolContext(context, callback) {
  if (
    !context ||
    typeof context !== 'object' ||
    Array.isArray(context) ||
    typeof callback !== 'function'
  ) {
    throw new Error('El contexto de herramientas de Playlist no es válido.');
  }

  const userId = requireUserId(context.userId);

  return playlistToolContext.run({ userId }, callback);
}

function runWithInformaticaToolContext(context, callback) {
  if (
    !context ||
    typeof context !== 'object' ||
    Array.isArray(context) ||
    context.area !== 'informatica' ||
    typeof callback !== 'function'
  ) {
    throw new Error('El contexto de herramientas de Informática no es válido.');
  }

  const userId = requireUserId(context.userId);

  return informaticaToolContext.run({
    area: 'informatica',
    userId
  }, callback);
}

function validateText(value, field, maxLength = 500) {
  if (
    typeof value !== 'string' ||
    !value.trim() ||
    value.length > maxLength
  ) {
    throw new Error(`El argumento ${field} no es válido.`);
  }

  return value.trim();
}

function validateOptionalText(value, field, maxLength = 200) {
  if (value === undefined || value === null || value === '') {
    return undefined;
  }

  return validateText(value, field, maxLength);
}

function validateArguments(args, allowedFields) {
  if (
    !args ||
    typeof args !== 'object' ||
    Array.isArray(args)
  ) {
    throw new Error('Los argumentos no son válidos.');
  }

  for (const key of Object.keys(args)) {
    if (!allowedFields.includes(key)) {
      throw new Error(`El argumento ${key} no está permitido.`);
    }
  }
}

function requireUserId(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.length > 128
  ) {
    throw new Error('Se necesita un usuario autenticado.');
  }

  return userId.trim();
}

async function executeTool(name, args = {}, userId) {
  if (name === 'runBloodCommand') {
    const context = informaticaToolContext.getStore();

    if (!context || context.area !== 'informatica') {
      throw new Error('Blood solo está disponible en Informática autenticada.');
    }

    const authenticatedUserId = requireUserId(context.userId);

    if (userId !== undefined && requireUserId(userId) !== authenticatedUserId) {
      throw new Error('El usuario no coincide con el contexto autenticado.');
    }

    validateArguments(args, ['action', 'projectPath']);

    const action = validateText(args.action, 'action', 20);
    const projectPath = validateText(args.projectPath, 'projectPath', 1000);

    if (!['check', 'test', 'lint', 'build'].includes(action)) {
      throw new Error('La acción de Blood no está permitida.');
    }

    if (
      projectPath.startsWith('/') ||
      projectPath.includes('\\') ||
      /^[a-zA-Z]:/.test(projectPath) ||
      projectPath.split('/').some(part => !part || part === '.' || part === '..')
    ) {
      throw new Error('La ruta del proyecto no es válida.');
    }

    return tools.runBloodCommand({
      action,
      projectPath,
      userId: authenticatedUserId
    });
  }

  if (GITHUB_TOOL_NAMES.has(name)) {
    const context = informaticaToolContext.getStore();
    if (!context || context.area !== 'informatica') {
      throw new Error('GitHub solo está disponible en Informática autenticada.');
    }
    const authenticatedUserId = requireUserId(context.userId);
    if (userId !== undefined && requireUserId(userId) !== authenticatedUserId) {
      throw new Error('El usuario no coincide con el contexto autenticado de Informática.');
    }
    userId = authenticatedUserId;
  }

  if (REPOSITORY_AGENT_TOOL_NAMES.has(name)) {
    const context = informaticaToolContext.getStore();
    if (!context || context.area !== 'informatica') {
      throw new Error('Repository Agent solo está disponible en Informática autenticada.');
    }
    const authenticatedUserId = requireUserId(context.userId);
    if (userId !== undefined && requireUserId(userId) !== authenticatedUserId) {
      throw new Error('El usuario no coincide con el contexto autenticado de Informática.');
    }
    userId = authenticatedUserId;
        switch (name) {
      case 'submitRepositoryInspection': {
        validateArguments(args, ['owner', 'repo', 'branch']);
        const owner = validateText(args.owner, 'owner', 100);
        const repo = validateText(args.repo, 'repo', 100);
        const branch = validateOptionalText(args.branch, 'branch', 255);
        await ensureRepositoryWorker();
        const task = await repositoryAgent.submitRepositoryInspection({ userId, owner, repo, branch });
        return { success: true, accepted: true, taskId: task.id, status: task.status, message: 'La inspección del repositorio fue enviada a la cola.' };
      }
      case 'submitRepositoryFileRead': {
        validateArguments(args, ['owner', 'repo', 'filePath', 'branch']);
        const owner = validateText(args.owner, 'owner', 100);
        const repo = validateText(args.repo, 'repo', 100);
        const filePath = validateText(args.filePath, 'filePath', 1024);
        const branch = validateOptionalText(args.branch, 'branch', 255);
        await ensureRepositoryWorker();
        const task = await repositoryAgent.submitFileRead({ userId, owner, repo, filePath, branch });
        return { success: true, accepted: true, taskId: task.id, status: task.status, message: 'La lectura del archivo fue enviada a la cola.' };
      }
      case 'getRepositoryTask': {
        validateArguments(args, ['taskId']);
        const taskId = validateText(args.taskId, 'taskId', 128);
        const task = await repositoryAgent.getTask({ userId, taskId });
        return task ? { success: true, found: true, task } : { success: false, found: false, message: 'No se encontró esa tarea para este usuario.' };
      }
      case 'listRepositoryTasks': {
        validateArguments(args, ['limit']);
        const limit = args.limit === undefined ? 20 : args.limit;
        if (!Number.isInteger(limit) || limit < 1 || limit > 50) {
          throw new Error('El límite de tareas debe estar entre 1 y 50.');
        }
        const tasks = await repositoryAgent.listTasks({ userId, limit });
        return { success: true, tasks };
      }
      default:
        throw new Error('La herramienta Repository Agent no está disponible.');
    }
  }

  if (GROUP_PLAYLIST_TOOL_NAMES.has(name)) {
    const context = groupToolContext.getStore();

    if (!hasGroupPlaylistContext(context)) {
      throw new Error(
        'Las herramientas de Playlist Grupos requieren un contexto autenticado de grupo.'
      );
    }

    return playlistAgent.executeGroupPlaylistTool(name, args, {
      userId: requireUserId(context.userId),
      groupId: context.groupId
    });
  }

  if ([
    'listPlaylistFolders',
    'createPlaylistFolder',
    'searchPlaylistTracks',
    'listPlaylistTracks'
  ].includes(name)) {
    const context = playlistToolContext.getStore();

    if (!context || !context.userId) {
      throw new Error('Las herramientas de Playlist solo están disponibles dentro de una conversación autorizada de Playlist.');
    }

    return playlistAgent.executePlaylistTool(name, args, {
      userId: context.userId
    });
  }

  if (name === 'searchGroupMusic') {
    const context = groupToolContext.getStore();

    if (!context || typeof context.searchGroupMusic !== 'function') {
      throw new Error('La búsqueda musical no está autorizada en este contexto.');
    }

    validateArguments(args, ['query', 'folderId']);
    const query = validateText(args.query, 'query', 200);
    const folderId = validateOptionalText(args.folderId, 'folderId', 128);
    const result = await context.searchGroupMusic({ query, folderId });

    if (!Array.isArray(result)) {
      throw new Error('La búsqueda musical no devolvió resultados válidos.');
    }

    return {
      success: true,
      results: result.slice(0, 30)
    };
  }

  if (name === 'controlGroupMusic') {
    const context = groupToolContext.getStore();

    if (!context || typeof context.controlGroupMusic !== 'function') {
      throw new Error('El control musical no está autorizado en este contexto.');
    }

    validateArguments(args, ['action', 'trackId', 'positionMs']);
    const allowedActions = new Set([
      'play',
      'pause',
      'resume',
      'next',
      'previous',
      'enqueue',
      'clear_queue'
    ]);

    const action = validateText(args.action, 'action', 30);

    if (!allowedActions.has(action)) {
      throw new Error('La acción musical solicitada no está permitida.');
    }

    const trackId = validateOptionalText(args.trackId, 'trackId', 256);
            if (['play', 'enqueue'].includes(action) && !trackId) {
      throw new Error('Debes indicar una canción para esa acción.');
    }

    if (
      args.positionMs !== undefined &&
      (!Number.isInteger(args.positionMs) || args.positionMs < 0)
    ) {
      throw new Error('La posición de reproducción no es válida.');
    }

    const result = await context.controlGroupMusic({
      action,
      trackId,
      positionMs: args.positionMs
    });

    if (!result || result.success !== true) {
      throw new Error('No se pudo confirmar el cambio de reproducción.');
    }

    return result;
  }

  if (name === 'publishGroupMessage') {
    const context = groupToolContext.getStore();

    if (
      !context ||
      typeof context.publishGroupMessage !== 'function'
    ) {
      throw new Error(
        'La publicación en el grupo no está autorizada en este contexto.'
      );
    }

    validateArguments(args, ['message']);

    const message = validateText(
      args.message,
      'message',
      4000
    );

    const result = await context.publishGroupMessage(message);

    if (
      !result ||
      result.success !== true ||
      !result.messageId
    ) {
      throw new Error(
        'El almacenamiento no confirmó la publicación del mensaje.'
      );
    }

    return {
      success: true,
      published: true,
      messageId: result.messageId,
      channelId: 'general',
      message: 'El mensaje fue publicado en el canal general.'
    };
  }
  if (
    typeof name !== 'string' ||
    (!Object.prototype.hasOwnProperty.call(AVAILABLE_TOOLS, name) && !GITHUB_TOOL_NAMES.has(name) && !REPOSITORY_AGENT_TOOL_NAMES.has(name))
  ) {
    throw new Error('La herramienta solicitada no está permitida.');
  }

  if (
    MEMORY_TOOLS.has(name) ||
    USER_WORKSPACE_TOOLS.has(name) ||
    GITHUB_TOOLS.has(name)
  ) {
    userId = requireUserId(userId);
  }

  switch (name) {
    case 'getMyRepositories': {
      validateArguments(args, []);
      return await tools.getMyRepositories(userId);
    }

    case 'exploreRepository': {
      validateArguments(args, ['owner', 'repo', 'branch']);

      const owner = validateText(args.owner, 'owner', 100);
      const repo = validateText(args.repo, 'repo', 100);
      const branch = validateOptionalText(args.branch, 'branch');

      return await tools.exploreRepository(
        owner,
        repo,
        branch,
        userId
      );
    }

    case 'readGitHubFile': {
      validateArguments(args, ['owner', 'repo', 'filePath', 'branch']);

      const owner = validateText(args.owner, 'owner', 100);
      const repo = validateText(args.repo, 'repo', 100);
      const filePath = validateText(args.filePath, 'filePath', 1000);
      const branch = validateOptionalText(args.branch, 'branch');

      return await tools.readGitHubFile(
        owner,
        repo,
        filePath,
        branch,
        userId
      );
    }

    case 'updateGitHubFile': {
      validateArguments(args, [
        'owner',
        'repo',
        'path',
        'content',
        'message',
        'branch'
      ]);

      const owner = validateText(args.owner, 'owner', 100);
      const repo = validateText(args.repo, 'repo', 100);
      const path = validateText(args.path, 'path', 1000);
      const message = validateText(args.message, 'message', 500);
      const branch = validateOptionalText(args.branch, 'branch', 200);

      if (
        typeof args.content !== 'string' ||
        args.content.length > 1000000
      ) {
        throw new Error('El contenido del archivo no es válido.');
      }

      return await tools.updateGitHubFile({
        owner,
        repo,
        path,
        content: args.content,
        message,

        branch,
        userId
      });
    }

    case 'createRepositoryBranch': {
      validateArguments(args, ['owner', 'repo', 'branchName', 'baseBranch']);
      const owner = validateText(args.owner, 'owner', 100);
      const repo = validateText(args.repo, 'repo', 100);
      const branchName = validateText(args.branchName, 'branchName', 200);
      const baseBranch = validateText(args.baseBranch, 'baseBranch', 200);
      return await tools.createRepositoryBranch(userId, owner, repo, branchName, baseBranch);
    }

    case 'listRepositoryPullRequests': {
      validateArguments(args, ['owner', 'repo', 'state']);
      const owner = validateText(args.owner, 'owner', 100);
      const repo = validateText(args.repo, 'repo', 100);
      const state = validateOptionalText(args.state, 'state', 20) || 'open';
      if (!['open', 'closed', 'all'].includes(state)) {
        throw new Error('El estado de Pull Requests no es válido.');
      }
      return await tools.listRepositoryPullRequests(userId, owner, repo, state);
    }

    case 'createRepositoryPullRequest': {
      validateArguments(args, ['owner', 'repo', 'title', 'body', 'head', 'base', 'draft']);
      const owner = validateText(args.owner, 'owner', 100);
      const repo = validateText(args.repo, 'repo', 100);
      const title = validateText(args.title, 'title', 256);
      const body = args.body === undefined ? '' : validateText(args.body, 'body', 20000);
      const head = validateText(args.head, 'head', 200);
      const base = validateOptionalText(args.base, 'base', 200);
      if (args.draft !== undefined && typeof args.draft !== 'boolean') {
        throw new Error('La opción draft debe ser booleana.');
      }
      return await tools.createRepositoryPullRequest(userId, owner, repo, {
        title, body, head, ...(base ? { base } : {}), draft: args.draft === true
      });
    }

    case 'readTextFile': {
      validateArguments(args, ['filePath']);

      const filePath = validateText(args.filePath, 'filePath', 1000);

      return await tools.readTextFile(filePath, userId);
    }

    case 'listFiles': {
      validateArguments(args, ['directory']);

      const directory = args.directory === undefined
        ? '.'
        : validateText(args.directory, 'directory', 1000);

      return await tools.listFiles(directory, userId);
    }

    case 'saveNote': {
      validateArguments(args, ['text', 'projectId']);
            const text = validateText(args.text, 'text', 5000);
      const projectId = validateOptionalText(args.projectId, 'projectId', 128);

      return memory.notes.createNote(userId, text, projectId || null);
    }

    case 'getNotes': {
      validateArguments(args, ['projectId']);

      const projectId = validateOptionalText(args.projectId, 'projectId', 128);

      return memory.notes.getNotes(userId, projectId || null);
    }

    case 'searchNotes': {
      validateArguments(args, ['query']);

      const query = validateText(args.query, 'query', 500);

      return memory.notes.searchNotes(userId, query);
    }

    case 'saveMemory': {
      validateArguments(args, [
        'content',
        'category',
        'projectId',
        'importance',
        'source',
        'tags'
      ]);

      const content = validateText(args.content, 'content', 5000);
      const category = validateOptionalText(
        args.category,
        'category',
        100
      );
      const projectId = validateOptionalText(
        args.projectId,
        'projectId',
        128
      );
      const source = validateOptionalText(
        args.source,
        'source',
        100
      );

      if (
        args.importance !== undefined &&
        (typeof args.importance !== 'number' ||
          !Number.isFinite(args.importance))
      ) {
        throw new Error('La importancia del recuerdo no es válida.');
      }

      if (
        args.tags !== undefined &&
        (!Array.isArray(args.tags) ||
          args.tags.length > 20 ||
          args.tags.some(tag => typeof tag !== 'string' || tag.length > 100))
      ) {
        throw new Error('Las etiquetas del recuerdo no son válidas.');
      }

      try {
        const savedMemory = memoryStore.addMemory(userId, {
          content,
          category,
          projectId,
          importance: args.importance,
          source,
          tags: args.tags
        });

        if (!savedMemory || !savedMemory.id) {
          throw new Error('El almacenamiento no confirmó el recuerdo.');
        }

        console.info('[MEMORY_SAVE_SUCCESS]', {
          memoryId: savedMemory.id,
          category: savedMemory.category,
          timestamp: savedMemory.updatedAt
        });

        return {
          success: true,
          saved: true,
          memoryId: savedMemory.id,
          category: savedMemory.category,
                    message: 'El recuerdo fue guardado correctamente.'
        };
      } catch (error) {
        console.error('[MEMORY_SAVE_FAILED]', {
          message: error.message
        });

        throw error;
      }
    }

    case 'getMemories': {
      validateArguments(args, ['category', 'projectId', 'query']);

      const category = validateOptionalText(
        args.category,
        'category',
        100
      );
      const projectId = validateOptionalText(
        args.projectId,
        'projectId',
        128
      );
      const query = validateOptionalText(
        args.query,
        'query',
        500
      );

      const stored = memoryStore.readMemory(userId);
      let results = stored.memories || [];

      if (category) {
        results = results.filter(
          item => item.category === category.toLowerCase()
        );
      }

      if (projectId) {
        results = results.filter(
          item => item.projectId === projectId
        );
      }

      if (query) {
        const search = query.toLowerCase();

        results = results.filter(item => {
          const content = [
            item.content || '',
            item.category || '',
            ...(Array.isArray(item.tags) ? item.tags : [])
          ].join(' ').toLowerCase();

          return content.includes(search);
        });
      }

      return results.slice(-50);
    }

    case 'updateMemory': {
      validateArguments(args, [
        'memoryId',
        'content',
        'category',
        'importance',
        'tags'
      ]);

      const memoryId = validateText(
        args.memoryId,
        'memoryId',
        128
      );

      const changes = {};

      if (args.content !== undefined) {
        changes.content = validateText(
          args.content,
          'content',
          5000
        );
      }

      if (args.category !== undefined) {
        changes.category = validateText(
          args.category,
          'category',
          100
        );
      }

      if (args.importance !== undefined) {
        if (
          typeof args.importance !== 'number' ||
          !Number.isFinite(args.importance)
        ) {
          throw new Error('La importancia del recuerdo no es válida.');
        }

        changes.importance = args.importance;
      }

      if (args.tags !== undefined) {
        if (
          !Array.isArray(args.tags) ||
          args.tags.length > 20 ||
          args.tags.some(tag => typeof tag !== 'string' || tag.length > 100)
        ) {
          throw new Error('Las etiquetas del recuerdo no son válidas.');
        }

        changes.tags = args.tags;
      }

      if (Object.keys(changes).length === 0) {
        throw new Error('Debes indicar qué dato del recuerdo quieres actualizar.');
      }

      return memoryStore.updateMemory(
        userId,
        memoryId,
        changes
      );
    }

    case 'createProject': {
      validateArguments(args, [
        'name',
        'description',
        'status',
        'repository'
      ]);

      const project = {
        name: validateText(args.name, 'name', 200),
        description: validateOptionalText(
          args.description,
          'description',
          5000
        ) || '',
        status: validateOptionalText(
          args.status,
          'status',
          50
        ) || 'active',
        repository: validateOptionalText(
          args.repository,
          'repository',
          500
        ) || null
      };

      return memory.projects.createProject(userId, project);
    }

    case 'getProjects': {
      validateArguments(args, []);

      return memory.projects.getProjects(userId);
    }

    case 'createTask': {
      validateArguments(args, [
        'title',
        'description',
        'projectId'
      ]);

      const task = {
        title: validateText(args.title, 'title', 200),
        description: validateOptionalText(
          args.description,
          'description',
          5000
        ) || '',
        projectId: validateOptionalText(
          args.projectId,
          'projectId',
          128
        ) || null
      };

      return memory.tasks.createTask(userId, task);
    }

    case 'getTasks': {
      validateArguments(args, ['projectId']);

      const projectId = validateOptionalText(args.projectId, 'projectId', 128);

      return memory.tasks.getTasks(userId, projectId || null);
    }

    case 'completeTask': {
      validateArguments(args, ['id']);

      const id = validateText(args.id, 'id', 128);

      return memory.tasks.completeTask(userId, id);
    }

    case 'searchTasks': {
      validateArguments(args, ['query']);

      const query = validateText(args.query, 'query', 500);

      return memory.taskSearch.searchTasks(userId, query);
    }

    case 'getPendingTasks': {
      validateArguments(args, []);

      return memory.taskSearch.getPendingTasks(userId);
    }

    default:
      throw new Error('Herramienta no disponible.');
  }
}

module.exports = {
  getAvailableTools,
  getToolDefinitions,
  executeTool,
  runWithToolContext,
  runWithPlaylistToolContext,
  runWithInformaticaToolContext
};
