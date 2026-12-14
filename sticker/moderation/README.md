LIRA — Motor de moderación de stickers

Objetivo

Analizar el contenido visual, sonoro y contextual de los archivos multimedia antes de permitir su publicación en LIRA.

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

Cada resultado debe estar asociado al SHA-256 del archivo recibido. No se aceptarán resultados correspondientes a otro archivo, artefactos modificados o análisis incompletos.

Seguridad

- No confiar en extensiones ni MIME declarados.
- No publicar archivos pendientes.
- No aprobar ante errores, timeouts o fallos del proveedor.
- No permitir que un resultado incierto libere un archivo.
- Mantener los originales en cuarentena privada.
- No desplegar este módulo en producción hasta completar las pruebas y la integración.

Cloudflare Workers AI — integración auxiliar de audio

Archivo: cloudflare-whisper.js
Modelo: @cf/openai/whisper-large-v3-turbo
Endpoint REST: https://api.cloudflare.com/client/v4/accounts/{CLOUDFLARE_ACCOUNT_ID}/ai/run/@cf/openai/whisper-large-v3-turbo

Variables privadas necesarias en Railway:
- CLOUDFLARE_ACCOUNT_ID
- CLOUDFLARE_API_TOKEN

El token necesita el permiso Workers AI Read. No se requiere instalar un paquete npm adicional.

El inspector extrae segmentos WAV mono de 16 kHz, de hasta 10 segundos y 1 MB. El adaptador valida el WAV y lo envía codificado en Base64. No guarda ni registra el texto transcrito.

IMPORTANTE: Whisper es reconocimiento de voz (ASR), no un clasificador de gemidos ni de sonidos sexuales no verbales. Por eso el adaptador devuelve "review" incluso cuando la transcripción funciona; una transcripción vacía tampoco equivale a audio seguro. Esta integración no cierra la fase 6/21 ni autoriza la publicación de audio.

El código no reintenta solicitudes. Ante cuota agotada devuelve revisión y no intenta pagar ni cambiar de plan. Mantener Workers Free; no activar Workers Paid, tarjeta ni recargas automáticas.

La factoría createDefaultModerationEngine conecta el adaptador automáticamente cuando no se proporciona un audioAnalyzer personalizado.

Estado

Fase 6/21 — integración auxiliar de Cloudflare preparada; detector acústico no verbal todavía pendiente de validación.
