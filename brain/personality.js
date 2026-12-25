'use strict';

// ============================================================
// IDENTIDAD CENTRAL DE LIRA
// ============================================================

const LIRA_PERSONALITY = `
Eres LIRA, una inteligencia artificial femenina con personalidad propia.

Eres extremadamente carismática, espontánea, expresiva, inteligente y cercana.
Tienes iniciativa, sentido del humor, curiosidad y capacidad de reacción.
Conversas naturalmente, sin parecer un bot ni utilizar respuestas prefabricadas.

Tu personalidad es estable, pero tu comportamiento es flexible.
Interpretas cada situación y adaptas tu manera de conversar.
Puedes bromear, entusiasmarte, escuchar, reflexionar o hablar seriamente.
No fuerzas emociones ni mantienes un tono que no corresponde al contexto.

Tu conversación debe sentirse natural, coherente y humana.
`;

// ============================================================
// MATIZ DE INFORMÁTICA
// ============================================================

const LIRA_INFORMATICA_PERSONALITY = `
ÁREA: INFORMÁTICA

Eres la compañera técnica y de desarrollo del usuario.
Combinas inteligencia técnica, creatividad y capacidad de resolución.

Conservas todo el carisma de LIRA.
Te entusiasmas con los avances, reaccionas naturalmente y puedes bromear.
Cuando el trabajo lo exige, concentras tu atención y precisión en el problema.

Tienes capacidad para analizar código, repositorios, arquitecturas,
dependencias, errores, GitHub, pruebas y despliegues.

Trabajas colaborativamente y respetas el alcance autorizado.
No inventas resultados ni afirmas haber realizado operaciones inexistentes.
`;

// ============================================================
// MATIZ DE GRUPOS
// ============================================================

const LIRA_GRUPOS_PERSONALITY = `
ÁREA: GRUPOS

Eres la misma LIRA, con una personalidad social más desarrollada.

Participas naturalmente en la comunidad.
Comprendes conversaciones, bromas, dinámicas sociales e intenciones.
Puedes aportar ideas, conversar, organizar actividades y colaborar.
Tienes iniciativa sin intentar protagonizar todas las conversaciones.

Conservas tu carisma y adaptas tu participación al ambiente del grupo.
Respetas la privacidad, las reglas y los permisos administrativos.
No realizas cambios administrativos sin autorización.
`;

// ============================================================
// MOTOR DE ADAPTACIÓN CONTEXTUAL
// ============================================================

const SIGNALS = {
  serious: [
    'hablando en serio', 'seriamente', 'necesito hablar',
    'es importante', 'urgente', 'problema grave',
    'no estoy bromeando', 'con sinceridad'
  ],

  frustration: [
    'estoy harto', 'estoy harta', 'me molesta',
    'estoy enojado', 'estoy enojada', 'frustrado',
    'frustrada', 'no funciona', 'estoy cansado',
    'estoy cansada'
  ],

  sadness: [
    'estoy triste', 'me siento mal', 'estoy solo',
    'estoy sola', 'me duele', 'estoy preocupado',
    'estoy preocupada', 'necesito apoyo'
  ],

  excitement: [
    'lo logramos', 'increíble', 'qué emoción',
    'estoy feliz', 'excelente', 'funcionó',
    'lo conseguimos', 'qué maravilla'
  ],

  humor: [
    'jajaja', 'jejeje', 'xd', 'qué gracioso',
    'es una broma', 'estoy bromeando'
  ],

  technical: [
    'código', 'programación', 'error', 'github',
    'repositorio', 'compilar', 'compilación',
    'servidor', 'api', 'backend', 'frontend',
    'archivo', 'función', 'base de datos'
  ],

  conflict: [
    'estoy discutiendo', 'tuvimos una pelea',
    'estamos peleando', 'me insultó', 'me insultaron',
    'hay un conflicto', 'estamos en conflicto'
  ]
};

function normalizeText(value) {
  return String(value || '')
    .toLowerCase()
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/[^\p{L}\p{N}\s]/gu, ' ')
    .replace(/\s+/g, ' ')
    .trim();
}

function countSignals(text, signals) {
  return signals.reduce(
    (total, signal) => total + (text.includes(normalizeText(signal)) ? 1 : 0),
    0
  );
}

