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

    const script = `
(function () {
  "use strict";

  const module = { exports: {} };
  const exports = module.exports;

  (function (module, exports) {
    "use strict";
    ${patchedCode}
  })(module, exports);

  const __liraExports = module.exports;
  let passed = 0;

  const assert = function (condition, message) {
    if (!condition) {
      throw new Error(
        typeof message === "string"
          ? message
          : "A test assertion failed."
      );
    }

    passed += 1;

    if (passed > ${MAX_TESTS}) {
      throw new Error("Test limit exceeded.");
    }
  };

  ${testCode}

  return { passed: passed };
})()
`;

    try {
      const QuickJS = await getQuickJS();
      const deadline = Date.now() + MAX_EXECUTION_MS;

      const result = QuickJS.evalCode(script, {
        shouldInterrupt: () => Date.now() >= deadline,
        memoryLimitBytes: MEMORY_LIMIT_BYTES,
        maxStackSizeBytes: STACK_LIMIT_BYTES
      });

      if (
        !result ||
        typeof result !== 'object' ||
        !Number.isInteger(result.passed) ||
        result.passed < 1 ||
        result.passed > MAX_TESTS
      ) {
        return failed('The test script produced no valid evidence.');
      }

      return {
        isolated: true,
        success: true,
        runId: randomUUID(),
        tests: Array.from(
          { length: result.passed },
          () => ({ status: 'passed' })
        )
      };
    } catch {
      return failed(
        'The corrected code or its tests failed in QuickJS.'
      );
    }
  }

  return { run };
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
