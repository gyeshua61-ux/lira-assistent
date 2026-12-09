
'use strict';

const fs = require('fs').promises;
const path = require('path');
const crypto = require('crypto');

const GROUPS_DIR = path.resolve(
  process.env.LIRA_GROUPS_DIR ||
  path.join(
    process.env.LIRA_MEMORY_DIR || '/data/memory',
    '..',
    'groups'
  )
);

const GROUPS_FILE = path.join(GROUPS_DIR, 'groups.json');
const MAX_GROUPS_PER_OWNER = 50;
const MAX_NAME_LENGTH = 80;
const MAX_DESCRIPTION_LENGTH = 500;

let writeQueue = Promise.resolve();

function validateUserId(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.trim().length > 128
  ) {
    throw new Error('Se necesita una cuenta LIRA válida.');
  }

  return userId.trim();
}

function validateGroupId(groupId) {
  if (
    typeof groupId !== 'string' ||
    !/^[a-f0-9-]{36}$/i.test(groupId)
  ) {
    throw new Error('La comunidad solicitada no es válida.');
  }

  return groupId;
}

function cleanText(value, maxLength, fieldName, required = false) {
  if (typeof value !== 'string') {
    if (required) {
      throw new Error(`${fieldName} no es válido.`);
    }

    return '';
  }

  const clean = value.trim();

  if (required && !clean) {
    throw new Error(`${fieldName} es obligatorio.`);
  }

  if (clean.length > maxLength) {
    throw new Error(`${fieldName} es demasiado largo.`);
  }

  return clean;
}

async function ensureStorage() {
  await fs.mkdir(GROUPS_DIR, {
    recursive: true,
    mode: 0o700
  });

  const stats = await fs.lstat(GROUPS_DIR);

  if (stats.isSymbolicLink() || !stats.isDirectory()) {
    throw new Error('El almacenamiento de comunidades no es válido.');
  }

  await fs.chmod(GROUPS_DIR, 0o700);
}

async function readStore() {
  await ensureStorage();

  try {
    const content = await fs.readFile(GROUPS_FILE, 'utf8');
    const store = JSON.parse(content);

    if (
      !store ||
      store.version !== 1 ||
      !Array.isArray(store.groups)
    ) {
      throw new Error('El almacenamiento de comunidades está dañado.');
    }

    return store;
  } catch (error) {
    if (error.code === 'ENOENT') {
      return {
        version: 1,
        groups: []
      };
    }

    throw error;
  }
}

async function writeStore(store) {
  const temporaryFile =
    `${GROUPS_FILE}.${crypto.randomUUID()}.tmp`;

  try {
    await fs.writeFile(
      temporaryFile,
      JSON.stringify(store, null, 2),
      {
        encoding: 'utf8',
        flag: 'wx',
        mode: 0o600
      }
    );

    await fs.rename(temporaryFile, GROUPS_FILE);
    await fs.chmod(GROUPS_FILE, 0o600);
  } catch (error) {
    await fs.rm(temporaryFile, { force: true }).catch(() => {});
    throw error;
  }
}

async function updateStore(operation) {
  const currentOperation = writeQueue
    .catch(() => {})
    .then(async () => {
      const store = await readStore();
      const result = await operation(store);
      await writeStore(store);
      return result;
    });

  writeQueue = currentOperation;

  return currentOperation;
}

async function readOperation(operation) {
  const currentOperation = writeQueue
    .catch(() => {})
    .then(async () => {
      const store = await readStore();
      return operation(store);
    });

  writeQueue = currentOperation;

  return currentOperation;
}

function findGroup(store, groupId) {
  const group = store.groups.find(item => item.id === groupId);

  if (!group) {
    throw new Error('La comunidad no existe.');
  }

  return group;
}

function requireMember(group, userId) {
  const member = group.members.find(item => item.userId === userId);

  if (!member) {
    throw new Error('No perteneces a esta comunidad.');
  }

  return member;
}

function requireManager(group, userId) {
  const member = requireMember(group, userId);

  if (!['OWNER', 'ADMIN'].includes(member.role)) {
    throw new Error('No tienes permisos para administrar esta comunidad.');
  }

  return member;
}

function groupSummary(group) {
  return {
    id: group.id,
    name: group.name,
    description: group.description,
    visibility: group.visibility,
    memberCount: group.members.length,
    createdAt: group.createdAt
  };
}

