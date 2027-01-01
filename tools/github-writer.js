'use strict';

const { createGitHubClient } = require('../api/github');

const MAX_FILE_SIZE = 1024 * 1024;
const APP_KEY = 'repositoryAgent';

function validateName(value, field) {
  if (
    typeof value !== 'string' ||
    !/^[A-Za-z0-9_.-]{1,100}$/.test(value)
  ) {
    throw new Error(`El campo ${field} no es válido.`);
  }

  return value;
}

function validatePath(value) {
  if (
    typeof value !== 'string' ||
    !value.trim() ||
    value.length > 1024 ||
    value.startsWith('/') ||
    value.includes('\\') ||
    /[\u0000-\u001f\u007f]/.test(value) ||
    value.split('/').some(part =>
      !part || part === '.' || part === '..'
    )
  ) {
    throw new Error('La ruta del archivo no es válida.');
  }

  return value.trim();
}

function validateBranch(value) {
  if (typeof value !== 'string') {
    throw new Error('La rama indicada no es válida.');
  }

  const branch = value.trim();

  const forbiddenCharacters = [
    ' ',
    '~',
    '^',
    ':',
    '?',
    '*',
    '[',
    '\\'
  ];

  const invalidComponent = branch
    .split('/')
    .some(part =>
      !part ||
      part.startsWith('.') ||
      part.endsWith('.') ||
      part.endsWith('.lock')
    );

  if (
    !branch ||
    branch.length > 255 ||
    branch === '@' ||
    branch.includes('..') ||
    branch.includes('@{') ||
    /[\u0000-\u0020\u007f]/.test(branch) ||
    forbiddenCharacters.some(character =>
      branch.includes(character)
    ) ||
    branch.startsWith('/') ||
    branch.endsWith('/') ||
    branch.endsWith('.') ||
    invalidComponent
  ) {
    throw new Error('La rama indicada no es válida.');
  }

  return branch;
}

function validateMessage(value) {
  if (
    typeof value !== 'string' ||
    !value.trim() ||
    value.length > 500
  ) {
    throw new Error('El mensaje del commit no es válido.');
  }

  return value.trim();
}

function validateUserId(value) {
  if (
    typeof value !== 'string' ||
    !value.trim() ||
    value.length > 128
  ) {
    throw new Error('Se necesita un usuario autenticado.');
  }

  return value.trim();
}

async function updateGitHubFile({
  owner,
  repo,
  path,
  content,
  message,
  branch,
  userId
}) {
  owner = validateName(owner, 'owner');
  repo = validateName(repo, 'repo');
  path = validatePath(path);
  message = validateMessage(message);
  userId = validateUserId(userId);

  if (typeof content !== 'string') {
    throw new Error('El contenido debe ser texto.');
  }

  const contentBuffer = Buffer.from(content, 'utf8');

  if (contentBuffer.length > MAX_FILE_SIZE) {
    throw new Error(
      'El archivo supera el límite de escritura de 1 MB.'
    );
  }

  if (branch !== undefined && branch !== null) {
    branch = validateBranch(branch);
  }

  // La escritura utiliza exclusivamente la conexión
  // de LIRA Repository Agent del usuario autenticado.
  const octokit = await createGitHubClient(
    userId,
    APP_KEY
  );

  let existingSha = null;

  try {
    const { data } = await octokit.repos.getContent({
      owner,
      repo,
      path,
      ...(branch ? { ref: branch } : {})
    });

    if (Array.isArray(data) || data.type !== 'file') {
      throw new Error(
        'La ruta indicada no corresponde a un archivo.'
      );
    }

    existingSha = data.sha;
  } catch (error) {
    if (error.status !== 404) {
      throw error;
    }
  }

  const result = await octokit.repos.createOrUpdateFileContents({
    owner,
    repo,
    path,
    message,
    content: contentBuffer.toString('base64'),
    ...(existingSha ? { sha: existingSha } : {}),
    ...(branch ? { branch } : {})
  });

  return {
    success: true,
    path,
    operation: existingSha ? 'updated' : 'created',
    commit: result.data.commit.sha,
    url: result.data.content?.html_url || null
  };
}

module.exports = {
  updateGitHubFile
};
