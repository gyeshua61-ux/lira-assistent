
'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

// El workspace debe configurarse antes de cargar los módulos.
const temporaryRoot = fs.mkdtempSync(
  path.join(os.tmpdir(), 'lira-blood-tests-')
);

// Sustituye bwrap por un ejecutable controlado para que estas pruebas
// no dependan de las herramientas instaladas en el runner de CI.
const fakeBinDirectory = path.join(temporaryRoot, 'bin');
fs.mkdirSync(fakeBinDirectory, { recursive: true });

const fakeBwrapPath = path.join(fakeBinDirectory, 'bwrap');
fs.writeFileSync(
  fakeBwrapPath,
  '#!/bin/sh\nexit 0\n',
  'utf8'
);
fs.chmodSync(fakeBwrapPath, 0o755);

process.env.PATH = [
  fakeBinDirectory,
  process.env.PATH || '/usr/local/bin:/usr/bin:/bin'
].join(path.delimiter);

process.env.LIRA_WORKSPACE_DIR = temporaryRoot;

const { getUserWorkspace } = require('../tools/workspace-path');
const { runBloodCommand } = require('../tools/blood-runner');

const USER_ID = 'blood-test-user';

function createProject(name, manifest = 'package.blood') {
  const workspace = getUserWorkspace(USER_ID);
  const project = path.join(workspace, name);

  fs.mkdirSync(project, { recursive: true });

  if (manifest) {
    fs.writeFileSync(
      path.join(project, manifest),
      'project = "test"\n',
      'utf8'
    );
  }

  return project;
}

test('Blood exporta runBloodCommand', () => {
  assert.equal(typeof runBloodCommand, 'function');
});

test('Blood rechaza opciones que no sean objetos', async () => {
  for (const options of [
    null,
    'test',
    123,
    [],
    true
  ]) {
    await assert.rejects(
      runBloodCommand(options),
      /Las opciones de Blood no son válidas/
    );
  }
});

test('Blood rechaza opciones adicionales no autorizadas', async () => {
  await assert.rejects(
    runBloodCommand({
      userId: USER_ID,
      action: 'check',
      projectPath: 'project',
      command: 'rm -rf /'
    }),
    /La opción command no está permitida/
  );

  await assert.rejects(
    runBloodCommand({
      userId: USER_ID,
      action: 'check',
      projectPath: 'project',
      cwd: '/tmp'
    }),
    /La opción cwd no está permitida/
  );
});

test('Blood exige un usuario autenticado', async () => {
  for (const userId of [
    undefined,
    null,
    '',
    '   ',
    123,
    {},
    'u'.repeat(129)
  ]) {
    await assert.rejects(
      runBloodCommand({
        userId,
        action: 'check',
        projectPath: 'project'
      }),
      /Se necesita un usuario autenticado/
    );
  }
});

test('Blood rechaza acciones no autorizadas', async () => {
  for (const action of [
    '',
    'install',
    'run',
    'exec',
    'shell',
    'delete',
    'deploy',
    null,
    123
  ]) {
    await assert.rejects(
      runBloodCommand({
        userId: USER_ID,
        action,
        projectPath: 'project'
      }),
      /La acción solicitada no está permitida/
    );
  }
});

test('Blood admite únicamente las cuatro acciones permitidas', async () => {
  for (const action of [
    'check',
    'test',
    'lint',
    'build'
  ]) {
    await assert.rejects(
      runBloodCommand({
        userId: USER_ID,
        action,
        projectPath: '../invalid'
      }),
      /La ruta del proyecto no es válida/
    );
  }
});

test('Blood rechaza rutas de proyecto vacías o inválidas', async () => {
  for (const projectPath of [
    undefined,
    null,
    '',
    '   ',
    '/',
    '/etc',
    '../project',
    'project/../secret',
    'project/./src',
    'project//src',
    'project\\src',
    'C:/project',
    'project\0secret',
    'p'.repeat(1001)
  ]) {
    await assert.rejects(
      runBloodCommand({
        userId: USER_ID,
        action: 'check',
        projectPath
      }),
      /La ruta del proyecto no es válida/
    );
  }
});

test('Blood rechaza proyectos que no existen', async () => {
  await assert.rejects(
    runBloodCommand({
      userId: USER_ID,
      action: 'check',
      projectPath: 'project-that-does-not-exist'
    }),
    /ENOENT/
  );
});

test('Blood rechaza proyectos que son archivos', async () => {
  const workspace = getUserWorkspace(USER_ID);
  
  fs.writeFileSync(
    path.join(workspace, 'not-a-directory'),
    'not a directory'
  );

  await assert.rejects(
    runBloodCommand({
      userId: USER_ID,
      action: 'check',
      projectPath: 'not-a-directory'
    }),
    /no es una carpeta/
  );
});

