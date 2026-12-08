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

  // Analizador técnico: propone soluciones,
  // pero no afirma que estén verificadas.
  const errorAnalysisAdapter = createErrorAnalysisAdapter();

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
    errorHistoryStore
  };
}

module.exports = {
  createLearningSystem
};
