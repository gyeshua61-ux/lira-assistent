'use strict';

const { Octokit } = require('@octokit/rest');
const { createAppAuth } = require('@octokit/auth-app');
const { readConfig } = require('../api/config');

function createGitHubClient() {
  const config = readConfig().github;

  if (!config.appId || !config.privateKey || !config.installationId) {
    throw new Error('La conexión de GitHub no está configurada.');
  }

  return new Octokit({
    authStrategy: createAppAuth,
    auth: {
      appId: config.appId,
      privateKey: config.privateKey,
      installationId: config.installationId
    }
  });
}

async function updateGitHubFile({
  owner,
  repo,
  path,
  content,
  message,
  branch
}) {
  if (!owner || !repo || !path || typeof content !== 'string') {
    throw new Error('Faltan datos para actualizar el archivo.');
  }

  if (!message || !message.trim()) {
    throw new Error('Debes indicar un mensaje para el commit.');
  }

  const octokit = createGitHubClient();

  let sha;

  try {
    const { data } = await octokit.repos.getContent({
      owner,
      repo,
      path,
      ...(branch ? { ref: branch } : {})
    });

    if (Array.isArray(data) || data.type !== 'file') {
      throw new Error('La ruta no corresponde a un archivo.');
    }

    sha = data.sha;
  } catch (error) {
    if (error.status !== 404) {
      throw error;
    }
  }

  const result = await octokit.repos.createOrUpdateFileContents({
    owner,
    repo,
    path,
    message: message.trim(),
    content: Buffer.from(content, 'utf8').toString('base64'),
    ...(sha ? { sha } : {}),
    ...(branch ? { branch } : {})
  });

  return {
    path,
    commit: result.data.commit.sha,
    url: result.data.content.html_url
  };
}

module.exports = {
  updateGitHubFile
};
