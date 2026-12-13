LIRA — Inspector multimedia

1. Objetivo

Componente técnico del sistema nativo de stickers de LIRA. Inspecciona archivos multimedia originales antes de que puedan pasar a cuarentena, moderación y procesamiento.

El inspector no aprueba moderación, no publica stickers y no distribuye archivos.

2. Funciones implementadas

La versión actual implementa:

1. Recepción de una ruta de archivo dentro de un directorio autorizado.
2. Validación de rutas absolutas y rechazo de enlaces simbólicos.
3. Comprobación de que el archivo sea regular y no esté vacío.
4. Identificación preliminar del contenedor mediante firma binaria.
5. Reconocimiento de contenedores ISO-BMFF y EBML.
6. Cálculo SHA-256 del archivo original.
7. Lectura de metadatos mediante FFprobe.
8. Validación de formatos admitidos.
9. Identificación de pistas de vídeo y audio.
10. Validación de duración, dimensiones, resolución, frecuencia de fotogramas y cantidad de pistas.
11. Decodificación completa mediante FFmpeg.
12. Comprobación de que el archivo no haya cambiado durante la inspección.
13. Generación de un informe técnico con estado, hash, metadatos y errores.

3. Tecnología

- Node.js 20 o superior.
- FFmpeg.
- FFprobe.
- "child_process.spawn" sin shell.
- API nativa de archivos de Node.js.
- SHA-256 mediante "node:crypto".
- Pruebas automatizadas con "node:test".

No utilizar "fluent-ffmpeg".

4. Límites configurados

La versión actual establece estos límites máximos:

- Tamaño: 100 MB.
- Duración: 300 segundos.
- Ancho: 4096 píxeles.
- Alto: 4096 píxeles.
- Superficie: 16.777.216 píxeles.
- Frecuencia: 60 FPS.
- Pistas: 8.
- Tiempo de FFprobe: 15 segundos.
- Tiempo de decodificación: 120 segundos.

También limita la salida de los procesos y utiliza "-max_alloc" en FFmpeg.

Importante: estos parámetros no constituyen por sí solos límites efectivos de memoria RAM o CPU del sistema operativo. El aislamiento y los límites reales deberán implementarse en el worker.

5. Seguridad implementada y limitaciones

Implementado:

- Ejecución sin shell.
- Lista restringida de protocolos FFmpeg.
- Rechazo de rutas fuera del directorio autorizado.
- Rechazo de enlaces simbólicos.
- Límites de tamaño y tiempo.
- Validación de firma, metadatos y decodificación.
- Comprobación SHA-256 antes y después del procesamiento.

Pendiente:

- Aislamiento mediante contenedor o entorno equivalente.
- Usuario de sistema sin privilegios.
- Límites efectivos de CPU, memoria y procesos.
- Terminación segura de todo el grupo de procesos.
- Procesamiento de una copia inmutable del archivo para evitar condiciones TOCTOU.
- Gestión centralizada de temporales y limpieza garantizada.

6. Funciones pendientes

Todavía no implementadas:

1. Extracción de fotogramas para moderación visual.
2. Extracción de segmentos de audio para análisis.
3. Entrega formal del archivo y del informe a cuarentena.
4. Limpieza automática y verificable de temporales.
5. Registro de consumo real de recursos.
6. Integración con el sistema de trabajos.
7. Pruebas con archivos multimedia reales y muestras adversariales.

Estas funciones no deben considerarse disponibles hasta que estén implementadas y probadas.

7. Estados técnicos

- "valid": inspección técnica completada correctamente.
- "invalid": archivo o parámetros no permitidos.
- "corrupted": archivo dañado o decodificación fallida.
- "unsupported": contenedor o formato no admitido.
- "timeout": procesamiento excedió el tiempo permitido.
- "failed": error técnico interno.

Un estado "valid" únicamente significa que la inspección técnica pasó. Nunca equivale a aprobación de moderación ni autoriza la publicación.

8. Informe técnico

El informe actual registra:

- Identificador del trabajo.
- SHA-256.
- Tamaño del archivo.
- Contenedor y formato.
- Duración.
- Dimensiones.
- FPS.
- Códecs y pistas detectadas.
- Verificaciones de firma, metadatos, decodificación e integridad.
- Estado final.
- Código y descripción del error, si existe.

9. Independencia

Este componente pertenece exclusivamente al sistema nativo de stickers de LIRA.

No utiliza Baileys, WhatsApp, sesiones externas ni mecanismos del proyecto "asistente-".

10. Criterios para cerrar el inspector

El inspector no se considera terminado hasta cumplir todos estos requisitos:

- Inspección real con FFprobe y FFmpeg.
- Pruebas con archivos válidos, inválidos, dañados y adversariales.
- Extracción verificable de fotogramas y audio.
- Entrega segura a cuarentena.
- Protección frente a rutas manipuladas y cambios del archivo.
- Aislamiento efectivo del procesamiento.
- Límites reales de recursos.
- Limpieza segura de temporales.
- Informes verificables.
- Integración con las pruebas automatizadas.

La aprobación técnica y la aprobación de moderación deben permanecer completamente separadas.
