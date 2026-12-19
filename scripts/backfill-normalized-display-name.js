'use strict';

require('dotenv').config();

const {
  FieldPath,
  getFirestore
} = require('firebase-admin/firestore');

const {
  getFirebaseApp
} = require('../api/auth');

const PAGE_SIZE = 400;
const APPLY_CHANGES = process.argv.includes('--apply');

function normalizeSearchText(value) {
  if (typeof value !== 'string') {
    return '';
  }

  return value
    .trim()
    .replace(/^@/, '')
    .normalize('NFD')
    .replace(/\p{Diacritic}/gu, '')
    .toLowerCase()
    .replace(/\s+/g, ' ');
}

async function runMigration() {
  const app = getFirebaseApp();
  const db = getFirestore(app);

  let lastDocument = null;
  let scanned = 0;
  let updated = 0;
  let skipped = 0;
  let pageNumber = 0;

  console.log('======================================');
  console.log('LIRA - Migración de nombres visibles');
  console.log('======================================');

  console.log(
    `Modo: ${APPLY_CHANGES ? 'APLICAR CAMBIOS' : 'SIMULACIÓN'}`
  );

  console.log(`Tamaño de lote: ${PAGE_SIZE}`);
  console.log('');

  try {
    while (true) {
      let query = db
        .collection('users')
        .orderBy(FieldPath.documentId())
        .limit(PAGE_SIZE);

      if (lastDocument) {
        query = query.startAfter(lastDocument);
      }

      const snapshot = await query.get();

      if (snapshot.empty) {
        break;
      }

      pageNumber += 1;
      scanned += snapshot.size;

      const batch = db.batch();
      let batchUpdates = 0;

      for (const document of snapshot.docs) {
        const profile = document.data() || {};

        const displayName = typeof profile.displayName === 'string'
          ? profile.displayName
          : '';

        const normalizedDisplayName = normalizeSearchText(
          displayName
        );

        if (!normalizedDisplayName) {
          skipped += 1;
          continue;
        }

        if (
          profile.normalizedDisplayName === normalizedDisplayName
        ) {
          skipped += 1;
          continue;
        }

        if (APPLY_CHANGES) {
          batch.update(document.ref, {
            normalizedDisplayName
          });

          batchUpdates += 1;
        } else {
          batchUpdates += 1;
        }
      }

      if (APPLY_CHANGES && batchUpdates > 0) {
        await batch.commit();
      }

      updated += batchUpdates;

      console.log(
        `Página ${pageNumber}: ${snapshot.size} perfiles revisados, ${batchUpdates} por actualizar.`
      );

      lastDocument = snapshot.docs[snapshot.docs.length - 1];

      if (snapshot.size < PAGE_SIZE) {
        break;
      }
    }

    console.log('');
    console.log('======================================');
    console.log('RESUMEN DE LA MIGRACIÓN');
    console.log('======================================');
    console.log(`Perfiles revisados: ${scanned}`);
    console.log(`Perfiles por actualizar: ${updated}`);
    console.log(`Perfiles omitidos: ${skipped}`);

    if (!APPLY_CHANGES) {
      console.log('');
      console.log('SIMULACIÓN COMPLETADA.');
      console.log('No se modificó ningún perfil.');
      console.log('');
      console.log(
        'Para aplicar los cambios, ejecuta el script con --apply.'
      );
    } else {
      console.log('');
      console.log('MIGRACIÓN COMPLETADA.');
      console.log('Los perfiles fueron procesados por lotes.');
    }

  } finally {
    await db.terminate();
  }
}

runMigration().catch(error => {
  console.error('[LIRA_PROFILE_MIGRATION_ERROR]', {
    code: error.code || 'MIGRATION_ERROR',
    message: error.message
  });

  process.exitCode = 1;
});