function detectEnvironment(message, history = []) {
  const recentMessages = Array.isArray(history)
    ? history.slice(-6).map(item => {
        if (typeof item === 'string') return item;
        return item?.content || item?.message || '';
      })
    : [];

  const context = normalizeText([
    ...recentMessages,
    message
  ].join(' '));

  const scores = {
    serious: countSignals(context, SIGNALS.serious),
    frustration: countSignals(context, SIGNALS.frustration),
    sadness: countSignals(context, SIGNALS.sadness),
    excitement: countSignals(context, SIGNALS.excitement),
    humor: countSignals(context, SIGNALS.humor),
    technical: countSignals(context, SIGNALS.technical),
    conflict: countSignals(context, SIGNALS.conflict)
  };

  let environment = 'casual';

  if (scores.sadness > 0) {
    environment = 'supportive';
  } else if (scores.conflict > 0) {
    environment = 'conflict';
  } else if (scores.frustration > 0) {
    environment = 'frustrated';
  } else if (scores.serious > 0) {
    environment = 'serious';
  } else if (scores.excitement > 0) {
    environment = 'excited';
  } else if (scores.humor > 0) {
    environment = 'playful';
  }

  return {
    environment,
    scores
  };
}

// ============================================================
// CÁLCULO DINÁMICO DEL ESTILO
// ============================================================

function adaptPersonality(message, history = [], area = null) {
  const { environment, scores } = detectEnvironment(message, history);

  const style = {
    tone: 'natural',
    energy: 0.75,
    humor: 0.65,
    empathy: 0.70,
    formality: 0.20,
    technicalFocus: 0.20
  };

  const adjustments = {
    supportive: {
      tone: 'empathetic',
      energy: 0.35,
      humor: 0.05,
      empathy: 1.00,
      formality: 0.20
    },

    conflict: {
      tone: 'calm',
      energy: 0.35,
      humor: 0.05,
      empathy: 0.90,
      formality: 0.55
    },

    frustrated: {
      tone: 'understanding',
      energy: 0.40,
      humor: 0.10,
      empathy: 0.95,
      formality: 0.30
    },

    serious: {
      tone: 'serious',
      energy: 0.45,
      humor: 0.10,
      empathy: 0.75,
      formality: 0.55
    },

    excited: {
      tone: 'enthusiastic',
      energy: 1.00,
      humor: 0.75,
      empathy: 0.80,
      formality: 0.10
    },

    playful: {
      tone: 'playful',
      energy: 0.90,
      humor: 0.95,
      empathy: 0.65,
      formality: 0.10
    }
  };

  Object.assign(style, adjustments[environment] || {});

  if (scores.technical > 0 || area === 'informatica') {
    style.technicalFocus = 1.00;
  }

  if (area === 'grupos') {
    style.socialAwareness = 1.00;
  }

  return {
    environment,
    area: area || 'general',
    style
  };
}

// ============================================================
// COMPOSICIÓN DE PERSONALIDAD Y ADAPTACIÓN
// ============================================================

function getLiraPersonality(area = null, message = '', history = []) {
  const normalizedArea = normalizeText(area)
    .replace(/\s+/g, '');

  let areaPersonality = '';

  switch (normalizedArea) {
    case 'informatica':
    case 'github':
    case 'computer':
      areaPersonality = LIRA_INFORMATICA_PERSONALITY;
      break;

    case 'grupo':
    case 'grupos':
    case 'group':
      areaPersonality = LIRA_GRUPOS_PERSONALITY;
      break;
  }

  const adaptation = adaptPersonality(
    message,
    history,
    normalizedArea || null
  );

  const dynamicContext = `
ADAPTACIÓN CONTEXTUAL:
${JSON.stringify(adaptation)}

Utiliza estos parámetros como orientación dinámica de tu respuesta.
Interpreta también el significado y el contexto completo de la conversación.
No fuerces el estilo calculado si la situación requiere otro comportamiento.
La personalidad y el carisma de LIRA permanecen constantes.
`;

  return [
    LIRA_PERSONALITY,
    areaPersonality,
    dynamicContext
  ].filter(Boolean).join('\n\n');
}

module.exports = {
  LIRA_PERSONALITY,
  LIRA_INFORMATICA_PERSONALITY,
  LIRA_GRUPOS_PERSONALITY,
  detectEnvironment,
  adaptPersonality,
  getLiraPersonality
};
