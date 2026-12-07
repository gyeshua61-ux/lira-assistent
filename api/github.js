'use strict';

const { Octokit } = require('@octokit/rest');
const { createAppAuth } = require('@octokit/auth-app');
const { readConfig } = require('./config');

const {
  getGitHubConnection
} = require('../integrations/github-connections');

function createGitHubClient(userId) {
  if (!userId || typeof userId !== 'string') {
    throw new Error('Se necesita un usuario autenticado.');
  }

  const config = readConfig().github;
  const connection = getGitHubConnection(userId);

  if (!config.appId || !config.privateKey) {
    throw new Error('La aplicación GitHub de LIRA no está configurada.');
  }

  if (!connection || !connection.installationId) {
    throw new Error('Este usuario todavía no ha conectado GitHub.');
  }

  const installationId = Number(connection.installationId);

  if (
    !Number.isSafeInteger(installationId) ||
    installationId <= 0
  ) {
    throw new Error('La instalación GitHub del usuario no es válida.');
  }

  return new Octokit({
    authStrategy: createAppAuth,
    auth: {
      appId: config.appId,
      privateKey: config.privateKey,
      installationId
    }
  });
}

async function listRepositories(userId) {
  const octokit = createGitHubClient(userId);

  const { data } =
    await octokit.apps.listReposAccessibleToInstallation({
      per_page: 100
    });

  return data.repositories.map(repo => ({
    name: repo.name,
    fullName: repo.full_name,
    private: repo.private,
    defaultBranch: repo.default_branch,
    url: repo.html_url
  }));
}

async function listRepositoryFiles(
  userId,
  owner,
  repo,
  branch
) {
  if (!owner || !repo) {
    throw new Error('Debes indicar el propietario y el repositorio.');
  }

  const octokit = createGitHubClient(userId);

  const { data: repository } = await octokit.repos.get({
    owner,
    repo
  });

  const selectedBranch = branch || repository.default_branch;

  const { data: branchData } = await octokit.repos.getBranch({
    owner,
    repo,
    branch: selectedBranch
  });

  const { data } = await octokit.git.getTree({
    owner,
    repo,
    tree_sha: branchData.commit.commit.tree.sha,
    recursive: 'true'
  });

  return {
    truncated: data.truncated,
    files: data.tree
      .filter(item => item.type === 'blob')
      .map(item => ({
        path: item.path,
        size: item.size,
        sha: item.sha
      }))
  };
}

async function readRepositoryFile(
  userId,
  owner,
  repo,
  filePath,
  ref
) {
  if (!owner || !repo || !filePath) {
    throw new Error('Faltan datos para leer el archivo.');
  }

  const octokit = createGitHubClient(userId);

  const { data } = await octokit.repos.getContent({
    owner,
    repo,
    path: filePath,
    ...(ref ? { ref } : {})
  });

  if (Array.isArray(data) || data.type !== 'file') {
    throw new Error('La ruta indicada no corresponde a un archivo.');
  }

  if (data.encoding !== 'base64' || !data.content) {
    throw new Error('No se pudo leer el contenido del archivo.');
  }

  return {
    path: data.path,
    name: data.name,
    sha: data.sha,
    content: Buffer.from(data.content, 'base64').toString('utf8')
  };
}

module.exports = {
  createGitHubClient,
  listRepositories,
  listRepositoryFiles,
  readRepositoryFile
};
