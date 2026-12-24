# Eco

Guarda en el móvil Android el audio exacto de un TikTok y escúchalo como en un reproductor de música. Uso personal.

## Módulos
- `core`: lógica sin Android (enlaces, página de TikTok, red con lista cerrada de servidores, biblioteca, letra).
- `app`: Android (guardar, reproducir, pantallas).
- `tools/fake-tiktok`: servidor local que imita a TikTok para las pruebas en emulador.

## Compilar
Hace falta el SDK de Android 36 y JDK 21.

    gradle :core:test
    gradle :app:assembleRelease

La firma se lee de `keystore.properties` y `eco.jks`, que no están en git. Sin esa misma firma, Android no acepta
una actualización encima de la app instalada.

## Pruebas en emulador
`tools/fake-tiktok/server.py` necesita `srv.pem`/`srv.key` firmados por la CA de `app/src/debug/res/raw/test_ca.pem`
(solo la acepta la versión de depuración) y un emulador arrancado con `-dns-server 127.0.0.1`.
Después: `am instrument -w -e class app.eco.SaveFlowTest app.eco.sonidos.test/androidx.test.runner.AndroidJUnitRunner`.

## Si TikTok cambia
Lo que se lee de su página está en `core/.../TikTokPage.kt`; los servidores permitidos, en `core/.../Links.kt`.
