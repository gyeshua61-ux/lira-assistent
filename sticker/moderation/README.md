# LIRA — Moderación local de stickers

## Objetivo

Analizar archivos multimedia dentro de la infraestructura de LIRA,
sin depender de solicitudes a proveedores externos de moderación.

## Arquitectura

- `moderation.js`: motor central, integridad, hashes y decisiones.
- `pipeline.js`: conecta inspección, moderación y cuarentena.
- `local-moderation.js`: coordina los analizadores locales.
- `local-visual-analyzer.js`: adaptador para clasificación visual local.
- `local-audio-analyzer.js`: adaptador para clasificación acústica local.
- `../inspector/inspector.js`: inspección y extracción multimedia.
- `../quarantine/quarantine.js`: almacenamiento y estados privados.

## Decisiones

- `approved`: todas las comprobaciones obligatorias pasaron.
- `rejected`: se detectó una infracción.
- `review_required`: falta análisis, existe incertidumbre o hubo un error.

Una comprobación incompleta nunca puede aprobar un archivo.

## Analizadores locales

El analizador visual recibe cada fotograma mediante:

`classifier.analyzeImage(imagePath, context)`

El analizador acústico recibe cada segmento mediante:

`classifier.analyzeAudioSegment(audioPath, context)`

Los clasificadores deben devolver:

- `status`: `passed`, `failed` o `review`.
- `categories`: lista de categorías detectadas.

No se ejecutan llamadas de red desde estos adaptadores.

## Estado de los modelos

Los adaptadores están preparados, pero no incluyen todavía modelos
semánticos instalados.

Cuando no existe un clasificador configurado:

- El análisis visual devuelve `review`.
- El análisis acústico devuelve `review` si existe una pista de audio.
- El contexto no puede convertir esos resultados en aprobación.
- El archivo permanece pendiente de revisión.

La validación técnica del archivo no equivale a detectar contenido
prohibido.

## Integridad y seguridad

- Verificar el informe original y los hashes de los artefactos.
- Rechazar rutas inválidas, enlaces simbólicos y archivos alterados.
- No publicar archivos pendientes.
- No aprobar ante errores o resultados incompletos.
- Mantener los originales en cuarentena privada.
- No depender de credenciales de proveedores externos.

## Pruebas

Ejecutar:

`npm run test:ci`

La integración no debe considerarse lista para publicación hasta
incorporar y validar los modelos locales de imagen y audio.
