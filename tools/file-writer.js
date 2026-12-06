'use strict';

const fs = require('fs');
const path = require('path');

const WORKSPACE = path.resolve(
  process.env.LIRA_WORKSPACE_DIR ||
  path.join(process.cwd(), 'workspace')
);

function writeTextFile(filePath, content, options = {}) {
  if (typeof filePath !== 'string' || !filePath.trim()) {
    throw new Error('Debes indicar una ruta válida.');
  }

  if (typeof content !== 'string') {
    throw new Error('El contenido debe ser texto.');
  }

  if (Buffer.byteLength(content, 'utf8') > 1024 * 1024) {
    throw new Error('El archivo supera el límite de 1 MB.');
  }

  fs.mkdirSync(WORKSPACE, { recursive: true });

  const root = fs.realpathSync(WORKSPACE);
  const target = path.resolve(root, filePath);
  const relative = path.relative(root, target);

  if (!relative || relative.startsWith('..') || path.isAbsolute(relative)) {
    throw new Error('La ruta está fuera del espacio de trabajo.');
  }

  const parent = path.dirname(target);
  fs.mkdirSync(parent, { recursive: true });

  const realParent = fs.realpathSync(parent);
  const parentRelative = path.relative(root, realParent);

  if (parentRelative.startsWith('..') || path.isAbsolute(parentRelative)) {
    throw new Error('Acceso fuera del espacio de trabajo.');
  }

  if (fs.existsSync(target)) {
    if (!options.overwrite) {
      throw new Error('El archivo ya existe. Se necesita autorización para reemplazarlo.');
    }

    if (fs.lstatSync(target).isSymbolicLink() || !fs.statSync(target).isFile()) {
      throw new Error('El destino no es un archivo normal.');
    }
  }

  fs.writeFileSync(target, content, {
    encoding: 'utf8',
    flag: options.overwrite ? 'w' : 'wx'
  });

  return {
    path: relative,
    size: Buffer.byteLength(content, 'utf8')
  };
}

module.exports = { writeTextFile };
