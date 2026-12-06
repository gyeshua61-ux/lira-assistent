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

module.exports = {
  readTextFile,
  listFiles,
  writeTextFile,
  deleteFile,
  getMyRepositories,
  exploreRepository,
  readGitHubFile
};
