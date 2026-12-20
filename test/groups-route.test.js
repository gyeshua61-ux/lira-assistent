'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const express = require('express');
const { once } = require('node:events');

let server;
let baseUrl;
let tempRoot;

async function request(method, route, userId, body) {
  const headers = {};

  if (userId) {
    headers['x-test-user'] = userId;
  }

  if (body !== undefined) {
    headers['content-type'] = 'application/json';
  }

  const response = await fetch(`${baseUrl}${route}`, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body)
  });

  let payload = {};

  try {
    payload = await response.json();
  } catch {
    payload = {};
  }

  return {
    status: response.status,
    body: payload
  };
}

async function createGroupAndInitialize() {
  const created = await request(
    'POST',
    '/api/groups',
    'owner-1',
    {
      name: 'Comunidad de prueba',
      description: 'Pruebas HTTP de LIRA Grupos'
    }
  );

  assert.equal(created.status, 201);
  assert.equal(created.body.success, true);

  const groupId = created.body.result.id;
  assert.ok(groupId);

  const joinRequest = await request(
    'POST',
    `/api/groups/${groupId}/join-requests`,
    'member-1'
  );

  assert.equal(joinRequest.status, 201);
  assert.equal(joinRequest.body.success, true);

  const approved = await request(
    'POST',
    `/api/groups/${groupId}/join-requests/${joinRequest.body.result.id}/review`,
    'owner-1',
    { decision: 'approved' }
  );

  assert.equal(approved.status, 200);
  assert.equal(approved.body.success, true);

  const initialized = await request(
    'POST',
    `/api/groups/${groupId}/lira/initialize`,
    'owner-1'
  );

  assert.equal(initialized.status, 201);
  assert.equal(initialized.body.success, true);
  assert.equal(initialized.body.result.enabled, true);

  return groupId;
}

test.before(async () => {
  tempRoot = fs.mkdtempSync(
    path.join(os.tmpdir(), 'lira-groups-route-')
  );

  process.env.LIRA_GROUPS_DIR = path.join(
    tempRoot,
    'groups'
  );

  process.env.LIRA_MEMORY_DIR = path.join(
    tempRoot,
    'memory'
  );

  process.env.LIRA_GROUP_ASSISTANT_DIR = path.join(
    tempRoot,
    'assistant'
  );

  // Autenticación simulada: el usuario de prueba procede
  // exclusivamente del encabezado controlado por este test.
  const authPath = require.resolve('../api/auth');

  require.cache[authPath] = {
    id: authPath,
    filename: authPath,
    loaded: true,
    exports: {
      requireAuth(req, res, next) {
        const uid = req.headers['x-test-user'];

        if (typeof uid !== 'string' || !uid.trim()) {
          return res.status(401).json({
            success: false,
            error: 'No autenticado.'
          });
        }

        req.user = { uid: uid.trim() };
        return next();
      },

      getFirebaseApp() {
        return {};
      }
    }
  };

  // Firestore simulado para que la prueba no dependa
  // de credenciales ni de un proyecto Firebase externo.
  const firestorePath = require.resolve(
    'firebase-admin/firestore'
  );

  require.cache[firestorePath] = {
    id: firestorePath,
    filename: firestorePath,
    loaded: true,
    exports: {
      getFirestore() {
        return {
          collection() {
            return {
              doc(userId) {
                return {
                  async get() {
                    return {
                      id: userId,
                      exists: true,
                      data() {
                        return {
                          displayName: `Usuario ${userId}`,
                          liraId: userId
                        };
                      }
                    };
                  }
                };
              }
            };
          }
        };
      }
    }
  };

  // Respuesta controlada del motor de IA. El test verifica
  // la integración HTTP sin depender de proveedores externos.
  const aiPath = require.resolve('../brain/ai-client');

  require.cache[aiPath] = {
    id: aiPath,
    filename: aiPath,
    loaded: true,
    exports: {
      async askAI(message) {
        return `Respuesta de prueba: ${message}`;
      }
    }
  };

  const groupsRouter = require('../api/groups-route');

  const app = express();
  app.use(express.json());
  app.use('/api', groupsRouter);

  server = app.listen(0);
  await once(server, 'listening');

  const address = server.address();
  baseUrl = `http://127.0.0.1:${address.port}`;
});

