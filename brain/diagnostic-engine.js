
'use strict';

const MAX_ERROR_LENGTH = 20000;
const MAX_SOURCE_LENGTH = 20000;
const MAX_CONTEXT_LENGTH = 10000;
const MAX_PATCHED_CODE_LENGTH = 24000;
const MAX_TEST_CODE_LENGTH = 12000;

function validateObject(value, field) {
  if (
    !value ||
    typeof value !== 'object' ||
    Array.isArray(value)
  ) {
    throw new Error(`${field} debe ser un objeto.`);
  }

  return value;
}

function validateText(value, field, maxLength) {
  if (
    typeof value !== 'string' ||
    !value.trim() ||
    value.length > maxLength
  ) {
    throw new Error(`${field} no es válido.`);
  }

  return value.trim();
}

function validateAnalysis(result) {
  if (
    !result ||
    typeof result !== 'object' ||
    typeof result.explanation !== 'string' ||
    !result.explanation.trim() ||
    typeof result.solution !== 'string' ||
    !result.solution.trim() ||
    !result.testPlan ||
    typeof result.testPlan.ready !== 'boolean'
  ) {
    throw new Error(
      'El motor de diagnóstico devolvió un resultado inválido.'
    );
  }

  const plan = result.testPlan;

  if (
    typeof plan.patchedCode !== 'string' ||
    typeof plan.testCode !== 'string' ||
    plan.patchedCode.length > MAX_PATCHED_CODE_LENGTH ||
    plan.testCode.length > MAX_TEST_CODE_LENGTH
  ) {
    throw new Error(
      'El plan de reparación supera los límites permitidos.'
    );
  }

  if (
    plan.ready &&
    (!plan.patchedCode.trim() || !plan.testCode.trim())
  ) {
    throw new Error(
      'El plan ejecutable necesita código corregido y pruebas.'
    );
  }

  if (
    !plan.ready &&
    (plan.patchedCode.trim() || plan.testCode.trim())
  ) {
    throw new Error(
      'Un plan no preparado no puede incluir código ejecutable.'
    );
  }

  return {
    explanation: result.explanation.trim(),
    solution: result.solution.trim(),
    testPlan: {
      ready: plan.ready,
      patchedCode: plan.patchedCode.trim(),
      testCode: plan.testCode.trim()
    }
  };
}

function createDiagnosticEngine({
  rules,
  fallbackAnalyzer
} = {}) {
  if (
    !rules ||
    typeof rules.findMatch !== 'function'
  ) {
    throw new Error(
      'rules debe implementar findMatch().'
    );
  }

  if (
    !fallbackAnalyzer ||
    typeof fallbackAnalyzer.analyze !== 'function'
  ) {
    throw new Error(
      'fallbackAnalyzer debe implementar analyze().'
    );
  }

  async function analyze({
    error,
    context = {}
  } = {}) {
    const safeError = validateText(
      error,
      'error',
      MAX_ERROR_LENGTH
    );

    validateObject(context, 'context');

    const sourceCode = context.sourceCode;

    if (
      typeof sourceCode !== 'string' ||
      !sourceCode.trim() ||
      sourceCode.length > MAX_SOURCE_LENGTH
    ) {
      throw new Error(
        'Se necesita código fuente válido para diagnosticar.'
      );
    }

    let serializedContext;

    try {
      serializedContext = JSON.stringify(context);
    } catch {
      throw new Error(
        'El contexto no se puede procesar.'
      );
    }

    if (
      typeof serializedContext !== 'string' ||
      serializedContext.length > MAX_CONTEXT_LENGTH
    ) {
      throw new Error(
        'El contexto supera el tamaño permitido.'
      );
    }

    const ruleResult = await rules.findMatch({
      error: safeError,
      context: {
        ...context,
        sourceCode
      }
    });

    if (
      ruleResult !== null &&
      ruleResult !== undefined
    ) {
      const localAnalysis = validateAnalysis(ruleResult);

      return {
        ...localAnalysis,
        diagnosticSource: 'local-rule',
        ruleId: typeof ruleResult.ruleId === 'string'
          ? ruleResult.ruleId
          : null,
        usedExternalAnalyzer: false
      };
    }

    const externalAnalysis = await fallbackAnalyzer.analyze({
      error: safeError,
      context: {
        ...context,
        sourceCode
      }
    });

    const normalized = validateAnalysis(externalAnalysis);

    return {
      ...normalized,
      diagnosticSource: 'fallback-analyzer',
      ruleId: null,
      usedExternalAnalyzer: true
    };
  }

  return {
    analyze
  };
}

module.exports = {
  createDiagnosticEngine
};
