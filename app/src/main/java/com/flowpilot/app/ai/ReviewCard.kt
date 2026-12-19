package com.flowpilot.app.ai

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.flowpilot.app.R
import com.flowpilot.app.data.model.*
import com.flowpilot.app.permission.requiredPermissions
import com.flowpilot.app.engine.AutomationService
import com.flowpilot.app.ui.util.localizedLabel
import kotlinx.serialization.json.*

private fun readable(key: String) = key.replace(Regex("([a-z])([A-Z])"), "$1 $2")
    .replace('_', ' ').lowercase().replaceFirstChar { it.uppercaseChar() }

private fun details(obj: JsonObject, omit: Set<String> = emptySet()): String =
    obj.entries.filter { (key, value) ->
        key !in omit && key !in setOf("type","event","phoneNumber","smsRecipient","smsSenderFilter") && value != JsonNull && value.toString() !in setOf("\"\"", "[]")
    }.joinToString(" · ") { (key, value) ->
        val raw = (value as? JsonPrimitive)?.content ?: value.toString()
        val display = when (key) {
            "scheduledMinute", "startMinute", "endMinute", "windowStartMinute", "windowEndMinute" ->
                raw.toIntOrNull()?.let { "%02d:%02d".format(it / 60, it % 60) } ?: raw
            else -> ChatPolicy.privateText(raw)
        }
        readable(key) + " " + display
    }

