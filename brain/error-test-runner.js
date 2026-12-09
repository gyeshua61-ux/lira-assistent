'use strict';

const { getQuickJS } = require('quickjs-emscripten');
const { randomUUID } = require('node:crypto');

const MAX_ERROR_LENGTH = 20000;
const MAX_SOLUTION_LENGTH = 30000;
const MAX_SOURCE_LENGTH = 20000;
const MAX_PATCHED_CODE_LENGTH = 24000;
const MAX_TEST_CODE_LENGTH = 12000;
const MAX_TESTS = 500;
const MAX_EXECUTION_MS = 1000;
const MEMORY_LIMIT_BYTES = 8 * 1024 * 1024;
const STACK_LIMIT_BYTES = 512 * 1024;

function createErrorTestRunner() {
  async function run(input = {}) {
    const {
      error,
      solution,
      patchedCode,
      testCode,
      context = {}
    } = input;

    if (
      typeof error !== 'string' ||
      !error.trim() ||
      error.length > MAX_ERROR_LENGTH ||
      typeof solution !== 'string' ||
      !solution.trim() ||
      solution.length > MAX_SOLUTION_LENGTH
    ) {
      return failed('Invalid test input.');
    }

    if (
      !context ||
      typeof context !== 'object' ||
      Array.isArray(context) ||
      typeof context.sourceCode !== 'string' ||
      !context.sourceCode.trim() ||
      context.sourceCode.length > MAX_SOURCE_LENGTH
    ) {
      return failed('Original source code is required.');
    }

    if (
      typeof patchedCode !== 'string' ||
      !patchedCode.trim() ||
      patchedCode.length > MAX_PATCHED_CODE_LENGTH ||
      typeof testCode !== 'string' ||
      !testCode.trim() ||
      testCode.length > MAX_TEST_CODE_LENGTH
    ) {
      return failed('Invalid corrected source or test code.');
    }

    if (
      patchedCode.trim() === context.sourceCode.trim()
    ) {
      return failed('The proposed source contains no detectable change.');
    }

    try {
      const QuickJS = await getQuickJS();

      const originalResult = QuickJS.evalCode(
        createExecutionScript(context.sourceCode, testCode),
        {
          shouldInterrupt: () =>
            Date.now() >= Date.now() + MAX_EXECUTION_MS,
          memoryLimitBytes: MEMORY_LIMIT_BYTES,
          maxStackSizeBytes: STACK_LIMIT_BYTES
        }
      );

      if (
        !originalResult ||
        originalResult.executionError === true ||
        originalResult.assertionFailed !== true
      ) {
        return failed(
          'The tests did not demonstrate a failure in the original code.'
        );
      }

      const patchedResult = QuickJS.evalCode(
        createExecutionScript(patchedCode, testCode),
        {
          shouldInterrupt: () =>
            Date.now() >= Date.now() + MAX_EXECUTION_MS,
          memoryLimitBytes: MEMORY_LIMIT_BYTES,
          maxStackSizeBytes: STACK_LIMIT_BYTES
        }
      );

      if (
        !patchedResult ||
        patchedResult.executionError === true ||
        patchedResult.assertionFailed === true ||
        !Number.isInteger(patchedResult.passed) ||
        patchedResult.passed < 1 ||
        patchedResult.passed > MAX_TESTS
      ) {
        return failed(
          'The corrected code did not pass all differential tests.'
        );
      }

      return {
        isolated: true,
        success: true,
        runId: randomUUID(),
        verificationLevel: 'differential-isolated-tests',
        originalCodeFailed: true,
        correctedCodePassed: true,
        tests: Array.from(
          { length: patchedResult.passed },
          () => ({ status: 'passed' })
        )
      };
    } catch {
      return failed(
        'The isolated differential execution failed.'
      );
    }
  }

  return { run };
}

function createExecutionScript(sourceCode, testCode) {
  return `
(function () {
  "use strict";

  const sourceText = ${JSON.stringify(sourceCode)};
  const testText = ${JSON.stringify(testCode)};

  const module = { exports: {} };
  const exports = module.exports;

  try {
    const loadSource = new Function(
      "module",
      "exports",
      sourceText
    );

    loadSource(module, exports);
  } catch {
    return {
      executionError: true,
      assertionFailed: false,
      passed: 0
    };
  }

  const __liraExports = module.exports;
  let passed = 0;

  const assert = function (condition, message) {
    if (!condition) {
      const error = new Error(
        typeof message === "string"
          ? message
          : "A test assertion failed."
      );

      error.__liraAssertionFailure = true;
      throw error;
    }

    passed += 1;

    if (passed > ${MAX_TESTS}) {
      throw new Error("Test limit exceeded.");
    }
  };

  try {
    const executeTests = new Function(
      "__liraExports",
      "assert",
      testText
    );

    executeTests(__liraExports, assert);

    return {
      executionError: false,
      assertionFailed: false,
      passed: passed
    };
  } catch (error) {
    if (
      error &&
      error.__liraAssertionFailure === true
    ) {
      return {
        executionError: false,
        assertionFailed: true,
        passed: passed
      };
    }

    return {
      executionError: true,
      assertionFailed: false,
      passed: passed
    };
  }
})()
`;
}

function failed(reason) {
  return {
    isolated: false,
    success: false,
    runId: null,
    tests: [],
    reason
  };
}

module.exports = {
  createErrorTestRunner
};
