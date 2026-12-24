# Seguridad

Si encuentras un fallo de seguridad, no lo publiques en *Issues*: usa **Security → Report a vulnerability** en esta página.

- Eco no tiene servidor ni cuentas. Los sonidos y las estadísticas se quedan en tus aparatos.
- Solo se conecta por HTTPS a TikTok y sus servidores de contenido, a lrclib.net si buscas una letra y a api.github.com
  si buscas actualizaciones. La lista está en `core/src/main/kotlin/app/eco/core/Links.kt`.
- El móvil acepta al ordenador solo mientras está abierta su pantalla de conexión, con TLS y un código de un solo uso.
- Descarga Eco solo desde *Releases* de este proyecto. Huella SHA-256 del certificado del APK:
  `44:27:21:13:8C:A3:88:12:AC:F7:1C:EE:A3:7F:B9:D9:55:E5:A4:17:22:D4:38:CA:75:80:30:DD:1A:50:9E:A0`
