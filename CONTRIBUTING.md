# Colaborar

Las ideas, los fallos y las traducciones van en *Issues*. Para cambios de código, abre una *pull request* con sus pruebas.

- `core`: lógica sin Android (enlaces, página de TikTok, red con lista cerrada de servidores, biblioteca, repetidos, sincronización).
- `app`: Android. `desktop/sync`: motor de sincronización. `desktop/app` y `desktop/ui`: programa e interfaz de Windows.
- `i18n`: textos en cada idioma.
- `tools/fake-tiktok`: servidor local que imita a TikTok para las pruebas en emulador.

Si TikTok cambia, lo que se lee de su página está en `core/.../TikTokPage.kt` y los servidores permitidos en `core/.../Links.kt`.

## Versión para publicar
La firma de Android se lee de `keystore.properties` y `eco.jks`, que **nunca** se suben. Sin ellos se compila igual, sin firmar.
Una copia propia del proyecto debe cambiar `eco.repo` y `eco.windowsKey` en `gradle.properties`.

El instalador de Windows, desde Linux con `mingw-w64` y `nsis`:

    cd desktop
    cargo build --release -p eco --target x86_64-pc-windows-gnu
    makensis -DVERSION=1.5.0 -DBIN=$PWD/target/x86_64-pc-windows-gnu/release -DOUT=$PWD/sin-firma.exe installer/eco.nsi
    cargo run -p eco-sync --example firmar -- <eco-windows.key> 1.5.0 sin-firma.exe Eco-Setup-1.5.exe

La firma de Windows es la clave `eco-windows.key`, que tampoco se sube **nunca**. Su mitad pública es `eco.windowsKey`; sin la privada,
los Eco ya instalados no aceptarían más versiones. Una nueva se crea con `firmar -- nueva <archivo>`.

En *Releases*, la etiqueta es `v1.5` y los archivos tienen que llamarse `Eco-1.5.apk` y `Eco-Setup-1.5.exe` (o `Eco-Windows-1.5.zip`, con
el instalador dentro): son los que busca Eco para actualizarse.

## Pruebas más completas
- Actualizarse de verdad: `tools/probar-actualizacion.py` en un emulador y `desktop/test/actualizar.mjs` en Windows. GitHub las pasa en
  cada *pull request*, con firmas hechas en el momento.
- Cómo suena lo modificado: `app.eco.PlayingTest` en un emulador y `desktop/test/sonido.mjs` en un navegador.
- Sincronización real: `./gradlew :core:fakePhone --args="<carpeta con library.json>"` y, a la vez, `ECO_PHONE=<carpeta> cargo test -p eco-sync`.
- Emulador: `tools/fake-tiktok/server.py` necesita `srv.pem` y `srv.key` firmados por la CA de `app/src/debug/res/raw/test_ca.pem`
  (crea la tuya; solo la acepta la versión de depuración), y el emulador arrancado con `-dns-server 127.0.0.1`.
