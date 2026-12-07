'use strict';

const { createMentorCoordinator } = require('./mentor-coordinator');
const { createResearchEngine } = require('./research-engine');

const MAX_KNOWLEDGE_LENGTH = 50000;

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
  learningPolicy
}) {
  const dependencies = [
    [mentorCoordinator, 'collectLessons', 'mentorCoordinator'],
    [researchEngine, 'research', 'researchEngine'],
    [experienceCollector, 'collect', 'experienceCollector'],
    [knowledgeEvaluator, 'evaluate', 'knowledgeEvaluator'],
    [knowledgeStore, 'save', 'knowledgeStore'],
    [learningPolicy, 'canLearn', 'learningPolicy']
  ];

  for (const [dependency, method, name] of dependencies) {
    if (
      !dependency ||
      typeof dependency[method] !== 'function'
    ) {
      throw new Error(
        `${name} must implement ${method}().`
      );
    }
  }
}

function createLearningEngine({
  mentorCoordinator,
  researchEngine,
  experienceCollector,
  knowledgeEvaluator,
  knowledgeStore,
  learningPolicy
} = {}) {
  const configuredMentorCoordinator =
    mentorCoordinator || createMentorCoordinator();

  const configuredResearchEngine =
    researchEngine || createResearchEngine();

  validateDependencies({
    mentorCoordinator: configuredMentorCoordinator,
    researchEngine: configuredResearchEngine,
    experienceCollector,
    knowledgeEvaluator,
    knowledgeStore,
    learningPolicy
  });

  let activeOperations = 0;

  function getStatus() {
    return {
      initialized: true,
      activeOperations,
      modules: {
        mentorCoordinator: true,
        researchEngine: true,
        experienceCollector: true,
        knowledgeEvaluator: true,
        knowledgeStore: true,
        learningPolicy: true
      }
    };
  }

  async function authorizeLearning({
    userId,
    source,
    data
  }) {
    const allowed = await learningPolicy.canLearn({
      userId,
      source,
      data
    });

    if (allowed !== true) {
      throw new Error(
        'Learning operation was not authorized.'
      );
    }
  }

  async function evaluateAndRemember({
    userId,
    topic,
    source,
    result
  }) {
    if (
      !result ||
      typeof result.content !== 'string' ||
      !result.content.trim() ||
      result.content.length > MAX_KNOWLEDGE_LENGTH
    ) {
      throw new Error(
        'Learning source returned invalid knowledge.'
      );
    }

    const evaluation = await knowledgeEvaluator.evaluate({
      userId,
      topic,
      source,
      content: result.content,
      metadata: result.metadata || {}
    });

    if (
      !evaluation ||
      evaluation.approved !== true
    ) {
      return {
        success: false,
        approved: false,
        reason: 'Knowledge was not approved.',
        evaluation
      };
    }

    const saved = await knowledgeStore.save({
      userId,
      topic,
      source,
      content: result.content.trim(),
      metadata: result.metadata || {},
      evaluation,
      savedAt: new Date().toISOString()
    });

    if (!saved) {
      throw new Error('Knowledge could not be saved.');
    }

    return {
      success: true,
      approved: true,
      knowledgeId: saved.id || null,
      evaluation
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
    context = {}
  } = {}) {
    validateUserId(userId);
    validateTopic(topic);
    validateContext(context);

    return runLearningOperation(async () => {
      await authorizeLearning({
        userId,
        source: 'tutors',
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
        result
      });
    });
  }

  async function researchTopic({
    userId,
    topic,
    context = {}
  } = {}) {
    validateUserId(userId);
    validateTopic(topic);
    validateContext(context);

    return runLearningOperation(async () => {
      await authorizeLearning({
        userId,
        source: 'external-research',
        data: { topic, context }
      });

      const result = await configuredResearchEngine.research({
        userId,
        topic: topic.trim(),
        context
      });

      return evaluateAndRemember({
        userId,
        topic: topic.trim(),
        source: 'external-research',
        result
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
        data: { experience, context }
      });

      const result = await experienceCollector.collect({
        userId,
        experience: experience.trim(),
        source: 'learning-engine',
        metadata: context
      });

      if (!result || result.success !== true) {
        throw new Error(
          'Experience could not be collected.'
        );
      }

      return {
        success: true,
        collected: true,
        experienceId: result.experienceId || null,
        collectedAt: result.collectedAt || null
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
        
