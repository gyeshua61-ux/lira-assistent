'use strict';

const { readMemory, mutateMemory } = require('./store');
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

  return mutateMemory(userId, memory => {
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

    return {
      changed: true,
      value: task
    };
  });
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

  return mutateMemory(userId, memory => {
    const task = memory.tasks.find(
      item => item.id === id
    );

    if (!task) {
      return {
        changed: false,
        value: null
      };
    }

    task.status = 'completed';
    task.completedAt = new Date().toISOString();

    return {
      changed: true,
      value: task
    };
  });
}

module.exports = {
  createTask,
  getTasks,
  completeTask
};
