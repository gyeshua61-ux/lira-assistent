'use strict';

const tools = require('../tools');

const AVAILABLE_TOOLS = {
  getMyRepositories: true,
  exploreRepository: true,
  readGitHubFile: true,
  readTextFile: true,
  listFiles: true
};

function getAvailableTools() {
  return Object.keys(AVAILABLE_TOOLS);
}

async function executeTool(name, args = {}) {
  if (!AVAILABLE_TOOLS[name]) {
    throw new Error('La herramienta solicitada no está permitida.');
  }

  if (!args || typeof args !== 'object' || Array.isArray(args)) {
    throw new Error('Los argumentos no son válidos.');
  }

  switch (name) {
    case 'getMyRepositories':
      return await tools.getMyRepositories();

    case 'exploreRepository':
      return await tools.exploreRepository(
        args.owner,
        args.repo,
        args.branch
      );

    case 'readGitHubFile':
      return await tools.readGitHubFile(
        args.owner,
        args.repo,
        args.filePath,
        args.branch
      );

    case 'readTextFile':
      return tools.readTextFile(args.filePath);

    case 'listFiles':
      return tools.listFiles(args.directory || '.');

    default:
      throw new Error('Herramienta no disponible.');
  }
}

module.exports = {
  getAvailableTools,
  executeTool
};
