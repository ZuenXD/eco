# Eco: diseño

Estado: aprobado en la conversación (24-12-2026).

## Para qué
Guardar en el móvil Android el audio exacto de un TikTok (acelerado, cortado, sin nombre) y escucharlo como en
un reproductor de música. Uso personal, para alguien no técnico: lo primero es que sea fácil.

## Qué hace
- **Vía 1, enlace:** TikTok > Compartir > Eco > Guardar. También se puede pegar el enlace dentro de la app.
- **Vía 2, archivo:** compartir o elegir un vídeo/audio del móvil. Funciona sin internet.
- Se guarda el audio del vídeo sin recodificar. Si no se puede, el "sonido" que TikTok asocia al vídeo.
- La carátula es la portada del TikTok; en la vía 2, un fotograma del vídeo.
- Interfaz oscura tipo Spotify: Inicio, Buscar, Biblioteca, playlists, favoritos, minirreproductor, pantalla completa.
- Reproducción sin conexión, en segundo plano, bucle, aleatorio, controles en pantalla de bloqueo.
- Letra: se busca en LRCLIB solo al pulsar el botón, o se pega a mano.
- Nombre y artista editables.
- Tiempo de escucha por año (versión 1.1): el año actual en grande y los anteriores debajo, en pequeño. Solo cuenta
  lo que suena de verdad, también con la pantalla apagada. Se guarda solo en el móvil, en `listening.json`.

## Seguridad
- Sin cuenta, servidor propio, anuncios ni analítica. Sin permisos de archivos, contactos, micrófono o ubicación.
- Solo HTTPS y solo a una lista cerrada: TikTok y sus servidores de contenido, y lrclib.net. Se comprueba en cada redirección.
- Todo en el almacenamiento privado de la app. Sin copia de seguridad en la nube.
- Lo que llega de fuera (textos, enlaces, archivos) se valida y tiene límite de tamaño.
- La app no descarga ni ejecuta código propio nuevo. El navegador interno solo se usa si falla la lectura directa,
  limitado a TikTok, y borra sus datos al terminar.
- Pocas dependencias: AndroidX (Compose, Media3) y kotlinx.

## Fuera de esta versión
Reconocimiento tipo Shazam, publicación en Google Play, letra sincronizada, sincronización entre móviles.

## Enfoques
1. **Kotlin + Compose + Media3 (elegido):** nativo, ligero, el sistema descodifica el audio.
2. Kotlin con núcleo en Rust: más complejidad sin mejora apreciable.
3. yt-dlp embebido: más robusto con TikTok, pero mete Python en la app y necesita descargar código para actualizarse.
