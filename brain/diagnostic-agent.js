'use strict';

const crypto = require('node:crypto');

const MAX_USER_ID_LENGTH = 128;
const MAX_ERROR_LENGTH = 20000;
const MAX_SOURCE_LENGTH = 20000;
const MAX_PATCHED_CODE_LENGTH = 24000;
const MAX_TEST_CODE_LENGTH = 12000;

function validateUserId(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.length > MAX_USER_ID_LENGTH
  ) {
    throw new Error('Se necesita un usuario autenticado.');
  }

  return userId.trim();
}

function validateText(value, field, maxLength = 1024) {
  if (
    typeof value !== 'string' ||
    !value.trim() ||
    value.length > maxLength
  ) {
    throw new Error(`El campo ${field} no es válido.`);
  }

  return value.trim();
}

function validateFilePath(filePath) {
  const value = validateText(filePath, 'filePath', 1024);

  if (
    value.startsWith('/') ||
    value.includes('\\') ||
    /[\u0000-\u001f\u007f]/.test(value) ||
    value.split('/').some(part =>
      !part || part === '.' || part === '..'
    )
  ) {
    throw new Error('La ruta del archivo no es válida.');
  }

  return value;
}

function validateContext(context = {}) {
  if (
    !context ||
    typeof context !== 'object' ||
    Array.isArray(context)
  ) {
    throw new Error('El contexto del diagnóstico no es válido.');
  }

  return context;
}

function getSourceContent(result) {
  if (typeof result === 'string') {
    return result;
  }

  if (
    result &&
    typeof result === 'object' &&
    typeof result.content === 'string'
  ) {
    return result.content;
  }

  throw new Error('No se pudo obtener el código fuente del archivo.');
}

function getSourceSha(result, sourceCode) {
  if (
    result &&
    typeof result === 'object' &&
    typeof result.sha === 'string' &&
    result.sha.trim()
  ) {
    return result.sha.trim();
  }

  return crypto
    .createHash('sha256')
    .update(sourceCode, 'utf8')
    .digest('hex');
}

