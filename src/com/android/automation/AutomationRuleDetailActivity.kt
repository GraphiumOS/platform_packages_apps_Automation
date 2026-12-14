package com.android.automation

import android.app.automation.AutomationConditionGroup
import android.app.automation.AutomationRule
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.android.automation.ui.components.AutomationCircleIconButton
import com.android.automation.ui.components.AutomationGradientBackground
import com.android.automation.ui.components.AutomationSectionTitle
import com.android.automation.ui.components.LogicBadge
import com.android.automation.ui.components.StatusPill
import com.android.automation.ui.components.automationIconFor
import com.android.automation.ui.components.segmentedCardShape
import com.android.automation.ui.theme.GraphiumAutomationTheme

/** One automation: what it does, Edit / Enable / Delete, and its run history. */
class AutomationRuleDetailActivity : AppCompatActivity() {

    private lateinit var client: AutomationClient
    private var ruleId: Int = 0
    private var ruleState by mutableStateOf<AutomationRule?>(null)
    private var historyState by mutableStateOf<List<String>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        client = AutomationClient(this)
        ruleId = intent.getIntExtra(EXTRA_RULE_ID, 0)

        setContent {
            GraphiumAutomationTheme {
                val rule = ruleState
                if (rule != null) {
                    AutomationRuleDetailScreen(
                        client = client,
                        rule = rule,
                        history = historyState,
                        onBack = { finish() },
                        onEdit = {
                            startActivity(
                                Intent(this, AutomationRuleEditorActivity::class.java).apply {
                                    putExtra(AutomationRuleEditorActivity.EXTRA_RULE_ID, ruleId)
                                },
                            )
                        },
                        onToggleEnabled = {
                            val res = client.setEnabled(ruleId, !rule.enabled)
                            if (!res.success) AutomationUi.toast(this, res.message)
                            reload()
                        },
                        onDelete = {
                            client.remove(ruleId)
                            finish()
                        },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() {
        val loaded = if (client.isAvailable()) client.getRule(ruleId) else null
        if (loaded == null) {
            finish()
            return
        }
        ruleState = loaded
        historyState = client.getHistory(ruleId)
    }

    companion object {
        @JvmField
        val EXTRA_RULE_ID = "ruleId"
    }
}

private data class DetailBlockItem(
    val icon: ImageVector,
    val title: String,
    val subtitle: String,
)

@Composable
private fun AutomationRuleDetailScreen(
    client: AutomationClient,
    rule: AutomationRule,
    history: List<String>,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onToggleEnabled: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val schedule = remember(rule) { AutomationRuleSummaryFormatter.schedule(context, rule) }

    val triggerRows = remember(rule) {
        rule.triggers.map { s ->
            DetailBlockItem(
                icon = automationIconFor(s.type),
                title = AutomationRuleSummaryFormatter.title(client, s.type),
                subtitle = AutomationRuleSummaryFormatter.params(context, client, s.type, s.params),
            )
        }
    }

    val allowRows = remember(rule) {
        buildConditionRows(context, client, rule.allowConditions)
    }
    val restrictRows = remember(rule) {
        buildConditionRows(context, client, rule.restrictConditions)
    }
    val actionRows = remember(rule) {
        rule.actions.map { s ->
            val p = AutomationRuleSummaryFormatter.params(context, client, s.type, s.params)
            val delayStr = if (s.delayMillis > 0) "after ${s.delayMillis / 1000L} s" else null
            val sub = when {
                delayStr == null -> p
                p.isEmpty() -> delayStr
                else -> "$p · $delayStr"
            }
            DetailBlockItem(
                icon = automationIconFor(s.type),
                title = AutomationRuleSummaryFormatter.title(client, s.type),
                subtitle = sub,
            )
        }
    }

    AutomationGradientBackground(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                AutomationCircleIconButton(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    onClick = onBack,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AutomationCircleIconButton(
                        icon = Icons.Rounded.Edit,
                        contentDescription = "Edit automation",
                        onClick = onEdit,
                    )
                    AutomationCircleIconButton(
                        icon = Icons.Rounded.DeleteOutline,
                        contentDescription = "Delete automation",
                        onClick = { showDeleteConfirm = true },
                        contentColor = MaterialTheme.colorScheme.error,
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 32.dp),
            ) {
                // Hero Card
                item(key = "hero") {
                    Surface(
                        shape = RoundedCornerShape(28.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = if (rule.enabled) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.size(52.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = automationIconFor(rule.triggers.firstOrNull()?.type),
                                            contentDescription = null,
                                            tint = if (rule.enabled) MaterialTheme.colorScheme.onPrimaryContainer
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(26.dp),
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = rule.name.ifBlank { "Untitled automation" },
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    StatusPill(
                                        label = if (rule.enabled) "ACTIVE" else "OFF",
                                        active = rule.enabled,
                                    )
                                }
                            }

                            if (schedule.isNotEmpty()) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.CalendarMonth,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = "Active: $schedule",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Button(
                                    onClick = onEdit,
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Edit")
                                }
                                FilledTonalButton(
                                    onClick = onToggleEnabled,
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(
                                        imageVector = if (rule.enabled) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (rule.enabled) "Disable" else "Enable")
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }

                // IF Section
                item(key = "if_header") {
                    DetailSectionHeader(
                        badge = "IF",
                        target = AutomationRuleViewModel.TARGET_TRIGGER,
                        hint = if (rule.triggerMode == AutomationRule.TRIGGER_MODE_ALL) {
                            "All of these happen"
                        } else {
                            "Any of these happens"
                        },
                    )
                }
                items(count = triggerRows.size, key = { "trig_$it" }) { idx ->
                    DetailItemRow(item = triggerRows[idx], index = idx, total = triggerRows.size)
                }

                // ONLY IF Section
                if (allowRows.isNotEmpty()) {
                    item(key = "allow_header") {
                        Spacer(modifier = Modifier.height(12.dp))
                        val op = rule.allowConditions?.operator ?: AutomationConditionGroup.OP_AND
                        DetailSectionHeader(
                            badge = "ONLY IF",
                            target = AutomationRuleViewModel.TARGET_ALLOW,
                            hint = if (op == AutomationConditionGroup.OP_OR) "Any is true" else "All are true",
                        )
                    }
                    items(count = allowRows.size, key = { "allow_$it" }) { idx ->
                        DetailItemRow(item = allowRows[idx], index = idx, total = allowRows.size)
                    }
                }

                // BUT NOT IF Section
                if (restrictRows.isNotEmpty()) {
                    item(key = "restrict_header") {
                        Spacer(modifier = Modifier.height(12.dp))
                        DetailSectionHeader(
                            badge = "BUT NOT IF",
                            target = AutomationRuleViewModel.TARGET_RESTRICT,
                            hint = "Blocked when any is true",
                        )
                    }
                    items(count = restrictRows.size, key = { "restrict_$it" }) { idx ->
                        DetailItemRow(item = restrictRows[idx], index = idx, total = restrictRows.size)
                    }
                }

                // THEN Section
                item(key = "then_header") {
                    Spacer(modifier = Modifier.height(12.dp))
                    DetailSectionHeader(
                        badge = "THEN",
                        target = AutomationRuleViewModel.TARGET_ACTION,
                        hint = if (rule.actionMode == AutomationRule.ACTION_MODE_PARALLEL) {
                            "All at once"
                        } else {
                            "One by one"
                        },
                    )
                }
                items(count = actionRows.size, key = { "act_$it" }) { idx ->
                    DetailItemRow(item = actionRows[idx], index = idx, total = actionRows.size)
                }

                // Run History Section
                item(key = "history_header") {
                    Spacer(modifier = Modifier.height(18.dp))
                    AutomationSectionTitle(
                        title = "Run history",
                        trailing = if (history.isNotEmpty()) "${history.size} events" else null,
                    )
                }

                val displayHistory = if (history.isEmpty()) listOf("Nothing has run yet.") else history
                items(count = displayHistory.size, key = { "hist_$it" }) { idx ->
                    Surface(
                        shape = segmentedCardShape(idx, displayHistory.size),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 1.5.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.History,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = displayHistory[idx],
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete automation?") },
            text = { Text("\"${rule.name}\" will be removed.") },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete()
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
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun DetailSectionHeader(
    badge: String,
    target: Int,
    hint: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LogicBadge(text = badge, target = target)
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DetailItemRow(
    item: DetailBlockItem,
    index: Int,
    total: Int,
) {
    Surface(
        shape = segmentedCardShape(index, total),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.5.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.subtitle.isNotBlank()) {
                    Text(
                        text = item.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun buildConditionRows(
    context: android.content.Context,
    client: AutomationClient,
    group: AutomationConditionGroup?,
): List<DetailBlockItem> {
    if (group == null || group.isEmpty()) return emptyList()
    val out = mutableListOf<DetailBlockItem>()
    for (c in group.conditions) {
        out.add(
            DetailBlockItem(
                icon = automationIconFor(c.type),
                title = AutomationRuleSummaryFormatter.title(client, c.type),
                subtitle = AutomationRuleSummaryFormatter.params(context, client, c.type, c.params),
            ),
        )
    }
    for (child in group.children) {
        if (child.isEmpty()) continue
        out.add(
            DetailBlockItem(
                icon = Icons.Rounded.Bolt,
                title = "Condition group",
                subtitle = AutomationRuleSummaryFormatter.group(context, client, child),
            ),
        )
    }
    return out
}
