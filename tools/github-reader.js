'use strict';

const {
  listRepositories,
  listRepositoryFiles,
  readRepositoryFile
} = require('../api/github');

async function getMyRepositories() {
  return await listRepositories();
}

async function exploreRepository(owner, repo, branch) {
  return await listRepositoryFiles(owner, repo, branch);
}

async function readGitHubFile(owner, repo, filePath, branch) {
  return await readRepositoryFile(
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
