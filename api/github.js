'use strict';

const { Octokit } = require('@octokit/rest');
const { createAppAuth } = require('@octokit/auth-app');
const { readConfig } = require('./config');

function createGitHubClient() {
  const config = readConfig().github;

  if (!config.appId || !config.privateKey || !config.installationId) {
    throw new Error('La conexión de GitHub no está configurada.');
  }

  return new Octokit({
    authStrategy: createAppAuth,
    auth: {
      appId: config.appId,
      privateKey: config.privateKey,
      installationId: config.installationId
    }
  });
}

async function listRepositories() {
  const octokit = createGitHubClient();

  const { data } =
    await octokit.apps.listReposAccessibleToInstallation({
      per_page: 100
    });

  return data.repositories.map(repo => ({
    name: repo.name,
    fullName: repo.full_name,
    private: repo.private,
    defaultBranch: repo.default_branch,
    url: repo.html_url
  }));
}

async function listRepositoryFiles(owner, repo, branch) {
  const octokit = createGitHubClient();

  const { data: repository } = await octokit.repos.get({
    owner,
    repo
  });

  const selectedBranch = branch || repository.default_branch;

  const { data: branchData } = await octokit.repos.getBranch({
    owner,
    repo,
    branch: selectedBranch
  });

  const { data } = await octokit.git.getTree({
    owner,
    repo,
    tree_sha: branchData.commit.commit.tree.sha,
    recursive: 'true'
  });

  return {
    truncated: data.truncated,
    files: data.tree
      .filter(item => item.type === 'blob')
      .map(item => ({
        path: item.path,
        size: item.size,
        sha: item.sha
      }))
  };
}

async function readRepositoryFile(owner, repo, filePath, ref) {
  const octokit = createGitHubClient();

  const { data } = await octokit.repos.getContent({
    owner,
    repo,
    path: filePath,
    ...(ref ? { ref } : {})
  });

  if (Array.isArray(data) || data.type !== 'file') {
    throw new Error('La ruta indicada no corresponde a un archivo.');
  }

  if (data.encoding !== 'base64' || !data.content) {
    throw new Error('No se pudo leer el contenido del archivo.');
  }

  return {
    path: data.path,
    name: data.name,
    sha: data.sha,
    content: Buffer.from(data.content, 'base64').toString('utf8')
  };
}

module.exports = {
  createGitHubClient,
  listRepositories,
  listRepositoryFiles,
  readRepositoryFile
};
