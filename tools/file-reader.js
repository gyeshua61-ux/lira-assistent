'use strict';

const fs = require('fs');
const path = require('path');

const WORKSPACE = path.resolve(
  process.env.LIRA_WORKSPACE_DIR ||
  path.join(process.cwd(), 'workspace')
);

function readTextFile(filePath) {
  if (typeof filePath !== 'string' || !filePath.trim()) {
    throw new Error('Debes indicar una ruta válida.');
  }

  fs.mkdirSync(WORKSPACE, { recursive: true });

  const root = fs.realpathSync(WORKSPACE);
  const target = path.resolve(root, filePath);
  const relative = path.relative(root, target);

  if (
    !relative ||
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

  const stats = fs.statSync(realTarget);

  if (!stats.isFile()) {
    throw new Error('La ruta no corresponde a un archivo.');
  }

  if (stats.size > 1024 * 1024) {
    throw new Error('El archivo supera el límite de 1 MB.');
  }

  return fs.readFileSync(realTarget, 'utf8');
}

module.exports = { readTextFile };
