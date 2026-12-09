'use strict';

const MAX_ERROR_LENGTH = 20000;
const MAX_SOLUTION_LENGTH = 30000;
const MAX_CONTEXT_LENGTH = 10000;
const MAX_RUN_ID_LENGTH = 200;
const MAX_TESTS = 500;

/**
 * Crea un ejecutor de pruebas para el módulo de análisis
 * de errores de LIRA.
 *
 * El adaptador externo debe proporcionar un entorno
 * de ejecución realmente aislado.
 *
 * Este componente nunca ejecuta código directamente
 * dentro del proceso principal de LIRA.
 */
function createErrorTestRunner({
  isolatedExecutor
} = {}) {
  function validateInput({
    error,
    solution,
    context = {}
  } = {}) {
    if (
      typeof error !== 'string' ||
      !error.trim() ||
      error.length > MAX_ERROR_LENGTH
    ) {
      throw new Error('Invalid error input.');
    }

    if (
      typeof solution !== 'string' ||
      !solution.trim() ||
      solution.length > MAX_SOLUTION_LENGTH
    ) {
      throw new Error('Invalid solution input.');
    }

    if (
      !context ||
      typeof context !== 'object' ||
      Array.isArray(context)
    ) {
      throw new Error('Invalid test context.');
    }

    let serializedContext;

    try {
      serializedContext = JSON.stringify(context);
    } catch {
      throw new Error('Test context cannot be serialized.');
    }

    if (
      typeof serializedContext !== 'string' ||
      serializedContext.length > MAX_CONTEXT_LENGTH
    ) {
      throw new Error('Test context exceeds the allowed size.');
    }

    return {
      error: error.trim(),
      solution: solution.trim(),
      context: JSON.parse(serializedContext)
    };
  }

  function validateResult(result) {
    if (
      !result ||
      typeof result !== 'object' ||
      Array.isArray(result)
    ) {
      return null;
    }

    if (
      result.isolated !== true ||
      result.success !== true ||
      typeof result.runId !== 'string' ||
      !result.runId.trim() ||
      result.runId.length > MAX_RUN_ID_LENGTH ||
      !Array.isArray(result.tests) ||
      result.tests.length === 0 ||
      result.tests.length > MAX_TESTS
    ) {
      return null;
    }

    const validTests = result.tests.every(test =>
      test &&
      typeof test === 'object' &&
      test.status === 'passed'
    );

    if (!validTests) {
      return null;
    }

    return {
      isolated: true,
      success: true,
      runId: result.runId.trim(),
      tests: result.tests.map(() => ({
        status: 'passed'
      }))
    };
  }

  async function run(input = {}) {
    const validatedInput = validateInput(input);

    if (
      !isolatedExecutor ||
      typeof isolatedExecutor.run !== 'function'
    ) {
      return {
        isolated: false,
        success: false,
        runId: null,
        tests: [],
        reason: 'No isolated execution environment is configured.'
      };
    }

    let executionResult;

    try {
      executionResult = await isolatedExecutor.run(
        validatedInput
      );
    } catch {
      return {
        isolated: false,
        success: false,
        runId: null,
        tests: [],
        reason: 'Isolated test execution failed.'
      };
    }

    const validatedResult = validateResult(executionResult);

    if (!validatedResult) {
      return {
        isolated: false,
        success: false,
        runId: null,
        tests: [],
        reason: 'Invalid isolated test evidence.'
      };
    }

    return validatedResult;
  }

  return {
    run
  };
}

module.exports = {
  createErrorTestRunner
};
