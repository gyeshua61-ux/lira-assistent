'use strict';

const express = require('express');
const crypto = require('node:crypto');
const { requireAuth } = require('./auth');

const VOICE_SESSION_AUDIENCE = 'lira-elevenlabs-voice';
const VOICE_SESSION_TTL_SECONDS = 300;
const MAX_VOICE_SESSION_TTL_SECONDS = 600;

const LIVE_MAX_TEXT_LENGTH = 10000;
const LIVE_MAX_HISTORY_MESSAGES = 30;
const LIVE_MAX_HISTORY_MESSAGE_LENGTH = 10000;

const LIVE_CONVERSATION_TYPES = ['member', 'admin'];

function createVoiceRouter({
  voiceService,
  createConversationToken = null,
  maxAudioBytes = 20 * 1024 * 1024,
  customLlmApiToken = null,
  voiceSessionSecret = null
} = {}) {
  if (
    !voiceService ||
    typeof voiceService.transcribe !== 'function' ||
    typeof voiceService.speak !== 'function' ||
    typeof voiceService.getStatus !== 'function' ||
    typeof voiceService.completeCustomLlm !== 'function'
  ) {
    throw new Error(
      'El servicio de voz de LIRA no está configurado correctamente.'
    );
  }

  const router = express.Router();

  router.get('/status', requireAuth, (req, res) => {
    return res.json({
      success: true,
      voice: voiceService.getStatus()
    });
  });

  router.post(
    '/session',
    requireAuth,
    express.json({ limit: '32kb' }),
    async (req, res, next) => {
      try {
        if (!isValidSecret(voiceSessionSecret)) {
          return res.status(503).json({
            success: false,
            error: 'La sesión de voz todavía no está configurada.'
          });
        }

        if (typeof createConversationToken !== 'function') {
          return res.status(503).json({
            success: false,
            error: 'El proveedor de conversación no está configurado.'
          });
        }

        if (!req.user || typeof req.user.uid !== 'string') {
          return res.status(401).json({
            success: false,
            error: 'No se pudo identificar al usuario.'
          });
        }

        const body = req.body || {};
        const area = body.area || 'informatica';
        let groupId = null;

        if (!['informatica', 'groups'].includes(area)) {
          return res.status(400).json({
            success: false,
            error: 'El área solicitada no es válida.'
          });
        }

        if (area === 'groups') {
          if (
            typeof body.groupId !== 'string' ||
            !body.groupId.trim() ||
            body.groupId.length > 200
          ) {
            return res.status(400).json({
              success: false,
              error: 'El identificador del grupo no es válido.'
            });
          }

          groupId = body.groupId.trim();
        }

        const now = Math.floor(Date.now() / 1000);
        const expiresAt = now + VOICE_SESSION_TTL_SECONDS;

        const claims = {
          sub: req.user.uid,
          aud: VOICE_SESSION_AUDIENCE,
          area,
          groupId,
          iat: now,
          exp: expiresAt,
          jti: crypto.randomUUID()
        };

        const voiceSessionToken = signVoiceSession(
          claims,
          voiceSessionSecret
        );

        const conversation = await createConversationToken();

        if (
          !conversation ||
          typeof conversation.token !== 'string' ||
          !conversation.token.trim()
        ) {
          throw Object.assign(
            new Error('No se recibió un token de conversación válido.'),
            { statusCode: 502 }
          );
        }

        return res.status(200).json({
          success: true,
          conversationToken: conversation.token.trim(),
          voiceSessionToken,
          expiresAt,
          expiresIn: VOICE_SESSION_TTL_SECONDS
        });
      } catch (error) {
        return next(error);
      }
    }
  );

  router.post(
    '/transcribe',
    requireAuth,
    express.raw({
      type: 'audio/*',
      limit: maxAudioBytes
    }),
    async (req, res, next) => {
      try {
        if (!Buffer.isBuffer(req.body) || req.body.length === 0) {
          return res.status(400).json({
            success: false,
            error: 'Debes enviar un archivo de audio.'
          });
        }

        const result = await voiceService.transcribe({
          audio: req.body,
          filename: sanitizeFilename(
            req.headers['x-audio-filename']
          ),
          contentType: req.headers['content-type'] || '',
          durationSeconds:
            req.headers['x-audio-duration'] === undefined
              ? undefined
              : Number(req.headers['x-audio-duration'])
        });

        return res.json({
          success: true,
          text: result.text,
          provider: result.provider
        });
      } catch (error) {
        return next(error);
      }
    }
  );

  router.post(
    '/speak',
    requireAuth,
    express.json({ limit: '64kb' }),
    async (req, res, next) => {
      try {
        const text = req.body && req.body.text;

        if (typeof text !== 'string' || !text.trim()) {
          return res.status(400).json({
            success: false,
            error: 'Debes enviar el texto que LIRA pronunciará.'
          });
        }

        const result = await voiceService.speak(text);

        res.set({
          'Content-Type': result.contentType,
          'Content-Length': String(result.audio.length),
          'Cache-Control': 'no-store',
          'X-Content-Type-Options': 'nosniff'
        });

        return res.status(200).send(result.audio);
      } catch (error) {
        return next(error);
      }
    }
  );

  /*
   * LIRA LIVE
   *
   * text/event-stream: texto progresivo para Android.
   * application/vnd.lira.live: protocolo PCM binario anterior.
   * application/json: respuesta textual compatible.
   * Otros clientes: protocolo PCM anterior.
   */
  router.post(
    '/live',
    requireAuth,
    express.json({ limit: '1mb' }),
    async (req, res, next) => {
      const controller = new AbortController();
      const requestId = crypto.randomUUID();

      let responseStarted = false;
      let clientDisconnected = false;
      let audioBytesSent = 0;

      const accept = String(req.headers.accept || '');

      const useSse = accept.includes('text/event-stream');
      const useBinary = accept.includes(
        'application/vnd.lira.live'
      );
      const useJson = !useSse &&
        !useBinary &&
        accept.includes('application/json');

      const protocol = useSse
        ? 'sse'
        : useBinary
          ? 'binary'
          : useJson
            ? 'json'
            : 'legacy';

      const logLive = (event, details = {}) => {
        console.info('[LIRA LIVE]', JSON.stringify({
          requestId,
          event,
          area: req.body?.area || 'informatica',
          protocol,
          ...details
        }));
      };

      const cancel = () => {
        if (!controller.signal.aborted) {
          controller.abort();
        }
      };

      const onClose = () => {
        if (!res.writableEnded) {
          clientDisconnected = true;
          cancel();
        }
      };

      const onAborted = () => {
        clientDisconnected = true;
        cancel();
      };

      const write = async chunk => {
        if (
          clientDisconnected ||
          controller.signal.aborted ||
          res.destroyed
        ) {
          return false;
        }

        if (res.write(chunk)) return true;

        return new Promise((resolve, reject) => {
          const cleanup = () => {
            res.removeListener('drain', onDrain);
            res.removeListener('close', onWriteClose);
            res.removeListener('error', onError);
          };

          const onDrain = () => {
            cleanup();
            resolve(true);
          };

          const onWriteClose = () => {
            cleanup();
            resolve(false);
          };

          const onError = error => {
            cleanup();
            reject(error);
          };

          res.once('drain', onDrain);
          res.once('close', onWriteClose);
          res.once('error', onError);

          if (res.destroyed || controller.signal.aborted) {
            cleanup();
            resolve(false);
          }
        });
      };

      const sendSse = async (event, payload) => {
        const frame =
          `event: ${event}\n` +
          `data: ${JSON.stringify(payload)}\n\n`;

        return write(frame);
      };

      const startSse = () => {
        if (responseStarted) return;

        responseStarted = true;
        res.status(200);

        res.set({
          'Content-Type': 'text/event-stream; charset=utf-8',
          'Cache-Control': 'no-cache, no-store, no-transform',
          Connection: 'keep-alive',
          'X-Accel-Buffering': 'no',
          'X-Content-Type-Options': 'nosniff'
        });

        res.flushHeaders?.();
      };

      const startAudio = () => {
        if (responseStarted) return;

        responseStarted = true;
        res.status(200);

        res.set({
          'Content-Type': useBinary
            ? 'application/vnd.lira.live'
            : 'audio/pcm',
          'Cache-Control': 'no-store, no-transform',
          'X-Content-Type-Options': 'nosniff',
          'X-Lira-Audio-Format': 'pcm_s16le',
          'X-Lira-Sample-Rate': '24000',
          'X-Lira-Channels': '1',
          'X-Accel-Buffering': 'no'
        });
      };

      res.on('close', onClose);
      req.on('aborted', onAborted);

      try {
        if (
          !req.user ||
          typeof req.user.uid !== 'string' ||
          !req.user.uid.trim()
        ) {
          return res.status(401).json({
            success: false,
            error: 'No se pudo identificar al usuario autenticado.'
          });
        }

        const body = req.body || {};
        const area = body.area || 'informatica';
        let groupId = null;

        if (!['informatica', 'groups'].includes(area)) {
          return res.status(400).json({
            success: false,
            error: 'El área solicitada no es válida.'
          });
        }

        if (area === 'groups') {
          if (
            typeof body.groupId !== 'string' ||
            !body.groupId.trim() ||
            body.groupId.length > 200
          ) {
            return res.status(400).json({
              success: false,
              error: 'El identificador del grupo no es válido.'
            });
          }

          groupId = body.groupId.trim();
        }

        const conversationType =
          body.conversationType === undefined
            ? 'member'
            : body.conversationType;

        if (
          !LIVE_CONVERSATION_TYPES.includes(conversationType) ||
          (area !== 'groups' && conversationType !== 'member')
        ) {
          return res.status(400).json({
            success: false,
            error: 'El tipo de conversación solicitado no es válido.'
          });
        }
                const text =
          typeof body.text === 'string'
            ? body.text.trim()
            : '';

        if (
          !text ||
          text.length > LIVE_MAX_TEXT_LENGTH
        ) {
          return res.status(400).json({
            success: false,
            error: 'El texto está vacío o supera el límite permitido.'
          });
        }

        if (
          !Array.isArray(body.messages) ||
          body.messages.length === 0 ||
          body.messages.length > LIVE_MAX_HISTORY_MESSAGES
        ) {
          return res.status(400).json({
            success: false,
            error: 'El historial de conversación no es válido.'
          });
        }

        const messages = [];

        for (const item of body.messages) {
          if (
            !item ||
            typeof item !== 'object' ||
            !['user', 'assistant'].includes(item.role) ||
            typeof item.content !== 'string'
          ) {
            return res.status(400).json({
              success: false,
              error: 'El historial contiene un mensaje no válido.'
            });
          }

          const content = item.content.trim();

          if (
            !content ||
            content.length > LIVE_MAX_HISTORY_MESSAGE_LENGTH
          ) {
            return res.status(400).json({
              success: false,
              error: 'Un mensaje del historial no es válido.'
            });
          }

          messages.push({
            role: item.role,
            content
          });
        }

        const lastMessage = messages[messages.length - 1];

        if (
          lastMessage.role !== 'user' ||
          lastMessage.content !== text
        ) {
          return res.status(400).json({
            success: false,
            error: 'El texto no coincide con el último mensaje del historial.'
          });
        }

        if (controller.signal.aborted) return;

        logLive('request_started', {
          messageCount: messages.length,
          conversationType
        });

        /*
         * Streaming real de LIRA.
         * El tipo de conversación se transmite al servicio.
         * La autorización administrativa se verifica en backend.
         */
        if (useSse) {
          if (
            typeof voiceService.streamCustomLlm !== 'function'
          ) {
            return res.status(503).json({
              success: false,
              error: 'El streaming de texto de LIRA todavía no está conectado.'
            });
          }

          startSse();

          await sendSse('start', {
            requestId,
            area,
            conversationType
          });

          const result = await voiceService.streamCustomLlm({
            messages,
            user: {
              uid: req.user.uid
            },
            area,
            groupId,
            conversationType,
            signal: controller.signal,
            onChunk: async chunk => {
              if (
                clientDisconnected ||
                controller.signal.aborted ||
                res.destroyed
              ) {
                return false;
              }

              if (
                typeof chunk !== 'string' ||
                !chunk
              ) {
                return true;
              }

              return sendSse('chunk', { chunk });
            }
          });

          if (
            clientDisconnected ||
            controller.signal.aborted ||
            res.destroyed
          ) {
            return;
          }

          const finalText =
            typeof result?.text === 'string'
              ? result.text.trim()
              : '';

          if (!finalText) {
            throw Object.assign(
              new Error('LIRA no generó una respuesta válida.'),
              { statusCode: 502 }
            );
          }

          await sendSse('done', {
            text: finalText
          });

          logLive('stream_completed', {
            responseCharacters: finalText.length,
            conversationType
          });

          return res.end();
        }

        /*
         * Respuesta JSON compatible con clientes anteriores.
         */
        if (useJson) {
          const completion = await voiceService.completeCustomLlm({
            messages,
            user: { uid: req.user.uid },
            area,
            groupId
          });

          if (
            clientDisconnected ||
            controller.signal.aborted ||
            res.destroyed
          ) {
            return;
          }

          const reply =
            completion?.choices?.[0]?.message?.content;

          if (typeof reply !== 'string' || !reply.trim()) {
            throw Object.assign(
              new Error('LIRA no generó una respuesta válida.'),
              { statusCode: 502 }
            );
          }

          return res.status(200).set({
            'Content-Type': 'application/json; charset=utf-8',
            'Cache-Control': 'no-store',
            'X-Content-Type-Options': 'nosniff'
          }).json({
            success: true,
            text: reply.trim()
          });
        }

        /*
         * Protocolo binario PCM anterior.
         * Se conserva para no romper clientes existentes.
         */
        if (useBinary) {
          const completion = await voiceService.completeCustomLlm({
            messages,
            user: { uid: req.user.uid },
            area,
            groupId
          });

          if (
            clientDisconnected ||
            controller.signal.aborted ||
            res.destroyed
          ) {
            return;
          }

          const reply =
            completion?.choices?.[0]?.message?.content;

          if (typeof reply !== 'string' || !reply.trim()) {
            throw Object.assign(
              new Error('LIRA no generó una respuesta válida.'),
              { statusCode: 502 }
            );
          }

          const normalizedReply = reply.trim();

          const metadata = Buffer.from(
            JSON.stringify({ text: normalizedReply }),
            'utf8'
          );

          const protocolHeader = Buffer.alloc(8);
          protocolHeader.write('LIRA', 0, 4, 'ascii');
          protocolHeader.writeUInt32BE(metadata.length, 4);

          startAudio();

          const headerSent = await write(
            Buffer.concat([protocolHeader, metadata])
          );

          if (
            !headerSent ||
            clientDisconnected ||
            controller.signal.aborted ||
            res.destroyed
          ) {
            return;
          }

          if (typeof voiceService.streamSpeech !== 'function') {
            throw Object.assign(
              new Error('El servicio de audio no está disponible.'),
              { statusCode: 503 }
            );
          }

          const audioResult = await voiceService.streamSpeech({
            text: normalizedReply,
            signal: controller.signal,
            onAudioChunk: async chunk => {
              if (
                clientDisconnected ||
                controller.signal.aborted ||
                res.destroyed
              ) {
                return false;
              }

              if (!Buffer.isBuffer(chunk) || chunk.length === 0) {
                throw new Error('Fragmento de audio no válido.');
              }

              audioBytesSent += chunk.length;
              return write(chunk);
            }
          });

          if (
            clientDisconnected ||
            controller.signal.aborted ||
            res.destroyed
          ) {
            return;
          }

          if (
            !audioResult ||
            audioResult.sampleRate !== 24000 ||
            audioResult.channels !== 1 ||
            audioResult.outputFormat !== 'pcm_24000' ||
            !Number.isSafeInteger(audioResult.bytesSent) ||
            audioResult.bytesSent <= 0 ||
            audioBytesSent <= 0
          ) {
            throw Object.assign(
              new Error('El audio generado no tiene un formato válido.'),
              { statusCode: 502 }
            );
          }

          logLive('binary_stream_completed', {
            audioBytesSent,
            sampleRate: audioResult.sampleRate
          });

          return res.end();
        }

        /*
         * Compatibilidad con el protocolo PCM legacy.
         */
        if (typeof voiceService.respondLive !== 'function') {
          return res.status(503).json({
            success: false,
            error: 'El servicio de conversación no está disponible.'
          });
        }

        const liveResult = await voiceService.respondLive({
          messages,
          user: { uid: req.user.uid },
          area,
          groupId,
          signal: controller.signal,
          onAudioChunk: async chunk => {
            if (
              clientDisconnected ||
              controller.signal.aborted ||
              res.destroyed
            ) {
              return false;
            }

            if (!Buffer.isBuffer(chunk) || chunk.length === 0) {
              throw new Error('Fragmento de audio no válido.');
            }

            startAudio();
            audioBytesSent += chunk.length;

            return write(chunk);
          }
        });

        if (
          clientDisconnected ||
          controller.signal.aborted ||
          res.destroyed
        ) {
          return;
        }

        if (
          !liveResult ||
          typeof liveResult.text !== 'string' ||
          !liveResult.text.trim() ||
          !liveResult.audio ||
          liveResult.audio.sampleRate !== 24000 ||
          liveResult.audio.channels !== 1 ||
          liveResult.audio.outputFormat !== 'pcm_24000' ||
          !Number.isSafeInteger(liveResult.audio.bytesSent) ||
          liveResult.audio.bytesSent <= 0 ||
          audioBytesSent <= 0
        ) {
          throw Object.assign(
            new Error('LIRA no generó una respuesta de audio válida.'),
            { statusCode: 502 }
          );
        }

        if (!responseStarted) {
          startAudio();
        }

        logLive('legacy_stream_completed', {
          audioBytesSent
        });

        return res.end();

      } catch (error) {
        if (
          clientDisconnected ||
          controller.signal.aborted ||
          res.destroyed
        ) {
          logLive('request_cancelled');
          return;
        }

        logLive('request_failed', {
          errorName: error.name || 'Error',
          errorMessage: String(
            error.message || 'Error desconocido'
          ).slice(0, 300)
        });

        if (useSse && responseStarted && !res.destroyed) {
          try {
            await sendSse('error', {
              error: error.message || 'No se pudo completar la respuesta.'
            });
            return res.end();
          } catch {
            return;
          }
        }

        if (responseStarted || res.headersSent) {
          return res.destroy(error);
        }

        return next(error);
      } finally {
        res.removeListener('close', onClose);
        req.removeListener('aborted', onAborted);
      }
    }
  );

  /*
   * Puente compatible con el formato OpenAI usado por el proveedor
   * de conversación de voz.
   */
  router.post(
    '/v1/chat/completions',
    express.json({ limit: '1mb' }),
    async (req, res, next) => {
      try {
        if (
          typeof customLlmApiToken !== 'string' ||
          !customLlmApiToken.trim()
        ) {
          return res.status(503).json({
            error: {
              message: 'El puente de voz no está configurado.'
            }
          });
        }

        if (
          !verifyApiToken(
            req.headers.authorization,
            customLlmApiToken
          )
        ) {
          return res.status(401).json({
            error: {
              message: 'Autenticación no válida.'
            }
          });
        }

        if (!isValidSecret(voiceSessionSecret)) {
          return res.status(503).json({
            error: {
              message: 'La sesión de voz no está configurada.'
            }
          });
        }

        const body = req.body || {};
        const extra =
          body.elevenlabs_extra_body ||
          body.extra_body ||
          {};

        const sessionToken =
          body.lira_voice_session_token ||
          extra.lira_voice_session_token;

        if (
          typeof sessionToken !== 'string' ||
          !sessionToken.trim()
        ) {
          return res.status(401).json({
            error: {
              message: 'La sesión de voz no está autenticada.'
            }
          });
        }

        const claims = verifyVoiceSession(
          sessionToken,
          voiceSessionSecret
        );

        if (!claims) {
          return res.status(401).json({
            error: {
              message: 'La sesión de voz no es válida o expiró.'
            }
          });
        }

        if (
          !Array.isArray(body.messages) ||
          body.messages.length === 0 ||
          body.messages.length > LIVE_MAX_HISTORY_MESSAGES
        ) {
          return res.status(400).json({
            error: {
              message: 'El historial de conversación no es válido.'
            }
          });
        }

        const completion = await voiceService.completeCustomLlm({
          messages: body.messages,
          user: { uid: claims.sub },
          area: claims.area,
          groupId: claims.groupId
        });

        const reply =
          completion?.choices?.[0]?.message?.content;

        if (typeof reply !== 'string' || !reply.trim()) {
          throw Object.assign(
            new Error('LIRA no generó una respuesta válida.'),
            { statusCode: 502 }
          );
        }

        const created = Math.floor(Date.now() / 1000);
        const id = `chatcmpl-lira-${crypto.randomUUID()}`;

        res.status(200).set({
          'Content-Type': 'text/event-stream; charset=utf-8',
          'Cache-Control': 'no-cache, no-transform',
          Connection: 'keep-alive',
          'X-Accel-Buffering': 'no'
        });

        res.flushHeaders?.();

        const sendEvent = data => {
          res.write(`data: ${JSON.stringify(data)}\n\n`);
        };

        sendEvent({
          id,
          object: 'chat.completion.chunk',
          created,
          model: 'lira',
          choices: [{
            index: 0,
            delta: { role: 'assistant' },
            finish_reason: null
          }]
        });

        sendEvent({
          id,
          object: 'chat.completion.chunk',
          created,
          model: 'lira',
          choices: [{
            index: 0,
            delta: { content: reply.trim() },
            finish_reason: null
          }]
        });

        sendEvent({
          id,
          object: 'chat.completion.chunk',
          created,
          model: 'lira',
          choices: [{
            index: 0,
            delta: {},
            finish_reason: 'stop'
          }]
        });

        res.write('data: [DONE]\n\n');
        return res.end();

      } catch (error) {
        return next(error);
      }
    }
  );

  router.use((error, req, res, next) => {
    if (res.headersSent) {
      return next(error);
    }

    const statusCode =
      Number.isInteger(error.statusCode)
        ? error.statusCode
        : error.type === 'entity.too.large'
          ? 413
          : 500;

    const message =
      statusCode === 413
        ? 'El archivo enviado supera el tamaño permitido.'
        : error.message ||
          'No se pudo completar la solicitud de LIRA.';

    return res.status(statusCode).json({
      success: false,
      error: message
    });
  });

  return router;
}

