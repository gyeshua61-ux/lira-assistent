
'use strict';

const fs = require('node:fs');
const path = require('node:path');
const { execFile } = require('node:child_process');
const { promisify } = require('node:util');
const { getUserWorkspace } = require('./workspace-path');

const execFileAsync = promisify(execFile);

const ALLOWED_ACTIONS = new Set([
  'check',
  'test',
  'lint',
  'build'
]);

const MAX_OUTPUT_BYTES = 1024 * 1024;
const TIMEOUT_MS = 120000;
const SANDBOX_COMMAND = 'bwrap';

function validateUserId(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.length > 128
  ) {
    throw new Error('Se necesita un usuario autenticado.');
  }

  return userId.trim();
}

function validateAction(action) {
  if (
    typeof action !== 'string' ||
    !ALLOWED_ACTIONS.has(action)
  ) {
    throw new Error('La acción solicitada no está permitida.');
  }

  return action;
}

function validateProjectPath(projectPath) {
  if (
    typeof projectPath !== 'string' ||
    !projectPath.trim() ||
    projectPath.length > 1000 ||
    projectPath.includes('\0') ||
    projectPath.includes('\\') ||
    path.isAbsolute(projectPath) ||
    /^[a-zA-Z]:/.test(projectPath)
  ) {
    throw new Error('La ruta del proyecto no es válida.');
  }

  const segments = projectPath.split('/');

  if (
    segments.some(segment =>
      !segment ||
      segment === '.' ||
      segment === '..'
    )
  ) {
    throw new Error('La ruta del proyecto no es válida.');
  }

  return projectPath;
}

function resolveProjectDirectory(userId, projectPath) {
  const workspace = getUserWorkspace(userId);
  const workspaceRoot = fs.realpathSync(workspace);

  const candidate = path.resolve(
    workspaceRoot,
    projectPath
  );

  const realProject = fs.realpathSync(candidate);
  const relative = path.relative(
    workspaceRoot,
    realProject
  );

  if (
    !relative ||
    relative.startsWith('..') ||
    path.isAbsolute(relative)
  ) {
    throw new Error(
      'El proyecto está fuera del espacio de trabajo privado.'
    );
  }

  const projectStats = fs.statSync(realProject);

  if (!projectStats.isDirectory()) {
    throw new Error('La ruta indicada no es una carpeta.');
  }

  return realProject;
}

function validateBloodProject(projectDirectory) {
  const manifests = [
    'package.blood',
    'workspace.blood'
  ];

  for (const manifest of manifests) {
    const manifestPath = path.join(
      projectDirectory,
      manifest
    );

    if (!fs.existsSync(manifestPath)) {
      continue;
    }

    const stats = fs.lstatSync(manifestPath);

    if (
      stats.isSymbolicLink() ||
      !stats.isFile()
    ) {
      throw new Error(
        'El manifiesto Blood del proyecto no es válido.'
      );
    }

    return manifest;
  }

  throw new Error(
    'No se encontró package.blood ni workspace.blood en el proyecto.'
  );
}

function buildSandboxArguments(projectDirectory, action) {
  return [
    '--die-with-parent',
    '--new-session',
    '--unshare-all',

    '--ro-bind',
    '/',
    '/',

    '--proc',
    '/proc',

    '--dev',
    '/dev',

    '--tmpfs',
    '/tmp',

    '--dir',
    '/tmp/lira-home',

    '--bind',
    projectDirectory,
    '/workspace',

    '--chdir',
    '/workspace',

    '--setenv',
    'HOME',
    '/tmp/lira-home',

    '--setenv',
    'TMPDIR',
    '/tmp',

    '--setenv',
    'XDG_CACHE_HOME',
    '/tmp/lira-home/.cache',

    '--setenv',
    'PATH',
    process.env.PATH || '/usr/local/bin:/usr/bin:/bin',

    '--',

    'blood',
    action
  ];
}

function normalizeOutput(value) {
  if (typeof value !== 'string') {
    return '';
  }

  return value.slice(0, MAX_OUTPUT_BYTES);
}

async function runBloodCommand(options = {}) {
  if (
    !options ||
    typeof options !== 'object' ||
    Array.isArray(options)
  ) {
    throw new Error('Las opciones de Blood no son válidas.');
  }

  const allowedKeys = [
    'action',
    'projectPath',
    'userId'
  ];

  for (const key of Object.keys(options)) {
    if (!allowedKeys.includes(key)) {
      throw new Error(
        `La opción ${key} no está permitida.`
      );
    }
  }

  const userId = validateUserId(options.userId);
  const action = validateAction(options.action);
  const projectPath = validateProjectPath(
    options.projectPath
  );

  const projectDirectory = resolveProjectDirectory(
    userId,
    projectPath
  );

  const manifest = validateBloodProject(
    projectDirectory
  );

  const args = buildSandboxArguments(
    projectDirectory,
    action
  );

  const startedAt = Date.now();

  try {
    const result = await execFileAsync(
      SANDBOX_COMMAND,
      args,
      {
        cwd: projectDirectory,
        timeout: TIMEOUT_MS,
        maxBuffer: MAX_OUTPUT_BYTES,
        encoding: 'utf8',
        windowsHide: true,
        shell: false,
        killSignal: 'SIGKILL',
        env: {
          PATH: process.env.PATH || '/usr/local/bin:/usr/bin:/bin',
          LANG: process.env.LANG || 'C.UTF-8',
          LC_ALL: process.env.LC_ALL || 'C.UTF-8',
          TZ: process.env.TZ || 'UTC'
        }
      }
    );

    return {
      success: true,
      action,
      projectPath,
      manifest,
      exitCode: 0,
      durationMs: Date.now() - startedAt,
      stdout: normalizeOutput(result.stdout),
      stderr: normalizeOutput(result.stderr)
    };
  } catch (error) {
    const durationMs = Date.now() - startedAt;

    if (error.code === 'ENOENT') {
      throw new Error(
        'Bubblewrap (bwrap) no está instalado o no está disponible. Blood no se ejecutó.'
      );
    }

    if (error.code === 'EPERM') {
      throw new Error(
        'El sistema no permite iniciar el sandbox. Blood no se ejecutó.'
      );
    }

    if (
      error.killed ||
      error.signal === 'SIGKILL' ||
      error.code === 'ETIMEDOUT'
    ) {
      return {
        success: false,
        action,
        projectPath,
        manifest,
        exitCode: null,
        timedOut: true,
        durationMs,
        stdout: normalizeOutput(error.stdout),
        stderr: normalizeOutput(error.stderr),
        error: 'Blood superó el límite de ejecución de 120 segundos.'
      };
    }

    // El código 127 indica que el ejecutable Blood no pudo
    // encontrarse o iniciarse dentro del sandbox.
    if (error.code === 127) {
      throw new Error(
        'Blood terminó con un error durante la comprobación: el ejecutable no está disponible dentro del sandbox.'
      );
    }

    return {
      success: false,
      action,
      projectPath,
      manifest,
      exitCode: Number.isInteger(error.code)
        ? error.code
        : 1,
      durationMs,
      stdout: normalizeOutput(error.stdout),
      stderr: normalizeOutput(error.stderr),
      error: 'Blood terminó con un error durante la comprobación.'
    };
  }
}

module.exports = {
  runBloodCommand
};
