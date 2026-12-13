'use strict';

const {
  createModerationEngine,
  toQuarantineResult,
  ENGINE_NAME,
  ENGINE_VERSION
} = require('./moderation');

const {
  inspectMediaFile
} = require('../inspector/inspector');

const {
  STATES
} = require('../quarantine/quarantine');

class StickerPipelineError extends Error {
  constructor(code, message) {
    super(message);
    this.name = 'StickerPipelineError';
    this.code = code;
  }
}

function isObject(value) {
  return Boolean(value) &&
    typeof value === 'object' &&
    !Array.isArray(value);
}

function validateDependencies(options) {
  const quarantine = options.quarantine;
  const engine = options.moderationEngine;

  if (!isObject(quarantine)) {
    throw new StickerPipelineError(
      'QUARANTINE_REQUIRED',
      'Se requiere una instancia válida de cuarentena.'
    );
  }

  for (const method of [
    'runInspection',
    'beginModeration',
    'recordModeration'
  ]) {
    if (typeof quarantine[method] !== 'function') {
      throw new StickerPipelineError(
        'QUARANTINE_METHOD_MISSING',
        `La cuarentena no implementa ${method}().`
      );
    }
  }

  if (!isObject(engine) || typeof engine.moderate !== 'function') {
    throw new StickerPipelineError(
      'MODERATION_ENGINE_REQUIRED',
      'Se requiere un motor de moderación válido.'
    );
  }

  if (
    typeof options.inspectorOutputRoot !== 'string' ||
    !require('node:path').isAbsolute(options.inspectorOutputRoot)
  ) {
    throw new StickerPipelineError(
      'INSPECTOR_OUTPUT_REQUIRED',
      'Se requiere una ruta absoluta para los artefactos de inspección.'
    );
  }
}

function createStickerModerationPipeline(options = {}) {
  validateDependencies(options);

  const quarantine = options.quarantine;
  const moderationEngine = options.moderationEngine;
  const inspector = options.inspector || inspectMediaFile;
  const inspectorOutputRoot = options.inspectorOutputRoot;
  const inspectorOptions = isObject(options.inspectorOptions)
    ? options.inspectorOptions
    : {};

  const convertResult = options.toQuarantineResult ||
    toQuarantineResult;

  if (typeof inspector !== 'function') {
    throw new StickerPipelineError(
      'INSPECTOR_REQUIRED',
      'El inspector multimedia no está disponible.'
    );
  }

  if (typeof convertResult !== 'function') {
    throw new StickerPipelineError(
      'RESULT_CONVERTER_REQUIRED',
      'No está disponible el conversor de resultados.'
    );
  }

  async function process(jobId) {
    if (
      typeof jobId !== 'string' ||
      !jobId.trim() ||
      jobId.length > 128
    ) {
      throw new StickerPipelineError(
        'INVALID_JOB_ID',
        'El identificador del trabajo no es válido.'
      );
    }

    let inspectionReport = null;

    const inspectionRecord = await quarantine.runInspection(
      jobId,
      {
        inspectorOutputRoot,
        inspectorOptions,

        inspect: async (filePath, runtimeOptions) => {
          const report = await inspector(filePath, {
            ...inspectorOptions,
            ...runtimeOptions
          });

          inspectionReport = report;
          return report;
        }
      }
    );

    if (!isObject(inspectionRecord)) {
      throw new StickerPipelineError(
        'INSPECTION_RECORD_INVALID',
        'La cuarentena no devolvió un registro válido.'
      );
    }

    if (inspectionRecord.state !== STATES.INSPECTED) {
      return Object.freeze({
        jobId,
        state: inspectionRecord.state || STATES.FAILED,
        stage: 'inspection',
        record: inspectionRecord
      });
    }

    const moderationRecord = await quarantine.beginModeration(jobId);

    if (!isObject(moderationRecord)) {
      throw new StickerPipelineError(
        'MODERATION_RECORD_INVALID',
        'La cuarentena no devolvió el estado de moderación.'
      );
    }

    if (moderationRecord.state !== STATES.MODERATING) {
      return Object.freeze({
        jobId,
        state: moderationRecord.state || STATES.FAILED,
        stage: 'begin_moderation',
        record: moderationRecord
      });
    }

    let moderationResult;

    if (
      !isObject(inspectionReport) ||
      inspectionReport.state !== 'valid' ||
      inspectionReport.sha256 !== moderationRecord.sha256
    ) {
      moderationResult = {
        sha256: moderationRecord.sha256,
        complete: false,
        decision: 'review_required',
        engine: ENGINE_NAME,
        engineVersion: ENGINE_VERSION,
        checks: {
          visual: 'review',
          audio: 'review',
          context: 'review'
        },
        categories: ['INSPECTION_REPORT_UNAVAILABLE']
      };
    } else {
      try {
        moderationResult = await moderationEngine.moderate(
          inspectionReport
        );
      } catch (error) {
        moderationResult = {
          sha256: moderationRecord.sha256,
          complete: false,
          decision: 'review_required',
          engine: ENGINE_NAME,
          engineVersion: ENGINE_VERSION,
          checks: {
            visual: 'review',
            audio: 'review',
            context: 'review'
          },
          categories: [
            String(error?.code || 'MODERATION_EXCEPTION').slice(0, 100)
          ]
        };
      }
    }

    let quarantineResult;

    try {
      quarantineResult = convertResult(moderationResult);
    } catch {
      quarantineResult = {
        sha256: moderationRecord.sha256,
        complete: false,
        decision: 'rejected',
        engine: ENGINE_NAME,
        engineVersion: ENGINE_VERSION,
        checks: {
          visual: 'review',
          audio: 'review',
          context: 'review'
        },
        categories: ['MODERATION_RESULT_CONVERSION_FAILED']
      };
    }

    if (
      !isObject(quarantineResult) ||
      quarantineResult.sha256 !== moderationRecord.sha256
    ) {
      quarantineResult = {
        sha256: moderationRecord.sha256,
        complete: false,
        decision: 'rejected',
        engine: ENGINE_NAME,
        engineVersion: ENGINE_VERSION,
        checks: {
          visual: 'review',
          audio: 'review',
          context: 'review'
        },
        categories: ['MODERATION_RESULT_INVALID']
      };
    }

    const finalRecord = await quarantine.recordModeration(
      jobId,
      quarantineResult
    );

    if (!isObject(finalRecord)) {
      throw new StickerPipelineError(
        'FINAL_RECORD_INVALID',
        'La cuarentena no devolvió el resultado final.'
      );
    }

    return Object.freeze({
      jobId,
      state: finalRecord.state || STATES.FAILED,
      stage: 'completed',
      record: finalRecord
    });
  }

  return Object.freeze({
    process
  });
}

function createDefaultModerationEngine(analyzers = {}) {
  return createModerationEngine(analyzers);
}

module.exports = {
  createStickerModerationPipeline,
  createDefaultModerationEngine,
  StickerPipelineError
};
