package com.example.ytmusicbase.ui

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ytmusicbase.modules.LocalFilesModule
import com.example.ytmusicbase.modules.StepResult
import com.example.ytmusicbase.modules.SubsonicModule
import com.example.ytmusicbase.modules.YouTubeModule

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModulesScreen(onBack: () -> Unit, viewModel: ModulesViewModel = viewModel()) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val tests by viewModel.tests.collectAsStateWithLifecycle()
    val context: Context = LocalContext.current

    var hasAudioPermission by remember { mutableStateOf(LocalFilesModule.hasPermission(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasAudioPermission = it
    }

    var url by rememberSaveable { mutableStateOf(settings.subsonicUrl) }
    var user by rememberSaveable { mutableStateOf(settings.subsonicUser) }
    var password by rememberSaveable { mutableStateOf(settings.subsonicPassword) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Modules") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                "Music sources are searched together. If a source can't play a track, " +
                    "Areopl looks for the same song on YouTube Music instead.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            ModuleCard(
                title = "Subsonic / Navidrome",
                subtitle = "Your own server. Streams the original file, so FLAC stays FLAC.",
                enabled = settings.subsonicEnabled,
                onEnabledChange = viewModel::setSubsonicEnabled,
                test = tests[SubsonicModule.ID],
                onTest = { viewModel.test(SubsonicModule.ID) },
            ) {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it; viewModel.setSubsonicUrl(it) },
                    label = { Text("Base URL") },
                    placeholder = { Text("https://music.example.com") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = user,
                    onValueChange = { user = it; viewModel.setSubsonicUser(it) },
                    label = { Text("Username") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; viewModel.setSubsonicPassword(it) },
                    label = { Text("Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            ModuleCard(
                title = "Local files",
                subtitle = "FLAC, MP3, M4A and other audio indexed on this device.",
                enabled = settings.localEnabled,
                onEnabledChange = {
                    viewModel.setLocalEnabled(it)
                    if (it && !hasAudioPermission) permissionLauncher.launch(LocalFilesModule.requiredPermission)
                },
                test = tests[LocalFilesModule.ID],
                onTest = { viewModel.test(LocalFilesModule.ID) },
            ) {
                if (!hasAudioPermission) {
                    Text(
                        "Audio access is needed to list your files.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(onClick = { permissionLauncher.launch(LocalFilesModule.requiredPermission) }) {
                        Text("Grant access")
                    }
                }
            }

            ModuleCard(
                title = "YouTube Music",
                subtitle = "Built in. Always on, and the fallback for the sources above.",
                enabled = null,
                onEnabledChange = {},
                test = tests[YouTubeModule.ID],
                onTest = { viewModel.test(YouTubeModule.ID) },
            ) {}

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ModuleCard(
    title: String,
    subtitle: String,
    enabled: Boolean?,
    onEnabledChange: (Boolean) -> Unit,
    test: TestUi?,
    onTest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (enabled != null) {
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = enabled, onCheckedChange = onEnabledChange)
                }
            }

            content()

            val running = test?.running == true
            FilledTonalButton(onClick = onTest, enabled = !running) {
                if (running) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                }
                Text(if (running) "Testing..." else "Test module")
            }

            test?.result?.let {
                StepRow("Search", it.search)
                StepRow("Stream", it.stream)
            }
        }
    }
}

@Composable
private fun StepRow(label: String, step: StepResult) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            if (step.ok) Icons.Rounded.CheckCircle else Icons.Rounded.Error,
            contentDescription = if (step.ok) "OK" else "Failed",
            tint = if (step.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(
                step.detail,
                style = MaterialTheme.typography.bodySmall,
                color = if (step.ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
        }
    }
}
