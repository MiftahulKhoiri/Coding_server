package id.codingserver.android.ui.servers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.common.kit.ErrorState
import id.codingserver.android.ui.common.kit.IconTile
import id.codingserver.android.ui.common.kit.Kit
import id.codingserver.android.ui.common.kit.PrimaryButton
import id.codingserver.android.ui.common.kit.SecondaryButton
import id.codingserver.android.ui.common.kit.StatusPill
import id.codingserver.android.ui.home.serverState
import kotlin.math.max
import kotlinx.coroutines.launch

@Composable
fun LoginScreen(vm: AppViewModel, onLoggedIn: () -> Unit, onChangeServer: () -> Unit) {
    val client by vm.client.collectAsState()
    val online by vm.online.collectAsState()
    var username by remember(client) { mutableStateOf(client?.server?.username?.ifBlank { "admin" } ?: "admin") }
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val ready = !busy && username.isNotBlank() && password.isNotBlank()

    fun submit() {
        if (!ready) return
        busy = true; error = null
        focus.clearFocus()
        scope.launch {
            vm.login(username.trim(), password)
                .onSuccess { password = ""; onLoggedIn() }
                .onFailure { error = it.message ?: "Gagal masuk" }
            busy = false
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Kit.xl),
           horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(top = 56.dp, bottom = Kit.xl), verticalArrangement = Arrangement.spacedBy(Kit.l)) {
            val (state, tone) = serverState(online)
            IconTile(Icons.Default.Dns, tone, 56.dp)
            Column(verticalArrangement = Arrangement.spacedBy(Kit.xs)) {
                Text("Masuk ke ${client?.server?.name ?: "server"}", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(client?.baseUrl.orEmpty().trimEnd('/'), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StatusPill(if (online == false) "Terputus, periksa jaringan atau alamat" else state, tone)
            OutlinedTextField(username, { username = it }, label = { Text("Nama pengguna") }, singleLine = true, shape = Kit.controlShape,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(password, { password = it }, label = { Text("Sandi") }, singleLine = true, shape = Kit.controlShape,
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton({ visible = !visible }) {
                        Icon(if (visible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                             if (visible) "Sembunyikan sandi" else "Tampilkan sandi")
                    }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { submit() }), modifier = Modifier.fillMaxWidth())
            error?.let { ErrorState(it) }
            PrimaryButton("Masuk", ::submit, Modifier.fillMaxWidth(), enabled = ready || busy, busy = busy)
            SecondaryButton("Ganti server", onChangeServer, Modifier.fillMaxWidth())
            Text("Pertama kali? Sandi admin awal tersimpan di server: workspace/metadata/initial_admin_password.txt",
                 style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
