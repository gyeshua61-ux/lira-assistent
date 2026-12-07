'use strict';

const MAX_KNOWLEDGE_LENGTH = 50000;

function validateUserId(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.length > 128
  ) {
    throw new Error('Se necesita un usuario autenticado.');
  }

  return userId.trim();
}

function validateTopic(topic) {
  if (
    typeof topic !== 'string' ||
    !topic.trim() ||
    topic.length > 500
  ) {
    throw new Error('El tema de aprendizaje no es válido.');
  }

  return topic.trim();
}

function validateContext(context) {
  if (
    !context ||
    typeof context !== 'object' ||
    Array.isArray(context)
  ) {
    throw new Error('El contexto no es válido.');
  }
}

function validateDependencies(dependencies) {
  if (
    !dependencies ||
    typeof dependencies !== 'object' ||
    Array.isArray(dependencies)
  ) {
    throw new Error('Las dependencias no son válidas.');
  }

  const required = {
    mentorCoordinator: 'collectLessons',
    researchEngine: 'research',
    experienceCollector: 'collect',
    knowledgeEvaluator: 'evaluate',
    knowledgeStore: 'save',
    learningPolicy: 'canLearn'
  };

  for (const [name, method] of Object.entries(required)) {
    if (
      !dependencies[name] ||
      typeof dependencies[name][method] !== 'function'
    ) {
      throw new Error(
        `El módulo ${name} no tiene la función ${method}.`
      );
    }
  }

  return dependencies;
}

function createLearningEngine(dependencies) {
  const modules = validateDependencies(dependencies);

  let activeOperations = 0;

  function getStatus() {
    return {
      name: 'LIRA Learning Engine',
      initialized: true,
      activeOperations,
      sources: {
        mentors: true,
        externalResearch: true,
        internalExperience: true,
        evaluation: true,
        memory: true
      }
    };
  }

  async function authorizeLearning(userId, source, data) {
    const allowed = await modules.learningPolicy.canLearn({
      userId,
      source,
      data
    });

    if (allowed !== true) {
      throw new Error(
        'El aprendizaje no está autorizado.'
      );
    }
  }

  async function evaluateAndRemember({
    userId,
    source,
    topic,
    result
  }) {
    if (
      !result ||
      typeof result !== 'object' ||
      Array.isArray(result)
    ) {
      throw new Error('La fuente devolvió información inválida.');
    }

    const content =
      typeof result.content === 'string'
        ? result.content.trim()
        : '';

    if (
      !content ||
      content.length > MAX_KNOWLEDGE_LENGTH
    ) {
      throw new Error('El contenido de aprendizaje no es válido.');
    }

    const evaluation = await modules.knowledgeEvaluator.evaluate({
      userId,
      source,
      topic,
      content,
      metadata: result.metadata || {}
    });

    if (!evaluation || evaluation.approved !== true) {
      return {
        saved: false,
        reason: 'El conocimiento no superó la evaluación.',
        evaluation
      };
    }

    const knowledge = {
      source,
      topic,
      content,
      evaluation,
      metadata: result.metadata || {},
      learnedAt: new Date().toISOString()
    };

    await modules.knowledgeStore.save({
      userId,
      knowledge
    });

    return {
      saved: true,
      source,
      topic,
      learnedAt: knowledge.learnedAt
    };
  }

  async function runOperation(callback) {
    activeOperations += 1;

    try {
      return await callback();
    } finally {
      activeOperations = Math.max(0, activeOperations - 1);
    }
  }

  async function learnFromTutors({
    userId,
    topic,
    context = {}
  }) {
    return runOperation(async () => {
      const cleanUserId = validateUserId(userId);
      const cleanTopic = validateTopic(topic);

      validateContext(context);

      await authorizeLearning(
        cleanUserId,
        'mentors',
        { topic: cleanTopic, context }
      );

      const result =
        await modules.mentorCoordinator.collectLessons({
          userId: cleanUserId,
          topic: cleanTopic,
          context
        });

      return evaluateAndRemember({
        userId: cleanUserId,
        source: 'mentors',
        topic: cleanTopic,
        result
      });
    });
  }

  async function researchTopic({
    userId,
    topic,
    context = {}
  }) {
    return runOperation(async () => {
      const cleanUserId = validateUserId(userId);
      const cleanTopic = validateTopic(topic);

      validateContext(context);

      await authorizeLearning(
        cleanUserId,
        'external_research',
        { topic: cleanTopic, context }
      );

      const result = await modules.researchEngine.research({
        userId: cleanUserId,
        topic: cleanTopic,
        context
      });

      return evaluateAndRemember({
        userId: cleanUserId,
        source: 'external_research',
        topic: cleanTopic,
        result
      });
    });
  }

  async function learnFromExperience({
    userId,
    experience
  }) {
    return runOperation(async () => {
      const cleanUserId = validateUserId(userId);

      if (
        !experience ||
        typeof experience !== 'object' ||
        Array.isArray(experience)
      ) {
        throw new Error('La experiencia no es válida.');
      }

      await authorizeLearning(
        cleanUserId,
        'internal_experience',
        experience
      );

      const result =
        await modules.experienceCollector.collect({
          userId: cleanUserId,
          experience
        });

      return evaluateAndRemember({
        userId: cleanUserId,
        source: 'internal_experience',
        topic: 'Experiencia de LIRA',
        result
      });
    });
  }

  return Object.freeze({
    getStatus,
    learnFromTutors,
    researchTopic,
    learnFromExperience
  });
}

module.exports = {
  createLearningEngine
};
