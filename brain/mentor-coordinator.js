'use strict';

function createMentorCoordinator({ mentors = {} } = {}) {
  const mentorEntries = [
    { name: 'general', adapter: mentors.general },
    { name: 'analytical', adapter: mentors.analytical },
    { name: 'technical', adapter: mentors.technical }
  ];

  function validateInput({ userId, topic }) {
    if (typeof userId !== 'string' || !userId.trim()) {
      throw new Error('A valid userId is required.');
    }

    if (typeof topic !== 'string' || !topic.trim()) {
      throw new Error('A valid topic is required.');
    }
  }

  async function collectLessons({ userId, topic, context = {} }) {
    validateInput({ userId, topic });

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
          userId,
          topic: topic.trim(),
          context,
          role: mentor.name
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
          content: response.content.trim()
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
