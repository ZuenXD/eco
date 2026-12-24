# Eco

Guarda en el móvil Android el audio exacto de un TikTok y escúchalo como en un reproductor de música, también en
Windows. Uso personal.

## Módulos
- `core`: lógica sin Android (enlaces, página de TikTok, red con lista cerrada de servidores, biblioteca, letra).
- `app`: Android (guardar, reproducir, pantallas).
- `desktop`: Eco para Windows. `sync` es el motor de sincronización (Rust), `app` el programa (Tauri), `ui` la interfaz.
- `tools/fake-tiktok`: servidor local que imita a TikTok para las pruebas en emulador.

## Compilar
Hace falta el SDK de Android 36 y JDK 21.

    gradle :core:test
    gradle :app:assembleRelease

La firma se lee de `keystore.properties` y `eco.jks`, que no están en git. Sin esa misma firma, Android no acepta
una actualización encima de la app instalada.

Para Windows, desde Linux (con `mingw-w64` y `nsis`):

    cd desktop
    cargo test -p eco-sync
    cargo build --release -p eco --target x86_64-pc-windows-gnu
    makensis -DBIN=$PWD/target/x86_64-pc-windows-gnu/release -DOUT=$PWD/Eco-Setup.exe installer/eco.nsi

Para probar la sincronización sin móvil: `gradle :core:fakePhone --args="<carpeta con library.json>"` y
`ECO_PHONE=<carpeta> cargo test -p eco-sync`.

## Pruebas en emulador
`tools/fake-tiktok/server.py` necesita `srv.pem`/`srv.key` firmados por la CA de `app/src/debug/res/raw/test_ca.pem`
(solo la acepta la versión de depuración) y un emulador arrancado con `-dns-server 127.0.0.1`.
Después: `am instrument -w -e class app.eco.SaveFlowTest app.eco.sonidos.test/androidx.test.runner.AndroidJUnitRunner`.

## Si TikTok cambia
Lo que se lee de su página está en `core/.../TikTokPage.kt`; los servidores permitidos, en `core/.../Links.kt`.
