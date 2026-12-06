'use strict';

const { readTextFile } = require('./file-reader');
const { listFiles } = require('./file-list');
const { writeTextFile } = require('./file-writer');

module.exports = {
  readTextFile,
  listFiles,
  writeTextFile
};
