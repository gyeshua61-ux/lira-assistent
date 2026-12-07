'use strict';

const {
  listRepositories,
  listRepositoryFiles,
  readRepositoryFile
} = require('../api/github');

async function getMyRepositories(userId) {
  return await listRepositories(userId);
}

async function exploreRepository(
  owner,
  repo,
  branch,
  userId
) {
  return await listRepositoryFiles(
    userId,
    owner,
    repo,
    branch
  );
}

async function readGitHubFile(
  owner,
  repo,
  filePath,
  branch,
  userId
) {
  return await readRepositoryFile(
    userId,
    owner,
    repo,
    filePath,
    branch
  );
}

module.exports = {
  getMyRepositories,
  exploreRepository,
  readGitHubFile
};
