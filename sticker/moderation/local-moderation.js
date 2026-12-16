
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

const {
  createLocalWhisperTranscriber
} = require('./local-whisper-transcriber');

const {
  createLocalTextAnalyzer
} = require('./local-text-analyzer');

const LOCAL_ENGINE_NAME = 'LIRA_LOCAL_STICKER_MODERATION';
const LOCAL_ENGINE_VERSION = '1.2.0';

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

function combineAnalyzerResults(results) {
  const categories = results.flatMap(result =>
    Array.isArray(result.categories)
      ? result.categories
      : []
  );

  if (results.some(result => result.status === 'failed')) {
    return {
      status: 'failed',
      categories
    };
  }

  if (results.some(result => result.status !== 'passed')) {
    return {
      status: 'review',
      categories
    };
  }

  return {
    status: 'passed',
    categories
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

function createCombinedAudioAnalyzer(options) {
  const audioAnalyzer = options.audioAnalyzer;
  const whisperTranscriber = options.whisperTranscriber;
  const textAnalyzer = options.textAnalyzer;

  return async function analyzeAudio(audioPath, context = {}) {
    if (
      typeof audioPath !== 'string' ||
      !pathIsAbsolute(audioPath) ||
      !isObject(context)
    ) {
      return reviewResult('AUDIO_INPUT_INVALID');
    }

    const results = [];

    try {
      const audioResult = await audioAnalyzer(
        audioPath,
        context
      );

      if (!isObject(audioResult)) {
        return reviewResult('AUDIO_CLASSIFIER_RESULT_INVALID');
      }

      results.push(audioResult);

      if (audioResult.status !== 'passed') {
        return combineAnalyzerResults(results);
      }

      const transcription =
        await whisperTranscriber.transcribeAudioSegment(
          audioPath
        );

      if (
        !isObject(transcription) ||
        transcription.status !== 'passed' ||
        typeof transcription.text !== 'string'
      ) {
        return reviewResult(
          Array.isArray(transcription?.categories) &&
          transcription.categories.length
            ? transcription.categories[0]
            : 'WHISPER_RESULT_INVALID'
        );
      }

      const textResult = await textAnalyzer.analyzeText(
        transcription.text,
        {
          sha256: context.sha256,
          streamIndex: context.streamIndex,
          metadata: context.metadata
        }
      );

      if (!isObject(textResult)) {
        return reviewResult('TEXT_ANALYZER_RESULT_INVALID');
      }

      results.push(textResult);

      return combineAnalyzerResults(results);
    } catch {
      return reviewResult('COMBINED_AUDIO_ANALYSIS_FAILED');
    }
  };
}

function pathIsAbsolute(value) {
  return typeof value === 'string' &&
    require('node:path').isAbsolute(value);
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

  const baseAudioAnalyzer = options.audioAnalyzer ||
    createLocalAudioAnalyzer({
      classifier: audioClassifier
    });

  const whisperTranscriber =
    options.whisperTranscriber ||
    createLocalWhisperTranscriber(
      options.whisperOptions || {}
    );

  const textAnalyzer =
    options.textAnalyzer ||
    createLocalTextAnalyzer(
      options.textAnalyzerOptions || {}
    );

  const audioAnalyzer = createCombinedAudioAnalyzer({
    audioAnalyzer: baseAudioAnalyzer,
    whisperTranscriber,
    textAnalyzer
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
  createCombinedAudioAnalyzer,
  LOCAL_ENGINE_NAME,
  LOCAL_ENGINE_VERSION
};