function isValidSecret(secret) {
  return (
    typeof secret === 'string' &&
    Buffer.byteLength(secret, 'utf8') >= 32
  );
}

function signVoiceSession(claims, secret) {
  const header = {
    alg: 'HS256',
    typ: 'JWT'
  };

  const encodedHeader = Buffer
    .from(JSON.stringify(header))
    .toString('base64url');

  const encodedPayload = Buffer
    .from(JSON.stringify(claims))
    .toString('base64url');

  const unsignedToken =
    `${encodedHeader}.${encodedPayload}`;

  const signature = crypto
    .createHmac('sha256', secret)
    .update(unsignedToken)
    .digest('base64url');

  return `${unsignedToken}.${signature}`;
}

function verifyVoiceSession(token, secret) {
  try {
    if (
      typeof token !== 'string' ||
      token.length > 8192 ||
      !isValidSecret(secret)
    ) {
      return null;
    }

    const parts = token.split('.');

    if (parts.length !== 3) return null;

    const [encodedHeader, encodedPayload, receivedSignature] =
      parts;

    const unsignedToken =
      `${encodedHeader}.${encodedPayload}`;

    const expectedSignature = crypto
      .createHmac('sha256', secret)
      .update(unsignedToken)
      .digest();

    const actualSignature = Buffer.from(
      receivedSignature,
      'base64url'
    );

    if (
      actualSignature.length !== expectedSignature.length ||
      !crypto.timingSafeEqual(
        actualSignature,
        expectedSignature
      )
    ) {
      return null;
    }

    const header = JSON.parse(
      Buffer.from(encodedHeader, 'base64url').toString('utf8')
    );

    const claims = JSON.parse(
      Buffer.from(encodedPayload, 'base64url').toString('utf8')
    );

    if (
      header.alg !== 'HS256' ||
      header.typ !== 'JWT' ||
      claims.aud !== VOICE_SESSION_AUDIENCE ||
      typeof claims.sub !== 'string' ||
      !claims.sub.trim() ||
      !['informatica', 'groups'].includes(claims.area) ||
      !Number.isInteger(claims.iat) ||
      !Number.isInteger(claims.exp) ||
      typeof claims.jti !== 'string'
    ) {
      return null;
    }

    const now = Math.floor(Date.now() / 1000);

    if (
      claims.iat > now + 30 ||
      claims.exp <= now ||
      claims.exp <= claims.iat ||
      claims.exp - claims.iat > MAX_VOICE_SESSION_TTL_SECONDS
    ) {
      return null;
    }

    if (claims.area === 'groups') {
      if (
        typeof claims.groupId !== 'string' ||
        !claims.groupId.trim() ||
        claims.groupId.length > 200
      ) {
        return null;
      }
    } else if (claims.groupId !== null) {
      return null;
    }

    return claims;
  } catch {
    return null;
  }
}

function verifyApiToken(authorization, expectedToken) {
  if (
    typeof authorization !== 'string' ||
    typeof expectedToken !== 'string'
  ) {
    return false;
  }

  const match = authorization.match(/^Bearer\s+(.+)$/i);
  const receivedToken = match ? match[1] : authorization;

  const received = Buffer.from(receivedToken.trim(), 'utf8');
  const expected = Buffer.from(expectedToken.trim(), 'utf8');

  if (
    received.length === 0 ||
    received.length !== expected.length
  ) {
    return false;
  }

  return crypto.timingSafeEqual(received, expected);
}

function sanitizeFilename(value) {
  if (typeof value !== 'string' || !value.trim()) {
    return 'lira-audio.webm';
  }

  const filename = value
    .split(/[\\/]/)
    .pop()
    .replace(/[^a-zA-Z0-9._-]/g, '_')
    .slice(0, 100);

  return filename || 'lira-audio.webm';
}

module.exports = {
  createVoiceRouter
};