@Composable
private fun Section(icon: ImageVector, title: String, content: @Composable ColumnScope.() -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun Conditions(node: ConditionNode) {
    when (node) {
        is ConditionNode.Group -> {
            Text((if (node.negate) "NOT " else "") + node.combinator.name, style = MaterialTheme.typography.labelSmall)
            Column(Modifier.padding(start = 8.dp)) { node.children.forEach { Conditions(it) } }
        }
        is ConditionNode.Leaf -> {
            val c = node.condition
            Text(c.type.localizedLabel())
            val values = Planner.json.encodeToJsonElement(RuleCondition.serializer(), c).jsonObject
            val fields = when (c.type.name) {
                "BATTERY_BELOW","BATTERY_ABOVE" -> setOf("batteryLevel")
                "TIME_BETWEEN" -> setOf("startMinute","endMinute")
                "LIGHT_ABOVE","LIGHT_BELOW" -> setOf("lightLux")
                "INSIDE_AREA","OUTSIDE_AREA" -> setOf("areaLatitude","areaLongitude","areaRadius","areaName")
                in levelSettings, "SCREEN_TIMEOUT" -> setOf("stateValue")
                else -> Json.encodeToJsonElement(RuleCondition.serializer(), c).jsonObject.keys
            }
            val text = details(JsonObject(values.filterKeys { it in fields }))
            if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun ReviewCard(a: Assistant, proposal: Proposal, rules: List<Automation>, idle: Boolean) {
    val running by AutomationService.running.collectAsState()
    val rule = proposal.candidate
    val op = proposal.operation
    val title = stringResource(when (op) {
        Operation.CREATE -> R.string.ai_create
        Operation.UPDATE -> R.string.ai_change
        Operation.DELETE -> R.string.ai_delete
        Operation.DUPLICATE -> R.string.ai_duplicate
        Operation.ENABLE -> R.string.ai_enable
        Operation.DISABLE -> R.string.ai_disable
    })
    val conflicts = remember(proposal, rules) { proposal.conflicts(rules) }
    val relevant = rules.filter { it.id in conflicts }
    val needsCheck = op !in setOf(Operation.DELETE, Operation.DISABLE)
    val cycle = remember(proposal, rules) { needsCheck && Planner.cycle(rule, rules) }
    val valid = remember(proposal) { !needsCheck || Planner.valid(rule) }
    var confirm by remember(proposal, rules) { mutableStateOf(false) }
    val permissions = requiredPermissions(rule).joinToString { readable(it.name) }
    val parameters = remember(rule) {
        val config = Planner.fields(rule)
        val baseline = Planner.fields(Automation(id = "", name = "", createdAt = 0))
        val hidden = setOf("name","enabled","id","createdAt","actions","action","actionDelays","triggerDefinitions",
            "triggerEvent","conditionTree","conditions","cooldownMinutes","lastTriggeredAt","executionRevision",
            "executionLeaseToken","executionLeaseExpiresAt","webhookUrl","webhookBody","webhookHeaders",
            "jsonCommandSource","calendarAccountName","calendarAccountType","ttsAudioFileName")
        details(JsonObject(config.filter { (k,v) -> k !in hidden && baseline[k] != v }))
    }
    val sensitive = rule.effectiveActions.any { it in setOf(ActionType.HTTP_WEBHOOK, ActionType.EXECUTE_JSON_COMMAND,
        ActionType.SEND_SMS, ActionType.DRAFT_SMS, ActionType.DIAL_NUMBER, ActionType.CALL_NUMBER, ActionType.FORCE_STOP_APP, ActionType.CREATE_CALENDAR_EVENT) }
    Card(shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge)
            Text(rule.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            HorizontalDivider()
            Section(Icons.Default.Bolt, stringResource(R.string.section_when)) {
                rule.normalizedTriggers().forEachIndexed { index, t ->
                    if (index > 0) Text("OR", style = MaterialTheme.typography.labelSmall)
                    Text(t.event.localizedLabel())
                    val info = details(Planner.json.encodeToJsonElement(TriggerDefinition.serializer(), t).jsonObject)
                    if (info.isNotBlank()) Text(info, style = MaterialTheme.typography.bodySmall)
                }
            }
            Section(Icons.Default.FilterList, stringResource(R.string.section_conditions_title)) {
                val tree = rule.conditionTree
                if (tree != null) Conditions(tree)
                else if (rule.conditions.isEmpty()) Text(stringResource(R.string.cooldown_none))
                else Conditions(ConditionNode.Group(children = rule.conditions.map { ConditionNode.Leaf(it) }))
            }
            Section(Icons.Default.PlayArrow, stringResource(R.string.section_do_empty)) {
                rule.effectiveActions.forEachIndexed { index, action ->
                    val delay = rule.effectiveActionDelays[index]
                    Text(action.localizedLabel() + if (delay == 0) "" else " · " + delay + " s")
                }
                if (parameters.isNotBlank()) Text(parameters, style = MaterialTheme.typography.bodySmall)
            }
            Section(Icons.Default.Tune, stringResource(R.string.advanced_options)) {
                Text(stringResource(R.string.ai_cooldown, rule.cooldownMinutes))
                Text(stringResource(if (rule.enabled) R.string.ai_enabled else R.string.ai_disabled))
                if (needsCheck && rule.enabled && !running) Text(stringResource(R.string.engine_not_running), color = MaterialTheme.colorScheme.error)
                if (permissions.isNotEmpty()) Text(stringResource(R.string.ai_permissions, permissions), style = MaterialTheme.typography.bodySmall)
            }
            if (!valid) Text(stringResource(R.string.ai_incomplete), color = MaterialTheme.colorScheme.error)
            if (cycle) Text(stringResource(R.string.ai_cycle), color = MaterialTheme.colorScheme.error)
            if (relevant.isNotEmpty()) Text(stringResource(R.string.ai_conflicts, relevant.joinToString { it.name }), color = MaterialTheme.colorScheme.error)
            if (sensitive && needsCheck) Text(stringResource(R.string.ai_sensitive), color = MaterialTheme.colorScheme.error)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (proposal.editable) OutlinedButton({ a.editing = true }, enabled = idle, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.btn_edit))
                }
                Button({ confirm = true }, enabled = idle && valid && !cycle, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.ai_confirm))
                }
            }
            TextButton({ a.draft = null }, enabled = idle) { Text(stringResource(R.string.btn_cancel)) }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text(title) },
        text = { Text(rule.name + "\n\n" + stringResource(when {
            op == Operation.DELETE -> R.string.ai_permanent
            sensitive && needsCheck -> R.string.ai_sensitive
            else -> R.string.ai_confirm_message
        })) },
        confirmButton = { Button({ confirm = false; a.confirm(proposal, relevant.associate { it.id to it.executionRevision }) }) {
            Text(title)
        } },
        dismissButton = { TextButton({ confirm = false }) { Text(stringResource(R.string.btn_cancel)) } })
}
