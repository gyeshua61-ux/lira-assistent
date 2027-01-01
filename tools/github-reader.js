'use strict';

const {
  listRepositories,
  listRepositoryFiles,
  readRepositoryFile
} = require('../api/github');

// La lectura de repositorios de LIRA Informática
// utiliza la instalación independiente repositoryAgent.
const GITHUB_APP_KEY = 'repositoryAgent';

async function getMyRepositories(userId) {
  if (!userId || typeof userId !== 'string') {
    throw new Error('Se necesita un usuario autenticado.');
  }

  return listRepositories(
    userId,
    GITHUB_APP_KEY
  );
}

async function exploreRepository(
  owner,
  repo,
  branch,
  userId
) {
  if (!userId || typeof userId !== 'string') {
    throw new Error('Se necesita un usuario autenticado.');
  }

  return listRepositoryFiles(
    userId,
    owner,
    repo,
    branch,
    GITHUB_APP_KEY
  );
}

async function readGitHubFile(
  owner,
  repo,
  filePath,
  branch,
  userId
) {
  if (!userId || typeof userId !== 'string') {
    throw new Error('Se necesita un usuario autenticado.');
  }

  return readRepositoryFile(
    userId,
    owner,
    repo,
    filePath,
    branch,
    GITHUB_APP_KEY
  );
}

module.exports = {
  getMyRepositories,
  exploreRepository,
  readGitHubFile
};
