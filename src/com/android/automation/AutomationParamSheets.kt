package com.android.automation

import android.app.TimePickerDialog
import android.app.automation.AutomationParamDescriptor
import android.app.automation.AutomationParams
import android.app.automation.AutomationTypeDescriptor
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.android.automation.ui.components.AutomationSearchPill
import com.android.automation.ui.components.AutomationSwitch
import com.android.automation.ui.components.automationIconFor
import com.android.automation.ui.components.segmentedCardShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.TreeSet
import kotlin.math.roundToInt

private val DayLetters = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")

private data class ChoiceEntry(
    val title: String,
    val value: String,
    val detail: String,
)

private data class LaunchableAppItem(
    val label: String,
    val pkg: String,
    val icon: ImageBitmap?,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AutomationParamBottomSheet(
    descriptor: AutomationTypeDescriptor,
    initialParams: Bundle?,
    initialDelayMs: Long,
    withDelay: Boolean,
    onConfirm: (Bundle, Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val init = remember(initialParams) { initialParams ?: Bundle() }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val boolValues = remember(descriptor, init) {
        mutableStateMapOf<String, Boolean>().apply {
            descriptor.params.filter { it.kind == AutomationParamDescriptor.KIND_BOOLEAN }.forEach { p ->
                this[p.name] = AutomationParams.getBoolean(init, p.name, true)
            }
        }
    }
    val intValues = remember(descriptor, init) {
        mutableStateMapOf<String, Int>().apply {
            descriptor.params.forEach { p ->
                when (p.kind) {
                    AutomationParamDescriptor.KIND_ENUM -> {
                        val maxIdx = (p.options.size - 1).coerceAtLeast(0)
                        this[p.name] = AutomationParams.getInt(init, p.name, 0).coerceIn(0, maxIdx)
                    }
                    AutomationParamDescriptor.KIND_MINUTES -> {
                        this[p.name] = AutomationParams.getInt(init, p.name, 8 * 60)
                    }
                    AutomationParamDescriptor.KIND_INT -> {
                        when {
                            p.name == "daysMask" -> this[p.name] = AutomationParams.getInt(init, p.name, 127)
                            isPercentParam(p) -> this[p.name] = AutomationParams.getInt(init, p.name, 50).coerceIn(0, 100)
                        }
                    }
                }
            }
        }
    }
    val textValues = remember(descriptor, init) {
        mutableStateMapOf<String, String>().apply {
            descriptor.params.forEach { p ->
                val needsText = when (p.kind) {
                    AutomationParamDescriptor.KIND_CONTACT,
                    AutomationParamDescriptor.KIND_BT_DEVICE,
                    AutomationParamDescriptor.KIND_WIFI_NETWORK -> true
                    AutomationParamDescriptor.KIND_INT -> p.name != "daysMask" && !isPercentParam(p)
                    AutomationParamDescriptor.KIND_BOOLEAN,
                    AutomationParamDescriptor.KIND_ENUM,
                    AutomationParamDescriptor.KIND_MINUTES -> false
                    else -> true
                }
                if (needsText) {
                    this[p.name] = if (AutomationParams.has(init, p.name)) {
                        AutomationParams.getString(init, p.name, "").trim()
                    } else ""
                }
            }
        }
    }

    var delayText by remember(initialDelayMs) {
        mutableStateOf(if (initialDelayMs > 0) (initialDelayMs / 1000L).toString() else "")
    }

    // Sub-pickers
    var appPickerParam by remember { mutableStateOf<String?>(null) }
    var listPickerState by remember { mutableStateOf<Triple<String, String, List<ChoiceEntry>>?>(null) }
    var btOffDialogParam by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(bottom = 14.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = automationIconFor(descriptor.type),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = descriptor.label,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = descriptor.category,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Scrollable Fields
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                descriptor.params.forEach { p ->
                    when (p.kind) {
                        AutomationParamDescriptor.KIND_BOOLEAN -> {
                            val checked = boolValues[p.name] ?: true
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(
                                        text = AutomationRuleSummaryFormatter.onOffLabel(p.label, checked),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f),
                                    )
                                    AutomationSwitch(
                                        checked = checked,
                                        onCheckedChange = { boolValues[p.name] = it },
                                    )
                                }
                            }
                        }

                        AutomationParamDescriptor.KIND_ENUM -> {
                            val selected = intValues[p.name] ?: 0
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                ParamLabel(p.label)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    p.options.forEachIndexed { idx, opt ->
                                        FilterChip(
                                            selected = selected == idx,
                                            onClick = { intValues[p.name] = idx },
                                            label = { Text(opt) },
                                            shape = RoundedCornerShape(999.dp),
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                            ),
                                        )
                                    }
                                }
                            }
                        }

                        AutomationParamDescriptor.KIND_MINUTES -> {
                            val mins = intValues[p.name] ?: (8 * 60)
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                ParamLabel(p.label.replace(" (HH:MM)", ""))
                                Surface(
                                    onClick = {
                                        TimePickerDialog(
                                            context,
                                            { _, h, m -> intValues[p.name] = h * 60 + m },
                                            mins / 60,
                                            mins % 60,
                                            DateFormat.is24HourFormat(context),
                                        ).show()
                                    },
                                    shape = RoundedCornerShape(18.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Schedule,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                        Text(
                                            text = String.format(Locale.getDefault(), "%02d:%02d", mins / 60, mins % 60),
                                            style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Icon(
                                            imageVector = Icons.Rounded.ChevronRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }

                        AutomationParamDescriptor.KIND_CONTACT,
                        AutomationParamDescriptor.KIND_BT_DEVICE,
                        AutomationParamDescriptor.KIND_WIFI_NETWORK -> {
                            val value = textValues[p.name].orEmpty()
                            val (hint, buttonLabel, buttonIcon, kbType) = when (p.kind) {
                                AutomationParamDescriptor.KIND_CONTACT ->
                                    Quad("Type a number", "Choose a contact", Icons.Rounded.Contacts, KeyboardType.Phone)
                                AutomationParamDescriptor.KIND_BT_DEVICE ->
                                    Quad("Type a name or address", "Choose a paired device", Icons.Rounded.Bluetooth, KeyboardType.Text)
                                else ->
                                    Quad("Type a network name", "Choose a saved network", Icons.Rounded.Wifi, KeyboardType.Text)
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                ParamLabel(p.label)
                                OutlinedTextField(
                                    value = value,
                                    onValueChange = { textValues[p.name] = it },
                                    placeholder = { Text(hint) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = kbType),
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                FilledTonalButton(
                                    onClick = {
                                        when (p.kind) {
                                            AutomationParamDescriptor.KIND_CONTACT -> {
                                                ContactPickActivity.pick(context) { number ->
                                                    textValues[p.name] = number
                                                }
                                            }
                                            AutomationParamDescriptor.KIND_BT_DEVICE -> {
                                                val bm = context.getSystemService(BluetoothManager::class.java)
                                                val adapter = bm?.adapter
                                                if (adapter == null) {
                                                    AutomationUi.toast(context, "This phone has no Bluetooth")
                                                } else {
                                                    val enabled = try {
                                                        adapter.isEnabled
                                                    } catch (_: SecurityException) {
                                                        false
                                                    }
                                                    if (enabled) {
                                                        val devices = loadPairedBluetoothDevices(context)
                                                        if (devices.isEmpty()) {
                                                            AutomationUi.toast(context, "No paired devices")
                                                        } else {
                                                            listPickerState = Triple(p.name, "Paired devices", devices)
                                                        }
                                                    } else {
                                                        btOffDialogParam = p.name
                                                    }
                                                }
                                            }
                                            else -> {
                                                val networks = loadSavedWifiNetworks(context)
                                                if (networks.isEmpty()) {
                                                    AutomationUi.toast(context, "No saved Wi-Fi networks")
                                                } else {
                                                    listPickerState = Triple(p.name, "Saved networks", networks)
                                                }
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(buttonIcon, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(buttonLabel)
                                }
                            }
                        }

                        AutomationParamDescriptor.KIND_INT -> {
                            when {
                                p.name == "daysMask" -> {
                                    val mask = intValues[p.name] ?: 127
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        ParamLabel("Days")
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            DayLetters.forEachIndexed { idx, day ->
                                                val bit = 1 shl idx
                                                val active = (mask and bit) != 0
                                                FilterChip(
                                                    selected = active,
                                                    onClick = { intValues[p.name] = mask xor bit },
                                                    label = { Text(day) },
                                                    shape = RoundedCornerShape(999.dp),
                                                    colors = FilterChipDefaults.filterChipColors(
                                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    ),
                                                )
                                            }
                                        }
                                    }
                                }

                                isPercentParam(p) -> {
                                    val v = intValues[p.name] ?: 50
                                    val base = remember(p.label) {
                                        p.label.replace(Regex("\\s*\\(.*\\)"), "")
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            ParamLabel(base)
                                            Text(
                                                text = "$v%",
                                                style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                        Slider(
                                            value = v.toFloat(),
                                            onValueChange = { intValues[p.name] = it.roundToInt().coerceIn(0, 100) },
                                            valueRange = 0f..100f,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }

                                else -> {
                                    val value = textValues[p.name].orEmpty()
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        ParamLabel(p.label)
                                        OutlinedTextField(
                                            value = value,
                                            onValueChange = { textValues[p.name] = it },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            shape = RoundedCornerShape(16.dp),
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }
                            }
                        }

                        else -> {
                            if (p.name == "package") {
                                val pkg = textValues[p.name].orEmpty()
                                val displayLabel = remember(pkg) {
                                    if (pkg.isBlank()) "" else AutomationRuleSummaryFormatter.appLabel(context, pkg)
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    ParamLabel(p.label.replace(" name", ""))
                                    Surface(
                                        onClick = { appPickerParam = p.name },
                                        shape = RoundedCornerShape(18.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 16.dp, vertical = 14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Apps,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = displayLabel.ifEmpty { "Tap to choose an app" },
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    color = if (displayLabel.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant
                                                    else MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                if (pkg.isNotEmpty() && pkg != displayLabel) {
                                                    Text(
                                                        text = pkg,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                            Icon(
                                                imageVector = Icons.Rounded.ChevronRight,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            } else {
                                val value = textValues[p.name].orEmpty()
                                val lowerName = p.name.lowercase(Locale.ROOT)
                                val isPassword = lowerName == "password"
                                val isMultiline = lowerName == "message" || lowerName == "text"
                                val kbOptions = when {
                                    lowerName == "number" || lowerName == "from" || lowerName == "to" ->
                                        KeyboardOptions(keyboardType = KeyboardType.Phone)
                                    isPassword -> KeyboardOptions(keyboardType = KeyboardType.Password)
                                    lowerName == "lat" || lowerName == "lng" ->
                                        KeyboardOptions(keyboardType = KeyboardType.Decimal)
                                    isMultiline -> KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
                                    else -> KeyboardOptions.Default
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    ParamLabel(p.label)
                                    OutlinedTextField(
                                        value = value,
                                        onValueChange = { textValues[p.name] = it },
                                        singleLine = !isMultiline,
                                        minLines = if (isMultiline) 2 else 1,
                                        keyboardOptions = kbOptions,
                                        visualTransformation = if (isPassword) {
                                            PasswordVisualTransformation()
                                        } else {
                                            VisualTransformation.None
                                        },
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }
                }

                if (withDelay) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ParamLabel("Wait before running (seconds)")
                        OutlinedTextField(
                            value = delayText,
                            onValueChange = { delayText = it },
                            placeholder = { Text("0 = run right away") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = {
                        val out = Bundle()
                        for (p in descriptor.params) {
                            val err = readParamIntoBundle(p, out, boolValues, intValues, textValues)
                            if (err != null) {
                                AutomationUi.toast(context, err)
                                return@Button
                            }
                        }
                        var delayMs = 0L
                        if (withDelay) {
                            val s = delayText.trim()
                            if (s.isNotEmpty()) {
                                val parsed = s.toLongOrNull()
                                if (parsed == null || parsed < 0) {
                                    AutomationUi.toast(context, "Delay must be a number of seconds")
                                    return@Button
                                }
                                delayMs = parsed * 1000L
                            }
                        }
                        onConfirm(out, delayMs)
                    },
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text("Done")
                }
            }
        }
    }

    // Sub-sheet: App Picker
    appPickerParam?.let { paramName ->
        AppPickerBottomSheet(
            onPicked = { pkg ->
                textValues[paramName] = pkg
                appPickerParam = null
            },
            onDismiss = { appPickerParam = null },
        )
    }

    // Sub-sheet: Bluetooth / Wi-Fi list picker
    listPickerState?.let { (paramName, title, entries) ->
        ModalBottomSheet(
            onDismissRequest = { listPickerState = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(bottom = 12.dp, start = 4.dp),
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    items(count = entries.size, key = { "$it:${entries[it].value}" }) { idx ->
                        val item = entries[idx]
                        Surface(
                            onClick = {
                                textValues[paramName] = item.value
                                listPickerState = null
                            },
                            shape = segmentedCardShape(idx, entries.size),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
                            ) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                if (item.detail.isNotEmpty()) {
                                    Text(
                                        text = item.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Bluetooth off prompt
    btOffDialogParam?.let { paramName ->
        AlertDialog(
            onDismissRequest = { btOffDialogParam = null },
            title = { Text("Bluetooth is off") },
            text = {
                Text(
                    "Paired devices can only be listed while Bluetooth is on. You can also type the name or address of the device.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        btOffDialogParam = null
                        enableBluetoothThenList(context) { devices ->
                            if (devices.isEmpty()) {
                                AutomationUi.toast(context, "No paired devices")
                            } else {
                                listPickerState = Triple(paramName, "Paired devices", devices)
                            }
                        }
                    },
                ) {
                    Text("Turn on Bluetooth")
                }
            },
            dismissButton = {
                TextButton(onClick = { btOffDialogParam = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppPickerBottomSheet(
    onPicked: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    var allApps by remember { mutableStateOf<List<LaunchableAppItem>>(emptyList()) }

    LaunchedEffect(Unit) {
        allApps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val seen = HashSet<String>()
            val list = ArrayList<LaunchableAppItem>()
            for (ri in pm.queryIntentActivities(launcher, 0)) {
                val pkg = ri.activityInfo.packageName
                if (!seen.add(pkg)) continue
                val label = ri.loadLabel(pm).toString()
                val bmp = runCatching { drawableToImageBitmap(ri.loadIcon(pm)) }.getOrNull()
                list.add(LaunchableAppItem(label, pkg, bmp))
            }
            list.sortWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
            list
        }
    }

    val shown = remember(allApps, query) {
        val q = query.trim().lowercase(Locale.getDefault())
        if (q.isEmpty()) allApps
        else allApps.filter {
            it.label.lowercase(Locale.getDefault()).contains(q) || it.pkg.lowercase(Locale.getDefault()).contains(q)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Choose an app",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 4.dp),
            )
            AutomationSearchPill(
                query = query,
                onQueryChange = { query = it },
                placeholder = "Search ${allApps.size} apps…",
            )
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                items(count = shown.size, key = { shown[it].pkg }) { idx ->
                    val app = shown[idx]
                    Surface(
                        onClick = { onPicked(app.pkg) },
                        shape = segmentedCardShape(idx, shown.size),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (app.icon != null) {
                                Image(
                                    bitmap = app.icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(38.dp),
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Apps,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(34.dp),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = app.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = app.pkg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ParamLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

private fun isPercentParam(p: AutomationParamDescriptor): Boolean {
    val n = p.name.lowercase(Locale.ROOT)
    return n.contains("percent") || n == "levelbelow" || n == "levelabove" ||
        (n == "value" && p.label.lowercase(Locale.ROOT).contains("percent"))
}

private fun isOptionalParam(p: AutomationParamDescriptor): Boolean {
    val l = p.label.lowercase(Locale.ROOT)
    return l.contains("optional") || l.contains("empty") || l.contains("(")
}

private fun readParamIntoBundle(
    p: AutomationParamDescriptor,
    out: Bundle,
    boolValues: Map<String, Boolean>,
    intValues: Map<String, Int>,
    textValues: Map<String, String>,
): String? {
    when (p.kind) {
        AutomationParamDescriptor.KIND_BOOLEAN -> {
            out.putBoolean(p.name, boolValues[p.name] ?: true)
            return null
        }
        AutomationParamDescriptor.KIND_ENUM -> {
            out.putInt(p.name, intValues[p.name] ?: 0)
            return null
        }
        AutomationParamDescriptor.KIND_MINUTES -> {
            out.putInt(p.name, intValues[p.name] ?: (8 * 60))
            return null
        }
        AutomationParamDescriptor.KIND_CONTACT,
        AutomationParamDescriptor.KIND_BT_DEVICE,
        AutomationParamDescriptor.KIND_WIFI_NETWORK -> {
            val s = textValues[p.name].orEmpty().trim()
            if (s.isEmpty() && !isOptionalParam(p)) return "Please fill in \"${p.label}\""
            out.putString(p.name, s)
            return null
        }
        AutomationParamDescriptor.KIND_INT -> {
            return when {
                p.name == "daysMask" -> {
                    val m = intValues[p.name] ?: 0
                    if (m == 0) return "Choose at least one day"
                    out.putInt(p.name, m)
                    null
                }
                isPercentParam(p) -> {
                    out.putInt(p.name, intValues[p.name] ?: 50)
                    null
                }
                else -> {
                    val s = textValues[p.name].orEmpty().trim()
                    if (s.isEmpty()) {
                        if (isOptionalParam(p)) return null
                        return "Please fill in \"${p.label}\""
                    }
                    val parsed = s.toIntOrNull() ?: return "\"${p.label}\" must be a number"
                    out.putInt(p.name, parsed)
                    null
                }
            }
        }
        else -> {
            val s = textValues[p.name].orEmpty().trim()
            if (p.name == "package") {
                if (s.isEmpty()) {
                    if (isOptionalParam(p)) return null
                    return "Choose an app"
                }
                out.putString(p.name, s)
                return null
            }
            if (s.isEmpty()) {
                if (isOptionalParam(p)) {
                    out.putString(p.name, "")
                    return null
                }
                return "Please fill in \"${p.label}\""
            }
            out.putString(p.name, s)
            return null
        }
    }
}

private fun drawableToImageBitmap(drawable: Drawable): ImageBitmap {
    val w = drawable.intrinsicWidth.takeIf { it > 0 }?.coerceAtMost(96) ?: 72
    val h = drawable.intrinsicHeight.takeIf { it > 0 }?.coerceAtMost(96) ?: 72
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp.asImageBitmap()
}

private fun loadPairedBluetoothDevices(ctx: Context): List<ChoiceEntry> {
    val out = ArrayList<ChoiceEntry>()
    try {
        val bm = ctx.getSystemService(BluetoothManager::class.java)
        val adapter = bm?.adapter ?: return out
        for (d in adapter.bondedDevices) {
            val name = d.name
            val hasName = !name.isNullOrEmpty()
            val label = if (hasName) name!! else d.address
            out.add(ChoiceEntry(label, label, if (hasName) d.address else ""))
        }
    } catch (_: SecurityException) {
        // Permission not granted; typing remains available.
    }
    out.sortWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
    return out
}

private fun enableBluetoothThenList(ctx: Context, onReady: (List<ChoiceEntry>) -> Unit) {
    val bm = ctx.getSystemService(BluetoothManager::class.java)
    val adapter = bm?.adapter ?: return
    val handler = Handler(Looper.getMainLooper())
    var receiver: BroadcastReceiver? = null
    val cleanup = Runnable {
        receiver?.let { runCatching { ctx.unregisterReceiver(it) } }
        receiver = null
    }
    receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)
            if (state != BluetoothAdapter.STATE_ON) return
            handler.removeCallbacks(cleanup)
            cleanup.run()
            onReady(loadPairedBluetoothDevices(ctx))
        }
    }
    ctx.registerReceiver(receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
    handler.postDelayed(cleanup, 15000L)
    try {
        @Suppress("DEPRECATION")
        if (!adapter.enable()) {
            handler.removeCallbacks(cleanup)
            cleanup.run()
            AutomationUi.toast(ctx, "Could not turn on Bluetooth")
        }
    } catch (_: SecurityException) {
        handler.removeCallbacks(cleanup)
        cleanup.run()
        AutomationUi.toast(ctx, "Turn on Bluetooth in Settings first")
    }
}

private fun loadSavedWifiNetworks(ctx: Context): List<ChoiceEntry> {
    val names = TreeSet(String.CASE_INSENSITIVE_ORDER)
    try {
        val wm = ctx.getSystemService(WifiManager::class.java)
        @Suppress("DEPRECATION")
        val configs = wm?.privilegedConfiguredNetworks
        if (configs != null) {
            for (c in configs) {
                var ssid = c.SSID ?: continue
                if (ssid.length > 1 && ssid.startsWith("\"") && ssid.endsWith("\"")) {
                    ssid = ssid.substring(1, ssid.length - 1)
                }
                if (ssid.isNotEmpty()) names.add(ssid)
            }
        }
    } catch (_: SecurityException) {
        // Not allowed to list saved networks; typing remains available.
    }
    return names.map { ChoiceEntry(it, it, "Saved network") }
}
