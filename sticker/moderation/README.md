LIRA — Moderación local de stickers

Objetivo

Analizar multimedia dentro de la infraestructura de LIRA sin depender de solicitudes a proveedores externos de moderación.

La arquitectura utiliza modelos locales para analizar imágenes y audio. Los resultados incompletos o inciertos nunca producen una aprobación automática.

Arquitectura

- "moderation.js": motor central, integridad, hashes y decisiones.
- "pipeline.js": conecta inspección, moderación y cuarentena.
- "local-moderation.js": coordina los analizadores locales.
- "local-visual-analyzer.js": valida y ejecuta el análisis visual.
- "local-visual-classifier.js": ejecuta el modelo ONNX visual.
- "local-audio-analyzer.js": adaptador para clasificación acústica.
- "local-audio-classifier.js": ejecuta YAMNet y procesa sus resultados.
- "models/model-loader.js": administra las sesiones ONNX.
- "../inspector/inspector.js": inspección y extracción multimedia.
- "../quarantine/quarantine.js": almacenamiento y estados privados.

Modelos y almacenamiento

Directorio predeterminado:

"/data/sticker-models"

Los modelos se descargan y verifican mediante:

- "npm run stickers:models:download"
- "npm run stickers:models:check"

Los archivos de modelos no deben incluirse en el repositorio Git.

Modelo visual

Archivo: "image-safety-classifier-s.onnx".

Entrada:

- RGB.
- 224 × 224 píxeles.
- Float32 entre 0 y 255.
- Tensor "[1, 3, 224, 224]".
- Nombre de entrada: "image".

Salida:

- Nombre: "probabilities".
- Tensor "[1, 3]".
- Orden de clases: "NSFL", "NSFW", "SFW".

La normalización de color y el softmax están incorporados en el modelo ONNX. LIRA no los aplica nuevamente.

Modelo acústico YAMNet

Archivos:

- "yamnet.onnx"
- "yamnet_class_map.csv"

YAMNet clasifica eventos acústicos utilizando 521 clases de AudioSet.

Entrada:

- Audio mono.
- Frecuencia de muestreo de 16.000 Hz.
- PCM convertido a Float32.
- Nombre de entrada: "waveform".
- Forma de entrada: vector unidimensional de muestras.

Salida:

- Nombre utilizado: "output_0".
- 521 puntuaciones por fotograma.
- Las salidas adicionales del modelo no se utilizan como puntuaciones de clase.

El clasificador agrega las puntuaciones de los fotogramas para identificar eventos acústicos relevantes en cada segmento.

Inspección de audio

El inspector prepara segmentos WAV con estas características:

- Un canal mono.
- 16 kHz.
- PCM de 16 bits.
- Segmentos de hasta 10 segundos.
- Hasta 30 segmentos por flujo de audio.
- Tamaño máximo de 1 MiB por segmento.

El analizador comprueba la ruta, el tipo de archivo y el tamaño antes de ejecutar la clasificación.

Política acústica

Los eventos acústicos sensibles se envían a revisión humana. Una detección acústica por sí sola no demuestra una infracción.

La lista inicial incluye:

- Gritos.
- Llanto y sollozos.
- Gemidos y lamentos.
- Sirenas de policía, ambulancia y bomberos.
- Alarmas y detectores de humo.
- Explosiones.
- Disparos y sonidos de armas de fuego.

Umbral inicial de detección: "0.85".

Una detección relevante genera "review", no "failed" automáticamente.

Los sonidos comunes, la música, las canciones y el habla no se bloquean por su mera clasificación acústica.

Límites de YAMNet

YAMNet identifica sonidos; no comprende el significado de las conversaciones ni de las letras de canciones.

No es un sistema de reconocimiento de voz ni una herramienta de interpretación semántica.

Por tanto:

- No puede determinar por sí solo qué dice una persona.
- No puede evaluar de forma fiable el significado de una letra.
- No debe utilizarse como único control para amenazas expresadas verbalmente.
- No debe bloquear música, anime o contenido por su género o nombre.

El análisis de voz y texto corresponde a una fase posterior de transcripción y moderación textual.

Política visual

Umbrales iniciales:

- SFW con confianza igual o superior a 0.80: "passed".
- NSFW con confianza igual o superior a 0.80: "failed".
- NSFL con confianza igual o superior a 0.80: "failed".
- Resultados inferiores al umbral correspondiente: "review".

Los resultados ambiguos nunca producen aprobación.

Estos umbrales son una política inicial conservadora, no una calibración estadística universal. Pueden configurarse mediante "visualClassifierOptions".

Decisiones del motor

- "approved": todas las comprobaciones obligatorias pasaron.
- "rejected": se detectó una infracción con confianza suficiente.
- "review_required": falta análisis, existe incertidumbre o hubo un error.

Una comprobación incompleta nunca puede aprobar un archivo.

Los eventos acústicos sensibles se derivan a revisión. No se convierten automáticamente en una infracción confirmada.

Integridad y seguridad

- Verificar el informe original y los hashes de los artefactos.
- Rechazar rutas inválidas, enlaces simbólicos y archivos alterados.
- No publicar archivos pendientes.
- No aprobar ante errores o resultados incompletos.
- Mantener los originales en cuarentena privada.
- No depender de credenciales de proveedores externos.
- No confundir una detección probabilística con una infracción confirmada.

Recursos de infraestructura

Los modelos se ejecutan localmente mediante ONNX Runtime.

Aunque no se paguen solicitudes a una API externa, el procesamiento consume recursos de Railway:

- CPU durante la inferencia.
- Memoria RAM para cargar modelos y procesar segmentos.
- Almacenamiento persistente para modelos y archivos temporales.
- Tiempo de ejecución durante la inspección y clasificación.

La configuración debe mantener límites de tamaño, duración y concurrencia para evitar saturar el servicio.

Pruebas

Comprobación de sintaxis y pruebas automatizadas:

"mise exec -- npm --prefix sticker/moderation run test:ci"

Prueba específica del clasificador acústico:

"mise exec -- node --test sticker/moderation/test/local-audio-classifier.test.js"

La integración acústica no debe considerarse terminada hasta comprobar una inferencia real con YAMNet en Railway.

Las pruebas unitarias con sesiones simuladas no sustituyen esa comprobación.

Estado de la integración

1. Descarga y verificación de modelos: completada.
2. Integración del clasificador visual: completada.
3. Integración de YAMNet: pendiente de verificación real en Railway.
4. Transcripción y análisis textual: pendiente.
5. Consolidación del motor local: pendiente.
6. Ajustes de pipeline y API: pendiente.
7. Pruebas completas en Railway y Android: pendiente.
