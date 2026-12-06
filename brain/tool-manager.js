'use strict';

const tools = require('../tools');

const AVAILABLE_TOOLS = {
  getMyRepositories: tools.getMyRepositories,
  exploreRepository: tools.exploreRepository,
  readGitHubFile: tools.readGitHubFile,
  readTextFile: tools.readTextFile,
  listFiles: tools.listFiles
};

function getAvailableTools() {
  return Object.keys(AVAILABLE_TOOLS);
}

async function executeTool(name, args = {}) {
  const tool = AVAILABLE_TOOLS[name];

  if (!tool) {
    throw new Error('La herramienta solicitada no está permitida.');
  }

  if (!args || typeof args !== 'object' || Array.isArray(args)) {
    throw new Error('Los argumentos de la herramienta no son válidos.');
  }

  return await tool(...Object.values(args));
}

module.exports = {
  getAvailableTools,
  executeTool
};
