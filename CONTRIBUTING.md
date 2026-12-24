# Colaborar

Las ideas, los fallos y las traducciones van en *Issues*. Para cambios de código, abre una *pull request* con sus pruebas.

- `core`: lógica sin Android (enlaces, página de TikTok, red con lista cerrada de servidores, biblioteca, repetidos, sincronización).
- `app`: Android. `desktop/sync`: motor de sincronización. `desktop/app` y `desktop/ui`: programa e interfaz de Windows.
- `i18n`: textos en cada idioma.
- `tools/fake-tiktok`: servidor local que imita a TikTok para las pruebas en emulador.

Si TikTok cambia, lo que se lee de su página está en `core/.../TikTokPage.kt` y los servidores permitidos en `core/.../Links.kt`.

## Versión para publicar
La firma de Android se lee de `keystore.properties` y `eco.jks`, que **nunca** se suben. Sin ellos se compila igual, sin firmar.
Una copia propia del proyecto debe cambiar `eco.repo` en `gradle.properties`.

El instalador de Windows, desde Linux con `mingw-w64` y `nsis`:

    cd desktop
    cargo build --release -p eco --target x86_64-pc-windows-gnu
    makensis -DBIN=$PWD/target/x86_64-pc-windows-gnu/release -DOUT=$PWD/Eco-Setup.exe installer/eco.nsi

## Pruebas más completas
- Sincronización real: `./gradlew :core:fakePhone --args="<carpeta con library.json>"` y, a la vez, `ECO_PHONE=<carpeta> cargo test -p eco-sync`.
- Emulador: `tools/fake-tiktok/server.py` necesita `srv.pem` y `srv.key` firmados por la CA de `app/src/debug/res/raw/test_ca.pem`
  (crea la tuya; solo la acepta la versión de depuración), y el emulador arrancado con `-dns-server 127.0.0.1`.
