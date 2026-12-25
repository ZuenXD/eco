package app.eco.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.eco.ComputerLink
import app.eco.Transfer
import app.eco.Updater
import kotlinx.coroutines.delay
import app.eco.core.t

@Composable
fun SettingsScreen(ui: EcoUi, back: () -> Unit) {
    var connecting by remember { mutableStateOf(false) }
    val computers by ui.repo.computers.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(bottom = 24.dp)) {
        IconButton(back, Modifier.padding(4.dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, t("Volver")) }
        Text(t("Ajustes"), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.headlineLarge)

        SectionTitle(t("Eco en tu ordenador"))
        Panel {
            if (!connecting) {
                Text(t("Escucha lo mismo en Windows. Los dos aparatos tienen que estar en el mismo wifi."), color = Muted)
                Button({ connecting = true }, Modifier.padding(top = 14.dp).fillMaxWidth().height(50.dp)) {
                    Icon(Icons.Rounded.Computer, null); Text(t("Conectar con el ordenador"), Modifier.padding(start = 10.dp))
                }
            } else {
                KeepListening(ui.link)
                var another by remember { mutableStateOf(false) }
                val on = ui.link.state as? ComputerLink.State.On
                // A paired computer needs no code, so none is shown to confuse.
                if (computers.isNotEmpty() && !another && on != null) {
                    Text(on.note, fontWeight = FontWeight.SemiBold)
                    Text(t("Abre Eco en tu ordenador y se pondrá al día. Es un dispositivo de confianza: no hace falta código."), Modifier.padding(top = 8.dp), color = Muted)
                    TextButton({ another = true }) { Text(t("Añadir otro ordenador")) }
                } else Connection(ui.link.state)
                TextButton({ connecting = false }, Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp)) { Text(t("Dejar de conectar")) }
            }
        }
        computers.forEach { c ->
            Row(Modifier.fillMaxWidth().padding(start = 32.dp, end = 16.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.VerifiedUser, null, Modifier.size(20.dp), tint = Accent)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(t("De confianza: se conecta sin código"), color = Muted, style = MaterialTheme.typography.bodySmall)
                }
                TextButton({ ui.overlay = Overlay.ForgetComputer(c.id) }) { Text(t("Desvincular")) }
            }
        }

        SectionTitle(t("Copias"))
        Panel {
            Text(t("Guarda tus sonidos como archivos normales, para pasarlos por cable o tenerlos a salvo si cambias de móvil."), color = Muted)
            val busy = ui.transfer.state is Transfer.State.Working
            Button(ui.exportMusic, Modifier.padding(top = 14.dp).fillMaxWidth().height(50.dp), enabled = !busy) {
                Icon(Icons.Rounded.FolderOpen, null); Text(t("Exportar a una carpeta"), Modifier.padding(start = 10.dp))
            }
            FilledTonalButton(ui.restoreCopy, Modifier.padding(top = 8.dp).fillMaxWidth().height(50.dp), enabled = !busy) {
                Icon(Icons.Rounded.Restore, null); Text(t("Recuperar una copia"), Modifier.padding(start = 10.dp))
            }
            when (val s = ui.transfer.state) {
                Transfer.State.Idle -> {}
                is Transfer.State.Working -> {
                    Text(s.text, Modifier.padding(top = 14.dp, bottom = 8.dp))
                    if (s.part != null) LinearProgressIndicator({ s.part }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                is Transfer.State.Done -> Text(s.text, Modifier.padding(top = 14.dp), color = Accent)
                is Transfer.State.Failed -> Text(s.text, Modifier.padding(top = 14.dp), color = MaterialTheme.colorScheme.error)
            }
        }

        SectionTitle("Eco")
        Panel {
            Line(Icons.Rounded.Language, t("Idioma"), ui.languages.shown()) { ui.overlay = Overlay.PickLanguage }
            Updates(ui)
            Line(Icons.Rounded.Lightbulb, t("Enviar una sugerencia"), t("Ideas, fallos, traducciones…")) { ui.overlay = Overlay.Suggest }
        }
    }
}

