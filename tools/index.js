'use strict';

const { readTextFile } = require('./file-reader');
const { listFiles } = require('./file-list');
const { writeTextFile } = require('./file-writer');
const { deleteFile } = require('./file-delete');

const {
  getMyRepositories,
  exploreRepository,
  readGitHubFile
} = require('./github-reader');

const {
  updateGitHubFile
} = require('./github-writer');

const {
  createRepositoryBranch,
  listRepositoryPullRequests,
  createRepositoryPullRequest
} = require('../api/github');

async function runBloodCommand(options) {
  const { runBloodCommand: run } = require('./blood-runner');
  return run(options);
}

module.exports = {
  readTextFile,
  listFiles,
  writeTextFile,
  deleteFile,

  getMyRepositories,
  exploreRepository,
  readGitHubFile,
  updateGitHubFile,

  createRepositoryBranch,
  listRepositoryPullRequests,
  createRepositoryPullRequest,

  runBloodCommand
};