function invitationSummary(invitation, group) {
  return {
    id: invitation.id,
    groupId: group.id,
    groupName: group.name,
    groupDescription: group.description,
    invitedBy: invitation.invitedBy,
    createdAt: invitation.createdAt
  };
}

async function createGroup(userId, {
  name,
  description = '',
  visibility = 'public'
} = {}) {
  const ownerId = validateUserId(userId);
  const cleanName = cleanText(name, MAX_NAME_LENGTH, 'El nombre', true);
  const cleanDescription = cleanText(
    description,
    MAX_DESCRIPTION_LENGTH,
    'La descripción'
  );

  if (!['public', 'private'].includes(visibility)) {
    throw new Error('La visibilidad seleccionada no es válida.');
  }

  return updateStore(store => {
    const ownedGroups = store.groups.filter(group =>
      group.ownerId === ownerId
    );

    if (ownedGroups.length >= MAX_GROUPS_PER_OWNER) {
      throw new Error('Has alcanzado el límite de comunidades creadas.');
    }

    const now = new Date().toISOString();

    const group = {
      id: crypto.randomUUID(),
      name: cleanName,
      description: cleanDescription,
      visibility,
      ownerId,
      members: [
        {
          userId: ownerId,
          role: 'OWNER',
          joinedAt: now
        }
      ],
      joinRequests: [],
      invitations: [],
      createdAt: now,
      updatedAt: now
    };

    store.groups.push(group);

    return groupSummary(group);
  });
}

async function listMyGroups(userId) {
  const cleanUserId = validateUserId(userId);

  return readOperation(store =>
    store.groups
      .filter(group =>
        group.members.some(member =>
          member.userId === cleanUserId
        )
      )
      .map(groupSummary)
  );
}

async function listPublicGroups({ limit = 50 } = {}) {
  if (!Number.isInteger(limit) || limit < 1 || limit > 100) {
    throw new Error('El límite de resultados no es válido.');
  }

  return readOperation(store =>
    store.groups
      .filter(group => group.visibility === 'public')
      .slice(0, limit)
      .map(groupSummary)
  );
}

async function getGroup(userId, groupId) {
  const cleanUserId = validateUserId(userId);
  const cleanGroupId = validateGroupId(groupId);

  return readOperation(store => {
    const group = findGroup(store, cleanGroupId);

    if (
      group.visibility !== 'public' &&
      !group.members.some(member => member.userId === cleanUserId)
    ) {
      throw new Error('No tienes acceso a esta comunidad.');
    }

    return groupSummary(group);
  });
}

async function requestJoin(userId, groupId) {
  const requesterId = validateUserId(userId);
  const cleanGroupId = validateGroupId(groupId);

  return updateStore(store => {
    const group = findGroup(store, cleanGroupId);

    if (group.visibility !== 'public') {
      throw new Error('Esta comunidad es privada y requiere invitación.');
    }

    if (group.members.some(member => member.userId === requesterId)) {
      throw new Error('Ya perteneces a esta comunidad.');
    }

    const existing = group.joinRequests.find(request =>
      request.userId === requesterId &&
      request.status === 'pending'
    );

    if (existing) {
      throw new Error('Ya tienes una solicitud pendiente.');
    }

    const request = {
      id: crypto.randomUUID(),
      userId: requesterId,
      status: 'pending',
      createdAt: new Date().toISOString(),
      reviewedAt: null,
      reviewedBy: null
    };

    group.joinRequests.push(request);
    group.updatedAt = new Date().toISOString();

    return {
      id: request.id,
      groupId: group.id,
      status: request.status,
      createdAt: request.createdAt
    };
  });
}

async function listJoinRequests(userId, groupId) {
  const managerId = validateUserId(userId);
  const cleanGroupId = validateGroupId(groupId);

  return readOperation(store => {
    const group = findGroup(store, cleanGroupId);

    requireManager(group, managerId);

    return group.joinRequests
      .filter(request => request.status === 'pending')
      .map(request => ({
        id: request.id,
        userId: request.userId,
        status: request.status,
        createdAt: request.createdAt
      }));
  });
}

