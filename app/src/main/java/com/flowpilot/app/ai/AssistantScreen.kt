package com.flowpilot.app.ai

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flowpilot.app.R
import com.flowpilot.app.data.model.*
import com.flowpilot.app.permission.requiredPermissions
import com.flowpilot.app.ui.AppViewModel
import com.flowpilot.app.ui.screens.DetailScreen
import com.flowpilot.app.ui.util.localizedLabel
import kotlinx.serialization.json.*

@Composable
internal fun AssistantMark() {
    val tint = LocalContentColor.current
    Canvas(Modifier.size(24.dp)) {
        val u = size.minDimension / 24
        fun star(x: Float, y: Float, r: Float) {
            val path = Path().apply {
                moveTo(x*u, (y-r)*u)
                quadraticBezierTo((x+r*.15f)*u, (y-r*.15f)*u, (x+r)*u, y*u)
                quadraticBezierTo((x+r*.15f)*u, (y+r*.15f)*u, x*u, (y+r)*u)
                quadraticBezierTo((x-r*.15f)*u, (y+r*.15f)*u, (x-r)*u, y*u)
                quadraticBezierTo((x-r*.15f)*u, (y-r*.15f)*u, x*u, (y-r)*u)
                close()
            }
            drawPath(path,tint)
        }
        star(10f,13f,9f)
        star(19f,5f,4f)
        drawCircle(tint,1.6f*u,Offset(19*u,19*u))
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AssistantScreen(vm: AppViewModel, bottomBar: @Composable () -> Unit) {
    val a = vm.assistant
    val rules by vm.automations.collectAsState()
    val history by vm.executionHistory.collectAsState()
    var providers by remember { mutableStateOf(false) }
    var threads by remember { mutableStateOf(false) }
    var attach by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var eraseAll by remember { mutableStateOf(false) }
    val draft = a.draft
    val idle = a.ready && !a.busy && !a.writing
    val selected = rules.firstOrNull { it.rule.id == a.targetId }?.rule
    if (a.editing && draft != null) {
        DetailScreen(vm, draft.candidate, showConflictWarning = false,
            onDraft = { a.draft = draft.copy(candidate = it); a.editing = false },
            back = { a.editing = false })
        return
    }
    BackHandler(enabled = expanded) { expanded = false }
    if (providers) Providers(a) { providers = false }
    if (threads || attach) {
        ModalBottomSheet(onDismissRequest = { threads = false; attach = false }) {
            LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 18.dp).navigationBarsPadding()) {
                item {
                    Text(stringResource(if (attach) R.string.ai_attach else R.string.ai_history),
                        style = MaterialTheme.typography.headlineSmall)
                }
                if (attach) {
                    if (rules.isEmpty()) item { Text(stringResource(R.string.ai_no_rules), Modifier.padding(vertical = 20.dp)) }
                    items(rules, key = { it.rule.id }) { ui ->
                        ListItem(headlineContent = { Text(ui.rule.name) }, supportingContent = { Text(ui.rule.triggerEvent.localizedLabel()) },
                            modifier = Modifier.clickable { a.attach(ui.rule.id); attach = false })
                    }
                } else {
                    item { TextButton({ a.open(); threads = false }) { Text(stringResource(R.string.ai_new)) } }
                    items(a.data.chats, key = { it.id }) { t ->
                        ListItem(headlineContent = { Text(t.lines.firstOrNull()?.text.orEmpty(), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.clickable { a.open(t); threads = false },
                            trailingContent = { IconButton({ a.forget(t.id) }) {
                                Icon(Icons.Default.DeleteOutline, stringResource(R.string.btn_delete))
                            } })
                    }
                    if (a.data.chats.isNotEmpty()) item {
                        TextButton({ eraseAll = true }) { Text(stringResource(R.string.ai_clear)) }
                    }
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
    if (eraseAll) AlertDialog(onDismissRequest = { eraseAll = false },
        title = { Text(stringResource(R.string.ai_clear)) },
        confirmButton = { TextButton({ a.forget(null); eraseAll = false; threads = false }) { Text(stringResource(R.string.btn_delete)) } },
        dismissButton = { TextButton({ eraseAll = false }) { Text(stringResource(R.string.btn_cancel)) } })
    a.pending?.let { r ->
        var consent by remember(r) { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { a.pending = null },
            title = { Text(stringResource(R.string.ai_send_to, r.profile.vendor.title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(r.profile.base + "\n" + r.profile.model, style = MaterialTheme.typography.labelLarge)
                    Text(stringResource(R.string.ai_send_notice))
                    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Text(r.packet, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                    }
                    r.fallback?.let { alt ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(consent, { consent = it })
                            Text(stringResource(R.string.ai_allow_fallback, alt.vendor.title, alt.model, alt.base))
                        }
                    }
                }
            },
            confirmButton = { Button({ a.send(r, consent) }) { Text(stringResource(R.string.ai_send)) } },
            dismissButton = { TextButton({ a.pending = null }) { Text(stringResource(R.string.btn_cancel)) } })
    }
    val list = rememberLazyListState()
    val lines = a.chat.lines
    LaunchedEffect(lines.size, a.partial.length / 100, draft, a.error, a.chat.id) {
        if (lines.isNotEmpty() || a.busy || a.error != 0) list.animateScrollToItem(lines.size)
    }
    Scaffold(
        topBar = { TopAppBar(title = {
            Text(stringResource(R.string.ai_title), fontWeight = FontWeight.SemiBold)
        }, actions = {
            IconButton({ threads = true }, enabled = idle) { Icon(Icons.Default.History, stringResource(R.string.ai_history)) }
            IconButton({ a.open() }, enabled = idle) { Icon(Icons.Default.Add, stringResource(R.string.ai_new)) }
            IconButton({ providers = true }, enabled = idle) { Icon(Icons.Default.Tune, stringResource(R.string.ai_providers)) }
        }) },
        bottomBar = {
            Column(Modifier.imePadding()) {
                Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).animateContentSize(),
                    shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 2.dp) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                        if (selected != null || a.point != null) Row(Modifier.horizontalScroll(rememberScrollState())) {
                            if (selected != null) InputChip(selected = true, enabled = idle, onClick = { a.attach(null) },
                                label = { Text(selected.name.take(36)) }, trailingIcon = { Icon(Icons.Default.Close, null, Modifier.size(16.dp)) })
                            a.point?.let { place ->
                                InputChip(selected = true, enabled = idle, onClick = { a.point = null },
                                    label = { Text(place.label.ifBlank { place.displayCoordinates() }.take(32)) },
                                    trailingIcon = { Icon(Icons.Default.Close, null, Modifier.size(16.dp)) })
                            }
                        }
                        TextField(a.query, { a.query = it.take(4000); a.error = 0 }, Modifier.fillMaxWidth(), enabled = idle,
                            placeholder = { Text(stringResource(R.string.ai_prompt)) },
                            minLines = if (expanded) 4 else 1, maxLines = if (expanded) 7 else 3,
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                                unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                                focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                                unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            IconButton({ attach = true }, enabled = idle && draft == null) {
                                Icon(Icons.Default.AttachFile, stringResource(R.string.ai_attach))
                            }
                            TextButton({ providers = true }, Modifier.weight(1f), enabled = idle) {
                                Text(a.current?.let { it.vendor.title + " · " + it.model } ?: stringResource(R.string.ai_add_provider),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Icon(Icons.Default.ExpandMore, null, Modifier.size(18.dp))
                            }
                            IconButton({ expanded = !expanded }) {
                                Icon(if (expanded) Icons.Default.UnfoldLess else Icons.Default.UnfoldMore, stringResource(R.string.ai_expand))
                            }
                            FilledIconButton(onClick = {
                                when {
                                    a.busy -> a.stop()
                                    a.current == null -> providers = true
                                    else -> { expanded = false; a.prepare(rules, history) }
                                }
                            }, enabled = a.busy || idle && a.query.isNotBlank()) {
                                Icon(if (a.busy) Icons.Default.Stop else Icons.Default.ArrowUpward,
                                    stringResource(if (a.busy) R.string.btn_cancel else R.string.ai_send))
                            }
                        }
                    }
                }
                if (!WindowInsets.isImeVisible) bottomBar()
            }
        }
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding), state = list,
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (lines.isEmpty() && !a.busy) item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                        Box(Modifier.padding(15.dp)) { AssistantMark() }
                    }
                    Text(stringResource(R.string.ai_intro), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.ai_intro_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (a.current == null) Button({ providers = true }, enabled = idle) { Text(stringResource(R.string.ai_add_provider)) }
                    if (selected == null && a.point == null) listOf(R.string.ai_example, R.string.ai_example2, R.string.ai_example3).forEach { id ->
                        val label = stringResource(id)
                        SuggestionChip(onClick = { a.query = label }, label = { Text(label, Modifier.padding(vertical = 5.dp)) })
                    }
                }
            }
            items(lines) { message ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (message.user) Arrangement.End else Arrangement.Start) {
                    Surface(Modifier.fillMaxWidth(if (message.user) .88f else 1f),
                        shape = RoundedCornerShape(18.dp),
                        color = if (message.user) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface) {
                        Column(Modifier.padding(if (message.user) 14.dp else 2.dp)) {
                            if (message.model.isNotBlank()) Text(message.model, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary)
                            SelectionContainer { Text(message.text) }
                        }
                    }
                }
            }
            item {
                if (a.busy) {
                    if (a.partial.isBlank()) LinearProgressIndicator(Modifier.fillMaxWidth()) else Text(a.partial)
                }
                if (a.storageError) Text(stringResource(R.string.ai_storage), color = MaterialTheme.colorScheme.error)
                if (a.error != 0) Text(stringResource(a.error), color = MaterialTheme.colorScheme.error)
                if (draft != null) ReviewCard(a, draft, rules.map { it.rule }, idle)
                if (idle && a.query.isBlank()) {
                    val suggestions = when {
                        draft?.editable == true -> listOf(R.string.ai_hint_cooldown, R.string.ai_hint_review)
                        draft != null -> emptyList()
                        selected != null -> listOf(R.string.ai_hint_debug, R.string.ai_hint_review, R.string.ai_hint_copy)
                        a.point != null -> listOf(R.string.ai_hint_arrive, R.string.ai_hint_leave)
                        else -> emptyList()
                    }
                    if (suggestions.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            suggestions.forEach { id ->
                                val hint = stringResource(id)
                                SuggestionChip(onClick = { a.query = hint }, label = { Text(hint) })
                            }
                        }
                    }
                }
                if (idle && lines.lastOrNull()?.model?.isNotBlank() == true) {
                    TextButton({ a.prepare(rules, history, true) }, enabled = a.current != null) {
                        Icon(Icons.Default.Refresh, null)
                        Text(stringResource(R.string.ai_retry))
                    }
                }
            }
        }
    }
}
