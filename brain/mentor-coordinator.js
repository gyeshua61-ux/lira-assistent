'use strict';

const { createMentorAdapters } = require('./mentor-adapters');

function createMentorCoordinator({ mentors } = {}) {
  const configuredMentors = mentors || createMentorAdapters();

  const mentorEntries = [
    { name: 'general', adapter: configuredMentors.general },
    { name: 'analytical', adapter: configuredMentors.analytical },
    { name: 'technical', adapter: configuredMentors.technical }
  ];

  function validateInput({ userId, topic }) {
    if (typeof userId !== 'string' || !userId.trim()) {
      throw new Error('A valid userId is required.');
    }

    if (
      typeof topic !== 'string' ||
      !topic.trim() ||
      topic.length > 500
    ) {
      throw new Error('A valid topic is required.');
    }
  }

  async function collectLessons({ userId, topic, context = {} }) {
    validateInput({ userId, topic });

    if (
      context === null ||
      typeof context !== 'object' ||
      Array.isArray(context)
    ) {
      throw new Error('The learning context must be an object.');
    }

    const availableMentors = mentorEntries.filter(
      mentor =>
        mentor.adapter &&
        typeof mentor.adapter.ask === 'function'
    );

    if (availableMentors.length === 0) {
      throw new Error('No mentor adapters are configured.');
    }

    const results = await Promise.allSettled(
      availableMentors.map(async mentor => {
        const response = await mentor.adapter.ask({
          topic: topic.trim(),
          context
        });

        if (
          !response ||
          typeof response.content !== 'string' ||
          !response.content.trim()
        ) {
          throw new Error(`Invalid response from ${mentor.name} mentor.`);
        }

        return {
          mentor: mentor.name,
          content: response.content.trim(),
          provider: response.provider || null,
          model: response.model || null
        };
      })
    );

    const lessons = results
      .filter(result => result.status === 'fulfilled')
      .map(result => result.value);

    if (lessons.length === 0) {
      throw new Error('All configured mentors failed to respond.');
    }

    const content = lessons
      .map(
        lesson =>
          `[MENTOR: ${lesson.mentor}]\n${lesson.content}`
      )
      .join('\n\n');

    return {
      content,
      metadata: {
        requestedMentors: availableMentors.map(m => m.name),
        successfulMentors: lessons.map(m => m.mentor),
        failedMentors: results
          .map((result, index) => ({
            result,
            mentor: availableMentors[index].name
          }))
          .filter(item => item.result.status === 'rejected')
          .map(item => item.mentor),
        mentorSources: lessons.map(lesson => ({
          mentor: lesson.mentor,
          provider: lesson.provider,
          model: lesson.model
        })),
        topic: topic.trim(),
        collectedAt: new Date().toISOString()
      }
    };
  }

  return {
    collectLessons
  };
}

module.exports = {
  createMentorCoordinator
};