async function reviewJoinRequest(
  userId,
  groupId,
  requestId,
  decision
) {
  const managerId = validateUserId(userId);
  const cleanGroupId = validateGroupId(groupId);

  if (
    typeof requestId !== 'string' ||
    !/^[a-f0-9-]{36}$/i.test(requestId)
  ) {
    throw new Error('La solicitud no es válida.');
  }

  if (!['approved', 'rejected'].includes(decision)) {
    throw new Error('La decisión no es válida.');
  }

  return updateStore(store => {
    const group = findGroup(store, cleanGroupId);

    requireManager(group, managerId);

    const request = group.joinRequests.find(item =>
      item.id === requestId &&
      item.status === 'pending'
    );

    if (!request) {
      throw new Error('La solicitud no existe o ya fue atendida.');
    }

    if (decision === 'approved') {
      const alreadyMember = group.members.some(member =>
        member.userId === request.userId
      );

      if (!alreadyMember) {
        group.members.push({
          userId: request.userId,
          role: 'MEMBER',
          joinedAt: new Date().toISOString()
        });
      }
    }

    request.status = decision;
    request.reviewedBy = managerId;
    request.reviewedAt = new Date().toISOString();
    group.updatedAt = new Date().toISOString();

    return {
      requestId: request.id,
      status: request.status,
      userId: request.userId
    };
  });
}

async function inviteUser(userId, groupId, targetUserId) {
  const managerId = validateUserId(userId);
  const inviteeId = validateUserId(targetUserId);
  const cleanGroupId = validateGroupId(groupId);

  if (managerId === inviteeId) {
    throw new Error('No puedes invitarte a ti mismo.');
  }

  return updateStore(store => {
    const group = findGroup(store, cleanGroupId);

    requireManager(group, managerId);

    if (group.members.some(member => member.userId === inviteeId)) {
      throw new Error('Esta cuenta ya pertenece a la comunidad.');
    }

    const existing = group.invitations.find(invitation =>
      invitation.userId === inviteeId &&
      invitation.status === 'pending'
    );

    if (existing) {
      throw new Error('Esta cuenta ya tiene una invitación pendiente.');
    }

    const invitation = {
      id: crypto.randomUUID(),
      userId: inviteeId,
      invitedBy: managerId,
      status: 'pending',
      createdAt: new Date().toISOString(),
      respondedAt: null
    };

    group.invitations.push(invitation);
    group.updatedAt = new Date().toISOString();

    return {
      id: invitation.id,
      groupId: group.id,
      userId: inviteeId,
      status: invitation.status,
      createdAt: invitation.createdAt
    };
  });
}

async function listMyInvitations(userId) {
  const inviteeId = validateUserId(userId);

  return readOperation(store => {
    const results = [];

    for (const group of store.groups) {
      for (const invitation of group.invitations) {
        if (
          invitation.userId === inviteeId &&
          invitation.status === 'pending'
        ) {
          results.push(invitationSummary(invitation, group));
        }
      }
    }

    return results;
  });
}

async function respondToInvitation(
  userId,
  groupId,
  invitationId,
  decision
) {
  const inviteeId = validateUserId(userId);
  const cleanGroupId = validateGroupId(groupId);

  if (
    typeof invitationId !== 'string' ||
    !/^[a-f0-9-]{36}$/i.test(invitationId)
  ) {
    throw new Error('La invitación no es válida.');
  }

  if (!['accepted', 'declined'].includes(decision)) {
    throw new Error('La respuesta no es válida.');
  }

  return updateStore(store => {
    const group = findGroup(store, cleanGroupId);

    const invitation = group.invitations.find(item =>
      item.id === invitationId &&
      item.userId === inviteeId &&
      item.status === 'pending'
    );

    if (!invitation) {
      throw new Error('La invitación no existe o ya fue respondida.');
    }

    if (decision === 'accepted') {
      const alreadyMember = group.members.some(member =>
        member.userId === inviteeId
      );

      if (!alreadyMember) {
        group.members.push({
          userId: inviteeId,
          role: 'MEMBER',
          joinedAt: new Date().toISOString()
        });
      }
    }

    invitation.status = decision;
    invitation.respondedAt = new Date().toISOString();
    group.updatedAt = new Date().toISOString();

    return {
      invitationId: invitation.id,
      groupId: group.id,
      status: invitation.status
    };
  });
}

async function listGroupMembers(userId, groupId) {
  const memberId = validateUserId(userId);
  const cleanGroupId = validateGroupId(groupId);

  return readOperation(store => {
    const group = findGroup(store, cleanGroupId);

    requireMember(group, memberId);

    return group.members.map(member => ({
      userId: member.userId,
      role: member.role,
      joinedAt: member.joinedAt
    }));
  });
}

module.exports = {
  createGroup,
  listMyGroups,
  listPublicGroups,
  getGroup,
  requestJoin,
  listJoinRequests,
  reviewJoinRequest,
  inviteUser,
  listMyInvitations,
  respondToInvitation,
  listGroupMembers
};
