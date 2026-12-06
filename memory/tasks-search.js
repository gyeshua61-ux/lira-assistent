
'use strict';

const { readMemory, writeMemory } = require('./store');
const crypto = require('crypto');

function createTask(userId, data) {
  if (!data || typeof data.title !== 'string' || !data.title.trim()) {
    throw new Error('La tarea necesita un título válido.');
  }

  const title = data.title.trim();

  if (title.length > 200) {
    throw new Error('El título es demasiado largo.');
  }

  const description =
    typeof data.description === 'string'
      ? data.description.trim()
      : '';

  if (description.length > 5000) {
    throw new Error('La descripción es demasiado larga.');
  }

  const projectId =
    typeof data.projectId === 'string' && data.projectId.trim()
      ? data.projectId.trim()
      : null;

  const memory = readMemory(userId);

  const task = {
    id: crypto.randomUUID(),
    title,
    description,
    projectId,
    status: 'pending',
    createdAt: new Date().toISOString(),
    completedAt: null
  };

  memory.tasks.push(task);
  writeMemory(userId, memory);

  return task;
}

function getTasks(userId, projectId = null) {
  const memory = readMemory(userId);

  if (!projectId) {
    return memory.tasks;
  }

  return memory.tasks.filter(
    task => task.projectId === projectId
  );
}

function completeTask(userId, id) {
  if (typeof id !== 'string' || !id.trim()) {
    return null;
  }

  const memory = readMemory(userId);

  const task = memory.tasks.find(
    item => item.id === id
  );

  if (!task) {
    return null;
  }

  task.status = 'completed';
  task.completedAt = new Date().toISOString();

  writeMemory(userId, memory);

  return task;
}

module.exports = {
  createTask,
  getTasks,
  completeTask
};
