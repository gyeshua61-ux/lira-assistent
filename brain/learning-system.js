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
  createErrorTestRunner
} = require('./error-test-runner');

const {
  createErrorVerifier
} = require('./error-verifier');

const {
  createErrorAnalyzer
} = require('./error-analyzer');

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

function createLearningSystem({
  consentStore,
  isolatedExecutor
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

  // Ejecutor independiente de pruebas.
  // Si no existe un entorno aislado autorizado,
  // el componente rechaza la verificación.
  const errorTestRunner = createErrorTestRunner({
    isolatedExecutor
  });

  const errorVerifier = createErrorVerifier({
    testRunner: errorTestRunner
  });

  const errorAnalyzer = createErrorAnalyzer({
    analyzer: errorAnalysisAdapter,
    verifier: errorVerifier,
    errorStore: errorHistoryStore
  });

  const errorAnalysisRouter = createErrorAnalysisRouter({
    errorAnalyzer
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
    errorTestRunner,
    errorVerifier,
    errorAnalyzer,
    errorAnalysisRouter,
    errorHistoryStore
  };
}

module.exports = {
  createLearningSystem
};