function createDiagnosticAgent({
  analyzer,
  verifier,
  workspaceReader,
  workspaceWriter,
  repositoryReader,
  repositoryWriter
} = {}) {
  const dependencies = [
    [analyzer, 'analyze', 'analyzer'],
    [verifier, 'verify', 'verifier'],
    [workspaceReader, 'readTextFile', 'workspaceReader'],
    [workspaceWriter, 'writeTextFile', 'workspaceWriter'],
    [repositoryReader, 'readGitHubFile', 'repositoryReader'],
    [repositoryWriter, 'updateGitHubFile', 'repositoryWriter']
  ];

  for (const [dependency, method, name] of dependencies) {
    if (
      !dependency ||
      typeof dependency[method] !== 'function'
    ) {
      throw new Error(
        `${name} debe implementar ${method}().`
      );
    }
  }

  async function readWorkspaceSource({
    userId,
    filePath
  } = {}) {
    const authenticatedUserId = validateUserId(userId);
    const safePath = validateFilePath(filePath);

    const result = await workspaceReader.readTextFile(
      safePath,
      authenticatedUserId
    );

    const sourceCode = getSourceContent(result);

    if (
      !sourceCode.trim() ||
      sourceCode.length > MAX_SOURCE_LENGTH
    ) {
      throw new Error(
        'El código fuente está vacío o supera el límite permitido.'
      );
    }

    return {
      sourceCode,
      sourceSha: getSourceSha(result, sourceCode)
    };
  }

  async function readRepositorySource({
    userId,
    owner,
    repo,
    filePath,
    branch
  } = {}) {
    const authenticatedUserId = validateUserId(userId);
    const safeOwner = validateText(owner, 'owner', 100);
    const safeRepo = validateText(repo, 'repo', 100);
    const safePath = validateFilePath(filePath);
    const safeBranch = branch === undefined ||
      branch === null ||
      branch === ''
      ? undefined
      : validateText(branch, 'branch', 255);

    const result = await repositoryReader.readGitHubFile(
      safeOwner,
      safeRepo,
      safePath,
      safeBranch,
      authenticatedUserId
    );

    const sourceCode = getSourceContent(result);

    if (
      !sourceCode.trim() ||
      sourceCode.length > MAX_SOURCE_LENGTH
    ) {
      throw new Error(
        'El código fuente está vacío o supera el límite permitido.'
      );
    }

    return {
      sourceCode,
      sourceSha: getSourceSha(result, sourceCode)
    };
  }

  async function diagnoseSource({
    userId,
    error,
    context,
    sourceCode,
    sourceSha,
    target
  } = {}) {
    const authenticatedUserId = validateUserId(userId);
    const safeError = validateText(
      error,
      'error',
      MAX_ERROR_LENGTH
    );

    const safeContext = validateContext(context);

    if (
      typeof sourceCode !== 'string' ||
      !sourceCode.trim() ||
      sourceCode.length > MAX_SOURCE_LENGTH
    ) {
      throw new Error('El código fuente no es válido.');
    }

    const analysis = await analyzer.analyze({
      error: safeError,
      context: {
        ...safeContext,
        sourceCode
      }
    });

    if (
      !analysis ||
      typeof analysis.explanation !== 'string' ||
      !analysis.explanation.trim() ||
      typeof analysis.solution !== 'string' ||
      !analysis.solution.trim() ||
      !analysis.testPlan ||
      typeof analysis.testPlan.ready !== 'boolean'
    ) {
      throw new Error(
        'El analizador no devolvió un diagnóstico válido.'
      );
    }

    if (!analysis.testPlan.ready) {
      return {
        success: false,
        verified: false,
        repairReady: false,
        userId: authenticatedUserId,
        target,
        sourceSha,
        explanation: analysis.explanation.trim(),
        solution: analysis.solution.trim(),
        reason: 'Se necesita más código o contexto para preparar una reparación segura.'
      };
    }

    const patchedCode = analysis.testPlan.patchedCode;
    const testCode = analysis.testPlan.testCode;

    if (
      typeof patchedCode !== 'string' ||
      !patchedCode.trim() ||
      patchedCode.length > MAX_PATCHED_CODE_LENGTH ||
      typeof testCode !== 'string' ||
      !testCode.trim() ||
      testCode.length > MAX_TEST_CODE_LENGTH
    ) {
      throw new Error(
        'El plan de reparación supera los límites permitidos.'
      );
    }

    const verification = await verifier.verify({
      error: safeError,
      solution: analysis.solution.trim(),
      testPlan: {
        patchedCode: patchedCode.trim(),
        testCode: testCode.trim()
      },
      context: {
        ...safeContext,
        sourceCode
      }
    });

    if (
      !verification ||
      verification.verified !== true
    ) {
      return {
        success: false,
        verified: false,
        repairReady: false,
        userId: authenticatedUserId,
        target,
        sourceSha,
        explanation: analysis.explanation.trim(),
        solution: analysis.solution.trim(),
        reason: verification?.reason ||
          'La corrección no superó la verificación diferencial.'
      };
    }

    return {
      success: true,
      verified: true,
      repairReady: true,
      userId: authenticatedUserId,
      target,
      sourceSha,
      explanation: analysis.explanation.trim(),
      solution: analysis.solution.trim(),
      patchedCode: patchedCode.trim(),
      verification
    };
  }

  async function diagnoseWorkspace({
    userId,
    filePath,
    error,
    context = {},
    projectPath
  } = {}) {
    const authenticatedUserId = validateUserId(userId);
    const safePath = validateFilePath(filePath);

    const source = await readWorkspaceSource({
      userId: authenticatedUserId,
      filePath: safePath
    });

    return diagnoseSource({
      userId: authenticatedUserId,
      error,
      context: {
        ...validateContext(context),
        environment: 'workspace',
        filePath: safePath,
        ...(projectPath ? { projectPath } : {})
      },
      sourceCode: source.sourceCode,
      sourceSha: source.sourceSha,
      target: {
        type: 'workspace',
        filePath: safePath,
        projectPath: projectPath || null
      }
    });
  }

  async function diagnoseRepository({
    userId,
    owner,
    repo,
    filePath,
    branch,
    error,
    context = {}
  } = {}) {
    const authenticatedUserId = validateUserId(userId);
    const safeOwner = validateText(owner, 'owner', 100);
    const safeRepo = validateText(repo, 'repo', 100);
    const safePath = validateFilePath(filePath);

    const source = await readRepositorySource({
      userId: authenticatedUserId,
      owner: safeOwner,
      repo: safeRepo,
      filePath: safePath,
      branch
    });

    return diagnoseSource({
      userId: authenticatedUserId,
      error,
      context: {
        ...validateContext(context),
        environment: 'github',
        owner: safeOwner,
        repo: safeRepo,
        filePath: safePath,
        branch: branch || null
      },
      sourceCode: source.sourceCode,
      sourceSha: source.sourceSha,
      target: {
        type: 'github',
        owner: safeOwner,
        repo: safeRepo,
        filePath: safePath,
        branch: branch || null
      }
    });
  }

  async function applyWorkspaceRepair({
    diagnosis,
    userId,
    authorized = false
  } = {}) {
    const authenticatedUserId = validateUserId(userId);

    if (authorized !== true) {
      throw new Error(
        'La reparación requiere autorización explícita.'
      );
    }

    if (
      !diagnosis ||
      diagnosis.verified !== true ||
      diagnosis.repairReady !== true ||
      diagnosis.userId !== authenticatedUserId ||
      !diagnosis.target ||
      diagnosis.target.type !== 'workspace' ||
      typeof diagnosis.patchedCode !== 'string' ||
      !diagnosis.patchedCode.trim()
    ) {
      throw new Error(
        'No existe una reparación verificada y autorizada para este usuario.'
      );
    }

    const filePath = validateFilePath(
      diagnosis.target.filePath
    );

    const current = await readWorkspaceSource({
      userId: authenticatedUserId,
      filePath
    });

    if (current.sourceSha !== diagnosis.sourceSha) {
      throw new Error(
        'El archivo cambió después del diagnóstico. Debe analizarse nuevamente.'
      );
    }

    const result = await workspaceWriter.writeTextFile(
      filePath,
      diagnosis.patchedCode,
      authenticatedUserId,
      { overwrite: true }
    );

    return {
      success: true,
      applied: true,
      verified: true,
      target: {
        type: 'workspace',
        filePath
      },
      writeResult: result,
      verification: diagnosis.verification,
      message: 'La corrección verificada fue aplicada al espacio de trabajo.'
    };
  }

  async function applyRepositoryRepair({
    diagnosis,
    userId,
    authorized = false,
    branch,
    message
  } = {}) {
    const authenticatedUserId = validateUserId(userId);

    if (authorized !== true) {
      throw new Error(
        'La reparación requiere autorización explícita.'
      );
    }

    if (
      !diagnosis ||
      diagnosis.verified !== true ||
      diagnosis.repairReady !== true ||
      diagnosis.userId !== authenticatedUserId ||
      !diagnosis.target ||
      diagnosis.target.type !== 'github' ||
      typeof diagnosis.patchedCode !== 'string' ||
      !diagnosis.patchedCode.trim()
    ) {
      throw new Error(
        'No existe una reparación verificada y autorizada para este usuario.'
      );
    }

    const owner = validateText(
      diagnosis.target.owner,
      'owner',
      100
    );

    const repo = validateText(
      diagnosis.target.repo,
      'repo',
      100
    );

    const filePath = validateFilePath(
      diagnosis.target.filePath
    );

    const safeBranch = validateText(
      branch || diagnosis.target.branch,
      'branch',
      255
    );

    const current = await readRepositorySource({
      userId: authenticatedUserId,
      owner,
      repo,
      filePath,
      branch: safeBranch
    });

    if (current.sourceSha !== diagnosis.sourceSha) {
      throw new Error(
        'El archivo remoto cambió después del diagnóstico. Debe analizarse nuevamente.'
      );
    }

    const commitMessage = validateText(
      message || `fix: reparación verificada de ${filePath}`,
      'message',
      500
    );

    const result = await repositoryWriter.updateGitHubFile({
      owner,
      repo,
      path: filePath,
      content: diagnosis.patchedCode,
      message: commitMessage,
      branch: safeBranch,
      userId: authenticatedUserId
    });

    if (!result || result.success !== true) {
      throw new Error(
        'GitHub no confirmó la aplicación de la reparación.'
      );
    }

    return {
      success: true,
      applied: true,
      verified: true,
      target: {
        type: 'github',
        owner,
        repo,
        filePath,
        branch: safeBranch
      },
      writeResult: result,
      verification: diagnosis.verification,
      message: 'La corrección verificada fue aplicada a la rama de trabajo.'
    };
  }

  return {
    diagnoseWorkspace,
    diagnoseRepository,
    applyWorkspaceRepair,
    applyRepositoryRepair
  };
}

module.exports = {
  createDiagnosticAgent
};
