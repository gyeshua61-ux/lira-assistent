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
  runBloodCommand
} = require('./blood-runner');

module.exports = {
  readTextFile,
  listFiles,
  writeTextFile,
  deleteFile,
  getMyRepositories,
  exploreRepository,
  readGitHubFile,
  updateGitHubFile,
  runBloodCommand
};
