'use strict';

const { readMemory } = require('./store');

function searchTasks(userId, query) {
  if (typeof query !== 'string' || !query.trim()) {
    return [];
  }

  const memory = readMemory(userId);
  const search = query.trim().toLowerCase();

  return memory.tasks.filter(task =>
    (typeof task.title === 'string' &&
      task.title.toLowerCase().includes(search)) ||
    (typeof task.description === 'string' &&
      task.description.toLowerCase().includes(search))
  );
}

function getPendingTasks(userId) {
  const memory = readMemory(userId);

  return memory.tasks.filter(
    task => task.status === 'pending'
  );
}

module.exports = {
  searchTasks,
  getPendingTasks
};
