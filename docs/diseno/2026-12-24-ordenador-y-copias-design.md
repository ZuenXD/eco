# Eco 1.2: fotos, copias y ordenador

Estado: el usuario eligió «las dos» (exportar y app de Windows con sincronización por wifi) el 24-12-2026.

## Publicaciones de fotos
TikTok solo incluye la música si la publicación se pide con `/video/`. Se pide así y se guarda el sonido enlazado.

## Exportar y recuperar (móvil)
- **Exportar a una carpeta:** el usuario elige carpeta; Eco crea dentro `Eco/` con cada sonido como `Artista - Título.m4a`
  (o `.mp3`, `.webm`…), una lista `.m3u8` por playlist y `Eco-copia.zip`. Repetirlo no duplica nada.
- **Recuperar una copia:** se elige `Eco-copia.zip`; añade lo que falte sin borrar ni pisar lo que haya.
- El zip se trata como archivo no fiable: solo se aceptan nombres que figuren en su biblioteca, con límite de tamaño.

## Conexión móvil–ordenador
- El móvil es el original; el ordenador, una copia. Escucha solo mientras la pantalla «Conectar con el ordenador» está abierta.
- TLS con certificado propio creado en el Android Keystore. Puerto fijo 47813.
- **Primera vez:** el móvil muestra un código de 10 caracteres (50 bits). Se deriva una clave con PBKDF2 (200 000 vueltas) y
  ambos lados demuestran que la conocen con un HMAC ligado al certificado, así un intermediario no puede colarse.
  Cinco fallos cambian el código. Después el ordenador guarda la huella del certificado y una llave propia de 256 bits.
- El ordenador busca el móvil en la última dirección conocida y, si no, en la red local; también se puede escribir a mano.
- **Rutas:** `POST /pair`, `POST /sync`, `GET /file/<nombre>` (solo archivos de la biblioteca), `POST /done` (aviso de que ya está todo).
- En `/sync` el ordenador manda sus cambios pendientes (favoritos y playlists) y sus minutos; el móvil los aplica y devuelve
  la biblioteca completa. Las operaciones se pueden repetir sin efecto. Los minutos se guardan por aparato y se suman.
- Desde el móvil se puede desvincular el ordenador.

## Eco para Windows
- Tauri 2 (Rust) con la interfaz en HTML propio, sin contenido remoto y con CSP estricta. Usa WebView2, incluido en Windows 10/11.
- Mismo diseño: barra lateral, inicio, buscar, playlists, reproductor, letra, minutos por año, teclas multimedia.
- En el ordenador se escucha, se marcan favoritos y se organizan playlists. Guardar, editar y borrar sonidos se hace en el móvil.
- Instalador NSIS por usuario, sin permisos de administrador.

## Audios repetidos
- Cada sonido tiene una huella acústica calculada en el móvil (signo de los cambios de energía entre 32 bandas, cada 46 ms).
  Resiste otra compresión, otro volumen y recortes. Una versión acelerada o ralentizada cuenta como distinta.
- Son iguales si coincide al menos el 80 % del más corto, con un mínimo de 4 segundos.
- Antes de guardar uno repetido, Eco pregunta. En las listas, las copias más nuevas llevan «Audio repetido» en naranja;
  la más antigua no, para poder borrar las marcadas sin quedarse sin el sonido.

## Enfoques descartados
- Servidor en internet: coste y más exposición.
- Compose Desktop: 100 MB de Java y sin descodificador AAC/Opus propio.
