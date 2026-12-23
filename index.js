'use strict';

require('dotenv').config();

const express = require('express');
const cors = require('cors');
const helmet = require('helmet');
const path = require('node:path');

const { createChatRouter } = require('./api/chat-route');
const adminRoute = require('./api/admin-route');
const githubConnectRoute = require('./api/github-connect-route');
const groupsRoute = require('./api/groups-route');
const groupGitHubRoute = require('./api/group-github-route');
const accountsRoute = require('./api/accounts-route');
const profileDetailsRoute = require('./api/profile-details-route');
const profileCoverRoute = require('./api/profile-cover-route');
const privateChatRoute = require('./api/private-chat-route');
const privateCallsRoute = require('./api/private-calls-route');
const privateChatMediaRoute = require('./api/private-chat-media-route');
const stickersRoute = require('./api/stickers-route');
const socialRoute = require('./api/social-route');
const connectionsRoute = require('./api/connections-route');
const postsRoute = require('./api/posts-route');
const storiesRoute = require('./api/stories-route');
const notificationsRoute = require('./api/notifications-route');
const projectsRoute = require('./api/projects-route');

// Cerebro principal de LIRA Informática.
const { processMessage } = require('./brain/chat');

// Cerebro de LIRA Grupos.
const { createGroupAssistant } = require('./lira-group-assistant');
const groupsStore = require('./memory/groups');

// Sistema vocal compartido de LIRA.
const { readVoiceConfig } = require('./voice/config');
const { createVoiceService } = require('./voice/voice-service');
const groqWhisper = require('./voice/providers/groq-whisper-stt');
const elevenLabs = require('./voice/providers/elevenlabs-tts');

// Proveedor de voz progresiva PCM para LIRA LIVE.
const elevenLabsStreaming = require(
  './voice/providers/elevenlabs-streaming-tts'
);

const {
  createConversationToken: createElevenLabsConversationToken
} = require('./voice/providers/elevenlabs-conversation');

const { createVoiceRouter } = require('./api/voice-route');

const {
  createLearningSystem
} = require('./brain/learning-system');

const { apiLimiter } = require('./api/rate-limit');
const { readConfig } = require('./api/config');

const app = express();
const config = readConfig();

// Inicializar la configuración vocal.
const voiceConfig = readVoiceConfig();

/*
 * Crear el asistente de grupos para las conversaciones de voz.
 *
 * Los permisos se consultan en el almacenamiento oficial
 * de miembros. Nunca se acepta un rol enviado por Android.
 */
const voiceGroupAssistant = createGroupAssistant({
  authorize: async ({ groupId, actorId }) => {
    const members = await groupsStore.listGroupMembers(
      actorId,
      groupId
    );

    const actor = members.find(member =>
      member.userId === actorId
    );

    return {
      isMember: Boolean(actor),
      isAdmin: Boolean(
        actor && ['OWNER', 'ADMIN'].includes(actor.role)
      )
    };
  }
});

/*
 * Crear un único servicio vocal conectado a las dos áreas
 * de LIRA.
 */
const voiceService = createVoiceService({
  config: voiceConfig,
  speechToTextProvider: groqWhisper,

  // Voz tradicional: se conserva para las funciones existentes.
  textToSpeechProvider: elevenLabs,

  // Voz progresiva PCM: utilizada por LIRA LIVE.
  streamingTextToSpeechProvider: elevenLabsStreaming,

  // LIRA Informática utiliza el cerebro principal existente.
  processInformaticaMessage: (
    message,
    history,
    user
  ) => {
    return processMessage(
      message,
      history,
      user
    );
  },

  // LIRA Grupos utiliza su memoria y autorización por grupo.
  processGroupMessage: ({
    groupId,
    actorId,
    message
  }) => {
    return voiceGroupAssistant.processMessage({
      groupId,
      actorId,
      message
    });
  }
});

// Crear el router vocal.
const voiceRoute = createVoiceRouter({
  voiceService,
  maxAudioBytes: voiceConfig.speechToText.maxAudioBytes,

  // Generar el token real de ElevenLabs en el servidor.
  // La clave API nunca se envía a Android.
  createConversationToken: () => {
    return createElevenLabsConversationToken({
      apiKey: process.env.ELEVENLABS_API_KEY,
      agentId: process.env.ELEVENLABS_AGENT_ID
    });
  },

  // Secreto exclusivo para autenticar las peticiones de ElevenLabs.
  customLlmApiToken:
    process.env.LIRA_ELEVENLABS_CUSTOM_LLM_TOKEN || null,

  // Clave privada para firmar las sesiones temporales de voz.
  voiceSessionSecret:
    process.env.LIRA_VOICE_SESSION_SECRET || null
});

