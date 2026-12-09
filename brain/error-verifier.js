'use strict';

const MAX_TESTS = 500;
const MAX_RUN_ID = 200;
const MAX_TEST_CODE_LENGTH = 12000;
const MAX_PATCHED_CODE_LENGTH = 24000;

function createErrorVerifier({ testRunner } = {}) {
  if (
    !testRunner ||
    typeof testRunner.run !== 'function'
  ) {
    throw new Error('testRunner must implement run().');
  }

  async function verify({
    error,
    solution,
    testPlan,
    context = {}
  } = {}) {
    if (
      typeof error !== 'string' ||
      !error.trim() ||
      typeof solution !== 'string' ||
      !solution.trim()
    ) {
      return {
        verified: false,
        reason: 'Invalid verification input.'
      };
    }

    if (
      !testPlan ||
      typeof testPlan.patchedCode !== 'string' ||
      !testPlan.patchedCode.trim() ||
      testPlan.patchedCode.length > MAX_PATCHED_CODE_LENGTH ||
      typeof testPlan.testCode !== 'string' ||
      !testPlan.testCode.trim() ||
      testPlan.testCode.length > MAX_TEST_CODE_LENGTH
    ) {
      return {
        verified: false,
        reason: 'A valid corrected source and test plan are required.'
      };
    }

    if (
      !context ||
      typeof context !== 'object' ||
      Array.isArray(context)
    ) {
      return {
        verified: false,
        reason: 'Invalid verification context.'
      };
    }

    let result;

    try {
      result = await testRunner.run({
        error: error.trim(),
        solution: solution.trim(),
        patchedCode: testPlan.patchedCode.trim(),
        testCode: testPlan.testCode.trim(),
        context
      });
    } catch {
      return {
        verified: false,
        reason: 'The isolated test execution failed.'
      };
    }

    if (
      !result ||
      result.isolated !== true ||
      result.success !== true ||
      result.verificationLevel !== 'differential-isolated-tests' ||
      result.originalCodeFailed !== true ||
      result.correctedCodePassed !== true ||
      typeof result.runId !== 'string' ||
      !result.runId.trim() ||
      result.runId.length > MAX_RUN_ID ||
      !Array.isArray(result.tests) ||
      result.tests.length === 0 ||
      result.tests.length > MAX_TESTS
    ) {
      return {
        verified: false,
        reason: 'Missing valid differential test evidence.'
      };
    }

    const allTestsPassed = result.tests.every(test =>
      test &&
      test.status === 'passed'
    );

    if (!allTestsPassed) {
      return {
        verified: false,
        reason: 'One or more corrected-code tests failed.'
      };
    }

    return {
      verified: true,
      level: 'differential-isolated-tests',
      originalCodeFailed: true,
      correctedCodePassed: true,
      runId: result.runId,
      testsPassed: result.tests.length,
      testsFailed: 0,
      verifiedAt: new Date().toISOString()
    };
  }

  return {
    verify
  };
}

module.exports = {
  createErrorVerifier
};

