package dev.lsm.spike.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import dev.lsm.spike.core.Session
import dev.lsm.spike.core.friendly
import dev.lsm.spike.data.*
import dev.lsm.spike.ui.components.*

@Composable
fun ServersScreen(onSwitch: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val loadedServers = remember(context) { ServerStore.load(context) }
    var servers by remember { mutableStateOf(loadedServers.servers) }
    var active by remember { mutableStateOf(ServerStore.activeId(context)) }
    var editing by remember { mutableStateOf<Server?>(null) }
    var preferenceError by remember { mutableStateOf(loadedServers.error) }
    var confirmRecovery by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }
    var testJob by remember { mutableStateOf<Job?>(null) }
    var testGeneration by remember { mutableIntStateOf(0) }
    var consoleOpen by rememberSaveable { mutableStateOf(false) }
    var logs by remember { mutableStateOf(Session.snapshot().takeLast(400)) }
    var shownStatus by remember { mutableStateOf("") }
    LaunchedEffect(status) { if (status.isNotEmpty()) shownStatus = status }

    DisposableEffect(Unit) {
        val listener: () -> Unit = { logs = Session.snapshot().takeLast(400) }
        Session.onLog = listener
        onDispose {
            testGeneration += 1
            val runningTest = testJob
            testJob = null
            runningTest?.cancel()
            if (Session.onLog === listener) Session.onLog = null
        }
    }

    fun select(id: String?) {
        testGeneration += 1
        val runningTest = testJob
        testJob = null
        runningTest?.cancel()
        testing = false
        if (id != active) onSwitch()
        val activationError = ServerStore.activate(context, id)
        active = id
        status = activationError.orEmpty()
        Session.add("Server selected → ${Session.base.ifEmpty { "none" }}")
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Column(
            Modifier.appear(0),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("Servers", style = MaterialTheme.typography.headlineMedium)
            Text(
                "Connect Spike to your NodeLink instance.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        preferenceError?.let { message ->
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.errorContainer
            ) {
                Text(
                    message,
                    Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }

        if (preferenceError?.startsWith("Saved server settings are malformed") == true) {
            OutlinedButton(
                onClick = { confirmRecovery = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Back up and reset server settings")
            }
        }

        if (confirmRecovery) {
            AlertDialog(
                onDismissRequest = { confirmRecovery = false },
                title = { Text("Recover server settings?") },
                text = {
                    Text(
                        "Spike will preserve the malformed settings in a private backup, " +
                            "then reset the active server list. You can add your server again."
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        try {
                            val backup = ServerStore.backupAndResetMalformed(context)
                            servers = emptyList()
                            active = null
                            ServerStore.activate(context, null)
                            preferenceError = null
                            status = "Settings backed up as $backup. Add your NodeLink server again."
                            Session.add("Malformed server settings backed up and reset")
                        } catch (error: Exception) {
                            status = error.message ?: "Could not recover server settings."
                        }
                        confirmRecovery = false
                    }) { Text("Back up and reset") }
                },
                dismissButton = {
                    TextButton(onClick = { confirmRecovery = false }) { Text("Cancel") }
                }
            )
        }

        if (servers.isEmpty()) {
            Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().appear(1)
        ) {
                Column(
                    Modifier.fillMaxWidth().padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        Modifier.size(56.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Server, contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                    Text("Your music server", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Add a NodeLink server with /v4/loadstream enabled to start playing.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        servers.forEachIndexed { index, server ->
            val selected = server.id == active
            val cardColor by animateColorAsState(
                targetValue = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh
                else MaterialTheme.colorScheme.surfaceContainerLow,
                animationSpec = tween(200),
                label = "server-card-$index"
            )
            Surface(
                onClick = { select(server.id) },
                modifier = Modifier.fillMaxWidth().animateContentSize(),
                shape = MaterialTheme.shapes.medium,
                border = if (selected) {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                } else null,
                color = cardColor
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = selected, onClick = { select(server.id) })
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        Text(server.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            server.base, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            if (server.secure) "HTTPS protected" else "HTTP · trusted networks only",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (server.secure) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.error
                        )
                    }
                    TextButton(onClick = { editing = server }) { Text("Edit") }
                }
            }
        }

        FilledTonalButton(
            onClick = { editing = Server("", "", "", 3000, false, 10, "") },
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            contentPadding = PaddingValues(vertical = 12.dp)
        ) {
            Icon(Icons.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Add NodeLink server")
        }

        if (active != null) {
            Button(
                onClick = {
                    testing = true
                    status = ""
                    Session.add("Test connection → ${Session.base}")
                    val generation = ++testGeneration
                    val previousTest = testJob
                    testJob = null
                    previousTest?.cancel()
                    val connection = Session.connection
                    testJob = scope.launch {
                        val thisJob = currentCoroutineContext()[Job]
                        try {
                            val result = withContext(Dispatchers.IO) {
                                withTimeout(45_000) { NodeLink.test(connection) }
                            }
                            if (generation == testGeneration && Session.connection == connection) {
                                status = result
                                Session.add("Test passed: $result")
                            }
                        } catch (error: TimeoutCancellationException) {
                            if (generation == testGeneration && Session.connection == connection) {
                                status = "The server test timed out. Try again."
                                Session.add("Test timed out")
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            if (generation == testGeneration && Session.connection == connection) {
                                status = if (error is java.net.SocketTimeoutException) {
                                    "The server test timed out. Try again."
                                } else {
                                    friendly(error)
                                }
                                Session.add("Test failed: ${error.message ?: error.javaClass.simpleName}")
                            }
                        } finally {
                            if (testJob === thisJob) {
                                testJob = null
                                testing = false
                            }
                        }
                    }
                },
                enabled = !testing,
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                contentPadding = PaddingValues(vertical = 12.dp)
            ) {
                if (testing) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Testing connection")
                } else {
                    Icon(Icons.Search, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Test server and playback")
                }
            }
        }

        AnimatedVisibility(
            visible = status.isNotEmpty(),
            enter = fadeIn(tween(180)) + expandVertically(tween(220)),
            exit = fadeOut(tween(120)) + shrinkVertically(tween(160))
        ) {
            val passed = shownStatus.startsWith("OK:")
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = if (passed) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.errorContainer
            ) {
                Text(
                    shownStatus,
                    Modifier.padding(16.dp),
                    color = if (passed) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onErrorContainer
                )
            }
        }

        DebugConsole(
            logs = logs,
            expanded = consoleOpen,
            activeServer = Session.base,
            onToggle = { consoleOpen = !consoleOpen },
            onClear = { Session.clear() }
        )
    }

    editing?.let { server ->
        ServerEditor(
            server = server,
            onCancel = { editing = null },
            onDelete = {
                val updated = servers.filterNot { it.id == server.id }
                try {
                    ServerStore.save(context, updated)
                    servers = updated
                    if (active == server.id) select(null)
                    Session.add("Server deleted: ${server.base}")
                    editing = null
                } catch (error: Exception) {
                    status = error.message ?: "Could not save server changes."
                }
            },
            onSave = { saved ->
                val updated = if (server.id.isEmpty()) servers + saved
                else servers.map { if (it.id == saved.id) saved else it }
                try {
                    ServerStore.save(context, updated)
                    servers = updated
                    val wasActive = saved.id == active
                    // Editing the address/security of the active server invalidates the old
                    // stream URLs just like switching to a different server does.
                    if (wasActive && (
                            saved.base != server.base || saved.secret != server.secret ||
                                saved.timeoutSec != server.timeoutSec
                        )
                    ) onSwitch()
                    if (server.id.isEmpty() || wasActive) select(saved.id)
                    Session.add("Server saved: ${saved.base}")
                    editing = null
                } catch (error: Exception) {
                    status = error.message ?: "Could not save server changes."
                }
            }
        )
    }
}

@Composable
private fun DebugConsole(
    logs: List<String>,
    expanded: Boolean,
    activeServer: String,
    onToggle: () -> Unit,
    onClear: () -> Unit
) {
    val context = LocalContext.current
    val scroll = rememberScrollState()
    val chevron by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(260),
        label = "console-chevron"
    )
    val colors = MaterialTheme.colorScheme
    LaunchedEffect(expanded, logs.size) {
        if (expanded && logs.isNotEmpty()) {
            delay(70)
            scroll.animateScrollTo(scroll.maxValue)
        }
    }

    fun copyAll() {
        val text = "Spike debug log\nserver: ${activeServer.ifEmpty { "none" }}\n\n" +
            logs.joinToString("\n")
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Spike log", text))
        Toast.makeText(context, "Copied ${logs.size} events", Toast.LENGTH_SHORT).show()
    }

    Surface(
        modifier = Modifier.fillMaxWidth().appear(2).animateContentSize(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onToggle)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Icon(
                        Icons.Terminal,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(9.dp)
                    )
                }
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text("Debug console", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "${logs.size} events · NodeLink, playback and crashes",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(
                    onClick = { copyAll() },
                    enabled = logs.isNotEmpty()
                ) { Text("Copy") }
                Icon(
                    Icons.Down,
                    contentDescription = if (expanded) "Collapse console" else "Expand console",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.graphicsLayer { rotationZ = chevron }
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(tween(280)) + fadeIn(tween(220)),
                exit = shrinkVertically(tween(200)) + fadeOut(tween(160))
            ) {
                Column {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    val rendered = remember(logs, colors.primary, colors.error, colors.onSurfaceVariant) {
                        buildAnnotatedString {
                            logs.forEach { line ->
                                val color = when {
                                    line.contains("CRASH") || line.contains("ERROR") ||
                                        line.contains("failed") -> colors.error
                                    line.contains("AUTOPLAY") -> colors.primary
                                    line.contains("HTTP") || line.contains("Search") ||
                                        line.contains("Resolved") -> colors.primary
                                    else -> colors.onSurfaceVariant
                                }
                                withStyle(SpanStyle(color = color)) {
                                    append(line)
                                    append('\n')
                                }
                            }
                        }
                    }
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                        Box(
                            Modifier.fillMaxWidth().heightIn(max = 280.dp)
                                .verticalScroll(scroll).padding(14.dp)
                        ) {
                            if (logs.isEmpty()) {
                                Text(
                                    "Waiting for events…",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            } else {
                                SelectionContainer {
                                    Text(
                                        rendered,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontFamily = FontFamily.Monospace,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = onClear, enabled = logs.isNotEmpty()) {
                            Text("Clear")
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            activeServer.ifEmpty { "no active server" },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ServerEditor(
    server: Server,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onSave: (Server) -> Unit
) {
    var name by remember(server.id) { mutableStateOf(server.name) }
    var host by remember(server.id) { mutableStateOf(server.host) }
    var port by remember(server.id) { mutableStateOf(server.port.toString()) }
    var timeout by remember(server.id) { mutableStateOf(server.timeoutSec.toString()) }
    var password by remember(server.id) { mutableStateOf("") }
    var secure by remember(server.id) { mutableStateOf(server.secure) }
    val hostOk = ServerStore.validHost(host.trim())
    val portNumber = port.toIntOrNull()
    val timeoutNumber = timeout.toIntOrNull()
    val portOk = portNumber != null && portNumber in 1..65535
    val timeoutOk = timeoutNumber != null && timeoutNumber in 1..60
    val valid = hostOk && portOk && timeoutOk &&
        (password.isNotEmpty() || server.secret.isNotEmpty())

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if (server.id.isEmpty()) "Add NodeLink" else "Edit server") },
        text = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Use a NodeLink server with /v4/loadstream enabled.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Server name") },
                    placeholder = { Text("My NodeLink") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small
                )
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Host or IP") },
                    placeholder = { Text("No http:// or https://") },
                    singleLine = true,
                    isError = host.isNotEmpty() && !hostOk,
                    shape = MaterialTheme.shapes.small
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = port,
                        onValueChange = { port = it },
                        modifier = Modifier.weight(1f),
                        label = { Text("Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = port.isNotEmpty() && !portOk,
                        shape = MaterialTheme.shapes.small
                    )
                    OutlinedTextField(
                        value = timeout,
                        onValueChange = { timeout = it },
                        modifier = Modifier.weight(1f),
                        label = { Text("Timeout (sec)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = timeout.isNotEmpty() && !timeoutOk,
                        shape = MaterialTheme.shapes.small
                    )
                }
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = {
                        Text(if (server.secret.isEmpty()) "Password" else "New password (optional)")
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = MaterialTheme.shapes.small
                )
                Row(
                    Modifier.fillMaxWidth().clickable { secure = !secure },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Use HTTPS", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Enable only when the server has TLS.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = secure, onCheckedChange = { secure = it })
                }
                if (!secure) {
                    Text(
                        "HTTP sends the password unencrypted. Use only on a trusted network.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = valid,
                onClick = {
                    onSave(
                        Server(
                            server.id.ifEmpty { UUID.randomUUID().toString() },
                            name.trim().ifEmpty { host.trim() },
                            host.trim(),
                            portNumber ?: 3000,
                            secure,
                            timeoutNumber ?: 10,
                            if (password.isEmpty()) server.secret else ServerStore.encrypt(password)
                        )
                    )
                },
                shape = MaterialTheme.shapes.medium
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onCancel) { Text("Cancel") }
                if (server.id.isNotEmpty()) {
                    TextButton(onClick = onDelete) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        shape = MaterialTheme.shapes.large
    )
}
