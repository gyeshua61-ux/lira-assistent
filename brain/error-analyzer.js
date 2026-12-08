'use strict';

const MAX_ERROR_LENGTH = 20000;
const MAX_SOLUTION_LENGTH = 30000;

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
      throw new Error(
        `${name} must implement ${method}().`
      );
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
      !analysis.explanation.trim()
    ) {
      throw new Error('The analyzer returned an invalid result.');
    }

    if (
      typeof analysis.solution !== 'string' ||
      !analysis.solution.trim() ||
      analysis.solution.length > MAX_SOLUTION_LENGTH
    ) {
      throw new Error('The analyzer returned an invalid solution.');
    }

    const verification = await verifier.verify({
      error: error.trim(),
      solution: analysis.solution,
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
        reason: 'The proposed solution was not verified.'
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
      solution: analysis.solution.trim()
    };
  }

  return {
    analyzeError
  };
}

module.exports = {
  createErrorAnalyzer
};
