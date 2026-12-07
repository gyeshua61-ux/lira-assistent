'use strict';

const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const WORKSPACE_ROOT = path.resolve(
  process.env.LIRA_WORKSPACE_DIR ||
  path.join(process.cwd(), 'workspace')
);

function getUserWorkspace(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.length > 128
  ) {
    throw new Error('Se necesita un usuario autenticado.');
  }

  const userFolder = crypto
    .createHash('sha256')
    .update(userId.trim())
    .digest('hex');

  const workspace = path.join(WORKSPACE_ROOT, userFolder);

  fs.mkdirSync(workspace, {
    recursive: true,
    mode: 0o700
  });

  const root = fs.realpathSync(WORKSPACE_ROOT);
  const realWorkspace = fs.realpathSync(workspace);
  const relative = path.relative(root, realWorkspace);

  if (
    !relative ||
    relative.startsWith('..') ||
    path.isAbsolute(relative)
  ) {
    throw new Error('Acceso fuera del espacio de trabajo.');
  }

  return realWorkspace;
}

module.exports = {
  getUserWorkspace
};
