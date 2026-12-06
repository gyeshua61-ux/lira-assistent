'use strict';

const store = require('./store');
const projects = require('./projects');
const notes = require('./notes');
const tasks = require('./tasks');
const tasksSearch = require('./tasks-search');

module.exports = {
  ...store,
  ...projects,
  ...notes,
  ...tasks,
  ...tasksSearch
};
