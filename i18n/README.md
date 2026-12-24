# Idiomas / Languages

Los textos se escriben en español en el código. Cada archivo de `strings/` los traduce a un idioma:
`"texto en español": "traducción"`. `{0}` y `{1}` se sustituyen por un nombre o un número y tienen que conservarse.
La app de Android y la de Windows usan los mismos archivos.

Texts are written in Spanish in the code; each file in `strings/` translates them. Keep `{0}` and `{1}`.

Para añadir un idioma: copia `en.json`, tradúcelo, y añádelo a `languages` en `core/.../Strings.kt` y en
`desktop/ui/app.js`, y a `strings` en `desktop/app/src/main.rs`. `gradle :core:test` avisa si falta algo.
