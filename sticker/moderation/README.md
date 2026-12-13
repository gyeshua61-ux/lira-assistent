LIRA — Motor de moderación de stickers

Objetivo

Analizar el contenido visual, sonoro y contextual de los archivos multimedia antes de permitir su publicación en LIRA.

Este módulo es independiente de WhatsApp y no utiliza sistemas de transporte de terceros.

Responsabilidades

1. Analizar los fotogramas extraídos por el inspector.
2. Analizar todas las pistas de audio presentes.
3. Evaluar el contexto general del contenido.
4. Detectar contenido prohibido según la política de LIRA.
5. Generar una decisión verificable vinculada al SHA-256 original.
6. Impedir aprobaciones cuando una revisión esté incompleta o sea incierta.

Categorías prohibidas

- Pornografía y desnudez explícita.
- Actos sexuales explícitos.
- Gemidos y sonidos sexuales explícitos.
- Violencia gráfica.
- Gore, mutilaciones y exposición explícita de sangre.

Contenido permitido

- Música normal y bandas sonoras.
- Anime y caricaturas no explícitas.
- Memes y humor.
- Lenguaje vulgar y malas palabras.
- Animales, personajes y efectos visuales.
- Arte y contenido educativo no explícito.

Decisiones

- "approved": todas las comprobaciones obligatorias fueron satisfactorias.
- "rejected": se detectó una infracción de la política.
- "review_required": existe incertidumbre, contradicción o análisis incompleto.

Una revisión incompleta nunca puede producir una aprobación.

Comprobaciones obligatorias

- "visual": análisis de contenido visual.
- "audio": análisis de todas las pistas de audio.
- "context": evaluación contextual.

Cuando no exista pista de audio, se utilizará "not_applicable".

Integridad

Cada resultado debe estar asociado al SHA-256 del archivo recibido.

No se aceptarán resultados correspondientes a otro archivo, artefactos modificados o análisis incompletos.

Seguridad

- No confiar en extensiones ni MIME declarados.
- No publicar archivos pendientes.
- No aprobar ante errores, timeouts o fallos del proveedor.
- No permitir que un resultado incierto libere un archivo.
- Mantener los originales en cuarentena privada.
- No desplegar este módulo en producción hasta completar las pruebas y la integración.

Contrato con cuarentena

El resultado debe proporcionar:

- "sha256"
- "complete"
- "decision"
- "engine"
- "engineVersion"
- "checks.visual"
- "checks.audio"
- "checks.context"
- "categories"

La cuarentena conservará la autoridad final sobre la transición de estados y la publicación.

Estado

Etapa 4/21 — Motor de moderación.

Implementación en desarrollo.
