'use strict';

const express = require('express');
const { getFirestore } = require('firebase-admin/firestore');
const {
  getFirebaseApp,
  requireAuth
} = require('./auth');

const router = express.Router();

router.use(requireAuth);

const DEFAULT_PAGE_SIZE = 50;
const MAX_PAGE_SIZE = 100;

function getDatabase() {
  return getFirestore(getFirebaseApp());
}

function normalizeLiraId(value) {
  if (typeof value !== 'string') return null;

  const normalized = value.trim()
    .replace(/^@/, '')
    .toLowerCase();

  return /^[a-z0-9_]{3,20}$/.test(normalized)
    ? normalized
    : null;
}

function sendError(res, error) {
  console.error('[SOCIAL_CONNECTIONS_ERROR]', {
    code: error.code || 'SOCIAL_CONNECTIONS_ERROR',
    message: error.message
  });

  return res.status(500).json({
    success: false,
    error: 'No se pudieron consultar tus conexiones.'
  });
}

function getPageSize(value) {
  if (value === undefined) return DEFAULT_PAGE_SIZE;

  const parsed = Number(value);

  if (
    !Number.isInteger(parsed) ||
    parsed < 1 ||
    parsed > MAX_PAGE_SIZE
  ) {
    return null;
  }

  return parsed;
}

async function getCursorSnapshot(collection, cursor) {
  if (!cursor) return null;

  if (
    typeof cursor !== 'string' ||
    cursor.length > 150
  ) {
    return false;
  }

  const snapshot = await collection.doc(cursor).get();

  return snapshot.exists ? snapshot : false;
}

async function getProfiles(db, relations) {
  if (!relations.length) return [];

  const references = relations.map(relation =>
    db.collection('users').doc(relation.uid)
  );

  const snapshots = await db.getAll(...references);

  return snapshots.map((snapshot, index) => {
    if (!snapshot.exists) return null;

    const profile = snapshot.data() || {};
    const relation = relations[index];

    const normalizedId = normalizeLiraId(
      profile.liraId ||
      profile.normalizedLiraId ||
      ''
    );

    if (!normalizedId) return null;

    return {
      uid: relation.uid,
      liraId: `@${normalizedId}`,
      displayName:
        typeof profile.displayName === 'string'
          ? profile.displayName
          : '',
      photoUrl:
        typeof profile.photoUrl === 'string'
          ? profile.photoUrl
          : null,
      isFollower: relation.isFollower,
      isFollowing: relation.isFollowing
    };
  }).filter(Boolean);
}

async function getRelations(db, type, currentUid, documents) {
  if (!documents.length) return [];

  const relations = documents.map(document => ({
    uid: document.id,
    document
  }));

  const counterpartReferences = relations.map(relation => {
    const userRef = db.collection('users').doc(currentUid);

    if (type === 'followers') {
      return userRef
        .collection('following')
        .doc(relation.uid);
    }

    return userRef
      .collection('followers')
      .doc(relation.uid);
  });

  const counterpartSnapshots = await db.getAll(
    ...counterpartReferences
  );

  return relations.map((relation, index) => {
    const counterpartExists =
      counterpartSnapshots[index].exists;

    if (type === 'followers') {
      return {
        uid: relation.uid,
        isFollower: true,
        isFollowing: counterpartExists
      };
    }

    if (type === 'following') {
      return {
        uid: relation.uid,
        isFollower: counterpartExists,
        isFollowing: true
      };
    }

    return {
      uid: relation.uid,
      isFollower: true,
      isFollowing: true
    };
  });
}

router.get('/social/connections/:type', async (req, res) => {
  const type = String(req.params.type || '').toLowerCase();

  if (!['friends', 'followers', 'following'].includes(type)) {
    return res.status(400).json({
      success: false,
      error: 'El tipo de conexión solicitado no es válido.'
    });
  }

  const pageSize = getPageSize(req.query.limit);

  if (!pageSize) {
    return res.status(400).json({
      success: false,
      error: `El límite debe estar entre 1 y ${MAX_PAGE_SIZE}.`
    });
  }

  try {
    const db = getDatabase();

    const userRef = db
      .collection('users')
      .doc(req.user.uid);

    const userSnapshot = await userRef.get();

    if (!userSnapshot.exists) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró tu perfil.'
      });
    }

    const followersRef = userRef.collection('followers');
    const followingRef = userRef.collection('following');

    const sourceRef = type === 'followers'
      ? followersRef
      : followingRef;

    const cursorSnapshot = await getCursorSnapshot(
      sourceRef,
      req.query.cursor
    );

    if (cursorSnapshot === false) {
      return res.status(400).json({
        success: false,
        error: 'El cursor de paginación no es válido.'
      });
    }

    let query = sourceRef
      .orderBy('createdAt', 'desc');

    if (cursorSnapshot) {
      query = query.startAfter(cursorSnapshot);
    }

    const snapshot = await query
      .limit(pageSize + 1)
      .get();

    const hasMore = snapshot.docs.length > pageSize;
    const pageDocuments = snapshot.docs.slice(0, pageSize);

    let relations = [];

    if (type === 'friends') {
      const followingRelations = await getRelations(
        db,
        'following',
        req.user.uid,
        pageDocuments
      );

      relations = followingRelations.filter(
        relation => relation.isFollower
      );
    } else {
      relations = await getRelations(
        db,
        type,
        req.user.uid,
        pageDocuments
      );
    }

    const connections = await getProfiles(db, relations);

    const lastDocument = pageDocuments.length
      ? pageDocuments[pageDocuments.length - 1]
      : null;

    return res.json({
      success: true,
      result: {
        type,
        connections,
        nextCursor: hasMore && lastDocument
          ? lastDocument.id
          : null,
        hasMore,
        limited: hasMore
      }
    });

  } catch (error) {
    return sendError(res, error);
  }
});

module.exports = router;

