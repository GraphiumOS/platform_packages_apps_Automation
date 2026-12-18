package com.android.automation

import android.app.DatePickerDialog
import android.app.automation.AutomationActionSpec
import android.app.automation.AutomationConditionGroup
import android.app.automation.AutomationConditionSpec
import android.app.automation.AutomationRule
import android.app.automation.AutomationTriggerSpec
import android.app.automation.AutomationTypeDescriptor
import android.content.Intent
import android.os.Bundle
import android.text.format.DateFormat
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SuggestionChip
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import com.android.automation.ui.components.AutomationCircleIconButton
import com.android.automation.ui.components.AutomationGradientBackground
import com.android.automation.ui.components.AutomationSectionTitle
import com.android.automation.ui.components.LogicBadge
import com.android.automation.ui.components.SegmentedOptionRow
import com.android.automation.ui.components.automationIconFor
import com.android.automation.ui.components.segmentedCardShape
import com.android.automation.ui.theme.GraphiumAutomationTheme
import java.util.Calendar
import java.util.Date

private data class ActiveParamSheet(
    val target: Int,
    val index: Int, // -1 when adding new
    val descriptor: AutomationTypeDescriptor,
    val initialParams: Bundle?,
    val initialDelayMs: Long,
)

/**
 * Create / edit screen in the Pixel + Graphium Expressive style:
 * IF (triggers) / ONLY IF (allow conditions) / BUT NOT IF (restrictions) / THEN (actions),
 * plus run options and save name sheet.
 */
class AutomationRuleEditorActivity : AppCompatActivity() {

    private lateinit var client: AutomationClient
    private lateinit var vm: AutomationRuleViewModel

    private var uiVersion by mutableIntStateOf(0)
    private var activeParamSheet by mutableStateOf<ActiveParamSheet?>(null)
    private var showNameSheet by mutableStateOf(false)

