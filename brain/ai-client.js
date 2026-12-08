'use strict';

const { readConfig } = require('../api/config');
const { buildSystemPrompt } = require('./assistant');
const { readMemory } = require('../memory/store');

const {
  getToolDefinitions,
  executeTool
} = require('./tool-manager');

const PROVIDER_URLS = {
  gemini: 'https://generativelanguage.googleapis.com/v1beta/openai/chat/completions',
  groq: 'https://api.groq.com/openai/v1/chat/completions',
  openrouter: 'https://openrouter.ai/api/v1/chat/completions'
};

const MAX_TOOL_ROUNDS = 5;
const MAX_TOOL_RESULT_LENGTH = 20000;
const MAX_PROVIDER_ERROR_LENGTH = 1800;
const MAX_MEMORY_CONTEXT_LENGTH = 18000;

const STOP_WORDS = new Set([
  'para', 'como', 'pero', 'porque', 'cuando', 'donde',
  'desde', 'hasta', 'sobre', 'entre', 'tambien', 'tiene',
  'tengo', 'quiero', 'puede', 'puedo', 'debe', 'debo',
  'esta', 'esto', 'esas', 'esos', 'aqui', 'alli',
  'con', 'sin', 'por', 'una', 'uno', 'unos', 'unas',
  'que', 'del', 'las', 'los', 'una', 'el', 'la',
  'the', 'and', 'for', 'with', 'from', 'this', 'that',
  'are', 'was', 'have', 'has'
]);

function tokenize(value) {
  if (typeof value !== 'string') {
    return [];
  }

  return value
    .toLowerCase()
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .match(/[a-z0-9_-]{3,}/g)
    ?.filter(word => !STOP_WORDS.has(word)) || [];
}

function calculateRelevance(value, queryTerms) {
  const terms = tokenize(value);

  if (!terms.length || !queryTerms.size) {
    return 0;
  }

  const uniqueTerms = new Set(terms);
  let score = 0;

  for (const term of queryTerms) {
    if (uniqueTerms.has(term)) {
      score += 1;
    }
  }

  return score;
}

function selectRelevant(items, queryTerms, getText, limit) {
  return items
    .map((item, index) => ({
      item,
      index,
      score: calculateRelevance(getText(item), queryTerms)
    }))
    .sort((a, b) => {
      if (b.score !== a.score) {
        return b.score - a.score;
      }

      return b.index - a.index;
    })
    .slice(0, limit)
    .map(entry => entry.item);
}

function buildMemoryContext(userId, query = '', history = []) {
  const memory = readMemory(userId);

  const conversationText = [
    query,
    ...history.slice(-10).map(item => item.content)
  ].join(' ');

  const queryTerms = new Set(tokenize(conversationText));

  const notes = Array.isArray(memory.notes)
    ? memory.notes
    : [];

  const projects = Array.isArray(memory.projects)
    ? memory.projects
    : [];

  const tasks = Array.isArray(memory.tasks)
    ? memory.tasks
    : [];

  const relevantNotes = selectRelevant(
    notes,
    queryTerms,
    note => note.text || '',
    25
  );

  const recentNotes = notes.slice(-10);

  const selectedNotes = [
    ...new Map(
      [...relevantNotes, ...recentNotes]
        .filter(note => note && typeof note.text === 'string')
        .map(note => [note.id || note.text, note])
    ).values()
  ];

  const selectedProjects = selectRelevant(
    projects,
    queryTerms,
    project => `${project.name || ''} ${project.description || ''} ${project.repository || ''}`,
    12
  );

  const activeProjects = projects
    .filter(project => project && project.status === 'active')
    .slice(-8);

  const allProjects = [
    ...new Map(
      [...selectedProjects, ...activeProjects]
        .filter(Boolean)
        .map(project => [project.id || project.name, project])
    ).values()
  ];

  const pendingTasks = tasks.filter(
    task => task && task.status !== 'completed'
  );

  const selectedTasks = selectRelevant(
    pendingTasks,
    queryTerms,
    task => `${task.title || ''} ${task.description || ''}`,
    15
  );

  const recentTasks = pendingTasks.slice(-8);

  const allTasks = [
    ...new Map(
      [...selectedTasks, ...recentTasks]
        .map(task => [task.id || task.title, task])
    ).values()
  ];

  const sections = [];

  if (allProjects.length) {
    sections.push(
      'PROYECTOS RECORDADOS:\n' +
      allProjects.map(project =>
        `- ${project.name || 'Proyecto sin nombre'} | Estado: ${project.status || 'sin estado'} | Descripción: ${project.description || 'sin descripción'} | Repositorio: ${project.repository || 'no registrado'}`
      ).join('\n')
    );
  }

  if (allTasks.length) {
    sections.push(
      'TAREAS PENDIENTES:\n' +
      allTasks.map(task =>
        `- ${task.title || 'Tarea sin título'} | ${task.description || 'Sin descripción'}`
      ).join('\n')
    );
  }

  if (selectedNotes.length) {
    sections.push(
      'RECUERDOS Y DECISIONES:\n' +
      selectedNotes.map(note =>
        `- ${note.text.trim().slice(0, 1000)}`
      ).join('\n')
    );
  }

  if (!sections.length) {
    return '';
  }

  const context = `

MEMORIA DE LARGO PLAZO DE LIRA:

La siguiente información procede de la memoria privada del usuario.
Utilízala para mantener continuidad entre conversaciones y sesiones.
Prioriza los recuerdos relacionados con el mensaje actual.
No inventes avances, decisiones ni datos que no estén registrados.
Si un dato parece contradictorio o antiguo, pregunta antes de asumir que sigue vigente.

${sections.join('\n\n')}
`;

  return context.slice(0, MAX_MEMORY_CONTEXT_LENGTH);
}

