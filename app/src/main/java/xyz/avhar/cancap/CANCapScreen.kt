package xyz.avhar.cancap

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun CANCapApp(viewModel: CANCapViewModel) {
    val context = LocalContext.current
    val state = viewModel.uiState
    val scrollState = rememberScrollState()
    var showExportDialog by remember { mutableStateOf(false) }
    var exportFileName by remember { mutableStateOf(viewModel.defaultExportFileName()) }

    LaunchedEffect(showExportDialog) {
        if (showExportDialog) {
            exportFileName = viewModel.defaultExportFileName()
        }
    }

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface)
                .padding(innerPadding)
                .verticalScroll(scrollState)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            ElevatedCard(
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "CANCap",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Capture CAN traffic from a USB CDC ACM SLCAN adapter and export it in candump format.",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    ConnectionStatusRow(state = state)
                    Text(
                        text = state.statusDetail,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (state.adapterVersion != null) {
                        Text(
                            text = "Adapter version: ${state.adapterVersion}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            Card {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = "Connection",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    LabeledDropdown(
                        label = "Serial speed",
                        value = state.serialBaudRate.toString(),
                        options = SERIAL_BAUD_OPTIONS.map(Int::toString),
                        enabled = !state.isCapturing,
                        onOptionSelected = { viewModel.updateSerialBaudRate(it.toInt()) }
                    )
                    LabeledDropdown(
                        label = "CAN speed",
                        value = state.canBitrateLabel,
                        options = SlcanProtocol.canBitrateOptions.map { it.label },
                        enabled = !state.isCapturing,
                        onOptionSelected = viewModel::updateCanBitrate
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = viewModel::requestUsbPermissionOrConnect,
                            enabled = !state.isConnecting && !state.isCapturing
                        ) {
                            Text(if (state.isConnected) "Reconnect" else "Connect")
                        }
                        OutlinedButton(
                            onClick = viewModel::disconnectManually,
                            enabled = state.isConnected || state.isConnecting
                        ) {
                            Text("Disconnect")
                        }
                        TextButton(onClick = viewModel::refreshAdapterState) {
                            Text("Refresh")
                        }
                    }
                }
            }

            Card {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = "Capture",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Frames captured: ${state.frameCount}",
                                style = MaterialTheme.typography.bodyLarge
                            )
                            Text(
                                text = "RX rate: ${state.rxBytesPerSecond} B/s",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = viewModel::startCapture,
                                enabled = state.isConnected && !state.isCapturing
                            ) {
                                Text("Start")
                            }
                            OutlinedButton(
                                onClick = viewModel::stopCapture,
                                enabled = state.isCapturing
                            ) {
                                Text("Stop")
                            }
                            OutlinedButton(
                                onClick = viewModel::clearCapture,
                                enabled = state.frameCount > 0 && !state.isCapturing
                            ) {
                                Text("Clear")
                            }
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Button(
                            onClick = { showExportDialog = true },
                            enabled = state.frameCount > 0
                        ) {
                            Text("Export / Share")
                        }
                    }
                }
            }

            if (state.errorMessage != null) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Text(
                        text = state.errorMessage,
                        modifier = Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }
    }

    if (showExportDialog) {
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            title = { Text("Export capture") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Choose a file name or leave the default. The export uses the `.candump` extension.")
                    TextField(
                        value = exportFileName,
                        onValueChange = { exportFileName = it },
                        singleLine = true,
                        label = { Text("File name") }
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showExportDialog = false
                        viewModel.exportCaptureShareIntent(exportFileName)?.let { intent ->
                            context.startActivity(
                                Intent.createChooser(
                                    intent,
                                    context.getString(R.string.action_share_capture)
                                )
                            )
                        }
                    }
                ) {
                    Text("Share")
                }
            },
            dismissButton = {
                TextButton(onClick = { showExportDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun ConnectionStatusRow(state: CaptureUiState) {
    val color = when {
        state.isCapturing -> Color(0xFF0F8A5F)
        state.isConnected -> Color(0xFF1E88E5)
        else -> Color(0xFFC62828)
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(14.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = state.connectionStatus,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun LabeledDropdown(
    label: String,
    value: String,
    options: List<String>,
    enabled: Boolean,
    onOptionSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = label, style = MaterialTheme.typography.labelLarge)
        Box {
            OutlinedButton(
                onClick = { expanded = true },
                enabled = enabled,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(value)
                    Text("Change")
                }
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier.fillMaxWidth(0.9f)
            ) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option) },
                        onClick = {
                            expanded = false
                            onOptionSelected(option)
                        }
                    )
                }
            }
        }
    }
}

private val SERIAL_BAUD_OPTIONS = listOf(
    9600,
    19200,
    38400,
    57600,
    115200,
    230400,
    460800,
    921600,
    1000000,
    2000000,
)
