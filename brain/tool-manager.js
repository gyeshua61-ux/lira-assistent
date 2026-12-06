'use strict';

const tools = require('../tools');

const TOOL_SCHEMAS = Object.freeze([
  {
    type: 'function',
    function: {
      name: 'getMyRepositories',
      description: 'Obtiene la lista de repositorios disponibles en GitHub.',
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
      name: 'exploreRepository',
      description: 'Explora los archivos y carpetas de un repositorio de GitHub.',
      parameters: {
        type: 'object',
        properties: {
          owner: { type: 'string', description: 'Propietario del repositorio.' },
          repo: { type: 'string', description: 'Nombre del repositorio.' },
          branch: { type: 'string', description: 'Rama opcional.' }
        },
        required: ['owner', 'repo'],
        additionalProperties: false
      }
    }
  },
  {
    type: 'function',
    function: {
      name: 'readGitHubFile',
      description: 'Lee el contenido de un archivo de un repositorio de GitHub.',
      parameters: {
        type: 'object',
        properties: {
          owner: { type: 'string', description: 'Propietario del repositorio.' },
          repo: { type: 'string', description: 'Nombre del repositorio.' },
          filePath: { type: 'string', description: 'Ruta del archivo.' },
          branch: { type: 'string', description: 'Rama opcional.' }
        },
        required: ['owner', 'repo', 'filePath'],
        additionalProperties: false
      }
    }
  },
  {
    type: 'function',
    function: {
      name: 'readTextFile',
      description: 'Lee un archivo de texto permitido del espacio de trabajo.',
      parameters: {
        type: 'object',
        properties: {
          filePath: { type: 'string', description: 'Ruta del archivo.' }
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
      description: 'Muestra los archivos de una carpeta permitida.',
      parameters: {
        type: 'object',
        properties: {
          directory: { type: 'string', description: 'Carpeta que se desea consultar.' }
        },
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

function getAvailableTools() {
  return Object.keys(AVAILABLE_TOOLS);
}

function getToolDefinitions() {
  return TOOL_SCHEMAS;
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

async function executeTool(name, args = {}) {
  if (
    typeof name !== 'string' ||
    !Object.prototype.hasOwnProperty.call(AVAILABLE_TOOLS, name)
  ) {
    throw new Error('La herramienta solicitada no está permitida.');
  }

  switch (name) {
    case 'getMyRepositories': {
      validateArguments(args, []);
      return await tools.getMyRepositories();
    }

    case 'exploreRepository': {
      validateArguments(args, ['owner', 'repo', 'branch']);

      const owner = validateText(args.owner, 'owner', 100);
      const repo = validateText(args.repo, 'repo', 100);
      const branch = validateOptionalText(args.branch, 'branch');

      return await tools.exploreRepository(owner, repo, branch);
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
        branch
      );
    }

    case 'readTextFile': {
      validateArguments(args, ['filePath']);

      const filePath = validateText(args.filePath, 'filePath', 1000);
      return await tools.readTextFile(filePath);
    }

    case 'listFiles': {
      validateArguments(args, ['directory']);

      const directory = args.directory === undefined
        ? '.'
        : validateText(args.directory, 'directory', 1000);

      return await tools.listFiles(directory);
    }

    default:
      throw new Error('Herramienta no disponible.');
  }
}

module.exports = {
  getAvailableTools,
  getToolDefinitions,
  executeTool
};
