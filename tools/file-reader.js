'use strict';

const fs = require('fs');
const path = require('path');

function readTextFile(filePath) {
  if (typeof filePath !== 'string' || !filePath.trim()) {
    throw new Error('Debes indicar una ruta válida.');
  }

  const resolvedPath = path.resolve(filePath);

  if (!fs.existsSync(resolvedPath)) {
    throw new Error('El archivo no existe.');
  }

  const stats = fs.statSync(resolvedPath);

  if (!stats.isFile()) {
    throw new Error('La ruta no corresponde a un archivo.');
  }

  if (stats.size > 1024 * 1024) {
    throw new Error('El archivo supera el límite de 1 MB.');
  }

  return fs.readFileSync(resolvedPath, 'utf8');
}

module.exports = { readTextFile };
