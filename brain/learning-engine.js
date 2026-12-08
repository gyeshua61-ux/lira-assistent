'use strict';

const { createMentorCoordinator } = require('./mentor-coordinator');
const { createResearchEngine } = require('./research-engine');

const knowledgeMemory = require('../memory/knowledge');
const globalKnowledgeMemory = require('../memory/global-knowledge');
const learningHistory = require('../memory/learning-history');

const {
  runWithGlobalSharingConsent
} = require('../memory/global-sharing-consent');

const MAX_KNOWLEDGE_LENGTH = 50000;

const GLOBAL_SOURCES = new Set([
  'tutors',
  'external-research'
]);

function validateUserId(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.length > 128
  ) {
    throw new Error('A valid userId is required.');
  }
}

function validateTopic(topic) {
  if (
    typeof topic !== 'string' ||
    !topic.trim() ||
    topic.length > 500
  ) {
    throw new Error('A valid learning topic is required.');
  }
}

function validateContext(context) {
  if (
    !context ||
    typeof context !== 'object' ||
    Array.isArray(context)
  ) {
    throw new Error('Learning context must be an object.');
  }
}

function validateDependencies({
  mentorCoordinator,
  researchEngine,
  experienceCollector,
  knowledgeEvaluator,
  knowledgeStore,
  globalKnowledgeStore,
  learningPolicy,
  historyStore
}) {
  const dependencies = [
    [mentorCoordinator, 'collectLessons', 'mentorCoordinator'],
    [researchEngine, 'research', 'researchEngine'],
    [experienceCollector, 'collect', 'experienceCollector'],
    [knowledgeEvaluator, 'evaluate', 'knowledgeEvaluator'],
    [knowledgeStore, 'save', 'knowledgeStore'],
    [globalKnowledgeStore, 'save', 'globalKnowledgeStore'],
    [learningPolicy, 'canLearn', 'learningPolicy'],
    [historyStore, 'recordLearning', 'historyStore']
  ];

  for (const [dependency, method, name] of dependencies) {
    if (
      !dependency ||
      typeof dependency[method] !== 'function'
    ) {
      throw new Error(`${name} must implement ${method}().`);
    }
  }
}

