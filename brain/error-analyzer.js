'use strict';

const MAX_ERROR_LENGTH = 20000;
const MAX_SOLUTION_LENGTH = 30000;
const MAX_PATCHED_CODE_LENGTH = 24000;
const MAX_TEST_CODE_LENGTH = 12000;

function createErrorAnalyzer({
  analyzer,
  verifier,
  errorStore
} = {}) {
  const dependencies = [
    [analyzer, 'analyze', 'analyzer'],
    [verifier, 'verify', 'verifier'],
    [errorStore, 'save', 'errorStore']
  ];

  for (const [dependency, method, name] of dependencies) {
    if (
      !dependency ||
      typeof dependency[method] !== 'function'
    ) {
      throw new Error(`${name} must implement ${method}().`);
    }
  }

  async function analyzeError({
    userId,
    error,
    context = {}
  } = {}) {
    if (
      typeof userId !== 'string' ||
      !userId.trim() ||
      userId.length > 128
    ) {
      throw new Error('A valid userId is required.');
    }

    if (
      typeof error !== 'string' ||
      !error.trim() ||
      error.length > MAX_ERROR_LENGTH
    ) {
      throw new Error('Invalid error content.');
    }

    if (
      !context ||
      typeof context !== 'object' ||
      Array.isArray(context)
    ) {
      throw new Error('Error context must be an object.');
    }

    const analysis = await analyzer.analyze({
      error: error.trim(),
      context
    });

    if (
      !analysis ||
      typeof analysis.explanation !== 'string' ||
      !analysis.explanation.trim() ||
      typeof analysis.solution !== 'string' ||
      !analysis.solution.trim() ||
      analysis.solution.length > MAX_SOLUTION_LENGTH
    ) {
      throw new Error('The analyzer returned an invalid result.');
    }

    const testPlan = analysis.testPlan;

    const validTestPlan = (
      testPlan &&
      typeof testPlan.ready === 'boolean' &&
      typeof testPlan.patchedCode === 'string' &&
      typeof testPlan.testCode === 'string' &&
      testPlan.patchedCode.length <= MAX_PATCHED_CODE_LENGTH &&
      testPlan.testCode.length <= MAX_TEST_CODE_LENGTH &&
      (
        testPlan.ready
          ? Boolean(
              testPlan.patchedCode.trim() &&
              testPlan.testCode.trim()
            )
          : !(
              testPlan.patchedCode.trim() ||
              testPlan.testCode.trim()
            )
      )
    );

    if (!validTestPlan) {
      throw new Error('The analyzer returned an invalid test plan.');
    }

    if (!testPlan.ready) {
      return {
        success: false,
        verified: false,
        explanation: analysis.explanation.trim(),
        solution: analysis.solution.trim(),
        testPlan: {
          ready: false,
          reason: 'No executable correction and test plan could be prepared.'
        },
        reason: 'More source code or context is required.'
      };
    }

    const verification = await verifier.verify({
      error: error.trim(),
      solution: analysis.solution.trim(),
      testPlan: {
        patchedCode: testPlan.patchedCode.trim(),
        testCode: testPlan.testCode.trim()
      },
      context
    });

    if (
      !verification ||
      verification.verified !== true
    ) {
      return {
        success: false,
        verified: false,
        explanation: analysis.explanation.trim(),
        solution: analysis.solution.trim(),
        testPlan: {
          ready: true
        },
        reason: verification?.reason ||
          'The proposed solution was not verified.'
      };
    }

    const saved = await errorStore.save({
      userId: userId.trim(),
      error: error.trim(),
      explanation: analysis.explanation.trim(),
      solution: analysis.solution.trim(),
      verification,
      context,
      analyzedAt: new Date().toISOString()
    });

    if (!saved) {
      throw new Error('Verified error could not be saved.');
    }

    return {
      success: true,
      verified: true,
      errorId: saved.id || null,
      explanation: analysis.explanation.trim(),
      solution: analysis.solution.trim(),
      verification
    };
  }

  return {
    analyzeError
  };
}

module.exports = {
  createErrorAnalyzer
};
