# LIRA — Moderación local de stickers

## Objetivo

Analizar multimedia dentro de la infraestructura de LIRA,
sin depender de solicitudes a proveedores externos de moderación.

## Arquitectura

- `moderation.js`: motor central, integridad, hashes y decisiones.
- `pipeline.js`: conecta inspección, moderación y cuarentena.
- `local-moderation.js`: coordina los analizadores locales.
- `local-visual-analyzer.js`: valida y ejecuta el análisis visual.
- `local-visual-classifier.js`: ejecuta el modelo ONNX visual.
- `local-audio-analyzer.js`: adaptador para clasificación acústica.
- `models/model-loader.js`: administra las sesiones ONNX.
- `../inspector/inspector.js`: inspección y extracción multimedia.
- `../quarantine/quarantine.js`: almacenamiento y estados privados.

## Modelo visual

Modelo: `image-safety-classifier-s.onnx`.

Ubicación predeterminada:

`/data/sticker-models/image-safety-classifier-s.onnx`

Contrato de entrada:

- RGB.
- 224 x 224 píxeles.
- Float32 entre 0 y 255.
- Tensor `[1, 3, 224, 224]`.
- Nombre de entrada: `image`.

Contrato de salida:

- Nombre: `probabilities`.
- Tensor `[1, 3]`.
- Orden de clases: `NSFL`, `NSFW`, `SFW`.

La normalización de color y el softmax están incorporados
en el modelo ONNX. No se aplican nuevamente desde LIRA.

## Política visual

Umbrales iniciales:

- SFW con confianza igual o superior a 0.80: `passed`.
- NSFW con confianza igual o superior a 0.80: `failed`.
- NSFL con confianza igual o superior a 0.80: `failed`.
- Cualquier resultado inferior al umbral correspondiente: `review`.

Los resultados ambiguos nunca producen aprobación.

Los umbrales son una política inicial conservadora, no una
calibración estadística universal. Pueden configurarse mediante
`visualClassifierOptions` al crear el motor local.

## Límites del modelo

El modelo clasifica contenido general NSFL, NSFW y SFW.
No representa una solución completa para todas las categorías
de seguridad de LIRA.

La clase NSFL tiene una representación limitada en sus datos
de entrenamiento. Puede cometer falsos positivos y falsos negativos.

La clasificación visual no sustituye el análisis de audio,
transcripción, contexto ni otras comprobaciones de seguridad.

Anime, música y otros formatos no se bloquean por su nombre
o tipo. Se analiza el contenido que contienen.

## Decisiones

- `approved`: todas las comprobaciones obligatorias pasaron.
- `rejected`: se detectó una infracción con confianza suficiente.
- `review_required`: falta análisis, existe incertidumbre o hubo un error.

Una comprobación incompleta nunca puede aprobar un archivo.

## Integridad y seguridad

- Verificar el informe original y los hashes de los artefactos.
- Rechazar rutas inválidas, enlaces simbólicos y archivos alterados.
- No publicar archivos pendientes.
- No aprobar ante errores o resultados incompletos.
- Mantener los originales en cuarentena privada.
- No depender de credenciales de proveedores externos.

## Pruebas

Ejecutar:

`mise exec -- node --test sticker/moderation/test/local-analyzers.test.js`

La integración visual no debe considerarse terminada hasta
comprobar inferencia real en Railway.
