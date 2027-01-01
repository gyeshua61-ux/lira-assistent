'use strict';

const { Octokit } = require('@octokit/rest');
const { createAppAuth } = require('@octokit/auth-app');
const { readConfig } = require('./config');

const {
  getGitHubConnection
} = require('../integrations/github-connections');

const MAX_FILE_SIZE = 1024 * 1024;
const DEFAULT_APP = 'assistant';
const SUPPORTED_APPS = ['assistant', 'repositoryAgent'];

function validateAppKey(appKey = DEFAULT_APP) {
  if (!SUPPORTED_APPS.includes(appKey)) {
    throw new Error('La aplicación GitHub indicada no es válida.');
  }

  return appKey;
}

function validateInstallationId(value) {
  const installationId = Number(value);

  if (
    !Number.isSafeInteger(installationId) ||
    installationId <= 0
  ) {
    throw new Error('La instalación GitHub no es válida.');
  }

  return installationId;
}

function validateRepository(owner, repo) {
  const validName = /^[A-Za-z0-9_.-]{1,100}$/;

  if (
    typeof owner !== 'string' ||
    typeof repo !== 'string' ||
    !validName.test(owner) ||
    !validName.test(repo)
  ) {
    throw new Error('El propietario o repositorio no es válido.');
  }
}

function validateBranch(branch) {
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
    /[\u0000-\u001f\u007f]/.test(filePath) ||
    filePath.split('/').some(part => part === '..')
  ) {
    throw new Error('La ruta del archivo no es válida.');
  }

  return filePath.trim();
}

/**
 * Obtiene la configuración de la GitHub App solicitada.
 * assistant conserva la configuración histórica.
 * repositoryAgent utiliza su configuración independiente.
 */
function getGitHubAppConfig(appKey = DEFAULT_APP) {
  validateAppKey(appKey);

  const githubConfig = readConfig().github || {};

  if (appKey === DEFAULT_APP) {
    return {
      appId: githubConfig.appId,
      privateKey: githubConfig.privateKey
    };
  }

  const repositoryAgentConfig =
    githubConfig.repositoryAgent || {};

  return {
    appId:
      repositoryAgentConfig.appId ||
      process.env.LIRA_REPOSITORY_AGENT_APP_ID ||
      null,

    privateKey:
      repositoryAgentConfig.privateKey ||
      (process.env.LIRA_REPOSITORY_AGENT_PRIVATE_KEY
        ? process.env.LIRA_REPOSITORY_AGENT_PRIVATE_KEY.replace(/\\n/g, '\n')
        : null)
  };
}