    private val pickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode != RESULT_OK || result.data == null) return@registerForActivityResult
        val type = result.data?.getStringExtra(AutomationTypePickerActivity.EXTRA_TYPE) ?: return@registerForActivityResult
        addItem(vm.pendingTarget, type)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        client = AutomationClient(this)
        vm = ViewModelProvider(this)[AutomationRuleViewModel::class.java]

        if (!client.isAvailable()) {
            AutomationUi.toast(this, "The Automation service is not available")
            finish()
            return
        }

        if (!vm.loaded) {
            val ruleId = intent.getIntExtra(EXTRA_RULE_ID, 0)
            val suggestion = intent.getIntExtra(EXTRA_SUGGESTION, -1)
            if (ruleId != 0) {
                val r = client.getRule(ruleId)
                if (r != null) vm.loadFrom(r)
            } else if (suggestion >= 0) {
                val all = AutomationSuggestions.all()
                if (suggestion < all.size) {
                    vm.loadFrom(all[suggestion].rule)
                    vm.editingRuleId = 0
                }
            }
            vm.loaded = true
        }

        setContent {
            GraphiumAutomationTheme {
                // Recompose whenever vm mutates
                val version = uiVersion
                AutomationEditorScreen(
                    client = client,
                    vm = vm,
                    version = version,
                    onBack = { finish() },
                    onLaunchPicker = { target ->
                        vm.pendingTarget = target
                        pickerLauncher.launch(
                            Intent(this, AutomationTypePickerActivity::class.java).apply {
                                putExtra(AutomationTypePickerActivity.EXTRA_TARGET, target)
                            },
                        )
                    },
                    onEditItem = { target, index -> editItem(target, index) },
                    onRemoveTrigger = { index ->
                        vm.triggers.removeAt(index)
                        uiVersion++
                    },
                    onRemoveCondition = { target, index ->
                        vm.conditionsOf(target).removeAt(index)
                        uiVersion++
                    },
                    onRemoveConditionGroup = { target, index ->
                        val grp = if (target == AutomationRuleViewModel.TARGET_RESTRICT) vm.restrict else vm.allow
                        grp.children.removeAt(index)
                        uiVersion++
                    },
                    onRemoveAction = { index ->
                        vm.actions.removeAt(index)
                        uiVersion++
                    },
                    onMutate = { uiVersion++ },
                    onPickDate = { current, until -> pickDate(current, until) },
                    onRequestSave = {
                        val err = vm.validate()
                        if (err != null) {
                            AutomationUi.toast(this, err)
                        } else {
                            showNameSheet = true
                        }
                    },
                )

                activeParamSheet?.let { sheet ->
                    AutomationParamBottomSheet(
                        descriptor = sheet.descriptor,
                        initialParams = sheet.initialParams,
                        initialDelayMs = sheet.initialDelayMs,
                        withDelay = sheet.target == AutomationRuleViewModel.TARGET_ACTION,
                        onConfirm = { params, delayMs ->
                            activeParamSheet = null
                            storeItem(sheet.target, sheet.descriptor.type, params, delayMs, sheet.index)
                        },
                        onDismiss = { activeParamSheet = null },
                    )
                }

                if (showNameSheet) {
                    SaveNameBottomSheet(
                        initialName = vm.name,
                        suggestions = nameSuggestions(client, vm),
                        runOptions = {
                            RunOptionsCard(
                                vm = vm,
                                version = version,
                                onMutate = { uiVersion++ },
                                onPickDate = { current, until -> pickDate(current, until) },
                            )
                        },
                        onSave = { enteredName ->
                            val trimmed = enteredName.trim()
                            if (trimmed.isEmpty()) {
                                AutomationUi.toast(this, "Give the automation a name")
                                return@SaveNameBottomSheet
                            }
                            vm.name = trimmed
                            // The schedule is picked in this sheet, so check again
                            val problem = vm.validate()
                            if (problem != null) {
                                AutomationUi.toast(this, problem)
                                return@SaveNameBottomSheet
                            }
                            val rule = vm.buildRule()
                            val res = if (vm.editingRuleId == 0) client.register(rule) else client.update(rule)
                            if (res.success) {
                                showNameSheet = false
                                AutomationUi.toast(this, "Automation saved")
                                finish()
                            } else {
                                AutomationUi.toast(this, "Could not save: ${res.message}")
                            }
                        },
                        onDismiss = { showNameSheet = false },
                    )
                }
            }
        }
    }

    private fun addItem(target: Int, type: String) {
        val desc = client.getDescriptor(type) ?: return
        if (desc.params.isEmpty()) {
            storeItem(target, type, Bundle(), 0L, -1)
            return
        }
        activeParamSheet = ActiveParamSheet(
            target = target,
            index = -1,
            descriptor = desc,
            initialParams = null,
            initialDelayMs = 0L,
        )
    }

    private fun editItem(target: Int, index: Int) {
        val type: String
        val params: Bundle
        var delay = 0L
        when (target) {
            AutomationRuleViewModel.TARGET_TRIGGER -> {
                type = vm.triggers[index].type
                params = vm.triggers[index].params
            }
            AutomationRuleViewModel.TARGET_ACTION -> {
                type = vm.actions[index].type
                params = vm.actions[index].params
                delay = vm.actions[index].delayMillis
            }
            else -> {
                val c = vm.conditionsOf(target)[index]
                type = c.type
                params = c.params
            }
        }
        val desc = client.getDescriptor(type) ?: return
        val isAction = target == AutomationRuleViewModel.TARGET_ACTION
        if (desc.params.isEmpty() && !isAction) {
            AutomationUi.toast(this, "\"${desc.label}\" has nothing to configure")
            return
        }
        activeParamSheet = ActiveParamSheet(
            target = target,
            index = index,
            descriptor = desc,
            initialParams = params,
            initialDelayMs = delay,
        )
    }

    private fun storeItem(target: Int, type: String, params: Bundle, delayMs: Long, index: Int) {
        when (target) {
            AutomationRuleViewModel.TARGET_TRIGGER -> {
                val spec = AutomationTriggerSpec(type, params)
                if (index < 0) vm.triggers.add(spec) else vm.triggers[index] = spec
            }
            AutomationRuleViewModel.TARGET_ACTION -> {
                val spec = AutomationActionSpec(type, params, delayMs)
                if (index < 0) vm.actions.add(spec) else vm.actions[index] = spec
            }
            else -> {
                val list = vm.conditionsOf(target)
                val spec = AutomationConditionSpec(type, params)
                if (index < 0) list.add(spec) else list[index] = spec
            }
        }
        uiVersion++
    }

    private fun pickDate(current: Long, until: Boolean) {
        val cal = Calendar.getInstance()
        if (current > 0) cal.timeInMillis = current
        DatePickerDialog(
            this,
            { _, y, m, d ->
                val day = Calendar.getInstance().apply {
                    clear()
                    set(y, m, d, if (until) 23 else 0, if (until) 59 else 0, if (until) 59 else 0)
                    set(Calendar.MILLISECOND, if (until) 999 else 0)
                }
                if (until) vm.validUntil = day.timeInMillis else vm.validFrom = day.timeInMillis
                uiVersion++
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH),
        ).show()
    }

    companion object {
        @JvmField
        val EXTRA_RULE_ID = "ruleId"

        @JvmField
        val EXTRA_SUGGESTION = "suggestion"
    }
}

