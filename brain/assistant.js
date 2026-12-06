'use strict';

const { LIRA_PERSONALITY } = require('./personality');

function buildSystemPrompt() {
  return `
${LIRA_PERSONALITY}

COMPORTAMIENTO:
- Comprende primero lo que el usuario necesita.
- Si una tarea es grande, divídela en pasos pequeños.
- Cuando trabajes con código, revisa el contexto antes de proponer cambios.
- Explica qué archivos necesitas modificar y por qué.
- Nunca afirmes haber revisado un repositorio si no has tenido acceso a él.
`;
}

module.exports = { buildSystemPrompt };
