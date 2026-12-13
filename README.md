# LIRA — Sistema de stickers

Este directorio contiene la infraestructura del creador
nativo de stickers animados de LIRA.

## Arquitectura

- inspector/: inspección técnica de archivos multimedia.
- quarantine/: recepción y aislamiento de archivos pendientes.
- moderation/: análisis y decisiones de moderación.
- worker/: procesamiento multimedia aislado.

## Reglas

1. Ningún archivo se publica antes de superar la moderación.
2. La inspección se realiza sobre el contenido real, no sobre su extensión.
3. Los archivos originales se conservan en cuarentena privada.
4. Los fallos de inspección nunca se consideran aprobaciones.
5. El límite funcional previsto para los stickers es de cinco minutos.

## Estado

Intervención 2/21 — Inspector multimedia.
