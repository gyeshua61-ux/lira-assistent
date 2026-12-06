'use strict';

const tools = require('../tools');

const AVAILABLE_TOOLS = Object.freeze({
  getMyRepositories: true,
  exploreRepository: true,
  readGitHubFile: true,
  readTextFile: true,
  listFiles: true
});

function getAvailableTools() {
  return Object.keys(AVAILABLE_TOOLS);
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

async function executeTool(name, args = {}) {
  if (
    typeof name !== 'string' ||
    !Object.prototype.hasOwnProperty.call(AVAILABLE_TOOLS, name)
  ) {
    throw new Error('La herramienta solicitada no está permitida.');
  }

  if (
    !args ||
    typeof args !== 'object' ||
    Array.isArray(args)
  ) {
    throw new Error('Los argumentos no son válidos.');
  }

  switch (name) {
    case 'getMyRepositories':
      return await tools.getMyRepositories();

    case 'exploreRepository': {
      const owner = validateText(args.owner, 'owner', 100);
      const repo = validateText(args.repo, 'repo', 100);
      const branch = validateOptionalText(args.branch, 'branch');

      return await tools.exploreRepository(
        owner,
        repo,
        branch
      );
    }

    case 'readGitHubFile': {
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
      const filePath = validateText(args.filePath, 'filePath', 1000);

      return tools.readTextFile(filePath);
    }

    case 'listFiles': {
      const directory = args.directory === undefined
        ? '.'
        : validateText(args.directory, 'directory', 1000);

      return tools.listFiles(directory);
    }

    default:
      throw new Error('Herramienta no disponible.');
  }
}

module.exports = {
  getAvailableTools,
  executeTool
};