test('Blood rechaza proyectos que escapan del workspace', async () => {
  const workspace = getUserWorkspace(USER_ID);

  const outside = fs.mkdtempSync(
    path.join(os.tmpdir(), 'lira-blood-outside-')
  );

  const outsideProject = path.join(outside, 'project');

  fs.mkdirSync(outsideProject);

  fs.writeFileSync(
    path.join(outsideProject, 'package.blood'),
    'project = "outside"\n'
  );

  const escapePath = path.join(workspace, 'escape');

  try {
    fs.symlinkSync(
      outsideProject,
      escapePath,
      'dir'
    );

    await assert.rejects(
      runBloodCommand({
        userId: USER_ID,
        action: 'check',
        projectPath: 'escape'
      }),
      /fuera del espacio de trabajo privado/
    );
  } finally {
    fs.rmSync(outside, {
      recursive: true,
      force: true
    });

    fs.rmSync(escapePath, {
      recursive: true,
      force: true
    });
  }
});

test('Blood exige un manifiesto del proyecto', async () => {
  createProject('without-manifest', null);

  await assert.rejects(
    runBloodCommand({
      userId: USER_ID,
      action: 'check',
      projectPath: 'without-manifest'
    }),
    /No se encontró package\.blood ni workspace\.blood/
  );
});

test('Blood acepta package.blood como manifiesto', async () => {
  const project = createProject('package-project');

  assert.equal(
    fs.existsSync(path.join(project, 'package.blood')),
    true
  );

  const result = await runBloodCommand({
    userId: USER_ID,
    action: 'check',
    projectPath: 'package-project'
  });

  assert.equal(result.success, true);
  assert.equal(result.action, 'check');
  assert.equal(result.projectPath, 'package-project');
  assert.equal(result.manifest, 'package.blood');
  assert.equal(result.exitCode, 0);
});

test('Blood acepta workspace.blood como manifiesto alternativo', async () => {
  const project = createProject(
    'workspace-project',
    'workspace.blood'
  );

  assert.equal(
    fs.existsSync(path.join(project, 'workspace.blood')),
    true
  );

  const result = await runBloodCommand({
    userId: USER_ID,
    action: 'check',
    projectPath: 'workspace-project'
  });

  assert.equal(result.success, true);
  assert.equal(result.action, 'check');
  assert.equal(result.projectPath, 'workspace-project');
  assert.equal(result.manifest, 'workspace.blood');
  assert.equal(result.exitCode, 0);
});

test('Blood rechaza manifiestos simbólicos', async () => {
  const project = createProject('symlink-manifest');

  const outsideManifest = path.join(
    temporaryRoot,
    'outside-package.blood'
  );

  fs.writeFileSync(
    outsideManifest,
    'project = "outside"\n'
  );

  const manifestPath = path.join(
    project,
    'package.blood'
  );

  fs.rmSync(manifestPath);

  fs.symlinkSync(
    outsideManifest,
    manifestPath
  );

  await assert.rejects(
    runBloodCommand({
      userId: USER_ID,
      action: 'check',
      projectPath: 'symlink-manifest'
    }),
    /manifiesto Blood del proyecto no es válido/
  );
});

test('Blood rechaza manifiestos que son directorios', async () => {
  const project = createProject('directory-manifest');

  fs.rmSync(
    path.join(project, 'package.blood')
  );

  fs.mkdirSync(
    path.join(project, 'package.blood')
  );

  await assert.rejects(
    runBloodCommand({
      userId: USER_ID,
      action: 'check',
      projectPath: 'directory-manifest'
    }),
    /manifiesto Blood del proyecto no es válido/
  );
});

test('Blood mantiene aislados los espacios de diferentes usuarios', () => {
  const firstWorkspace = getUserWorkspace('user-one');
  const secondWorkspace = getUserWorkspace('user-two');

  assert.notEqual(
    firstWorkspace,
    secondWorkspace
  );

  assert.equal(
    path.dirname(firstWorkspace),
    path.dirname(secondWorkspace)
  );
});

test('Blood no permite seleccionar otro ejecutable mediante opciones', async () => {
  await assert.rejects(
    runBloodCommand({
      userId: USER_ID,
      action: 'check',
      projectPath: 'project',
      executable: 'sh'
    }),
    /La opción executable no está permitida/
  );
});

test('Blood no permite introducir argumentos de shell', async () => {
  await assert.rejects(
    runBloodCommand({
      userId: USER_ID,
      action: 'check',
      projectPath: 'project',
      args: ['-c', 'whoami']
    }),
    /La opción args no está permitida/
  );
});
