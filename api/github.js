'use strict';

const { Octokit } = require('@octokit/rest');
const { createAppAuth } = require('@octokit/auth-app');
const { readConfig } = require('./config');

const {
  getGitHubConnection
} = require('../integrations/github-connections');

const MAX_FILE_SIZE = 1024 * 1024;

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

function createGitHubClientForInstallation(value) {
  const installationId = validateInstallationId(value);
  const config = readConfig().github;

  if (!config.appId || !config.privateKey) {
    throw new Error(
      'La aplicación GitHub de LIRA no está configurada.'
    );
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

function createGitHubClient(userId) {
  if (!userId || typeof userId !== 'string') {
    throw new Error('Se necesita un usuario autenticado.');
  }

  const connection = getGitHubConnection(userId);

  if (!connection || !connection.installationId) {
    throw new Error(
      'Este usuario todavía no ha conectado GitHub.'
    );
  }

  return createGitHubClientForInstallation(
    connection.installationId
  );
}

/**
 * Lista los repositorios accesibles para una instalación.
 * La paginación permite recuperar más de 100 repositorios.
 */
async function listRepositoriesForInstallation(installationId) {
  const octokit =
    createGitHubClientForInstallation(installationId);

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
 * Conserva la función utilizada por la conexión individual.
 */
async function listRepositories(userId) {
  if (!userId || typeof userId !== 'string') {
    throw new Error('Se necesita un usuario autenticado.');
  }

  const connection = getGitHubConnection(userId);

  if (!connection || !connection.installationId) {
    throw new Error(
      'Este usuario todavía no ha conectado GitHub.'
    );
  }

  const repositories = await listRepositoriesForInstallation(
    connection.installationId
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
  repo
) {
  validateRepository(owner, repo);

  const octokit =
    createGitHubClientForInstallation(installationId);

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
  branch
) {
  validateRepository(owner, repo);

  const octokit =
    createGitHubClientForInstallation(installationId);

  const { data: repository } = await octokit.repos.get({
    owner,
    repo
  });

  const selectedBranch = branch
    ? validateBranch(branch)
    : repository.default_branch;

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
 * Adaptador de compatibilidad para el lector individual.
 * Mantiene la firma usada por tools/github-reader.js.
 */
async function listRepositoryFiles(
  userId,
  owner,
  repo,
  branch
) {
  if (!userId || typeof userId !== 'string') {
    throw new Error('Se necesita un usuario autenticado.');
  }

  const connection = getGitHubConnection(userId);

  if (!connection || !connection.installationId) {
    throw new Error(
      'Este usuario todavía no ha conectado GitHub.'
    );
  }

  return listRepositoryFilesForInstallation(
    connection.installationId,
    owner,
    repo,
    branch
  );
}
/**
 * Lee el contenido de un archivo usando la instalación
 * vinculada a la comunidad.
 */
async function readRepositoryFileForInstallation(
  installationId,
  owner,
  repo,
  filePath,
  ref
) {
  validateRepository(owner, repo);
  const safePath = validateFilePath(filePath);

  const octokit =
    createGitHubClientForInstallation(installationId);

  const { data } = await octokit.repos.getContent({
    owner,
    repo,
    path: safePath,
    ...(ref ? { ref: validateBranch(ref) } : {})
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
 * Conserva la función de lectura de la conexión individual.
 */
async function readRepositoryFile(
  userId,
  owner,
  repo,
  filePath,
  ref
) {
  if (!userId || typeof userId !== 'string') {
    throw new Error('Se necesita un usuario autenticado.');
  }

  const connection = getGitHubConnection(userId);

  if (!connection || !connection.installationId) {
    throw new Error(
      'Este usuario todavía no ha conectado GitHub.'
    );
  }

  return readRepositoryFileForInstallation(
    connection.installationId,
    owner,
    repo,
    filePath,
    ref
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
  limit = 30
) {
  validateRepository(owner, repo);

  const octokit =
    createGitHubClientForInstallation(installationId);

  const selectedBranch = branch
    ? validateBranch(branch)
    : undefined;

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

module.exports = {
  createGitHubClient,
  createGitHubClientForInstallation,

  listRepositories,
  listRepositoriesForInstallation,

  listRepositoryBranchesForInstallation,
  listRepositoryFiles,
  listRepositoryFilesForInstallation,

  readRepositoryFile,
  readRepositoryFileForInstallation,

  listRepositoryCommitsForInstallation
};
