LIRA — Módulo de cuarentena multimedia

Ruta: "sticker/quarantine/"
Proyecto: Sistema nativo de stickers de LIRA
Estado: Especificación técnica
Versión: 1.0

1. Objetivo

El módulo de cuarentena es responsable de recibir, aislar, proteger y controlar los archivos multimedia que ingresan al sistema de creación de stickers de LIRA.

Ningún archivo podrá utilizarse como sticker, compartirse con otros usuarios o publicarse antes de completar satisfactoriamente todas las verificaciones técnicas y de moderación.

La cuarentena constituye una frontera de seguridad entre el inspector multimedia, el motor de moderación y el sistema de almacenamiento definitivo.

2. Principios de seguridad

- Todos los archivos ingresan en almacenamiento privado.
- Ningún archivo pendiente de revisión es accesible públicamente.
- El cliente Android nunca puede aprobar archivos.
- Las decisiones de aprobación pertenecen exclusivamente al backend.
- Cada archivo debe conservar una identidad criptográfica SHA-256.
- Los archivos modificados pierden cualquier aprobación anterior.
- Los errores de procesamiento nunca deben producir aprobaciones automáticas.
- Cada operación debe quedar registrada.
- Los archivos temporales deben eliminarse de forma controlada.

3. Recepción de archivos

La cuarentena recibirá archivos procedentes del creador de stickers mediante una API autenticada.

Durante la recepción deberá:

1. Verificar la identidad del usuario mediante Firebase Authentication.
2. Comprobar que el usuario tiene permiso para crear stickers.
3. Validar el tamaño máximo permitido.
4. Generar un identificador interno único.
5. Crear un espacio privado de almacenamiento.
6. Copiar el archivo recibido sin confiar en su nombre original.
7. Calcular SHA-256 del archivo almacenado.
8. Registrar fecha, usuario propietario, tamaño y estado inicial.
9. Crear un trabajo de inspección multimedia.

No se utilizarán extensiones ni tipos MIME declarados por el dispositivo como prueba de autenticidad.

4. Almacenamiento privado

Los archivos permanecerán en almacenamiento privado, fuera de directorios públicos y de cualquier ruta accesible directamente desde Internet.

Cada archivo tendrá:

- Identificador único.
- Identificador del propietario.
- Ruta privada interna.
- SHA-256.
- Tamaño.
- Fecha de recepción.
- Estado de procesamiento.
- Fecha de expiración.
- Referencia al trabajo de inspección.

Las rutas internas nunca se expondrán al cliente Android.

El acceso deberá realizarse mediante operaciones autorizadas del backend y del worker correspondiente.

5. Estados del archivo

Cada archivo tendrá un estado controlado por el servidor.

Estado| Descripción
RECEIVED| Archivo recibido.
QUARANTINED| Archivo aislado y protegido.
INSPECTING| En análisis técnico.
INSPECTED| Inspección técnica completada.
MODERATING| En revisión de seguridad y contenido.
APPROVED| Aprobado por todas las verificaciones.
REJECTED| Rechazado por incumplimiento.
FAILED| Error técnico durante el procesamiento.
EXPIRED| Tiempo de retención agotado.
DELETING| Eliminación en proceso.
DELETED| Eliminación completada.

Las transiciones de estado estarán controladas por el backend.

No se permitirá pasar directamente de RECEIVED a APPROVED.

6. Integración con el inspector multimedia

La cuarentena será responsable de entregar una copia controlada del archivo al inspector situado en:

"sticker/inspector/inspector.js"

El inspector realizará las verificaciones técnicas, incluyendo:

- Identificación del formato real.
- Integridad del archivo.
- Cálculo y comprobación SHA-256.
- Extracción de metadatos.
- Duración.
- Dimensiones.
- Códecs.
- Pistas de audio y vídeo.
- Decodificación real.
- Extracción de fotogramas y segmentos de audio.

La cuarentena recibirá el informe técnico y conservará su referencia.

Un resultado técnicamente válido no representa una aprobación de moderación.

7. Integración con moderación

Después de la inspección técnica, el archivo podrá pasar al motor de moderación.

La moderación analizará el contenido visual y sonoro para detectar:

- Desnudez sexual explícita.
- Pornografía.
- Sonidos sexuales explícitos.
- Violencia gráfica.
- Asesinatos.
- Mutilaciones.
- Sangre explícita y gore.

Se permitirá música normal, lenguaje malsonante, memes, anime, caricaturas, humor y contenido artístico no explícito.

La cuarentena deberá conservar los resultados de moderación y bloquear cualquier publicación cuando:

- El análisis falle.
- Existan resultados incompletos.
- Haya contradicciones entre verificaciones.
- Se produzca un timeout.
- No pueda comprobarse la integridad.
- Cambie el SHA-256 del archivo.

La política será de cierre seguro: ante una incertidumbre técnica, el archivo permanece retenido.

8. Integridad criptográfica

Cada archivo tendrá un SHA-256 calculado después de su recepción y almacenamiento.

