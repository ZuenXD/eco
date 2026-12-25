# Eco 1.5: actualizarse solo, modificar sonidos y cambiar de aparato

Estado: pedido por el usuario el 25-12-2026.

## Actualizarse solo
- Al abrirse (y cada pocas horas en Windows), Eco pregunta a GitHub por la última versión, la descarga y comprueba su firma. Apagado en
  Ajustes, no pregunta nada; «Buscar actualizaciones» sigue ahí a mano.
- **Windows:** la firma Ed25519 va al final del propio instalador, así no hay otro archivo que publicar ni que olvidar. Cubre también el
  número de versión, para que una antigua no pueda pasar por nueva. Al cerrarse, Eco vuelve a comprobarla y abre el instalador en
  silencio; este deja la versión nueva completa en el disco antes de quitar la anterior, y no toca los accesos directos.
- **Android:** el certificado tiene que ser el mismo que el de la app instalada, y la versión, mayor. Desde Android 12, con el permiso
  dado una vez, se instala sin tocar nada cuando Eco no está en pantalla, ni suena, ni guarda nada. En los anteriores, o si el móvil pide
  confirmar, sale un aviso con «Instalar».
- La clave privada no está en GitHub: las pruebas usan otra que se crea en el momento.

## Modificar un sonido
- Se guarda cómo suena (velocidad, tono, trozo y volumen), nunca otro archivo. Volver al original es quitarlo.
- El tono acompaña a la velocidad, como en un *sped up* de verdad, salvo que se separe.
- **Android** lo hace al reproducir, con Media3. **Windows** prepara el sonido en memoria (`desktop/ui/adjust.js`).
- Se sincroniza. Un móvil con una versión anterior no lo entiende, así que el ordenador se lo guarda hasta que se actualice.

## Dispositivos de confianza
- Un ordenador vinculado ya tenía su propia llave, pero el móvil solo escuchaba con la pantalla de conexión abierta, que además
  enseñaba un código. Ahora escucha a los vinculados mientras Eco está abierto o sonando. Vincular uno nuevo sigue pidiendo esa pantalla.

## Cambiar de aparato
- El ordenador pregunta al móvil una vez por segundo qué suena (`/player`). En esa respuesta viaja también «sigue tú con esto».
- El que tenía la música no la para hasta que el otro confirma que ya suena allí.
- **Límites:** los dos en el mismo wifi y con Eco abierto. Android no deja que una app cerrada empiece a sonar sola, así que para pasar
  la música *al* móvil hay que tener Eco en pantalla; para llevársela *del* móvil basta con que esté sonando, aunque esté bloqueado.
  No se maneja un aparato desde el otro: la música cambia de sitio.

## Enfoques descartados
- Un archivo de firma aparte en cada versión: si se olvida subirlo, nadie se actualiza.
- Guardar cada versión modificada como otro archivo: ocupa el doble y se pierde el vínculo con el original.
- Un servidor propio para cambiar de aparato, como Spotify: coste, cuentas y menos privacidad.
