
# LIRA — Inspector multimedia

## 1. Objetivo

Componente técnico del sistema nativo de stickers de LIRA. Inspecciona archivos multimedia originales antes de entregarlos al flujo de cuarentena y moderación.

El inspector no aprueba contenido, no publica stickers y no distribuye archivos.

## 2. Funciones implementadas

La implementación actual incluye:

1. Validación de rutas dentro de directorios autorizados.
2. Rechazo de rutas externas y enlaces simbólicos.
3. Comprobación de archivos regulares y no vacíos.
4. Creación de una copia estable privada del archivo original.
5. Cálculo SHA-256 del archivo inspeccionado.
6. Identificación preliminar del contenedor mediante firma binaria.
7. Reconocimiento de contenedores ISO-BMFF y EBML.
8. Lectura de metadatos mediante FFprobe.
9. Identificación de pistas de vídeo y audio.
10. Validación de duración, dimensiones, resolución, FPS y cantidad de pistas.
11. Decodificación completa mediante FFmpeg.
12. Extracción de fotogramas para moderación visual.
13. Extracción de segmentos de audio para análisis.
14. Cálculo de hashes de los artefactos extraídos.
15. Comprobación de integridad del archivo original.
16. Generación de un informe técnico con estado, metadatos y errores.

## 3. Tecnología

- Node.js 20 o superior.
- FFmpeg.
- FFprobe.
- `child_process.spawn` sin shell.
- API nativa de archivos de Node.js.
- SHA-256 mediante `node:crypto`.
- Pruebas automatizadas mediante `node:test`.

No utilizar `fluent-ffmpeg`.

## 4. Límites configurados

La implementación establece límites para:

- Tamaño del archivo: 100 MB.
- Duración: 300 segundos.
- Ancho y alto: 4096 píxeles.
- Superficie: 16.777.216 píxeles.
- Frecuencia: 60 FPS.
- Cantidad de pistas: 8.
- Tiempo de FFprobe: 15 segundos.
- Tiempo de decodificación y extracción: 120 segundos.
- Cantidad de fotogramas extraídos: 60.
- Intervalo de extracción: 5 segundos.
- Segmentos de audio: máximo 30.
- Duración por segmento de audio: máximo 10 segundos.
- Salida extraída acumulada: 256 MB.

Los límites efectivos de CPU, RAM, procesos y almacenamiento temporal deben imponerse también en el entorno aislado del worker. Los parámetros de FFmpeg no sustituyen las restricciones del sistema operativo.

## 5. Seguridad implementada

- Ejecución de procesos sin shell.
- Lista restringida de protocolos multimedia.
- Rechazo de rutas fuera del directorio autorizado.
- Rechazo de enlaces simbólicos.
- Copia estable del archivo antes de procesarlo.
- Verificación de identidad y metadatos del archivo durante la copia.
- Límites de tamaño y tiempo.
- Control de salida de los procesos.
- Decodificación completa con detección de errores.
- Verificación SHA-256.
- Validación de los archivos extraídos.

## 6. Seguridad pendiente de integración

El inspector no sustituye las protecciones del worker. Permanecen pendientes:

- Contenedor o aislamiento equivalente.
- Usuario de sistema sin privilegios.
- Límites efectivos de CPU, RAM y procesos.
- Cuotas de almacenamiento temporal.
- Terminación segura de todo el grupo de procesos.
- Gestión centralizada de temporales.
- Limpieza garantizada después de cada trabajo.
- Integración formal con cuarentena y sistema de trabajos.

## 7. Estados técnicos

- `valid`: inspección técnica completada correctamente.
- `invalid`: archivo o parámetros no permitidos.
- `corrupted`: archivo dañado o decodificación fallida.
- `unsupported`: contenedor o formato no admitido.
- `timeout`: procesamiento excedió el tiempo permitido.
- `failed`: error técnico interno.

Un estado `valid` significa únicamente que pasó las comprobaciones técnicas. Nunca equivale a aprobación de moderación ni autoriza la publicación.

## 8. Informe técnico

El informe registra:

- Identificador del trabajo.
- SHA-256 del archivo original.
- Tamaño.
- Contenedor y formato.
- Duración.
- Dimensiones.
- FPS.
- Códecs y pistas detectadas.
- Resultado de las comprobaciones de firma y metadatos.
- Resultado de la decodificación.
- Integridad del archivo.
- Artefactos extraídos y sus hashes.
- Estado final.
- Código y descripción del error, cuando corresponda.

## 9. Pruebas

Las pruebas automatizadas cubren:

1. Vídeo MP4 válido con extracción de fotogramas y audio.
2. Rechazo de rutas externas.
3. Rechazo de enlaces simbólicos.
4. Rechazo de archivos sin vídeo.
5. Aceptación de vídeo sin pista de audio.
6. Rechazo de archivos truncados o corruptos.
7. Rechazo de firmas desconocidas.
8. Rechazo de directorios de entrada y salida solapados.
9. Rechazo de duración superior al límite.

Las pruebas automatizadas no sustituyen las pruebas adversariales ni la validación del aislamiento en producción.

## 10. Independencia

Este componente pertenece exclusivamente al sistema nativo de stickers de LIRA.

No utiliza Baileys, WhatsApp, sesiones externas ni mecanismos del proyecto `asistente-`.

## 11. Criterios para cerrar el inspector

El inspector solo se considerará definitivamente cerrado cuando se haya verificado:

- Inspección real con FFprobe y FFmpeg.
- Extracción verificable de fotogramas y audio.
- Pruebas con archivos válidos, inválidos, dañados y adversariales.
- Entrega segura a cuarentena.
- Protección frente a rutas manipuladas y cambios del archivo.
- Aislamiento efectivo del procesamiento.
- Límites reales de recursos.
- Limpieza segura de temporales.
- Informes verificables.
- Integración con el sistema de trabajos.

La aprobación técnica y la aprobación de moderación deben permanecer completamente separadas.
