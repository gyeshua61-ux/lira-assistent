LIRA — Inspector multimedia

1. Objetivo

Componente independiente encargado de inspeccionar técnicamente los archivos multimedia originales antes de enviarlos a cuarentena, moderación y procesamiento.

No aprueba, publica ni distribuye stickers.

2. Funciones principales

1. Recibir un archivo desde el almacenamiento temporal privado.
2. Identificar el formato real mediante su firma binaria.
3. Calcular el hash SHA-256 del archivo original.
4. Detectar archivos vacíos, truncados, corruptos o manipulados.
5. Identificar el contenedor multimedia y sus códecs.
6. Extraer duración, dimensiones y frecuencia de fotogramas.
7. Detectar todas las pistas de vídeo y audio.
8. Comprobar la decodificación real de las pistas.
9. Extraer fotogramas y segmentos de audio para las siguientes fases.
10. Generar un informe técnico interno.
11. Entregar el archivo y el informe al sistema de cuarentena.

3. Tecnología

- Node.js 20 o superior.
- FFmpeg para decodificación e inspección.
- FFprobe para metadatos.
- child_process.spawn sin shell.
- Procesamiento aislado del backend principal.
- Directorios temporales privados.

No utilizar fluent-ffmpeg.

4. Límites de seguridad

- Duración máxima prevista: 300 segundos.
- Límites configurables de peso, resolución y frecuencia de fotogramas.
- Límites de CPU, memoria, concurrencia y tiempo.
- Restricción de protocolos de FFmpeg.
- Sin acceso a URLs arbitrarias.
- Sin ejecución de archivos multimedia como código.
- No confiar en extensiones ni MIME declarados por Android.
- No permitir rutas externas ni argumentos proporcionados libremente por el usuario.

5. Validaciones

El inspector debe comprobar:

- Existencia y tamaño real del archivo.
- Firma binaria y contenedor.
- Integridad de las pistas.
- Duración real.
- Presencia de vídeo.
- Presencia opcional de audio.
- Decodificación completa.
- Coherencia entre metadatos y contenido.
- Hash del archivo original.

La ausencia de audio no constituye una infracción: depende de la modalidad seleccionada.

6. Resultados

Estados técnicos:

- valid: inspección completa y correcta.
- invalid: formato o contenido inválido.
- corrupted: archivo dañado o truncado.
- unsupported: formato no admitido.
- timeout: inspección excedió el tiempo permitido.
- failed: error técnico.

Un resultado distinto de valid nunca puede interpretarse como aprobación de moderación.

7. Informe técnico

El informe debe registrar:

- ID del trabajo.
- SHA-256 original.
- Contenedor detectado.
- Códecs.
- Duración.
- Dimensiones.
- Frecuencia de fotogramas.
- Número y tipo de pistas.
- Resultado de decodificación.
- Recursos consumidos.
- Estado final.
- Motivo de rechazo, si corresponde.

8. Limpieza

Los archivos temporales deben eliminarse al finalizar correctamente o al producirse un error, respetando las reglas de conservación de cuarentena.

9. Independencia

Este inspector pertenece exclusivamente al sistema nativo de stickers de LIRA.

No utiliza Baileys, WhatsApp, sesiones externas ni mecanismos del bot asistente-.

10. Criterios de finalización

- Inspección real con FFprobe y FFmpeg.
- Detección de archivos dañados.
- Validación de pistas de vídeo y audio.
- Control de duración y recursos.
- Restricción de protocolos.
- Informe técnico verificable.
- Limpieza segura de temporales.
- Pruebas con archivos válidos, inválidos y adversariales.

El inspector no se considera terminado por tener únicamente una ruta o una función de lectura. Debe superar las pruebas técnicas y de seguridad.
