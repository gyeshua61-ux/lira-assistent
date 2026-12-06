'use strict';

const { readMemory, writeMemory } = require('./store');
const crypto = require('crypto');

function createTask(data) {
  if (!data || typeof data.title !== 'string' || !data.title.trim()) {
    throw new Error('La tarea necesita un título válido.');
  }

  const memory = readMemory();

  const task = {
    id: crypto.randomUUID(),
    title: data.title.trim(),
    description: data.description || '',
    projectId: data.projectId || null,
    status: 'pending',
    createdAt: new Date().toISOString(),
    completedAt: null
  };

  memory.tasks.push(task);
  writeMemory(memory);

  return task;
}

function getTasks(projectId = null) {
  const memory = readMemory();

  if (!projectId) {
    return memory.tasks;
  }

  return memory.tasks.filter(
    task => task.projectId === projectId
  );
}

function completeTask(id) {
  const memory = readMemory();

  const task = memory.tasks.find(
    item => item.id === id
  );

  if (!task) {
    return null;
  }

  task.status = 'completed';
  task.completedAt = new Date().toISOString();

  writeMemory(memory);

  return task;
}

module.exports = {
  createTask,
  getTasks,
  completeTask
};
