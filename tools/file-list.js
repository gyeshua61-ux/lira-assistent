'use strict';

const fs = require('fs');
const path = require('path');
const { getUserWorkspace } = require('./workspace-path');

function listFiles(directory = '.', userId) {
  const root = getUserWorkspace(userId);
  const target = path.resolve(root, directory);
  const relative = path.relative(root, target);

  if (
    relative.startsWith('..') ||
    path.isAbsolute(relative)
  ) {
    throw new Error('La ruta está fuera del espacio de trabajo.');
  }

  const realTarget = fs.realpathSync(target);
  const realRelative = path.relative(root, realTarget);

  if (
    realRelative.startsWith('..') ||
    path.isAbsolute(realRelative)
  ) {
    throw new Error('Acceso fuera del espacio de trabajo.');
  }

  if (!fs.statSync(realTarget).isDirectory()) {
    throw new Error('La ruta no corresponde a una carpeta.');
  }

  return fs.readdirSync(realTarget, {
    withFileTypes: true
  }).map(item => ({
    name: item.name,
    type: item.isDirectory() ? 'directory' : 'file'
  }));
}

module.exports = { listFiles };
