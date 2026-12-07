'use strict';

// Almacén principal de memoria.
const store = require('./store');

// Módulos de información personal.
const notes = require('./notes');
const projects = require('./projects');
const tasks = require('./tasks');
const taskSearch = require('./tasks-search');

module.exports = {
  store,
  notes,
  projects,
  tasks,
  taskSearch
};
