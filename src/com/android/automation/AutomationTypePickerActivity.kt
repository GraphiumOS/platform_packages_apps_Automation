package com.android.automation

import android.app.automation.AutomationTypeDescriptor
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.android.automation.ui.components.AutomationCircleIconButton
import com.android.automation.ui.components.AutomationGradientBackground
import com.android.automation.ui.components.AutomationSearchPill
import com.android.automation.ui.components.LogicBadge
import com.android.automation.ui.components.automationIconFor
import com.android.automation.ui.theme.GraphiumAutomationTheme
import java.util.Locale

/**
 * Grid of every trigger, condition or action type the service offers, with search and category pills.
 * Returns the chosen type in EXTRA_TYPE.
 */
class AutomationTypePickerActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val target = intent.getIntExtra(EXTRA_TARGET, AutomationRuleViewModel.TARGET_TRIGGER)
        val (kind, title, badgeText) = when (target) {
            AutomationRuleViewModel.TARGET_ALLOW ->
                Triple(AutomationTypeDescriptor.KIND_CONDITION, "Select Condition", "ONLY IF")
            AutomationRuleViewModel.TARGET_RESTRICT ->
                Triple(AutomationTypeDescriptor.KIND_CONDITION, "Select Restriction", "BUT NOT IF")
            AutomationRuleViewModel.TARGET_ACTION ->
                Triple(AutomationTypeDescriptor.KIND_ACTION, "Select Action", "THEN")
            else ->
                Triple(AutomationTypeDescriptor.KIND_TRIGGER, "Select Trigger", "IF")
        }

        val client = AutomationClient(this)
        val types = if (client.isAvailable()) client.getTypes(kind) else emptyList()

        setContent {
            GraphiumAutomationTheme {
                TypePickerScreen(
                    title = title,
                    badgeText = badgeText,
                    target = target,
                    allTypes = types,
                    onBack = { finish() },
                    onPick = { desc ->
                        setResult(RESULT_OK, Intent().putExtra(EXTRA_TYPE, desc.type))
                        finish()
                    },
                )
            }
        }
    }

    companion object {
        @JvmField
        val EXTRA_TARGET = "target"

        @JvmField
        val EXTRA_TYPE = "type"
    }
}

@Composable
private fun TypePickerScreen(
    title: String,
    badgeText: String,
    target: Int,
    allTypes: List<AutomationTypeDescriptor>,
    onBack: () -> Unit,
    onPick: (AutomationTypeDescriptor) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val categories = remember(allTypes) {
        listOf("All") + allTypes.map { it.category }.distinct()
    }
    var selectedCategory by remember { mutableStateOf("All") }

    val shown = remember(allTypes, query, selectedCategory) {
        val q = query.trim().lowercase(Locale.getDefault())
        allTypes.filter { d ->
            val catOk = selectedCategory == "All" || d.category.equals(selectedCategory, ignoreCase = true)
            val queryOk = q.isEmpty() ||
                d.label.lowercase(Locale.getDefault()).contains(q) ||
                d.category.lowercase(Locale.getDefault()).contains(q)
            catOk && queryOk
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
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AutomationCircleIconButton(
                    icon = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    onClick = onBack,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    LogicBadge(text = badgeText, target = target)
                }
            }

            // Search Pill
            AutomationSearchPill(
                query = query,
                onQueryChange = { query = it },
                placeholder = "Search ${allTypes.size} options…",
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            )

            // Category Chips
            if (categories.size > 2) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    categories.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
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
            } else {
                Spacer(modifier = Modifier.height(8.dp))
            }

            if (shown.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SearchOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(36.dp),
                        )
                        Text(
                            text = "No matching options",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .navigationBarsPadding(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(count = shown.size, key = { shown[it].type }) { index ->
                        val desc = shown[index]
                        val paramCount = desc.params.size
                        val subtitle = when (paramCount) {
                            0 -> "Ready to use"
                            1 -> "1 setting"
                            else -> "$paramCount settings"
                        }

                        Surface(
                            onClick = { onPick(desc) },
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                            modifier = Modifier.height(144.dp),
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
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        modifier = Modifier.size(38.dp),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = automationIconFor(desc.type),
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    }
                                    LogicBadge(
                                        text = desc.category.uppercase(Locale.getDefault()),
                                        target = target,
                                    )
                                }

                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = desc.label,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