function createLearningEngine({
  mentorCoordinator,
  researchEngine,
  experienceCollector,
  knowledgeEvaluator,
  knowledgeStore = knowledgeMemory,
  globalKnowledgeStore = globalKnowledgeMemory,
  learningPolicy,
  historyStore = learningHistory
} = {}) {
  const configuredMentorCoordinator =
    mentorCoordinator || createMentorCoordinator();

  const configuredResearchEngine =
    researchEngine || createResearchEngine();

  // Compatibilidad con versiones anteriores del almacén global.
  if (
    globalKnowledgeStore &&
    typeof globalKnowledgeStore.save !== 'function' &&
    typeof globalKnowledgeStore.saveGlobalKnowledge === 'function'
  ) {
    globalKnowledgeStore = {
      ...globalKnowledgeStore,
      save: globalKnowledgeStore.saveGlobalKnowledge
    };
  }

  validateDependencies({
    mentorCoordinator: configuredMentorCoordinator,
    researchEngine: configuredResearchEngine,
    experienceCollector,
    knowledgeEvaluator,
    knowledgeStore,
    globalKnowledgeStore,
    learningPolicy,
    historyStore
  });

  let activeOperations = 0;

  function getStatus() {
    return {
      initialized: true,
      activeOperations,
      knowledgeSpaces: {
        private: true,
        global: true
      },
      modules: {
        mentorCoordinator: true,
        researchEngine: true,
        experienceCollector: true,
        knowledgeEvaluator: true,
        privateKnowledgeStore: true,
        globalKnowledgeStore: true,
        learningHistory: true,
        learningPolicy: true
      }
    };
  }

  async function authorizeLearning({
    userId,
    source,
    data,
    scope = 'private'
  }) {
    const allowed = await learningPolicy.canLearn({
      userId,
      source,
      data: {
        ...data,
        scope
      }
    });

    if (allowed !== true) {
      throw new Error('Learning operation was not authorized.');
    }
  }

  async function recordHistory({
    userId,
    topic,
    source,
    status,
    knowledgeId = null,
    evaluation = {},
    metadata = {}
  }) {
    try {
      const record = await historyStore.recordLearning({
        userId,
        topic,
        source,
        status,
        knowledgeId,
        evaluation,
        metadata
      });

      return {
        recorded: true,
        historyId: record.id
      };
    } catch {
      return {
        recorded: false,
        historyId: null
      };
    }
  }

  function validateResult(result) {
    if (
      !result ||
      typeof result.content !== 'string' ||
      !result.content.trim() ||
      result.content.length > MAX_KNOWLEDGE_LENGTH
    ) {
      throw new Error('Learning source returned invalid knowledge.');
    }

    if (
      result.metadata !== undefined &&
      (
        !result.metadata ||
        typeof result.metadata !== 'object' ||
        Array.isArray(result.metadata)
      )
    ) {
      throw new Error('Invalid learning metadata.');
    }
  }

  function getGlobalMetadata(metadata = {}) {
    return {
      category:
        typeof metadata.category === 'string'
          ? metadata.category.slice(0, 100)
          : null,
      language:
        typeof metadata.language === 'string'
          ? metadata.language.slice(0, 20)
          : null,
      tags: Array.isArray(metadata.tags)
        ? metadata.tags
            .filter(tag =>
              typeof tag === 'string' &&
              tag.trim() &&
              tag.length <= 50
            )
            .slice(0, 20)
            .map(tag => tag.trim())
        : []
    };
  }

  async function evaluateAndRemember({
    userId,
    topic,
    source,
    result,
    shareGlobally = false
  }) {
    validateResult(result);

    if (typeof shareGlobally !== 'boolean') {
      throw new Error('Invalid global sharing option.');
    }

    if (shareGlobally && !GLOBAL_SOURCES.has(source)) {
      throw new Error('This learning source cannot be shared globally.');
    }

    const metadata = result.metadata || {};

    const privateEvaluation = await knowledgeEvaluator.evaluate({
      userId,
      topic,
      source,
      content: result.content,
      metadata,
      scope: 'private'
    });

    if (
      !privateEvaluation ||
      privateEvaluation.approved !== true
    ) {
      const history = await recordHistory({
        userId,
        topic,
        source,
        status: 'rejected',
        evaluation: privateEvaluation || {},
        metadata: { scope: 'private' }
      });

      return {
        success: false,
        approved: false,
        scope: 'private',
        historyRecorded: history.recorded,
        historyId: history.historyId,
        reason: 'Private knowledge was not approved.',
        evaluation: privateEvaluation
      };
    }

    const privateSaved = await knowledgeStore.save({
      userId,
      topic,
      source,
      content: result.content.trim(),
      metadata,
      evaluation: privateEvaluation,
      savedAt: new Date().toISOString()
    });

    if (
      !privateSaved ||
      typeof privateSaved.id !== 'string'
    ) {
      throw new Error('Private knowledge could not be saved.');
    }

    let globalSharing = {
      requested: shareGlobally,
      shared: false,
      knowledgeId: null,
      reason: shareGlobally
        ? 'Global sharing has not been authorized.'
        : 'Global sharing was not requested.'
    };

    if (shareGlobally) {
      try {
        await authorizeLearning({
          userId,
          source,
          scope: 'global',
          data: { topic, shareGlobally: true }
        });

        const globalEvaluation =
          await knowledgeEvaluator.evaluate({
            userId,
            topic,
            source,
            content: result.content,
            metadata,
            scope: 'global'
          });

        if (
          !globalEvaluation ||
          globalEvaluation.approved !== true ||
          globalEvaluation.privacySafe !== true
        ) {
          globalSharing.reason =
            'Global knowledge failed privacy or quality evaluation.';
        } else {
          // La comprobación del consentimiento y el guardado
          // se ejecutan dentro de la misma cola que las revocaciones.
          const guardedSave =
            await runWithGlobalSharingConsent(
              userId,
              async () => {
                const globalSource =
                  source === 'tutors'
                    ? 'tutors'
                    : 'external-research';

                return globalKnowledgeStore.save({
                  topic,
                  content: result.content.trim(),
                  source: globalSource,
                  evaluation: globalEvaluation,
                  metadata: getGlobalMetadata(metadata)
                });
              }
            );

          if (!guardedSave.authorized) {
            globalSharing.reason =
              'Global sharing consent is no longer active.';
          } else {
            const globalSaved = guardedSave.result;

            if (
              globalSaved &&
              typeof globalSaved.id === 'string'
            ) {
              globalSharing = {
                requested: true,
                shared: true,
                knowledgeId: globalSaved.id,
                reason: null
              };
            } else {
              globalSharing.reason =
                'Global knowledge could not be saved.';
            }
          }
        }
      } catch (error) {
        globalSharing.reason =
          error.message === 'Learning operation was not authorized.'
            ? 'Global sharing was not authorized.'
            : 'Global knowledge could not be safely shared.';
      }
    }

    const history = await recordHistory({
      userId,
      topic,
      source,
      status: 'approved',
      knowledgeId: privateSaved.id,
      evaluation: privateEvaluation,
      metadata: {
        scope: 'private',
        globalSharing
      }
    });

    return {
      success: true,
      approved: true,
      privateKnowledgeId: privateSaved.id,
      globalSharing,
      historyRecorded: history.recorded,
      historyId: history.historyId,
      evaluation: privateEvaluation
    };
  }

  async function runLearningOperation(callback) {
    activeOperations += 1;

    try {
      return await callback();
    } finally {
      activeOperations -= 1;
    }
  }

  async function learnFromTutors({
    userId,
    topic,
    context = {},
    shareGlobally = false
  } = {}) {
    validateUserId(userId);
    validateTopic(topic);
    validateContext(context);

    return runLearningOperation(async () => {
      await authorizeLearning({
        userId,
        source: 'tutors',
        scope: 'private',
        data: { topic, context }
      });

      const result =
        await configuredMentorCoordinator.collectLessons({
          userId,
          topic: topic.trim(),
          context
        });

      return evaluateAndRemember({
        userId,
        topic: topic.trim(),
        source: 'tutors',
        result,
        shareGlobally
      });
    });
  }

  async function researchTopic({
    userId,
    topic,
    context = {},
    shareGlobally = false
  } = {}) {
    validateUserId(userId);
    validateTopic(topic);
    validateContext(context);

    return runLearningOperation(async () => {
      await authorizeLearning({
        userId,
        source: 'external-research',
        scope: 'private',
        data: { topic, context }
      });

      const result =
        await configuredResearchEngine.research({
          userId,
          topic: topic.trim(),
          context
        });

      return evaluateAndRemember({
        userId,
        topic: topic.trim(),
        source: 'external-research',
        result,
        shareGlobally
      });
    });
  }

  async function learnFromExperience({
    userId,
    experience,
    context = {}
  } = {}) {
    validateUserId(userId);
    validateContext(context);

    if (
      typeof experience !== 'string' ||
      !experience.trim() ||
      experience.length > MAX_KNOWLEDGE_LENGTH
    ) {
      throw new Error('Invalid learning experience.');
    }

    return runLearningOperation(async () => {
      await authorizeLearning({
        userId,
        source: 'experience',
        scope: 'private',
        data: { experience, context }
      });

      const result = await experienceCollector.collect({
        userId,
        experience: experience.trim(),
        source: 'learning-engine',
        metadata: context
      });

      if (!result || result.success !== true) {
        throw new Error('Experience could not be collected.');
      }

      return {
        success: true,
        collected: true,
        scope: 'private',
        experienceId: result.experienceId || null,
        collectedAt: result.collectedAt || null,
        globalSharing: {
          requested: false,
          shared: false
        }
      };
    });
  }

  return {
    getStatus,
    learnFromTutors,
    researchTopic,
    learnFromExperience
  };
}

module.exports = {
  createLearningEngine
};
