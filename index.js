
'use strict';

require('dotenv').config();

const express = require('express');
const cors = require('cors');
const helmet = require('helmet');
const path = require('node:path');

const { createChatRouter } = require('./api/chat-route');
const adminRoute = require('./api/admin-route');
const liraVoiceLibraryRoute = require('./api/lira-voice-library-route');
const githubConnectRoute = require('./api/github-connect-route');
const musicConnectRoute = require('./api/music-connect-route');
const groupsRoute = require('./api/groups-route');
const groupPlaylistRoute = require('./api/group-playlist-route');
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
const playlistRoute = require('./api/playlist-route');

// Cerebro principal de LIRA Informática.
const {
  processMessage,
  processMessageStream
} = require('./brain/chat');

// Cerebro de LIRA Grupos.
const { createGroupAssistant } = require('./lira-group-assistant');
const groupsStore = require('./memory/groups');

// Servicio compartido de LIRA LIVE.
const { readVoiceConfig } = require('./voice/config');
const { createVoiceService } = require('./voice/voice-service');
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
 * Crear un único servicio de conversación para LIRA LIVE.
 *
 * Railway conserva el cerebro, la memoria y las herramientas.
 * Android utiliza Sherpa localmente para sintetizar la voz.
 *
 * El texto se transmite progresivamente desde el cerebro
 * hasta Android, sin esperar a completar toda la respuesta.
 */
const voiceService = createVoiceService({
  config: voiceConfig,

  // Compatibilidad con las respuestas tradicionales.
  processInformaticaMessage: (
    message,
    history,
    user,
    options
  ) => {
    return processMessage(
      message,
      history,
      user,
      options
    );
  },

  // Streaming real del cerebro de Informática.
  processInformaticaMessageStream: (
    message,
    history,
    user,
    onChunk,
    options
  ) => {
    return processMessageStream(
      message,
      history,
      user,
      onChunk,
      options
    );
  },

  // Compatibilidad con las respuestas tradicionales de Grupos.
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
  },

  /*
   * Streaming de LIRA Grupos.
   * El asistente grupal valida membresía y permisos
   * antes de procesar cada conversación.
   */
  processGroupMessageStream: ({
    groupId,
    actorId,
    message,
    history,
    conversationType = 'member',
    adminOnly,
    signal,
    onChunk
  }) => {
    if (
      typeof voiceGroupAssistant.processMessageStream !== 'function'
    ) {
      throw new Error(
        'El streaming de LIRA Grupos todavía no está disponible.'
      );
    }

    return voiceGroupAssistant.processMessageStream({
      groupId,
      actorId,
      message,
      history,
      conversationType,
      adminOnly,
      signal,
      onChunk
    });
  }
});

// Crear el router vocal.
const voiceRoute = createVoiceRouter({
  voiceService,
  maxAudioBytes: voiceConfig.speechToText.maxAudioBytes,

  customLlmApiToken:
    process.env.LIRA_ELEVENLABS_CUSTOM_LLM_TOKEN || null,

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
        "'wasm-unsafe-eval'",
        'https://www.gstatic.com'
      ],

      styleSrc: [
        "'self'",
        "'unsafe-inline'",
        'https://fonts.googleapis.com'
      ],

      workerSrc: [
       
        "'self'",
        'blob:'
      ],

      childSrc: [
        "'self'",
        'blob:'
      ],

      connectSrc: [
        "'self'",
        'https://identitytoolkit.googleapis.com',
        'https://securetoken.googleapis.com',
        'https://*.googleapis.com',
        'https://huggingface.co',
        'https://cdn-lfs.huggingface.co',
        'https://cdn-lfs-us-1.hf.co',
        'https://cas-bridge.xethub.hf.co'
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
        'data:',
        'https://fonts.gstatic.com'
      ],

      mediaSrc: [
        "'self'",
        'blob:',
        'https://res.cloudinary.com'
      ]
    }
  }
}));

app.use(cors());

app.use(express.json({
  limit: '1mb'
}));

// Archivos públicos de la web.
app.use(express.static(
  path.join(__dirname, 'public')
));

/*
 * ONNX Runtime Web.
 *
 * Los archivos del motor se sirven desde node_modules.
 * No se copian a public ni se exponen modelos privados.
 */
app.use(
  '/vendor/onnxruntime-web',
  express.static(
    path.join(
      __dirname,
      'node_modules',
      'onnxruntime-web',
      'dist'
    ),
    {
      fallthrough: false,
      immutable: true,
      maxAge: '1d',
      setHeaders(res, filePath) {
        if (filePath.endsWith('.wasm')) {
          res.setHeader(
            'Content-Type',
            'application/wasm'
          );
        }
      }
    }
  )
);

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
app.use('/api', githubConnectRoute);

// Conexiones musicales individuales Spotify y SoundCloud.
app.use('/api', musicConnectRoute);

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

// Biblioteca privada LIRA VOICE.
// Requiere Firebase Auth y autorización de administrador.
app.use('/api', liraVoiceLibraryRoute);

// API de comunidades y grupos.
app.use('/api', groupsRoute);

// API de Playlist musical compartida de grupos.
// El router aplica autenticación Firebase internamente.
app.use('/api', groupPlaylistRoute);

// Biblioteca musical compartida e independiente.
// El router aplica autenticación Firebase internamente.
app.use('/api', playlistRoute);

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

// API de portadas de perfil: imagen o vídeo.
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
