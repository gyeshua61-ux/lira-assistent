'use strict';

const fs = require('fs');
const path = require('path');
const { getUserWorkspace } = require('./workspace-path');

function deleteFile(filePath, confirmation = false, userId) {
  if (confirmation !== true) {
    throw new Error('Se necesita autorización para eliminar el archivo.');
  }

  if (typeof filePath !== 'string' || !filePath.trim()) {
    throw new Error('Debes indicar una ruta válida.');
  }

  const root = getUserWorkspace(userId);
  const target = path.resolve(root, filePath);
  const relative = path.relative(root, target);

  if (
    !relative ||
    relative.startsWith('..') ||
    path.isAbsolute(relative)
  ) {
    throw new Error('La ruta está fuera del espacio de trabajo.');
  }

  const targetInfo = fs.lstatSync(target);

  if (targetInfo.isSymbolicLink() || !targetInfo.isFile()) {
    throw new Error('Solo se pueden eliminar archivos normales.');
  }

  const realTarget = fs.realpathSync(target);
  const realRelative = path.relative(root, realTarget);

  if (
    !realRelative ||
    realRelative.startsWith('..') ||
    path.isAbsolute(realRelative)
  ) {
    throw new Error('Acceso fuera del espacio de trabajo.');
  }

  fs.unlinkSync(realTarget);

  return {
    deleted: true,
    path: relative
  };
}

module.exports = { deleteFile };
