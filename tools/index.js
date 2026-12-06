'use strict';

const { readTextFile } = require('./file-reader');
const { listFiles } = require('./file-list');
const { writeTextFile } = require('./file-writer');
const { deleteFile } = require('./file-delete');

module.exports = {
  readTextFile,
  listFiles,
  writeTextFile,
  deleteFile
};
