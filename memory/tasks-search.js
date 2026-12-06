'use strict';

const { readMemory } = require('./store');

function searchTasks(query) {
  if (typeof query !== 'string' || !query.trim()) {
    return [];
  }

  const memory = readMemory();
  const search = query.trim().toLowerCase();

  return memory.tasks.filter(task =>
    task.title.toLowerCase().includes(search) ||
    task.description.toLowerCase().includes(search)
  );
}

function getPendingTasks() {
  const memory = readMemory();

  return memory.tasks.filter(
    task => task.status === 'pending'
  );
}

module.exports = {
  searchTasks,
  getPendingTasks
};