@Composable
private fun AutomationEditorScreen(
    client: AutomationClient,
    vm: AutomationRuleViewModel,
    version: Int,
    onBack: () -> Unit,
    onLaunchPicker: (Int) -> Unit,
    onEditItem: (Int, Int) -> Unit,
    onRemoveTrigger: (Int) -> Unit,
    onRemoveCondition: (Int, Int) -> Unit,
    onRemoveConditionGroup: (Int, Int) -> Unit,
    onRemoveAction: (Int) -> Unit,
    onMutate: () -> Unit,
    onPickDate: (Long, Boolean) -> Unit,
    onRequestSave: () -> Unit,
) {
    val context = LocalContext.current

    var windowText by remember(version) { mutableStateOf(vm.windowSeconds.toString()) }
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
                Text(
                    text = if (vm.editingRuleId == 0) "Create Automation" else "Edit Automation",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = onRequestSave,
                    shape = RoundedCornerShape(999.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                ) {
                    Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Save", fontWeight = FontWeight.SemiBold)
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // 1. IF (Triggers)
                item(key = "section_if_$version") {
                    EditorLogicCard(
                        badge = "IF",
                        target = AutomationRuleViewModel.TARGET_TRIGGER,
                        hint = "When this happens",
                        addLabel = "Add Trigger",
                        onAdd = { onLaunchPicker(AutomationRuleViewModel.TARGET_TRIGGER) },
                        extraFooter = {
                            if (vm.triggers.size > 1) {
                                Spacer(modifier = Modifier.height(10.dp))
                                SegmentedOptionRow(
                                    options = listOf(
                                        AutomationRule.TRIGGER_MODE_ANY to "Any trigger",
                                        AutomationRule.TRIGGER_MODE_ALL to "All triggers",
                                    ),
                                    selected = vm.triggerMode,
                                    onSelect = {
                                        vm.triggerMode = it
                                        onMutate()
                                    },
                                )
                                AnimatedVisibility(visible = vm.triggerMode == AutomationRule.TRIGGER_MODE_ALL) {
                                    OutlinedTextField(
                                        value = windowText,
                                        onValueChange = { s ->
                                            windowText = s
                                            vm.windowSeconds = s.trim().toIntOrNull()?.coerceAtLeast(0) ?: 30
                                        },
                                        label = { Text("Within seconds") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 10.dp),
                                    )
                                }
                            }
                        },
                    ) {
                        vm.triggers.forEachIndexed { idx, spec ->
                            val title = AutomationRuleSummaryFormatter.title(client, spec.type)
                            val sub = AutomationRuleSummaryFormatter.params(context, client, spec.type, spec.params)
                            EditorSpecRow(
                                icon = automationIconFor(spec.type),
                                title = title,
                                subtitle = sub,
                                index = idx,
                                total = vm.triggers.size,
                                onClick = { onEditItem(AutomationRuleViewModel.TARGET_TRIGGER, idx) },
                                onRemove = { onRemoveTrigger(idx) },
                            )
                        }
                    }
                }

                // 2. ONLY IF (Allow Conditions)
                item(key = "section_allow_$version") {
                    val totalAllow = vm.allow.conditions.size + vm.allow.children.size
                    EditorLogicCard(
                        badge = "ONLY IF",
                        target = AutomationRuleViewModel.TARGET_ALLOW,
                        hint = "Optional conditions",
                        addLabel = "Add Condition",
                        onAdd = { onLaunchPicker(AutomationRuleViewModel.TARGET_ALLOW) },
                        extraFooter = {
                            if (totalAllow > 1) {
                                Spacer(modifier = Modifier.height(10.dp))
                                SegmentedOptionRow(
                                    options = listOf(
                                        AutomationConditionGroup.OP_AND to "All are true",
                                        AutomationConditionGroup.OP_OR to "Any is true",
                                    ),
                                    selected = vm.allow.operator,
                                    onSelect = {
                                        vm.allow.operator = it
                                        onMutate()
                                    },
                                )
                            }
                        },
                    ) {
                        var rowIdx = 0
                        vm.allow.conditions.forEachIndexed { idx, spec ->
                            EditorSpecRow(
                                icon = automationIconFor(spec.type),
                                title = AutomationRuleSummaryFormatter.title(client, spec.type),
                                subtitle = AutomationRuleSummaryFormatter.params(context, client, spec.type, spec.params),
                                index = rowIdx++,
                                total = totalAllow,
                                onClick = { onEditItem(AutomationRuleViewModel.TARGET_ALLOW, idx) },
                                onRemove = { onRemoveCondition(AutomationRuleViewModel.TARGET_ALLOW, idx) },
                            )
                        }
                        vm.allow.children.forEachIndexed { idx, child ->
                            EditorSpecRow(
                                icon = Icons.Rounded.Bolt,
                                title = "Condition group",
                                subtitle = AutomationRuleSummaryFormatter.group(context, client, child),
                                index = rowIdx++,
                                total = totalAllow,
                                onClick = null,
                                onRemove = { onRemoveConditionGroup(AutomationRuleViewModel.TARGET_ALLOW, idx) },
                            )
                        }
                    }
                }

                // 3. BUT NOT IF (Restrictions)
                item(key = "section_restrict_$version") {
                    val totalRestrict = vm.restrict.conditions.size + vm.restrict.children.size
                    EditorLogicCard(
                        badge = "BUT NOT IF",
                        target = AutomationRuleViewModel.TARGET_RESTRICT,
                        hint = "Optional exceptions",
                        addLabel = "Add Restriction",
                        onAdd = { onLaunchPicker(AutomationRuleViewModel.TARGET_RESTRICT) },
                    ) {
                        var rowIdx = 0
                        vm.restrict.conditions.forEachIndexed { idx, spec ->
                            EditorSpecRow(
                                icon = automationIconFor(spec.type),
                                title = AutomationRuleSummaryFormatter.title(client, spec.type),
                                subtitle = AutomationRuleSummaryFormatter.params(context, client, spec.type, spec.params),
                                index = rowIdx++,
                                total = totalRestrict,
                                onClick = { onEditItem(AutomationRuleViewModel.TARGET_RESTRICT, idx) },
                                onRemove = { onRemoveCondition(AutomationRuleViewModel.TARGET_RESTRICT, idx) },
                            )
                        }
                        vm.restrict.children.forEachIndexed { idx, child ->
                            EditorSpecRow(
                                icon = Icons.Rounded.Bolt,
                                title = "Condition group",
                                subtitle = AutomationRuleSummaryFormatter.group(context, client, child),
                                index = rowIdx++,
                                total = totalRestrict,
                                onClick = null,
                                onRemove = { onRemoveConditionGroup(AutomationRuleViewModel.TARGET_RESTRICT, idx) },
                            )
                        }
                    }
                }

                // 4. THEN (Actions)
                item(key = "section_then_$version") {
                    EditorLogicCard(
                        badge = "THEN",
                        target = AutomationRuleViewModel.TARGET_ACTION,
                        hint = "Do these actions",
                        addLabel = "Add Action",
                        onAdd = { onLaunchPicker(AutomationRuleViewModel.TARGET_ACTION) },
                    ) {
                        vm.actions.forEachIndexed { idx, spec ->
                            val baseSub = AutomationRuleSummaryFormatter.params(context, client, spec.type, spec.params)
                            val delayStr = if (spec.delayMillis > 0) "after ${spec.delayMillis / 1000L} s" else null
                            val sub = when {
                                delayStr == null -> baseSub
                                baseSub.isEmpty() -> delayStr
                                else -> "$baseSub · $delayStr"
                            }
                            EditorSpecRow(
                                icon = automationIconFor(spec.type),
                                title = AutomationRuleSummaryFormatter.title(client, spec.type),
                                subtitle = sub,
                                index = idx,
                                total = vm.actions.size,
                                onClick = { onEditItem(AutomationRuleViewModel.TARGET_ACTION, idx) },
                                onRemove = { onRemoveAction(idx) },
                            )
                        }
                    }
                }
            }
        }
    }
}


