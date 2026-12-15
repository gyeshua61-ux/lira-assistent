'use strict';

const path = require('node:path');

const {
  createModerationEngine,
  toQuarantineResult,
  ENGINE_NAME,
  ENGINE_VERSION
} = require('./moderation');

const {
  createCloudflareWhisperAnalyzer
} = require('./cloudflare-whisper');

const {
  createGoogleCloudVisionAnalyzer
} = require('./google-cloud-vision');

const {
  inspectMediaFile
} = require('../inspector/inspector');

const {
  STATES
} = require('../quarantine/quarantine');

const JOB_ID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;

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

function reviewResult(category) {
  return {
    status: 'review',
    categories: [category]
  };
}

function failureResult(sha256, category) {
  return {
    sha256,
    complete: false,
    decision: 'review_required',
    engine: ENGINE_NAME,
    engineVersion: ENGINE_VERSION,
    checks: {
      visual: 'review',
      secondaryVisual: 'review',
      audio: 'review',
      context: 'review'
    },
    categories: [category]
  };
}

function validateDependencies(options) {
  if (!isObject(options)) {
    throw new StickerPipelineError(
      'INVALID_OPTIONS',
      'La configuración del pipeline no es válida.'
    );
  }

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
    !path.isAbsolute(options.inspectorOutputRoot)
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

  const convertResult =
    options.toQuarantineResult || toQuarantineResult;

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
      !JOB_ID_PATTERN.test(jobId)
    ) {
      throw new StickerPipelineError(
        'INVALID_JOB_ID',
        'El identificador debe ser un UUID válido.'
      );
    }

    let inspectionReport = null;

    const inspectionRecord = await quarantine.runInspection(
      jobId,
      {
        inspectorOutputRoot,
        inspectorOptions,

        inspect: async (filePath, runtimeOptions) => {
          const report = await inspector(
            filePath,
            {
              ...inspectorOptions,
              ...runtimeOptions
            }
          );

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

    const moderationRecord =
      await quarantine.beginModeration(jobId);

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

    const reportMatchesJob =
      isObject(inspectionReport) &&
      inspectionReport.jobId === jobId &&
      inspectionReport.state === 'valid' &&
      inspectionReport.sha256 === moderationRecord.sha256;

    if (!reportMatchesJob) {
      moderationResult = failureResult(
        moderationRecord.sha256,
        'INSPECTION_REPORT_UNAVAILABLE_OR_MISMATCHED'
      );
    } else {
      try {
        moderationResult = await moderationEngine.moderate(
          inspectionReport
        );
      } catch (error) {
        moderationResult = failureResult(
          moderationRecord.sha256,
          String(
            error?.code || 'MODERATION_EXCEPTION'
          ).slice(0, 100)
        );
      }
    }

    let quarantineResult;

    try {
      quarantineResult = convertResult(moderationResult);
    } catch {
      quarantineResult = failureResult(
        moderationRecord.sha256,
        'MODERATION_RESULT_CONVERSION_FAILED'
      );
    }

    if (
      !isObject(quarantineResult) ||
      quarantineResult.sha256 !== moderationRecord.sha256
    ) {
      quarantineResult = failureResult(
        moderationRecord.sha256,
        'MODERATION_RESULT_INVALID'
      );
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

  return Object.freeze({ process });
    }
/*
 * Esta comprobación contextual valida la integridad estructural:
 * pistas detectadas y resultados completos de los analizadores.
 * No sustituye un clasificador de audio ni una revisión humana.
 */
function createStructuralContextAnalyzer() {
  return async function analyzeContext(input = {}) {
    if (
      !isObject(input) ||
      !isObject(input.metadata) ||
      !Array.isArray(input.metadata.videoStreams) ||
      input.metadata.videoStreams.length === 0 ||
      !Array.isArray(input.metadata.audioStreams) ||
      !isObject(input.visual) ||
      !isObject(input.secondaryVisual) ||
      !isObject(input.audio)
    ) {
      return reviewResult('CONTEXT_METADATA_INVALID');
    }

    const visualPassed =
      input.visual.status === 'passed';

    const secondaryVisualPassed =
      input.secondaryVisual.status === 'passed' ||
      input.secondaryVisual.status === 'not_applicable';

    const audioStreams = input.metadata.audioStreams;

    const audioPassed = audioStreams.length === 0
      ? input.audio.status === 'not_applicable'
      : input.audio.status === 'passed';

    if (
      visualPassed &&
      secondaryVisualPassed &&
      audioPassed
    ) {
      return {
        status: 'passed',
        categories: []
      };
    }

    return reviewResult('CONTEXT_CHECKS_INCOMPLETE');
  };
}

function createDefaultModerationEngine(analyzers = {}) {
  if (!isObject(analyzers)) {
    throw new StickerPipelineError(
      'INVALID_ANALYZERS',
      'La configuración de analizadores no es válida.'
    );
  }

  const resolvedAnalyzers = { ...analyzers };

  const cloudflareOptions =
    resolvedAnalyzers.cloudflareOptions;

  const googleVisionOptions =
    resolvedAnalyzers.googleVisionOptions;

  /*
   * Se conservan las opciones antiguas para evitar que
   * configuraciones previas interfieran con el nuevo proveedor.
   */
  delete resolvedAnalyzers.cloudflareOptions;
  delete resolvedAnalyzers.googleVisionOptions;
  delete resolvedAnalyzers.openShieldOptions;
  delete resolvedAnalyzers.openAIOptions;

  const hasCustomVisualAnalyzer =
    Object.prototype.hasOwnProperty.call(
      resolvedAnalyzers,
      'visualAnalyzer'
    );

  /*
   * Google Cloud Vision queda como analizador visual
   * predeterminado de LIRA.
   *
   * Si el integrador proporciona un visualAnalyzer propio,
   * se respeta y no se reemplaza.
   *
   * Si el SDK o las credenciales no están disponibles,
   * el adaptador devuelve revisión obligatoria.
   */
  if (!hasCustomVisualAnalyzer) {
    resolvedAnalyzers.visualAnalyzer =
      createGoogleCloudVisionAnalyzer(
        isObject(googleVisionOptions)
          ? googleVisionOptions
          : {}
      );
  }

  if (
    !Object.prototype.hasOwnProperty.call(
      resolvedAnalyzers,
      'contextAnalyzer'
    )
  ) {
    resolvedAnalyzers.contextAnalyzer =
      createStructuralContextAnalyzer();
  }

  /*
   * Whisper solo transcribe. No clasifica sonidos no verbales.
   * Por eso el adaptador actual mantiene audio en revisión.
   *
   * LAION Audio Data Filter no se conecta aquí todavía:
   * la ficha oficial limita expresamente su uso a filtrar
   * conjuntos de datos, no a moderar contenido de usuarios.
   * No se utilizará para aprobar audios de stickers.
   */
  if (
    !Object.prototype.hasOwnProperty.call(
      resolvedAnalyzers,
      'audioAnalyzer'
    )
  ) {
    resolvedAnalyzers.audioAnalyzer =
      createCloudflareWhisperAnalyzer(
        isObject(cloudflareOptions)
          ? cloudflareOptions
          : {}
      );
  }

  return createModerationEngine(resolvedAnalyzers);
}

module.exports = {
  createStickerModerationPipeline,
  createDefaultModerationEngine,
  createStructuralContextAnalyzer,
  StickerPipelineError
};
