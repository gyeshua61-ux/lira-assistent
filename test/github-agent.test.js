'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');

const github = require('../api/github');
const { updateGitHubFile } = require('../tools/github-writer');

test('GitHub conserva assistant como aplicación predeterminada', () => {
  assert.equal(github.DEFAULT_APP, 'assistant');
  assert.deepEqual(
    github.SUPPORTED_APPS,
    ['assistant', 'repositoryAgent']
  );
  assert.equal(github.validateAppKey(), 'assistant');
});

test('GitHub admite las dos aplicaciones registradas', () => {
  assert.equal(
    github.validateAppKey('assistant'),
    'assistant'
  );

  assert.equal(
    github.validateAppKey('repositoryAgent'),
    'repositoryAgent'
  );
});

test('GitHub rechaza aplicaciones no registradas', () => {
  for (const appKey of [
    'admin',
    'unknown',
    'repository-agent',
    '',
    null
  ]) {
    assert.throws(
      () => github.validateAppKey(appKey),
      /aplicación GitHub indicada no es válida/
    );
  }
});

test('Repository Agent obtiene su configuración independiente', () => {
  const previousAppId =
    process.env.LIRA_REPOSITORY_AGENT_APP_ID;

  const previousPrivateKey =
    process.env.LIRA_REPOSITORY_AGENT_PRIVATE_KEY;

  try {
    process.env.LIRA_REPOSITORY_AGENT_APP_ID = '12345';
    process.env.LIRA_REPOSITORY_AGENT_PRIVATE_KEY =
      'PRIVATE_KEY_LINE_1\\nPRIVATE_KEY_LINE_2';

    const config = github.getGitHubAppConfig(
      'repositoryAgent'
    );

    assert.equal(config.appId, '12345');
    assert.equal(
      config.privateKey,
      'PRIVATE_KEY_LINE_1\nPRIVATE_KEY_LINE_2'
    );
  } finally {
    if (previousAppId === undefined) {
      delete process.env.LIRA_REPOSITORY_AGENT_APP_ID;
    } else {
      process.env.LIRA_REPOSITORY_AGENT_APP_ID =
        previousAppId;
    }

    if (previousPrivateKey === undefined) {
      delete process.env.LIRA_REPOSITORY_AGENT_PRIVATE_KEY;
    } else {
      process.env.LIRA_REPOSITORY_AGENT_PRIVATE_KEY =
        previousPrivateKey;
    }
  }
});

test('GitHub rechaza identificadores de instalación inválidos', () => {
  for (const installationId of [
    undefined,
    null,
    '',
    0,
    -1,
    'abc',
    '1.5',
    Number.MAX_SAFE_INTEGER + 1
  ]) {
    assert.throws(
      () => github.createGitHubClientForInstallation(
        installationId,
        'assistant'
      ),
      /instalación GitHub no es válida/
    );
  }
});

test('GitHub exige un usuario autenticado para crear el cliente', () => {
  for (const userId of [
    undefined,
    null,
    '',
    123,
    {}
  ]) {
    assert.throws(
      () => github.createGitHubClient(userId),
      /usuario autenticado/
    );
  }
});

test('GitHub rechaza propietarios y repositorios inválidos', async () => {
  await assert.rejects(
    github.listRepositoryBranchesForInstallation(
      123,
      '../owner',
      'repo'
    ),
    /propietario o repositorio no es válido/
  );

  await assert.rejects(
    github.listRepositoryBranchesForInstallation(
      123,
      'owner',
      '../repo'
    ),
    /propietario o repositorio no es válido/
  );
});

test('GitHub rechaza rutas absolutas y traversal al leer archivos', async () => {
  await assert.rejects(
    github.readRepositoryFileForInstallation(
      123,
      'owner',
      'repo',
      '/etc/passwd'
    ),
    /ruta del archivo no es válida/
  );

  await assert.rejects(
    github.readRepositoryFileForInstallation(
      123,
      'owner',
      'repo',
      '../secret.txt'
    ),
    /ruta del archivo no es válida/
  );
});

test('GitHub exige una rama válida al consultar archivos', async () => {
  await assert.rejects(
    github.listRepositoryFilesForInstallation(
      123,
      'owner',
      'repo',
      'rama\ninvalida'
    ),
    /rama indicada no es válida/
  );
});

test('GitHub writer rechaza datos incompletos', async () => {
  await assert.rejects(
    updateGitHubFile({}),
    /campo owner no es válido/
  );

  await assert.rejects(
    updateGitHubFile({
      owner: 'owner',
      repo: '',
      path: 'src/index.js',
      content: 'code',
      message: 'test',
      userId: 'user-1'
    }),
    /campo repo no es válido/
  );
});

test('GitHub writer rechaza rutas inseguras', async () => {
  const invalidPaths = [
    '',
    '/etc/passwd',
    '../secret.txt',
    'src/../secret.js',
    'src//index.js',
    'src/./index.js',
    'src\\index.js',
    'src/\0index.js'
  ];

  for (const filePath of invalidPaths) {
    await assert.rejects(
      updateGitHubFile({
        owner: 'owner',
        repo: 'repo',
        path: filePath,
        content: 'contenido',
        message: 'Prueba',
        userId: 'user-1'
      }),
      /ruta del archivo no es válida/
    );
  }
});

test('GitHub writer rechaza contenido que no sea texto', async () => {
  await assert.rejects(
    updateGitHubFile({
      owner: 'owner',
      repo: 'repo',
      path: 'src/index.js',
      content: Buffer.from('contenido'),
      message: 'Prueba',
      userId: 'user-1'
    }),
    /contenido debe ser texto/
  );
});

test('GitHub writer limita el tamaño a 1 MB', async () => {
  await assert.rejects(
    updateGitHubFile({
      owner: 'owner',
      repo: 'repo',
      path: 'src/index.js',
      content: 'A'.repeat(1024 * 1024 + 1),
      message: 'Prueba',
      userId: 'user-1'
    }),
    /supera el límite de escritura de 1 MB/
  );
});

test('GitHub writer exige un mensaje de commit válido', async () => {
  for (const message of [
    '',
    '   ',
    'A'.repeat(501),
    null
  ]) {
    await assert.rejects(
      updateGitHubFile({
        owner: 'owner',
        repo: 'repo',
        path: 'src/index.js',
        content: 'contenido',
        message,
        userId: 'user-1'
      }),
      /mensaje del commit no es válido/
    );
  }
});

test('GitHub writer exige un usuario autenticado', async () => {
  for (const userId of [
    undefined,
    null,
    '',
    '   ',
    123
  ]) {
    await assert.rejects(
      updateGitHubFile({
        owner: 'owner',
        repo: 'repo',
        path: 'src/index.js',
        content: 'contenido',
        message: 'Prueba',
        userId
      }),
      /usuario autenticado/
    );
  }
});

test('GitHub writer rechaza nombres de repositorio inválidos', async () => {
  await assert.rejects(
    updateGitHubFile({
      owner: '../owner',
      repo: 'repo',
      path: 'src/index.js',
      content: 'contenido',
      message: 'Prueba',
      userId: 'user-1'
    }),
    /campo owner no es válido/
  );
});

test('GitHub writer rechaza ramas inválidas', async () => {
  for (const branch of [
    '',
    'rama con espacios',
    '../main',
    '/main',
    'main/'
  ]) {
    await assert.rejects(
      updateGitHubFile({
        owner: 'owner',
        repo: 'repo',
        path: 'src/index.js',
        content: 'contenido',
        message: 'Prueba',
        branch,
        userId: 'user-1'
      }),
      /rama indicada no es válida/
    );
  }
});
