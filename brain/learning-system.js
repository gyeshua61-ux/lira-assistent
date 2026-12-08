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

const experienceStore = require('../memory/experiences');

const {
  createLearningRouter
} = require('../api/learning-route');

const {
  createLearningConsentRouter
} = require('../api/learning-consent-route');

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

  const learningRouter = createLearningRouter({
    learningEngine
  });

  const learningConsentRouter = consentStore
    ? createLearningConsentRouter({ consentStore })
    : createLearningConsentRouter();

  return {
    learningEngine,
    learningRouter,
    learningConsentRouter
  };
}

module.exports = {
  createLearningSystem
};
