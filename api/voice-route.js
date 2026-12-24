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
            error: 'El proveedor de conversación de ElevenLabs no está configurado.'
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
        const requestedGroupId = body.groupId;

        if (!['informatica', 'groups'].includes(area)) {
          return res.status(400).json({
            success: false,
            error: 'El área solicitada no es válida.'
          });
        }

        let groupId = null;

        if (area === 'groups') {
          if (
            typeof requestedGroupId !== 'string' ||
            !requestedGroupId.trim() ||
            requestedGroupId.length > 200
          ) {
            return res.status(400).json({
              success: false,
              error: 'El identificador del grupo no es válido.'
            });
          }

          groupId = requestedGroupId.trim();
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
          const error = new Error(
            'ElevenLabs no devolvió un token de conversación válido.'
          );

          error.statusCode = 502;
          throw error;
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

        const filename = sanitizeFilename(
          req.headers['x-audio-filename']
        );

        const durationHeader = req.headers['x-audio-duration'];

        const durationSeconds =
          durationHeader === undefined
            ? undefined
            : Number(durationHeader);

        const result = await voiceService.transcribe({
          audio: req.body,
          filename,
          contentType: req.headers['content-type'] || '',
          durationSeconds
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
   * LIRA LIVE:
   * - El teléfono reconoce la voz localmente.
   * - Railway consulta el cerebro de LIRA.
   * - ElevenLabs transmite audio PCM progresivamente.
   * - La desconexión del teléfono cancela la generación.
   *
   * El protocolo binario se activa cuando Android solicita:
   * Accept: application/vnd.lira.live
   *
   * Los clientes anteriores conservan la respuesta PCM directa.
   */
  router.post(
    '/live',
    requireAuth,
    express.json({ limit: '1mb' }),
    async (req, res, next) => {
      const controller = new AbortController();

      let responseStarted = false;
      let clientDisconnected = false;
      let audioBytesReceived = 0;
      let audioBytesWritten = 0;
      let audioBytesSent = 0;
      const liveRequestId = crypto.randomUUID();

      const useBinaryProtocol = String(
        req.headers.accept || ''
      ).includes('application/vnd.lira.live');

      const logLive = (event, details = {}) => {
        console.info('[LIRA LIVE]', JSON.stringify({
          requestId: liveRequestId,
          event,
          area: req.body?.area || 'informatica',
          protocol: useBinaryProtocol ? 'binary' : 'legacy',
          ...details
        }));
      };

      const cancelGeneration = () => {
        if (!controller.signal.aborted) {
          controller.abort();
        }
      };

      const handleResponseClose = () => {
        if (!res.writableEnded) {
          clientDisconnected = true;
          cancelGeneration();
        }
      };

      const handleRequestAborted = () => {
        clientDisconnected = true;
        cancelGeneration();
      };

      const writeWithBackpressure = chunk => {
        if (
          clientDisconnected ||
          controller.signal.aborted ||
          res.destroyed
        ) {
          return Promise.resolve(false);
        }

        if (res.write(chunk)) {
          return Promise.resolve(true);
        }

        return new Promise((resolve, reject) => {
          const cleanup = () => {
            res.removeListener('drain', handleDrain);
            res.removeListener('close', handleClose);
            res.removeListener('error', handleError);
          };

          const handleDrain = () => {
            cleanup();
            resolve(true);
          };

          const handleClose = () => {
            cleanup();
            resolve(false);
          };

          const handleError = error => {
            cleanup();
            reject(error);
          };

          res.once('drain', handleDrain);
          res.once('close', handleClose);
          res.once('error', handleError);

          if (res.destroyed || controller.signal.aborted) {
            cleanup();
            resolve(false);
          }
        });
      };

      const startAudioResponse = () => {
        if (responseStarted) {
          return;
        }

        responseStarted = true;
        res.status(200);

        res.set({
          'Content-Type': useBinaryProtocol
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

      res.on('close', handleResponseClose);
      req.on('aborted', handleRequestAborted);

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

        if (!['informatica', 'groups'].includes(area)) {
          return res.status(400).json({
            success: false,
            error: 'El área solicitada no es válida.'
          });
        }

        let groupId = null;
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
            error: 'El texto reconocido está vacío o supera el límite permitido.'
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
              error: 'Un mensaje del historial supera el límite permitido.'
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
            error: 'El texto enviado no coincide con el último mensaje del historial.'
          });
        }

        if (clientDisconnected || controller.signal.aborted) {
          return;
        }

        const useTextProtocol = String(
          req.headers.accept || ''
        ).includes('application/json');

        if (useTextProtocol) {
          logLive('brain_request_started', {
            messageCount: messages.length,
            protocol: 'text'
          });

          const completion = await voiceService.completeCustomLlm({
            messages,
            user: {
              uid: req.user.uid
            },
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

          logLive('brain_reply_ready', {
            replyCharacters: normalizedReply.length,
            protocol: 'text'
          });

          return res.status(200).set({
            'Content-Type': 'application/json; charset=utf-8',
            'Cache-Control': 'no-store',
            'X-Content-Type-Options': 'nosniff'
          }).json({
            success: true,
            text: normalizedReply
          });
        }

        if (useBinaryProtocol) {
          logLive('brain_request_started', {
            messageCount: messages.length
          });

          const completion = await voiceService.completeCustomLlm({
            messages,
            user: {
              uid: req.user.uid
            },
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

          logLive('brain_reply_ready', {
            replyCharacters: normalizedReply.length
          });

          const metadata = Buffer.from(
            JSON.stringify({
              text: normalizedReply
            }),
            'utf8'
          );

          const protocolHeader = Buffer.alloc(8);
          protocolHeader.write('LIRA', 0, 4, 'ascii');
          protocolHeader.writeUInt32BE(metadata.length, 4);

          startAudioResponse();

          const headerSent = await writeWithBackpressure(
            Buffer.concat([
              protocolHeader,
              metadata
            ])
          );

          if (
            !headerSent ||
            clientDisconnected ||
            controller.signal.aborted ||
            res.destroyed
          ) {
            return;
          }

          logLive('tts_stream_started', {
            textCharacters: normalizedReply.length
          });

          const audioResult = await voiceService.streamSpeech({
            text: normalizedReply,
            signal: controller.signal,
            onAudioChunk: async chunk => {
              if (
                clientDisconnected ||
                controller.signal.aborted ||
                res.destroyed
              ) {
                return;
              }

              if (!Buffer.isBuffer(chunk) || chunk.length === 0) {
                throw new Error(
                  'El proveedor de voz entregó un fragmento de audio no válido.'
                );
              }

              audioBytesReceived += chunk.length;

              const written = await writeWithBackpressure(chunk);

              if (written) {
                audioBytesWritten += chunk.length;
              } else if (!controller.signal.aborted) {
                cancelGeneration();
              }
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
            audioBytesReceived <= 0 ||
            audioBytesWritten <= 0
          ) {
            logLive('tts_stream_invalid_result', {
              providerBytesSent: audioResult?.bytesSent ?? null,
              pcmBytesReceived: audioBytesReceived,
              pcmBytesWritten: audioBytesWritten,
              sampleRate: audioResult?.sampleRate ?? null,
              channels: audioResult?.channels ?? null,
              outputFormat: audioResult?.outputFormat ?? null
            });

            throw Object.assign(
              new Error(
                'El formato de audio generado no es compatible con LIRA LIVE.'
              ),
              { statusCode: 502 }
            );
          }

          logLive('tts_stream_completed', {
            providerBytesSent: audioResult.bytesSent,
            pcmBytesReceived: audioBytesReceived,
            pcmBytesWritten: audioBytesWritten,
            sampleRate: audioResult.sampleRate,
            channels: audioResult.channels,
            outputFormat: audioResult.outputFormat
          });

          return res.end();
        }

        /*
         * Compatibilidad con el contrato anterior y las pruebas:
         * respondLive coordina el cerebro y la voz en un solo turno.
         * Los fragmentos PCM se envían directamente al cliente.
         */
        if (typeof voiceService.respondLive !== 'function') {
          return res.status(503).json({
            success: false,
            error: 'El servicio de conversación LIRA LIVE no está conectado.'
          });
        }

        const liveResult = await voiceService.respondLive({
          messages,
          user: {
            uid: req.user.uid
          },
          area,
          groupId,
          signal: controller.signal,
          onAudioChunk: async chunk => {
            if (
              clientDisconnected ||
              controller.signal.aborted ||
              res.destroyed
            ) {
              return;
            }

            if (!Buffer.isBuffer(chunk) || chunk.length === 0) {
              throw new Error(
                'El proveedor de voz entregó un fragmento de audio no válido.'
              );
            }

            startAudioResponse();
            audioBytesSent += chunk.length;

            const written = await writeWithBackpressure(chunk);

            if (!written && !controller.signal.aborted) {
              cancelGeneration();
            }
          }
        });

        if (
          clientDisconnected ||
          controller.signal.aborted ||
          res.destroyed
        ) {
          return;
        }

        const audioResult = liveResult && liveResult.audio;

        if (
          !liveResult ||
          typeof liveResult.text !== 'string' ||
          !liveResult.text.trim() ||
          !audioResult ||
          audioResult.sampleRate !== 24000 ||
          audioResult.channels !== 1 ||
          audioResult.outputFormat !== 'pcm_24000' ||
          !Number.isSafeInteger(audioResult.bytesSent) ||
          audioResult.bytesSent <= 0 ||
          audioBytesSent <= 0
        ) {
          throw Object.assign(
            new Error(
              'El servicio no generó una respuesta PCM válida para LIRA LIVE.'
            ),
            { statusCode: 502 }
          );
        }

        if (!responseStarted) {
          startAudioResponse();
        }

        return res.end();
      } catch (error) {
        if (
          clientDisconnected ||
          controller.signal.aborted ||
          res.destroyed
        ) {
          logLive('request_cancelled', {
            clientDisconnected,
            responseDestroyed: res.destroyed,
            errorName: error.name || 'Error',
            errorCode: error.code || null,
            pcmBytesReceived: audioBytesReceived,
            pcmBytesWritten: audioBytesWritten
          });
          return;
        }

        logLive('request_failed', {
          stage: responseStarted ? 'after_response_started' : 'before_response_started',
          responseHeadersSent: res.headersSent,
          httpStatus: Number.isInteger(error.statusCode) ? error.statusCode : null,
          errorName: error.name || 'Error',
          errorCode: error.code || null,
          errorMessage: String(error.message || 'Unknown error').slice(0, 500),
          pcmBytesReceived: audioBytesReceived,
          pcmBytesWritten: audioBytesWritten
        });

        if (responseStarted || res.headersSent) {
          return res.destroy(error);
        }

        return next(error);
      } finally {
        res.removeListener('close', handleResponseClose);
        req.removeListener('aborted', handleRequestAborted);
      }
    }
  );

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
              message: 'El puente de voz todavía no está configurado.'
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
              message: 'Autenticación del servicio no válida.'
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

        const voiceSessionToken =
          body.lira_voice_session_token ||
          extra.lira_voice_session_token;

        if (
          typeof voiceSessionToken !== 'string' ||
          !voiceSessionToken.trim()
        ) {
          return res.status(401).json({
            error: {
              message: 'La sesión de voz no está autenticada.'
            }
          });
        }

        const claims = verifyVoiceSession(
          voiceSessionToken,
          voiceSessionSecret
        );

        if (!claims) {
          return res.status(401).json({
            error: {
              message: 'La sesión de voz no es válida o ha expirado.'
            }
          });
        }

        if (
          !Array.isArray(body.messages) ||
          body.messages.length === 0
        ) {
          return res.status(400).json({
            error: {
              message: 'La conversación no contiene mensajes válidos.'
            }
          });
        }

        const completion = await voiceService.completeCustomLlm({
          messages: body.messages,
          user: {
            uid: claims.sub
          },
          area: claims.area,
          groupId: claims.groupId
        });

        const reply =
          completion?.choices?.[0]?.message?.content;

        if (typeof reply !== 'string' || !reply.trim()) {
          const error = new Error(
            'LIRA no generó una respuesta válida.'
          );

          error.statusCode = 502;
          throw error;
        }

        const created = Math.floor(Date.now() / 1000);
        const id = `chatcmpl-lira-${crypto.randomUUID()}`;
        const model = 'lira';

        res.status(200);

        res.set({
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
          model,
          choices: [{
            index: 0,
            delta: {
              role: 'assistant'
            },
            finish_reason: null
          }]
        });

        sendEvent({
          id,
          object: 'chat.completion.chunk',
          created,
          model,
          choices: [{
            index: 0,
            delta: {
              content: reply.trim()
            },
            finish_reason: null
          }]
        });

        sendEvent({
          id,
          object: 'chat.completion.chunk',
          created,
          model,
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
        : statusCode >= 500
          ? error.message || 'No se pudo completar la solicitud de voz de LIRA.'
          : error.message || 'La solicitud no es válida.';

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
      token.length > 8192
    ) {
      return null;
    }

    const parts = token.split('.');

    if (parts.length !== 3) {
      return null;
    }

    const [encodedHeader, encodedPayload, receivedSignature] =
      parts;

    if (
      !encodedHeader ||
      !encodedPayload ||
      !receivedSignature
    ) {
      return null;
    }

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

/*
 * Acepta los dos formatos:
 * Authorization: Bearer TOKEN
 * Authorization: TOKEN
 */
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