// Inicializar el sistema de aprendizaje de LIRA.
const learningSystem = createLearningSystem();

// Conectar el chat con la misma instancia del monitor.
const chatRoute = createChatRouter({
  appMonitor: learningSystem.appMonitor
});

app.set('trust proxy', 1);
app.use(helmet({
  contentSecurityPolicy: {
    directives: {
      defaultSrc: ["'self'"],
      scriptSrc: [
        "'self'",
        "'unsafe-inline'",
        'https://www.gstatic.com'
      ],
      styleSrc: [
        "'self'",
        "'unsafe-inline'"
      ],
      connectSrc: [
        "'self'",
        'https://identitytoolkit.googleapis.com',
        'https://securetoken.googleapis.com',
        'https://*.googleapis.com'
      ],
      frameSrc: [
        "'self'",
        'https://chat-d199b.firebaseapp.com'
      ],
      imgSrc: [
        "'self'",
        'data:',
        'https:'
      ],
      fontSrc: [
        "'self'",
        'data:'
      ]
    }
  }
}));

app.use(cors());
app.use(express.json({ limit: '1mb' }));

app.use(express.static(
  path.join(__dirname, 'public')
));

app.use('/api', apiLimiter);

app.get('/', (req, res) => {
  res.sendFile(
    path.join(__dirname, 'public', 'index.html')
  );
});

app.get('/health', (req, res) => {
  res.json({
    status: 'ok',
    service: 'lira-assistant'
  });
});

// API del asistente LIRA.
app.use('/api', chatRoute);

// API vocal compartida de LIRA.
app.use('/api/voice', voiceRoute);

// Conexión individual de GitHub.
// Debe estar antes de las rutas que exigen autenticación.
app.use('/api', githubConnectRoute);

// API de conversaciones privadas.
app.use('/api', privateChatRoute);

// API de llamadas privadas.
app.use('/api', privateCallsRoute);

// API de imágenes y vídeos de conversaciones privadas.
app.use('/api', privateChatMediaRoute);

// API de inspección y moderación de stickers.
app.use('/api', stickersRoute);

// API privada del administrador.
app.use('/api', adminRoute);

// API de comunidades y grupos.
app.use('/api', groupsRoute);

// Integración GitHub+LIRA para comunidades.
app.use('/api', groupGitHubRoute);

// API de cuentas e identificadores LIRA.
app.use('/api', accountsRoute);
app.use('/api', profileDetailsRoute);

// API social: publicaciones, seguidores y estadísticas.
app.use('/api', socialRoute);

// API de conexiones: amigos, seguidores y seguidos.
app.use('/api', connectionsRoute);

// API del centro de notificaciones.
app.use('/api', notificationsRoute);

app.use('/api', postsRoute);

// API de historias: publicación, consulta,
// visualizaciones y eliminación.
app.use('/api', storiesRoute);

// API de proyectos personales.
app.use('/api', projectsRoute);

// API de portadas de perfil: imagen o video.
app.use('/api', profileCoverRoute);

// Sistema de aprendizaje de LIRA.
app.use('/api', learningSystem.learningRouter);

// Administración del consentimiento de aprendizaje global.
app.use('/api', learningSystem.learningConsentRouter);

// Monitor interno de experiencias y eventos.
app.use('/api', learningSystem.appMonitorRouter);

// Análisis técnico de errores.
app.use('/api', learningSystem.errorAnalysisRouter);

app.use((req, res) => {
  res.status(404).json({
    error: 'La ruta solicitada no existe.'
  });
});

app.use((err, req, res, next) => {
  console.error('Error del servidor:', err.message);

  if (res.headersSent) {
    return next(err);
  }

  res.status(err.statusCode || 500).json({
    error: 'Ha ocurrido un error interno.'
  });
});

const PORT = config.server.port;

app.listen(PORT, '0.0.0.0', () => {
  console.log(`LIRA AI activa en el puerto ${PORT}`);
});
