<div align="center">
<img src="desktop/app/icons/icon.png" width="96" alt="">

# Eco

**Guarda el audio exacto de un TikTok y escúchalo como música. En Android y en Windows.**

[Descargar](../../releases/latest) · [Sugerir algo](../../issues/new/choose) · [English](README.en.md)
</div>

![Eco en el móvil](docs/imagenes/movil.png)
![Eco en Windows](docs/imagenes/windows.png)

## Qué hace
- **Guarda en dos toques:** en TikTok, *Compartir → Eco → Guardar*. Se queda la versión que has oído: acelerada, cortada o sin nombre.
- **Suena sin conexión:** playlists, favoritos, bucle, aleatorio, letra y la onda del sonido.
- **Tu propia versión:** cambia la velocidad, el tono y el volumen, o recorta un trozo y ponlo en bucle. El original no se toca.
- **Para dormir:** un temporizador baja la música y la para.
- **Avisa de los repetidos:** compara cómo suenan, no cómo se llaman.
- **Resumen del año:** minutos y sonidos más escuchados, también como imagen para compartir.
- **También en Windows:** úsalo solo en el ordenador o ponlo al día con el móvil por el wifi de casa, sin servidores.
  La música pasa de uno a otro y sigue por donde iba.
- **En tu idioma:** español, inglés, portugués, francés, italiano y alemán.

## Privacidad
Sin cuentas, anuncios ni rastreadores. Todo se queda en tus aparatos. Eco solo se conecta a TikTok para guardar un sonido, a
lrclib.net si buscas una letra y a GitHub para buscar versiones nuevas, que se puede apagar. Más detalles en [SECURITY.md](SECURITY.md).

## Instalar
- **Android 8 o superior:** descarga el `.apk` de [Releases](../../releases/latest), ábrelo y permite la instalación.
- **Windows 10 u 11:** descarga `Eco-Setup`. Windows avisará de «editor desconocido» porque el instalador no lleva una firma de
  pago: *Más información → Ejecutar de todas formas*.

Desde la 1.5, Eco se actualiza solo: comprueba la firma de cada versión nueva y la instala al cerrarse (Windows) o cuando no lo usas
(Android). Se apaga en *Ajustes*. Para llegar a la 1.5 desde una anterior, instálala encima.

## Uso responsable
Eco es una herramienta para uso personal. No incluye, aloja ni distribuye música ni vídeos. No está afiliado a TikTok ni cuenta con
su aprobación; «TikTok» es una marca de su propietario. Los audios pueden tener derechos de autor: guarda y usa solo aquello para lo
que tengas permiso o que la ley de tu país te permita, y respeta las condiciones de cada servicio.

## Para desarrolladores
Android está en Kotlin (Compose y Media3) y Windows en Rust (Tauri). La lógica común está en `core` y los textos en
[`i18n`](i18n/README.md). Los detalles del diseño, en [`docs/diseno`](docs/diseno).

    ./gradlew :core:test                  # lógica
    ./gradlew :app:testDebugUnitTest      # dibuja las pantallas en app/build/pictures
    ./gradlew :app:assembleDebug          # app de Android (SDK 36, JDK 21)
    cd desktop && cargo test -p eco-sync  # sincronización
    cargo run -p eco                      # app de escritorio

Más en [CONTRIBUTING.md](CONTRIBUTING.md). Eco se ha hecho con ayuda de IA (Claude Code).
