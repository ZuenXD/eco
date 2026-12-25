# Seguridad

Si encuentras un fallo de seguridad, no lo publiques en *Issues*: usa **Security → Report a vulnerability** en esta página.

- Eco no tiene servidor ni cuentas. Los sonidos y las estadísticas se quedan en tus aparatos.
- Solo se conecta por HTTPS a TikTok y sus servidores de contenido, a lrclib.net si buscas una letra y a GitHub para
  buscar y descargar versiones nuevas, si no lo apagas en Ajustes. La lista está en `core/src/main/kotlin/app/eco/core/Links.kt`.
- El móvil acepta un ordenador nuevo solo mientras está abierta su pantalla de conexión, con TLS y un código de un solo uso. Los que ya
  están vinculados entran sin código, con una llave propia, mientras Eco está abierto o sonando. Se quitan en Ajustes.
- Una versión nueva se instala solo si lleva la firma de este proyecto: en Android, el mismo certificado que la instalada; en Windows,
  una firma Ed25519 que cubre el instalador y su número de versión. Se comprueba al descargarla y otra vez justo antes de instalarla.
- Descarga Eco solo desde *Releases* de este proyecto. Huella SHA-256 del certificado del APK:
  `44:27:21:13:8C:A3:88:12:AC:F7:1C:EE:A3:7F:B9:D9:55:E5:A4:17:22:D4:38:CA:75:80:30:DD:1A:50:9E:A0`
