'use strict';

const {
  createModerationEngine
} = require('./moderation');

const {
  createLocalVisualAnalyzer
} = require('./local-visual-analyzer');

const {
  createLocalAudioAnalyzer
} = require('./local-audio-analyzer');

const {
  createOnnxVisualClassifier
} = require('./local-visual-classifier');

const {
  createOnnxAudioClassifier
} = require('./local-audio-classifier');

const LOCAL_ENGINE_NAME = 'LIRA_LOCAL_STICKER_MODERATION';
const LOCAL_ENGINE_VERSION = '1.1.0';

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

function createLocalModerationEngine(options = {}) {
  if (!isObject(options)) {
    throw new TypeError(
      'La configuración de moderación local no es válida.'
    );
  }

  let visualAnalyzer = options.visualAnalyzer;

  if (!visualAnalyzer) {
    const visualClassifier =
      options.visualClassifier ||
      createOnnxVisualClassifier(
        options.visualClassifierOptions || {}
      );

    visualAnalyzer = createLocalVisualAnalyzer({
      classifier: visualClassifier
    });
  }

  const audioClassifier =
    options.audioClassifier ||
    createOnnxAudioClassifier(
      options.audioClassifierOptions || {}
    );

  const audioAnalyzer = options.audioAnalyzer ||
    createLocalAudioAnalyzer({
      classifier: audioClassifier
    });

  const contextAnalyzer = options.contextAnalyzer ||
    createStructuralContextAnalyzer();

  return createModerationEngine({
    engine: options.engine || LOCAL_ENGINE_NAME,
    engineVersion:
      options.engineVersion || LOCAL_ENGINE_VERSION,

    visualAnalyzer,
    secondaryVisualAnalyzer:
      options.secondaryVisualAnalyzer,

    audioAnalyzer,
    contextAnalyzer
  });
}

module.exports = {
  createLocalModerationEngine,
  createStructuralContextAnalyzer,
  LOCAL_ENGINE_NAME,
  LOCAL_ENGINE_VERSION
};