test.after(async () => {
  if (server) {
    await new Promise((resolve, reject) => {
      server.close(error => {
        if (error) reject(error);
        else resolve();
      });
    });
  }

  if (tempRoot) {
    fs.rmSync(tempRoot, {
      recursive: true,
      force: true
    });
  }
});

test('integración HTTP de LIRA Grupos', async t => {
  await t.test(
    'guarda el mensaje del miembro y la respuesta de LIRA en #lira',
    async () => {
      const groupId = await createGroupAndInitialize();

      const sent = await request(
        'POST',
        `/api/groups/${groupId}/lira/messages`,
        'member-1',
        { message: '¿Qué podemos organizar?' }
      );

      assert.equal(sent.status, 200);
      assert.equal(sent.body.success, true);
      assert.equal(
        sent.body.result.reply,
        'Respuesta de prueba: ¿Qué podemos organizar?'
      );

      const history = await request(
        'GET',
        `/api/groups/${groupId}/messages?channel=lira`,
        'member-1'
      );

      assert.equal(history.status, 200);
      assert.equal(history.body.success, true);
      assert.equal(history.body.result.length, 2);

      assert.equal(
        history.body.result[0].userId,
        'member-1'
      );
      assert.equal(
        history.body.result[0].message,
        '¿Qué podemos organizar?'
      );

      assert.equal(
        history.body.result[1].userId,
        'lira-assistant'
      );
      assert.equal(
        history.body.result[1].author,
        'LIRA'
      );
      assert.equal(
        history.body.result[1].message,
        'Respuesta de prueba: ¿Qué podemos organizar?'
      );
    }
  );

  await t.test(
    'mantiene separado el historial administrativo del canal público',
    async () => {
      const groupId = await createGroupAndInitialize();

      const publicMessage = await request(
        'POST',
        `/api/groups/${groupId}/lira/messages`,
        'member-1',
        { message: 'Mensaje visible para el grupo.' }
      );

      assert.equal(publicMessage.status, 200);

      const adminMessage = await request(
        'POST',
        `/api/groups/${groupId}/lira/admin/messages`,
        'owner-1',
        { message: 'Instrucción privada de administración.' }
      );

      assert.equal(adminMessage.status, 200);
      assert.equal(adminMessage.body.success, true);

      const publicHistory = await request(
        'GET',
        `/api/groups/${groupId}/messages?channel=lira`,
        'member-1'
      );

      assert.equal(publicHistory.status, 200);

      const publicText = publicHistory.body.result
        .map(item => item.message)
        .join('\n');

      assert.match(
        publicText,
        /Mensaje visible para el grupo/
      );

      assert.doesNotMatch(
        publicText,
        /Instrucción privada de administración/
      );

      const adminHistory = await request(
        'GET',
        `/api/groups/${groupId}/lira/admin/messages`,
        'owner-1'
      );

      assert.equal(adminHistory.status, 200);
      assert.equal(adminHistory.body.success, true);
      assert.ok(Array.isArray(adminHistory.body.result));

      const adminText = adminHistory.body.result
        .map(item => item.content)
        .join('\n');

      assert.match(
        adminText,
        /Instrucción privada de administración/
      );
    }
  );

  await t.test(
    'bloquea a un miembro normal en el historial y conversación administrativa',
    async () => {
      const groupId = await createGroupAndInitialize();

      const history = await request(
        'GET',
        `/api/groups/${groupId}/lira/admin/messages`,
        'member-1'
      );

      assert.equal(history.status, 403);
      assert.equal(history.body.success, false);

      const message = await request(
        'POST',
        `/api/groups/${groupId}/lira/admin/messages`,
        'member-1',
        { message: 'Intento de acceso administrativo.' }
      );

      assert.equal(message.status, 403);
      assert.equal(message.body.success, false);
    }
  );

  // La segunda parte continúa dentro de este mismo test.
    await t.test(
    'permite autorizar y retirar administradores de LIRA sin expulsarlos del grupo',
    async () => {
      const groupId = await createGroupAndInitialize();

      const added = await request(
        'POST',
        `/api/groups/${groupId}/lira/admins`,
        'owner-1',
        { newAdminId: 'member-1' }
      );

      assert.equal(added.status, 201);
      assert.equal(added.body.success, true);
      assert.ok(
        added.body.result.admins.includes('member-1')
      );

      const adminMessage = await request(
        'POST',
        `/api/groups/${groupId}/lira/admin/messages`,
        'member-1',
        { message: 'Ahora tengo autorización.' }
      );

      assert.equal(adminMessage.status, 200);
      assert.equal(adminMessage.body.success, true);

      const removed = await request(
        'DELETE',
        `/api/groups/${groupId}/lira/admins/member-1`,
        'owner-1'
      );

      assert.equal(removed.status, 200);
      assert.equal(removed.body.success, true);
      assert.ok(
        !removed.body.result.admins.includes('member-1')
      );

      const deniedAdminMessage = await request(
        'POST',
        `/api/groups/${groupId}/lira/admin/messages`,
        'member-1',
        { message: 'Ya no tengo autorización.' }
      );

      assert.equal(deniedAdminMessage.status, 403);

      // Retirar el permiso de LIRA no elimina la membresía.
      const publicMessage = await request(
        'POST',
        `/api/groups/${groupId}/lira/messages`,
        'member-1',
        { message: 'Sigo participando en el canal público.' }
      );

      assert.equal(publicMessage.status, 200);
      assert.equal(publicMessage.body.success, true);
    }
  );

  await t.test(
    'bloquea a usuarios que no pertenecen a la comunidad',
    async () => {
      const groupId = await createGroupAndInitialize();

      const history = await request(
        'GET',
        `/api/groups/${groupId}/messages?channel=lira`,
        'outsider-1'
      );

      assert.equal(history.status, 403);
      assert.equal(history.body.success, false);

      const message = await request(
        'POST',
        `/api/groups/${groupId}/lira/messages`,
        'outsider-1',
        { message: 'No pertenezco a este grupo.' }
      );

      assert.equal(message.status, 403);
      assert.equal(message.body.success, false);
    }
  );

  await t.test(
    'rechaza mensajes vacíos e identificadores administrativos inválidos',
    async () => {
      const groupId = await createGroupAndInitialize();

      const blankMessage = await request(
        'POST',
        `/api/groups/${groupId}/lira/messages`,
        'member-1',
        { message: '   ' }
      );

      assert.equal(blankMessage.status, 400);
      assert.equal(blankMessage.body.success, false);

      const blankAdmin = await request(
        'POST',
        `/api/groups/${groupId}/lira/admins`,
        'owner-1',
        { newAdminId: '   ' }
      );

      assert.equal(blankAdmin.status, 400);
      assert.equal(blankAdmin.body.success, false);

      // El canal #lira no puede saltarse su ruta específica.
      const genericMessage = await request(
        'POST',
        `/api/groups/${groupId}/messages`,
        'member-1',
        {
          channelId: 'lira',
          message: 'Intento de usar la ruta genérica.'
        }
      );

      assert.equal(genericMessage.status, 400);
      assert.equal(genericMessage.body.success, false);
    }
  );

  await t.test(
    'rechaza solicitudes HTTP sin autenticación',
    async () => {
      const response = await request(
        'GET',
        '/api/groups/mine',
        null
      );

      assert.equal(response.status, 401);
      assert.equal(response.body.success, false);
    }
  );
});