function createGitHubClientForInstallation(
  value,
  appKey = DEFAULT_APP
) {
  validateAppKey(appKey);

  const installationId = validateInstallationId(value);
  const config = getGitHubAppConfig(appKey);

  if (!config.appId || !config.privateKey) {
    const message = appKey === DEFAULT_APP
      ? 'La aplicación GitHub de LIRA no está configurada.'
      : 'LIRA Repository Agent no está configurada.';

    throw new Error(message);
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

function createGitHubClient(
  userId,
  appKey = DEFAULT_APP
) {
  validateAppKey(appKey);

  if (!userId || typeof userId !== 'string') {
    throw new Error('Se necesita un usuario autenticado.');
  }

  const connection = getGitHubConnection(userId, appKey);

  if (!connection || !connection.installationId) {
    throw new Error(
      'Este usuario todavía no ha conectado esta aplicación GitHub.'
    );
  }

  return createGitHubClientForInstallation(
    connection.installationId,
    appKey
  );
}

/**
 * Lista los repositorios accesibles para una instalación.
 */
async function listRepositoriesForInstallation(
  installationId,
  appKey = DEFAULT_APP
) {
  const octokit = createGitHubClientForInstallation(
    installationId,
    appKey
  );

  const repositories = await octokit.paginate(
    octokit.apps.listReposAccessibleToInstallation,
    {
      per_page: 100
    }
  );

  return repositories.map(repo => ({
    name: repo.name,
    fullName: repo.full_name,
    owner: repo.owner.login,
    private: repo.private,
    defaultBranch: repo.default_branch,
    url: repo.html_url
  }));
}

/**
 * Conserva la firma histórica para assistant.
 * También permite seleccionar repositoryAgent.
 */
async function listRepositories(
  userId,
  appKey = DEFAULT_APP
) {
  validateAppKey(appKey);

  if (!userId || typeof userId !== 'string') {
    throw new Error('Se necesita un usuario autenticado.');
  }

  const connection = getGitHubConnection(userId, appKey);

  if (!connection || !connection.installationId) {
    throw new Error(
      'Este usuario todavía no ha conectado esta aplicación GitHub.'
    );
  }

  const repositories = await listRepositoriesForInstallation(
    connection.installationId,
    appKey
  );

  return repositories.map(repo => ({
    name: repo.name,
    fullName: repo.fullName,
    private: repo.private,
    defaultBranch: repo.defaultBranch,
    url: repo.url
  }));
}

/**
 * Obtiene las ramas de un repositorio.
 */
async function listRepositoryBranchesForInstallation(
  installationId,
  owner,
  repo,
  appKey = DEFAULT_APP
) {
  validateRepository(owner, repo);

  const octokit = createGitHubClientForInstallation(
    installationId,
    appKey
  );

  const branches = await octokit.paginate(
    octokit.repos.listBranches,
    {
      owner,
      repo,
      per_page: 100
    }
  );

  return branches.map(branch => ({
    name: branch.name,
    protected: branch.protected,
    commitSha: branch.commit.sha
  }));
}

/**
 * Obtiene el árbol de archivos de una rama.
 */
async function listRepositoryFilesForInstallation(
  installationId,
  owner,
  repo,
  branch,
  appKey = DEFAULT_APP
) {
  validateRepository(owner, repo);

  // Validar la rama solicitada antes de intentar autenticar con GitHub.
  const requestedBranch = branch
    ? validateBranch(branch)
    : null;

  const octokit = createGitHubClientForInstallation(
    installationId,
    appKey
  );
    const { data: repository } = await octokit.repos.get({
    owner,
    repo
  });

  const selectedBranch = requestedBranch ||
    (repository.default_branch
      ? validateBranch(repository.default_branch)
      : null);

  if (!selectedBranch) {
    throw new Error(
      'El repositorio no tiene una rama predeterminada.'
    );
  }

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
    branch: selectedBranch,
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

/**
 * Adaptador compatible con tools/github-reader.js.
 */
async function listRepositoryFiles(
  userId,
  owner,
  repo,
  branch,
  appKey = DEFAULT_APP
) {
  validateAppKey(appKey);

  if (!userId || typeof userId !== 'string') {
    throw new Error('Se necesita un usuario autenticado.');
  }

  const connection = getGitHubConnection(userId, appKey);

  if (!connection || !connection.installationId) {
    throw new Error(
      'Este usuario todavía no ha conectado esta aplicación GitHub.'
    );
  }

  return listRepositoryFilesForInstallation(
    connection.installationId,
    owner,
    repo,
    branch,
    appKey
  );
}

/**
 * Lee el contenido de un archivo usando una instalación GitHub.
 */
async function readRepositoryFileForInstallation(
  installationId,
  owner,
  repo,
  filePath,
  ref,
  appKey = DEFAULT_APP
) {
  validateRepository(owner, repo);

  const safePath = validateFilePath(filePath);
  const safeRef = ref ? validateBranch(ref) : null;

  const octokit = createGitHubClientForInstallation(
    installationId,
    appKey
  );

  const { data } = await octokit.repos.getContent({
    owner,
    repo,
    path: safePath,
    ...(safeRef ? { ref: safeRef } : {})
  });

  if (Array.isArray(data) || data.type !== 'file') {
    throw new Error(
      'La ruta indicada no corresponde a un archivo.'
    );
  }

  if (
    typeof data.size === 'number' &&
    data.size > MAX_FILE_SIZE
  ) {
    throw new Error(
      'El archivo supera el límite de lectura de 1 MB.'
    );
  }

  if (
    data.encoding !== 'base64' ||
    typeof data.content !== 'string'
  ) {
    throw new Error(
      'GitHub no devolvió el contenido del archivo en un formato compatible.'
    );
  }

  const contentBuffer = Buffer.from(data.content, 'base64');

  if (contentBuffer.length > MAX_FILE_SIZE) {
    throw new Error(
      'El archivo supera el límite de lectura de 1 MB.'
    );
  }

  return {
    path: data.path,
    name: data.name,
    sha: data.sha,
    size: contentBuffer.length,
    content: contentBuffer.toString('utf8')
  };
}

/**
 * Conserva la función de lectura individual.
 */
async function readRepositoryFile(
  userId,
  owner,
  repo,
  filePath,
  ref,
  appKey = DEFAULT_APP
) {
  validateAppKey(appKey);

  if (!userId || typeof userId !== 'string') {
    throw new Error('Se necesita un usuario autenticado.');
  }

  const connection = getGitHubConnection(userId, appKey);

  if (!connection || !connection.installationId) {
    throw new Error(
      'Este usuario todavía no ha conectado esta aplicación GitHub.'
    );
  }

  return readRepositoryFileForInstallation(
    connection.installationId,
    owner,
    repo,
    filePath,
    ref,
    appKey
  );
}

/**
 * Obtiene los commits recientes de una rama.
 */
async function listRepositoryCommitsForInstallation(
  installationId,
  owner,
  repo,
  branch,
  limit = 30,
  appKey = DEFAULT_APP
) {
  validateRepository(owner, repo);

  const selectedBranch = branch
    ? validateBranch(branch)
    : undefined;

  const octokit = createGitHubClientForInstallation(
    installationId,
    appKey
  );

  const safeLimit = Math.min(
    Math.max(Number(limit) || 30, 1),
    100
  );

  const { data } = await octokit.repos.listCommits({
    owner,
    repo,
    ...(selectedBranch ? { sha: selectedBranch } : {}),
    per_page: safeLimit,
    page: 1
  });

  return data.map(commit => ({
    sha: commit.sha,
    message: commit.commit.message,
    author: commit.commit.author
      ? commit.commit.author.name
      : null,
    date: commit.commit.author
      ? commit.commit.author.date
      : null,
    url: commit.html_url
  }));
}

/**
 * Obtiene commits de un repositorio conectado al usuario.
 */
async function listRepositoryCommits(
  userId,
  owner,
  repo,
  branch,
  limit = 30,
  appKey = DEFAULT_APP
) {
  validateAppKey(appKey);

  if (!userId || typeof userId !== 'string') {
    throw new Error('Se necesita un usuario autenticado.');
  }

  const connection = getGitHubConnection(userId, appKey);

  if (!connection || !connection.installationId) {
    throw new Error(
      'Este usuario todavía no ha conectado esta aplicación GitHub.'
    );
  }

  return listRepositoryCommitsForInstallation(
    connection.installationId,
    owner,
    repo,
    branch,
    limit,
    appKey
  );
}

module.exports = {
  DEFAULT_APP,
  SUPPORTED_APPS,
  validateAppKey,
  getGitHubAppConfig,

  createGitHubClient,
  createGitHubClientForInstallation,

  listRepositories,
  listRepositoriesForInstallation,

  listRepositoryBranchesForInstallation,
  listRepositoryFiles,
  listRepositoryFilesForInstallation,

  readRepositoryFile,
  readRepositoryFileForInstallation,

  listRepositoryCommits,
  listRepositoryCommitsForInstallation
};
