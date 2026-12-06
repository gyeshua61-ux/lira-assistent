'use strict';

const fs = require('fs');
const path = require('path');

const WORKSPACE = path.resolve(
  process.env.LIRA_WORKSPACE_DIR ||
  path.join(process.cwd(), 'workspace')
);

function deleteFile(filePath, confirmation = false) {
  if (confirmation !== true) {
    throw new Error('Se necesita autorización para eliminar el archivo.');
  }

  if (typeof filePath !== 'string' || !filePath.trim()) {
    throw new Error('Debes indicar una ruta válida.');
  }

  fs.mkdirSync(WORKSPACE, { recursive: true });

  const root = fs.realpathSync(WORKSPACE);
  const target = path.resolve(root, filePath);
  const relative = path.relative(root, target);

  if (!relative || relative.startsWith('..') || path.isAbsolute(relative)) {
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

  const stats = fs.lstatSync(realTarget);

  if (!stats.isFile() || stats.isSymbolicLink()) {
    throw new Error('Solo se pueden eliminar archivos normales.');
  }

  fs.unlinkSync(realTarget);

  return {
    deleted: true,
    path: relative
  };
}

module.exports = { deleteFile };