@Composable
private fun Updates(ui: EcoUi) {
    val updates = ui.updates
    val state = updates.state
    val text = when (state) {
        Updater.State.Idle -> t("Tienes la versión {0}", updates.version)
        Updater.State.Checking -> t("Buscando…")
        Updater.State.Latest -> t("Ya tienes la última versión, la {0}", updates.version)
        is Updater.State.Failed -> state.text
        is Updater.State.Found -> t("Hay una versión nueva: {0}", state.release.version)
        is Updater.State.Downloading -> t("Descargando la versión {0}…", state.version)
        is Updater.State.Ready -> if (updates.waitsForTap) t("La versión {0} está lista.", state.version) else t("La versión {0} está lista. Se instalará cuando no uses Eco.", state.version)
        is Updater.State.Installing -> t("Instalando la versión {0}…", state.version)
    }
    Line(Icons.Rounded.SystemUpdate, t("Buscar actualizaciones"), text) { updates.look(byHand = true) }
    if (state is Updater.State.Found || state is Updater.State.Ready) Column(Modifier.padding(start = 40.dp, bottom = 8.dp)) {
        if (state is Updater.State.Found && state.release.notes.isNotEmpty()) Text(state.release.notes, color = Muted, style = MaterialTheme.typography.bodyMedium, maxLines = 12, overflow = TextOverflow.Ellipsis)
        if (state is Updater.State.Found) Button({ updates.download(state.release) }, Modifier.padding(top = 8.dp)) { Text(t("Descargar")) }
        else Button(ui.installUpdate, Modifier.padding(top = 8.dp)) { Text(t("Instalar ahora")) }
        Text(t("Se instala encima: no pierdes nada."), Modifier.padding(top = 4.dp), color = Muted, style = MaterialTheme.typography.bodySmall)
    }
    SwitchLine(t("Actualizar Eco automáticamente"), t("Busca versiones nuevas en GitHub, comprueba su firma y las instala cuando no lo usas."), updates.automatic) { updates.automatic = it }
}

@Composable
private fun Line(icon: ImageVector, title: String, detail: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Icon(icon, null, tint = Accent)
    Column(Modifier.padding(start = 16.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(detail, color = Muted, style = MaterialTheme.typography.bodyMedium)
    }
}

/** The phone answers only while this is on screen; the screen stays lit meanwhile. */
@Composable
private fun KeepListening(link: ComputerLink) {
    val view = LocalView.current
    LifecycleStartEffect(link) {
        link.start()
        view.keepScreenOn = true
        onStopOrDispose { view.keepScreenOn = false; link.stop() }
    }
    LaunchedEffect(link) { while (true) { delay(4_000); if (link.state != ComputerLink.State.Off) link.start() } }
}

@Composable
fun Connection(state: ComputerLink.State) = Column {
    when (state) {
        ComputerLink.State.Off -> {}
        ComputerLink.State.NoWifi -> Text(t("Conecta el móvil al wifi de casa para continuar."))
        ComputerLink.State.Failed -> Text(t("No se ha podido abrir la conexión. Cierra Eco del todo y vuelve a entrar."), color = MaterialTheme.colorScheme.error)
        is ComputerLink.State.On -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Wifi, null, Modifier.size(20.dp), tint = Accent)
                Text(state.note, Modifier.padding(start = 12.dp), fontWeight = FontWeight.SemiBold)
            }
            Text(t("Abre Eco en el ordenador y escribe este código. Solo hace falta la primera vez:"), Modifier.padding(top = 16.dp), color = Muted)
            Text(if (state.code.length == 10) state.code.take(5) + "-" + state.code.drop(5) else "…",
                Modifier.padding(vertical = 10.dp).align(Alignment.CenterHorizontally).semantics { contentDescription = t("Código: {0}", state.code.toList().joinToString(" ")) },
                fontFamily = FontFamily.Monospace, fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold, color = Accent)
            Text(t("Dirección de este móvil: {0}", state.address), style = MaterialTheme.typography.bodySmall, color = Muted)
        }
    }
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card).padding(18.dp), content = content)
