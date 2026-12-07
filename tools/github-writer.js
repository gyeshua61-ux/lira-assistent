'use strict';

const { createGitHubClient } = require('../api/github');

function validateText(value, field, maxLength = 500) {
  if (
    typeof value !== 'string' ||
    !value.trim() ||
    value.length > maxLength
  ) {
    throw new Error(`El campo ${field} no es válido.`);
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
  owner = validateText(owner, 'owner', 100);
  repo = validateText(repo, 'repo', 100);
  path = validateText(path, 'path', 1000);
  message = validateText(message, 'message', 500);

  if (typeof content !== 'string') {
    throw new Error('El contenido debe ser texto.');
  }

  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.length > 128
  ) {
    throw new Error('Se necesita un usuario autenticado.');
  }

  if (branch) {
    branch = validateText(branch, 'branch', 200);
  }

  // Utiliza exclusivamente la instalación del usuario.
  const octokit = createGitHubClient(userId.trim());

  let sha;

  try {
    const { data } = await octokit.repos.getContent({
      owner,
      repo,
      path,
      ...(branch ? { ref: branch } : {})
    });

    if (Array.isArray(data) || data.type !== 'file') {
      throw new Error('La ruta no corresponde a un archivo.');
    }

    sha = data.sha;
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
    content: Buffer.from(content, 'utf8').toString('base64'),
    ...(sha ? { sha } : {}),
    ...(branch ? { branch } : {})
  });

  return {
    path,
    commit: result.data.commit.sha,
    url: result.data.content?.html_url
  };
}

module.exports = {
  updateGitHubFile
};
