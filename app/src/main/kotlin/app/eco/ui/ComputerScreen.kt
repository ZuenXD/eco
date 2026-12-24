package app.eco.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.eco.ComputerLink
import app.eco.Transfer
import kotlinx.coroutines.delay

@Composable
fun ComputerScreen(ui: EcoUi, back: () -> Unit) {
    var connecting by remember { mutableStateOf(false) }
    val computers by ui.repo.computers.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(bottom = 24.dp)) {
        IconButton(back, Modifier.padding(4.dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Volver") }
        Text("Ordenador y copias", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.headlineLarge)

        SectionTitle("Eco en tu ordenador")
        Panel {
            if (!connecting) {
                Text("Escucha lo mismo en Windows. Los dos aparatos tienen que estar en el mismo wifi.", color = Muted)
                Button({ connecting = true }, Modifier.padding(top = 14.dp).fillMaxWidth().height(50.dp)) {
                    Icon(Icons.Rounded.Computer, null); Text("Conectar con el ordenador", Modifier.padding(start = 10.dp))
                }
            } else {
                KeepListening(ui.link)
                Connection(ui.link.state, linked = computers.isNotEmpty())
                TextButton({ connecting = false }, Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp)) { Text("Dejar de conectar") }
            }
        }
        computers.forEach { c ->
            Row(Modifier.fillMaxWidth().padding(start = 32.dp, end = 16.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(c.name, Modifier.weight(1f), maxLines = 1)
                TextButton({ ui.overlay = Overlay.ForgetComputer(c.id) }) { Text("Desvincular") }
            }
        }

        SectionTitle("Copias")
        Panel {
            Text("Guarda tus sonidos como archivos normales, para pasarlos por cable o tenerlos a salvo si cambias de móvil.", color = Muted)
            val busy = ui.transfer.state is Transfer.State.Working
            Button(ui.exportMusic, Modifier.padding(top = 14.dp).fillMaxWidth().height(50.dp), enabled = !busy) {
                Icon(Icons.Rounded.FolderOpen, null); Text("Exportar a una carpeta", Modifier.padding(start = 10.dp))
            }
            FilledTonalButton(ui.restoreCopy, Modifier.padding(top = 8.dp).fillMaxWidth().height(50.dp), enabled = !busy) {
                Icon(Icons.Rounded.Restore, null); Text("Recuperar una copia", Modifier.padding(start = 10.dp))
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
fun Connection(state: ComputerLink.State, linked: Boolean) = Column {
    when (state) {
        ComputerLink.State.Off -> {}
        ComputerLink.State.NoWifi -> Text("Conecta el móvil al wifi de casa para continuar.")
        ComputerLink.State.Failed -> Text("No se ha podido abrir la conexión. Cierra Eco del todo y vuelve a entrar.", color = MaterialTheme.colorScheme.error)
        is ComputerLink.State.On -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Wifi, null, Modifier.size(20.dp), tint = Accent)
                Text(state.note, Modifier.padding(start = 12.dp), fontWeight = FontWeight.SemiBold)
            }
            Text(if (linked) "En tu ordenador ya vinculado no hace falta código: abre Eco allí y se pondrá al día. Para añadir otro, escribe en él:"
                else "Abre Eco en el ordenador y escribe este código:", Modifier.padding(top = 16.dp), color = Muted)
            Text(if (state.code.length == 10) state.code.take(5) + "-" + state.code.drop(5) else "…",
                Modifier.padding(vertical = 10.dp).align(Alignment.CenterHorizontally).semantics { contentDescription = "Código: " + state.code.toList().joinToString(" ") },
                fontFamily = FontFamily.Monospace, fontSize = 34.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold, color = Accent)
            Text("Dirección de este móvil: ${state.address}", style = MaterialTheme.typography.bodySmall, color = Muted)
        }
    }
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Card).padding(18.dp), content = content)
