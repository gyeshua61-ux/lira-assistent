# LIRA — Sistema nativo de stickers

Este directorio contiene la infraestructura del creador de stickers animados de LIRA.

## Arquitectura

- inspector/: inspección técnica de archivos multimedia.
- quarantine/: almacenamiento temporal privado.
- moderation/: análisis y decisiones de moderación.
- worker/: procesamiento multimedia aislado.

## Seguridad

1. Ningún archivo se publica antes de superar la moderación.
2. La inspección utiliza el contenido real del archivo.
3. Los archivos originales permanecen en cuarentena privada.
4. Los fallos de inspección nunca se consideran aprobaciones.
5. La duración máxima prevista es de cinco minutos, sujeta a límites técnicos.

## Estado del desarrollo

Área 7 — Creador nativo de stickers.

Intervención 1/21: política de moderación definida.
Intervención 2/21: inspector multimedia en preparación.