function serializeToolResult(result) {
  let content;

  try {
    content = JSON.stringify(result);
  } catch {
    content = String(result);
  }

  if (typeof content !== 'string') {
    content = String(result);
  }

  return content.slice(0, MAX_TOOL_RESULT_LENGTH);
}

function sanitizeProviderError(body, apiKey) {
  let detail = typeof body === 'string' ? body : String(body || '');

  if (apiKey) {
    detail = detail.split(apiKey).join('[API KEY HIDDEN]');
  }

  detail = detail.replace(/Bearer\s+\S+/gi, 'Bearer [HIDDEN]');
  detail = detail.replace(/AIza[0-9A-Za-z_-]{20,}/g, '[API KEY HIDDEN]');

  return detail.trim().slice(0, MAX_PROVIDER_ERROR_LENGTH);
}

async function requestAI(provider, config, messages, options = {}) {
  const { enableTools = true } = options;
  const providerConfig = config[provider];

  if (!providerConfig) {
    throw new Error('Configuración del proveedor no disponible.');
  }

  const apiKey = providerConfig.apiKey;
  const model = providerConfig.model;
  const url = PROVIDER_URLS[provider];

  if (!url || !apiKey || !model) {
    throw new Error(`El proveedor ${provider} no está configurado.`);
  }

  const headers = {
    'Content-Type': 'application/json',
    'Authorization': `Bearer ${apiKey}`
  };

  if (provider === 'openrouter') {
    headers['HTTP-Referer'] =
      'https://github.com/gyeshua61-ux/lira-assistent';

    headers['X-Title'] = 'LIRA AI';
  }

  const requestBody = {
    model,
    messages,
    temperature: 0.7
  };

  if (enableTools) {
    requestBody.tools = getToolDefinitions();
    requestBody.tool_choice = 'auto';
  }

  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 30000);

  try {
    const response = await fetch(url, {
      method: 'POST',
      headers,
      signal: controller.signal,
      body: JSON.stringify(requestBody)
    });

    if (!response.ok) {
      let responseBody = '';

      try {
        responseBody = await response.text();
      } catch {
        responseBody = 'No se pudo leer el cuerpo de la respuesta.';
      }

      const detail = sanitizeProviderError(responseBody, apiKey);
      const suffix = detail
        ? ` Detalle del proveedor: ${detail}`
        : '';

      throw new Error(
        `El proveedor ${provider} respondió con error HTTP ${response.status}.${suffix}`
      );
    }

    const data = await response.json();
    const assistantMessage = data.choices?.[0]?.message;

    if (!assistantMessage) {
      throw new Error(`Respuesta inválida de ${provider}.`);
    }

    return assistantMessage;

  } catch (error) {
    if (error.name === 'AbortError') {
      throw new Error(`Tiempo de espera agotado con ${provider}.`);
    }

    throw error;

  } finally {
    clearTimeout(timeout);
  }
}

async function runProvider(provider, config, messages, userId) {
  const conversation = [...messages];

  for (let round = 0; round <= MAX_TOOL_ROUNDS; round += 1) {
    const assistantMessage = await requestAI(
      provider,
      config,
      conversation
    );

    const toolCalls = assistantMessage.tool_calls || [];

    if (toolCalls.length === 0) {
      const answer = assistantMessage.content;

      if (typeof answer !== 'string' || !answer.trim()) {
        throw new Error(`Respuesta vacía de ${provider}.`);
      }

      return answer.trim();
    }

    if (round === MAX_TOOL_ROUNDS) {
      throw new Error('LIRA alcanzó el límite de ejecución de herramientas.');
    }

    conversation.push({
      role: 'assistant',
      content: assistantMessage.content || null,
      tool_calls: toolCalls
    });

    for (const toolCall of toolCalls) {
      const toolName = toolCall.function?.name;
      const rawArguments = toolCall.function?.arguments || '{}';

      let args;

      try {
        args = JSON.parse(rawArguments);
      } catch {
        throw new Error('La IA envió argumentos de herramienta inválidos.');
      }

      let result;

      try {
        result = await executeTool(toolName, args, userId);
      } catch (error) {
        result = {
          error: error.message || 'No se pudo ejecutar la herramienta.'
        };
      }

      conversation.push({
        role: 'tool',
        tool_call_id: toolCall.id,
        content: serializeToolResult(result)
      });
    }
  }

  throw new Error('No se pudo completar la respuesta de LIRA.');
}

async function askAI(message, history = [], userId) {
  if (typeof userId !== 'string' || !userId.trim()) {
    throw new Error('Se necesita un usuario autenticado para consultar LIRA.');
  }

  const config = readConfig().ai;
  const memoryContext = buildMemoryContext(
    userId,
    message,
    history
  );

  const messages = [
    {
      role: 'system',
      content: buildSystemPrompt({ uid: userId }) + memoryContext
    },
    ...history,
    {
      role: 'user',
      content: message
    }
  ];

  const providers = config.fallbackEnabled
    ? config.providerOrder
    : [config.provider];

  const errors = [];

  for (const provider of providers) {
    try {
      return await runProvider(
        provider,
        config,
        messages,
        userId
      );

    } catch (error) {
      errors.push({
        provider,
        message: error.message
      });

      console.error(
        `Error del proveedor ${provider}:`,
        error.message
      );
    }
  }

  const failedProviders = errors
    .map(item => item.provider)
    .join(', ');

  throw new Error(
    `No se pudo obtener respuesta de los proveedores configurados: ${failedProviders || 'ninguno'}.`
  );
}

module.exports = {
  askAI,
  requestAI,
  runProvider,
  buildMemoryContext
};
