'use strict';

const {
  createLearningEngine
} = require('./learning-engine');

const {
  createExperienceCollector
} = require('./experience-collector');

const {
  createKnowledgeEvaluator
} = require('./knowledge-evaluator');

const {
  createLearningPolicy
} = require('./learning-policy');

const {
  createAnomalyDetector
} = require('./anomaly-detector');

const {
  createErrorAnalysisAdapter
} = require('./error-analysis-adapter');

const {
  createErrorAnalyzer
} = require('./error-analyzer');

const {
  createErrorVerifier
} = require('./error-verifier');

const {
  createErrorAnalysisRouter
} = require('../api/error-analysis-route');

const {
  createAppMonitor
} = require('../tools/app-monitor');

const experienceStore = require('../memory/experiences');
const appEventStore = require('../memory/app-events');
const errorHistoryStore = require('../memory/error-history');

const {
  createLearningRouter
} = require('../api/learning-route');

const {
  createLearningConsentRouter
} = require('../api/learning-consent-route');

const {
  createAppMonitorRouter
} = require('../api/app-monitor-route');

// No existe todavía un ejecutor de pruebas aisladas.
// Este adaptador falla de forma segura: nunca declara
// una solución como verificada ni permite guardarla.
const unavailableTestRunner = {
  async run() {
    throw new Error(
      'No isolated test runner is configured.'
    );
  }
};

function createLearningSystem({
  consentStore
} = {}) {
  const experienceCollector = createExperienceCollector({
    experienceStore
  });

  const knowledgeEvaluator = createKnowledgeEvaluator();

  const learningPolicy = createLearningPolicy();

  const learningEngine = createLearningEngine({
    experienceCollector,
    knowledgeEvaluator,
    learningPolicy
  });

  const anomalyDetector = createAnomalyDetector();

  const appMonitor = createAppMonitor({
    eventStore: appEventStore,
    anomalyDetector
  });

  const errorAnalysisAdapter = createErrorAnalysisAdapter();

  const errorVerifier = createErrorVerifier({
    testRunner: unavailableTestRunner
  });

  const errorAnalyzer = createErrorAnalyzer({
    analyzer: errorAnalysisAdapter,
    verifier: errorVerifier,
    errorStore: errorHistoryStore
  });

  const errorAnalysisRouter = createErrorAnalysisRouter({
    errorAnalysisAdapter
  });

  const learningRouter = createLearningRouter({
    learningEngine
  });

  const learningConsentRouter = consentStore
    ? createLearningConsentRouter({ consentStore })
    : createLearningConsentRouter();

  const appMonitorRouter = createAppMonitorRouter({
    appMonitor
  });

  return {
    learningEngine,
    learningRouter,
    learningConsentRouter,
    appMonitor,
    appMonitorRouter,
    anomalyDetector,
    errorAnalysisAdapter,
    errorVerifier,
    errorAnalyzer,
    errorAnalysisRouter,
    errorHistoryStore
  };
}

module.exports = {
  createLearningSystem
};
