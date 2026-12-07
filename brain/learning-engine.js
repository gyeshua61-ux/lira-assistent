'use strict';

/**
 * LIRA AI — Learning Engine
 *
 * Cerebro central del sistema de aprendizaje.
 *
 * Coordina:
 * - Las tres inteligencias tutoras.
 * - La inteligencia investigadora.
 * - Las experiencias internas de LIRA.
 * - La evaluación de conocimientos.
 * - El almacenamiento de memoria.
 *
 * Los módulos externos se inyectan como dependencias.
 * Este archivo no realiza llamadas externas por sí solo.
 */

const MAX_KNOWLEDGE_LENGTH = 50000;

function validateUserId(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.length > 128
  ) {
    throw new Error(
      'Se necesita un usuario autenticado para aprender.'
    );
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

function validateDependencies(dependencies) {
  if (
    !dependencies ||
    typeof dependencies !== 'object' ||
    Array.isArray(dependencies)
  ) {
    throw new Error('Las dependencias del cerebro no son válidas.');
  }

  const required = [
    'mentorCoordinator',
    'researchEngine',
    'experienceCollector',
    'knowledgeEvaluator',
    'knowledgeStore',
    'learningPolicy'
  ];

  for (const name of required) {
    if (!dependencies[name]) {
      throw new Error(
        `Falta conectar el módulo de aprendizaje: ${name}.`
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
        mentors: Boolean(modules.mentorCoordinator),
        externalResearch: Boolean(modules.researchEngine),
        internalExperience: Boolean(modules.experienceCollector),
        evaluation: Boolean(modules.knowledgeEvaluator),
        memory: Boolean(modules.knowledgeStore)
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
        'La política de seguridad no autorizó este aprendizaje.'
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
      throw new Error('La fuente no devolvió información válida.');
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

    await authorizeLearning(userId, source, result);

    const evaluation = await modules.knowledgeEvaluator.evaluate({
      userId,
      source,
      topic,
      content,
      metadata: result.metadata || {}
    });

    if (
      !evaluation ||
      evaluation.approved !== true
    ) {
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

    const saved = await modules.knowledgeStore.save({
      userId,
      knowledge
    });

    return {
      saved: true,
      knowledgeId: saved && saved.id
        ? saved.id
        : null,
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
      activeOperations = Math.max(
        0,
        activeOperations - 1
      );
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
    
