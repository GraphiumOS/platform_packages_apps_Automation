package com.android.automation

import android.app.automation.AutomationRule
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PauseCircleOutline
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.automation.ui.components.AutomationCircleIconButton
import com.android.automation.ui.components.AutomationGradientBackground
import com.android.automation.ui.components.AutomationSectionTitle
import com.android.automation.ui.components.AutomationSwitch
import com.android.automation.ui.components.StatusPill
import com.android.automation.ui.components.automationIconFor
import com.android.automation.ui.components.segmentedCardShape
import com.android.automation.ui.theme.GraphiumAutomationTheme
import java.nio.charset.StandardCharsets

/** Home screen: your automations (with on/off switches) and suggested automations. */
class AutomationRuleListActivity : AppCompatActivity() {

    private lateinit var client: AutomationClient

    private var rulesState by mutableStateOf<List<AutomationRule>>(emptyList())
    private var pausedState by mutableStateOf(false)
    private var serviceAvailable by mutableStateOf(true)
    private var errorMessage by mutableStateOf<String?>(null)

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> exportTo(uri) }

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> importFrom(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        client = AutomationClient(this)

        setContent {
            GraphiumAutomationTheme {
                AutomationHomeScreen(
                    client = client,
                    rules = rulesState,
                    paused = pausedState,
                    serviceAvailable = serviceAvailable,
                    errorMessage = errorMessage,
                    onToggleGlobalPause = { checked ->
                        if (client.isAvailable()) {
                            client.setPaused(checked)
                            reload()
                        }
                    },
                    onToggleRule = { rule, enabled ->
                        val res = client.setEnabled(rule.id, enabled)
                        if (!res.success) AutomationUi.toast(this, res.message)
                        reload()
                    },
                    onEditRule = { rule ->
                        startActivity(
                            Intent(this, AutomationRuleEditorActivity::class.java).apply {
                                putExtra(AutomationRuleEditorActivity.EXTRA_RULE_ID, rule.id)
                            },
                        )
                    },
                    onInspectRule = { rule ->
                        startActivity(
                            Intent(this, AutomationRuleDetailActivity::class.java).apply {
                                putExtra(AutomationRuleDetailActivity.EXTRA_RULE_ID, rule.id)
                            },
                        )
                    },
                    onDeleteRule = { rule ->
                        client.remove(rule.id)
                        reload()
                    },
                    onCreateNew = {
                        startActivity(Intent(this, AutomationRuleEditorActivity::class.java))
                    },
                    onUseSuggestion = { index ->
                        startActivity(
                            Intent(this, AutomationRuleEditorActivity::class.java).apply {
                                putExtra(AutomationRuleEditorActivity.EXTRA_SUGGESTION, index)
                            },
                        )
                    },
                    onExport = {
                        if (client.isAvailable()) exportLauncher.launch("graphium-automations.json")
                    },
                    onImport = {
                        if (client.isAvailable()) importLauncher.launch(arrayOf("application/json", "*/*"))
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() {
        if (!client.isAvailable()) {
            serviceAvailable = false
            rulesState = emptyList()
            pausedState = false
            errorMessage = "The Automation service is not available on this device."
            return
        }
        serviceAvailable = true
        try {
            rulesState = client.getRules()
            pausedState = client.isPaused()
            errorMessage = null
        } catch (_: SecurityException) {
            rulesState = emptyList()
            errorMessage = "This app is missing the MANAGE_AUTOMATION permission."
        }
    }

    private fun exportTo(uri: Uri?) {
        if (uri == null) return
        try {
            contentResolver.openOutputStream(uri, "wt")?.use { out ->
                val rules = client.getRules()
                out.write(AutomationBackup.export(rules).toByteArray(StandardCharsets.UTF_8))
                Toast.makeText(this, "Saved ${rules.size} automations", Toast.LENGTH_LONG).show()
            }
        } catch (_: Exception) {
            Toast.makeText(this, "Couldn't save the file", Toast.LENGTH_LONG).show()
        }
    }

    private fun importFrom(uri: Uri?) {
        if (uri == null) return
        try {
            contentResolver.openInputStream(uri)?.use { input ->
                val json = String(input.readAllBytes(), StandardCharsets.UTF_8)
                val r = AutomationBackup.importRules(client, json)
                Toast.makeText(
                    this,
                    "Added ${r.added}, already there ${r.skipped}, failed ${r.failed}",
                    Toast.LENGTH_LONG,
                ).show()
                reload()
            }
        } catch (_: Exception) {
            Toast.makeText(this, "That isn't an automations file", Toast.LENGTH_LONG).show()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AutomationHomeScreen(
    client: AutomationClient,
    rules: List<AutomationRule>,
    paused: Boolean,
    serviceAvailable: Boolean,
    errorMessage: String?,
    onToggleGlobalPause: (Boolean) -> Unit,
    onToggleRule: (AutomationRule, Boolean) -> Unit,
    onEditRule: (AutomationRule) -> Unit,
    onInspectRule: (AutomationRule) -> Unit,
    onDeleteRule: (AutomationRule) -> Unit,
    onCreateNew: () -> Unit,
    onUseSuggestion: (Int) -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val allSuggestions = remember { AutomationSuggestions.all() }
    val categories = remember(allSuggestions) {
        listOf("All") + allSuggestions.map { it.category }.distinct()
    }
    var selectedCategory by remember { mutableStateOf("All") }
    var deleteCandidate by remember { mutableStateOf<AutomationRule?>(null) }

    val filteredSuggestions = remember(allSuggestions, selectedCategory) {
        allSuggestions.mapIndexed { idx, s -> idx to s }.filter { (_, s) ->
            selectedCategory == "All" || s.category.equals(selectedCategory, ignoreCase = true)
        }
    }

    val activeCount = remember(rules, paused) {
        if (paused) 0 else rules.count { it.enabled }
    }

    AutomationGradientBackground(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 108.dp),
            ) {
                // Top Header
                item(key = "header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Automations",
                                style = MaterialTheme.typography.headlineLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = when {
                                    !serviceAvailable -> "Service unavailable"
                                    paused -> "All automations paused"
                                    rules.isEmpty() -> "Build smart routines for your phone"
                                    else -> "$activeCount active · ${rules.size} total"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AutomationCircleIconButton(
                                icon = Icons.Rounded.FileDownload,
                                contentDescription = "Import automations",
                                onClick = onImport,
                            )
                            AutomationCircleIconButton(
                                icon = Icons.Rounded.FileUpload,
                                contentDescription = "Export automations",
                                onClick = onExport,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                }

                // Pause All Control Banner
                item(key = "pause_card") {
                    val bannerColor by animateColorAsState(
                        targetValue = if (paused) MaterialTheme.colorScheme.tertiaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerLow,
                        label = "pause_bg",
                    )
                    val contentColor = if (paused) MaterialTheme.colorScheme.onTertiaryContainer
                    else MaterialTheme.colorScheme.onSurface

                    Surface(
                        shape = RoundedCornerShape(26.dp),
                        color = bannerColor,
                        border = BorderStroke(
                            1.dp,
                            if (paused) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)
                            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = if (paused) MaterialTheme.colorScheme.tertiary
                                else MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(44.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (paused) Icons.Rounded.PauseCircleOutline else Icons.Rounded.Bolt,
                                        contentDescription = null,
                                        tint = if (paused) MaterialTheme.colorScheme.onTertiary
                                        else MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Pause all automations",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = contentColor,
                                )
                                Text(
                                    text = if (paused) "Nothing runs until you turn this off"
                                    else "Automations run when their triggers happen",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentColor.copy(alpha = 0.78f),
                                )
                            }
                            AutomationSwitch(
                                checked = paused,
                                onCheckedChange = onToggleGlobalPause,
                                enabled = serviceAvailable,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                }

                // Your Automations Section
                item(key = "your_rules_header") {
                    AutomationSectionTitle(
                        title = "Your automations",
                        trailing = if (rules.isNotEmpty()) "${rules.size}" else null,
                    )
                }

                if (errorMessage != null) {
                    item(key = "error_banner") {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(18.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                )
                                Text(
                                    text = errorMessage,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                )
                            }
                        }
                    }
                } else if (rules.isEmpty()) {
                    item(key = "empty_rules") {
                        Surface(
                            shape = RoundedCornerShape(26.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    modifier = Modifier.size(56.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.AutoAwesome,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(26.dp),
                                        )
                                    }
                                }
                                Text(
                                    text = "No automations yet",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Tap + Create or start with one of the ready-made routines below.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else {
                    items(count = rules.size, key = { "rule_${rules[it].id}" }) { index ->
                        val rule = rules[index]
                        val running = rule.enabled && !paused
                        val statusLabel = when {
                            running -> "ACTIVE"
                            rule.enabled -> "PAUSED"
                            else -> "OFF"
                        }
                        val firstType = rule.triggers.firstOrNull()?.type
                        val summary = remember(rule, paused) {
                            AutomationRuleSummaryFormatter.shortSummary(context, client, rule)
                        }
                        val shape = segmentedCardShape(index, rules.size)

                        Surface(
                            shape = shape,
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 1.5.dp)
                                .clip(shape)
                                .combinedClickable(
                                    onClick = { onEditRule(rule) },
                                    onLongClick = { onInspectRule(rule) },
                                ),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 14.dp, top = 14.dp, bottom = 10.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = if (running) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surfaceContainerHigh,
                                        modifier = Modifier.size(44.dp),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = automationIconFor(firstType),
                                                contentDescription = null,
                                                tint = if (running) MaterialTheme.colorScheme.onPrimaryContainer
                                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(21.dp),
                                            )
                                        }
                                    }

                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                text = rule.name.ifBlank { "Untitled automation" },
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            StatusPill(
                                                label = statusLabel,
                                                active = running,
                                                paused = rule.enabled && paused,
                                            )
                                        }
                                        if (summary.isNotBlank()) {
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = summary,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }

                                    AutomationSwitch(
                                        checked = rule.enabled,
                                        onCheckedChange = { checked -> onToggleRule(rule, checked) },
                                    )
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp),
                                    horizontalArrangement = Arrangement.End,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TextButton(
                                        onClick = { onInspectRule(rule) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.History,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text("Details & history", style = MaterialTheme.typography.labelMedium)
                                    }
                                    IconButton(
                                        onClick = { deleteCandidate = rule },
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "Delete automation",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(19.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Suggestions Section
                item(key = "suggestions_header") {
                    Spacer(modifier = Modifier.height(16.dp))
                    AutomationSectionTitle(
                        title = "Suggested routines",
                        trailing = "${filteredSuggestions.size} templates",
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        categories.forEach { cat ->
                            val selected = selectedCategory == cat
                            FilterChip(
                                selected = selected,
                                onClick = { selectedCategory = cat },
                                label = { Text(cat) },
                                shape = RoundedCornerShape(999.dp),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ),
                            )
                        }
                    }
                }

                val rows = filteredSuggestions.chunked(2)
                items(count = rows.size, key = { "sug_row_$it" }) { rowIdx ->
                    val pair = rows[rowIdx]
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        pair.forEach { (origIndex, suggestion) ->
                            SuggestionBentoCard(
                                suggestion = suggestion,
                                onClick = { onUseSuggestion(origIndex) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (pair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }

            // Expressive Extended FAB
            ExtendedFloatingActionButton(
                onClick = onCreateNew,
                icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                text = { Text("Create", fontWeight = FontWeight.SemiBold) },
                shape = RoundedCornerShape(22.dp),
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 20.dp, bottom = 20.dp),
            )
        }
    }

    deleteCandidate?.let { rule ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text("Delete automation?") },
            text = { Text("\"${rule.name}\" will be removed.") },
            confirmButton = {
                Button(
                    onClick = {
                        deleteCandidate = null
                        onDeleteRule(rule)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteCandidate = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun SuggestionBentoCard(
    suggestion: AutomationSuggestions.Suggestion,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier.height(176.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.size(38.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = automationIconFor(suggestion.iconType),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Text(
                        text = suggestion.category.uppercase(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            letterSpacing = 0.5.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = suggestion.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = suggestion.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Text(
                    text = "Use routine",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }
    }
}