/**
 * How the automation runs: action order, what to do on failure, the cooldown and the schedule.
 * It is on the screen where the automation is saved.
 */
@Composable
private fun RunOptionsCard(
    vm: AutomationRuleViewModel,
    version: Int,
    onMutate: () -> Unit,
    onPickDate: (Long, Boolean) -> Unit,
) {
    val context = LocalContext.current
    var cooldownText by remember(version) {
        mutableStateOf(if (vm.cooldownSeconds > 0) vm.cooldownSeconds.toString() else "")
    }
    val isRange = vm.scheduleMode == AutomationRule.SCHEDULE_DATE_RANGE
    val scheduleHint = when (vm.scheduleMode) {
        AutomationRule.SCHEDULE_ONCE -> "Runs one time, then turns itself off"
        AutomationRule.SCHEDULE_DATE_RANGE -> "Runs only between these dates, both included"
        else -> "Runs every time until you turn it off or delete it"
    }
    val fromLabel = if (vm.validFrom <= 0) "any day"
    else DateFormat.getMediumDateFormat(context).format(Date(vm.validFrom))
    val untilLabel = if (vm.validUntil <= 0) "any day"
    else DateFormat.getMediumDateFormat(context).format(Date(vm.validUntil))

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "Run options & schedule",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OptionSubLabel("Action execution")
                SegmentedOptionRow(
                    options = listOf(
                        AutomationRule.ACTION_MODE_SEQUENTIAL to "One by one",
                        AutomationRule.ACTION_MODE_PARALLEL to "All at once",
                    ),
                    selected = vm.actionMode,
                    onSelect = {
                        vm.actionMode = it
                        onMutate()
                    },
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OptionSubLabel("If an action fails")
                SegmentedOptionRow(
                    options = listOf(
                        AutomationRule.ON_FAILURE_CONTINUE to "Continue",
                        AutomationRule.ON_FAILURE_STOP to "Stop",
                        AutomationRule.ON_FAILURE_ROLLBACK to "Undo",
                    ),
                    selected = vm.failurePolicy,
                    onSelect = {
                        vm.failurePolicy = it
                        onMutate()
                    },
                )
            }

            OutlinedTextField(
                value = cooldownText,
                onValueChange = { s ->
                    cooldownText = s
                    vm.cooldownSeconds = s.trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
                },
                label = { Text("Cooldown (seconds)") },
                placeholder = { Text("0 = no cooldown") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OptionSubLabel("Schedule")
                SegmentedOptionRow(
                    options = listOf(
                        AutomationRule.SCHEDULE_FOREVER to "Forever",
                        AutomationRule.SCHEDULE_ONCE to "Once",
                        AutomationRule.SCHEDULE_DATE_RANGE to "Date range",
                    ),
                    selected = vm.scheduleMode,
                    onSelect = {
                        vm.scheduleMode = it
                        onMutate()
                    },
                )
                Text(
                    text = scheduleHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }

            AnimatedVisibility(visible = isRange) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FilledTonalButton(
                        onClick = { onPickDate(vm.validFrom, false) },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            Icons.Rounded.CalendarMonth,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("From: $fromLabel", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    FilledTonalButton(
                        onClick = { onPickDate(vm.validUntil, true) },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            Icons.Rounded.CalendarMonth,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Until: $untilLabel", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun OptionSubLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp),
    )
}

@Composable
private fun EditorLogicCard(
    badge: String,
    target: Int,
    hint: String,
    addLabel: String,
    onAdd: () -> Unit,
    extraFooter: @Composable () -> Unit = {},
    itemsContent: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(bottom = 12.dp, start = 2.dp),
            ) {
                LogicBadge(text = badge, target = target)
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                itemsContent()
            }

            Spacer(modifier = Modifier.height(10.dp))

            Surface(
                onClick = onAdd,
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = addLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            extraFooter()
        }
    }
}

@Composable
private fun EditorSpecRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    index: Int,
    total: Int,
    onClick: (() -> Unit)?,
    onRemove: () -> Unit,
) {
    Surface(
        onClick = { onClick?.invoke() },
        enabled = onClick != null,
        shape = segmentedCardShape(index, total),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                modifier = Modifier.size(38.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Remove",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/**
 * Names that fit what the automation does, from its first trigger and action, to pick instead of
 * typing: "Charging: Turn on Wi-Fi", "Turn on Wi-Fi when Charging", and so on.
 */
private fun nameSuggestions(client: AutomationClient, vm: AutomationRuleViewModel): List<String> {
    val trigger = vm.triggers.firstOrNull()?.let { AutomationRuleSummaryFormatter.title(client, it.type) }
    val action = vm.actions.firstOrNull()?.let { AutomationRuleSummaryFormatter.title(client, it.type) }
    val more = vm.actions.size - 1
    val names = mutableListOf<String>()
    if (trigger != null && action != null) {
        names += "$trigger: $action"
        names += "$action when $trigger"
    }
    if (action != null) {
        names += if (more > 0) "$action + $more more" else action
    }
    if (trigger != null) names += "On $trigger"
    return names.map { it.trim() }.filter { it.isNotEmpty() && it.length <= 40 }.distinct().take(4)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SaveNameBottomSheet(
    initialName: String,
    suggestions: List<String>,
    runOptions: @Composable () -> Unit,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var name by remember(initialName) { mutableStateOf(initialName) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "Name your automation",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = { Text("e.g., Night silent mode") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            if (suggestions.isNotEmpty()) {
                Text(
                    text = "Suggestions",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    suggestions.forEach { suggestion ->
                        SuggestionChip(
                            onClick = { name = suggestion },
                            label = { Text(suggestion, maxLines = 1) },
                        )
                    }
                }
            }
            // How it runs and when, chosen where it is saved
            runOptions()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = { onSave(name) },
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text("Save")
                }
            }
        }
    }
}