Antes de cada etapa crítica se comprobará que el contenido corresponde al archivo original.

También se verificará la integridad antes de aprobarlo y antes de transferirlo al almacenamiento definitivo.

Si el hash cambia:

1. Se invalidará cualquier aprobación anterior.
2. Se bloqueará la publicación.
3. Se registrará el incidente.
4. Se requerirá una nueva inspección y moderación.

Los resultados de análisis estarán vinculados al identificador y al hash exacto del archivo.

9. Aislamiento y permisos

La cuarentena utilizará permisos mínimos.

- El usuario propietario no tendrá acceso directo a los archivos internos.
- Otros usuarios no podrán consultar archivos pendientes.
- El cliente Android no podrá modificar estados.
- El inspector solo tendrá acceso a los archivos asignados.
- El motor de moderación solo recibirá los recursos necesarios.
- El worker no tendrá permisos para publicar archivos.
- Las operaciones administrativas deberán estar autenticadas y autorizadas.

El procesamiento multimedia se ejecutará en un worker aislado, separado del servidor principal de LIRA.

10. Retención y eliminación

Los archivos pendientes tendrán un período de retención configurable.

El sistema deberá:

- Detectar archivos expirados.
- Cancelar trabajos que ya no sean válidos.
- Eliminar archivos temporales.
- Eliminar fotogramas y segmentos de audio extraídos.
- Limpiar directorios de trabajos finalizados.
- Registrar las operaciones de eliminación.
- Evitar eliminar archivos que todavía estén siendo procesados.

Los archivos rechazados no podrán recuperarse mediante enlaces públicos.

La eliminación deberá contemplar tanto el archivo original como sus derivados y resultados temporales.

11. Registro de auditoría

Cada trabajo tendrá un registro interno con:

- Identificador del archivo.
- Usuario propietario.
- Hash SHA-256.
- Fecha de recepción.
- Cambios de estado.
- Resultado del inspector.
- Resultado de moderación.
- Motivo de rechazo, si corresponde.
- Errores técnicos.
- Fecha de eliminación.

Los registros no deberán almacenar contraseñas, tokens de autenticación ni secretos.

12. API interna

El módulo deberá ofrecer operaciones controladas para:

- Recibir un archivo.
- Consultar el estado de un trabajo.
- Obtener información técnica autorizada.
- Entregar archivos al inspector.
- Registrar resultados de inspección.
- Entregar archivos a moderación.
- Registrar resultados de moderación.
- Aprobar o rechazar trabajos.
- Transferir archivos aprobados al almacenamiento definitivo.
- Eliminar archivos y recursos temporales.

Las operaciones sensibles deberán ejecutarse exclusivamente en el servidor.

13. Gestión de errores

El módulo deberá contemplar:

- Archivos incompletos.
- Archivos corruptos.
- Archivos duplicados.
- Fallos de almacenamiento.
- Pérdida de conexión.
- Interrupciones del worker.
- Trabajos duplicados.
- Procesamiento simultáneo.
- Resultados tardíos.
- Cambios inesperados de hash.
- Errores durante la eliminación.

Las operaciones deberán ser idempotentes cuando corresponda, evitando duplicar trabajos o aprobar dos veces un mismo archivo.

Los errores recuperables podrán reintentarse con límites controlados. Los errores definitivos deberán dejar el archivo bloqueado.

14. Pruebas obligatorias

El módulo deberá incluir pruebas automatizadas para:

1. Recepción correcta de archivos.
2. Rechazo de archivos vacíos.
3. Rechazo de archivos que superen el tamaño permitido.
4. Aislamiento de archivos pendientes.
5. Protección contra acceso de usuarios no autorizados.
6. Integridad SHA-256.
7. Detección de archivos modificados.
8. Transiciones de estado válidas.
9. Rechazo de transiciones no autorizadas.
10. Fallos del inspector.
11. Fallos de moderación.
12. Bloqueo ante resultados incompletos.
13. Prevención de aprobaciones duplicadas.
14. Eliminación de archivos expirados.
15. Limpieza de archivos temporales.
16. Recuperación ante interrupciones.
17. Protección contra accesos simultáneos incompatibles.

15. Criterios de finalización

El módulo solo podrá considerarse terminado cuando:

- La recepción funcione correctamente.
- Los archivos permanezcan aislados.
- El almacenamiento sea privado.
- La integridad criptográfica esté comprobada.
- Las transiciones de estado estén protegidas.
- La comunicación con el inspector funcione.
- La comunicación con moderación funcione.
- Los errores bloqueen la publicación.
- La eliminación sea segura y verificable.
- Las pruebas automatizadas estén aprobadas.
- La integración con el backend esté comprobada.

16. Regla fundamental

La cuarentena no es un almacenamiento temporal de acceso libre. Es una frontera de seguridad obligatoria.

Ningún sticker podrá llegar a los chats privados, grupos, perfil o almacenamiento definitivo sin haber superado la inspección técnica, la moderación y la comprobación final de integridad.

La aprobación siempre será una decisión del backend de LIRA.
