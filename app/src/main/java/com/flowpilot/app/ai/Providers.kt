package com.flowpilot.app.ai

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flowpilot.app.R
import kotlinx.coroutines.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Providers(a: Assistant, close: () -> Unit) {
    var vendor by remember { mutableStateOf<Vendor?>(null) }
    val selected = vendor
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        if (selected != null) {
            key(selected) {
                ProviderEditor(a, selected, { vendor = null }, close)
            }
        } else {
            LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    Text(stringResource(R.string.ai_providers), style = MaterialTheme.typography.headlineSmall)
                    Text(stringResource(R.string.ai_provider_info), Modifier.padding(vertical = 8.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(a.data.profiles, key = { it.vendor.name }) { p ->
                    Card(onClick = { a.current = p; close() },
                        colors = CardDefaults.cardColors(containerColor = if (p.vendor == a.current?.vendor)
                            MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)) {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(p.vendor.title, style = MaterialTheme.typography.titleSmall)
                                Text(if (a.current?.vendor == p.vendor) a.current?.model.orEmpty() else p.model,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                if (a.data.profiles.firstOrNull() == p) Text(stringResource(R.string.ai_default), style = MaterialTheme.typography.labelSmall)
                            }
                            IconButton({ vendor = p.vendor }) { Icon(Icons.Default.Tune, stringResource(R.string.ai_models)) }
                            IconButton({ a.remove(p) }) { Icon(Icons.Default.DeleteOutline, stringResource(R.string.btn_delete)) }
                        }
                    }
                }
                if (a.data.profiles.size > 1) item {
                    Text(stringResource(R.string.ai_fallback), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.ai_fallback_info), style = MaterialTheme.typography.bodySmall)
                    a.data.profiles.forEach { p ->
                        Row(Modifier.fillMaxWidth().clickable { a.fallback(if (p.vendor == a.data.backup) null else p.vendor) },
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(p.vendor == a.data.backup, { a.fallback(if (it) p.vendor else null) })
                            Text(p.vendor.title)
                        }
                    }
                }
                item { Text(stringResource(R.string.ai_add_provider), Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.titleMedium) }
                items(Vendor.entries.filter { v -> a.data.profiles.none { it.vendor == v } }) { v ->
                    ListItem(headlineContent = { Text(v.title) },
                        leadingContent = { Icon(if (v == Vendor.OLLAMA) Icons.Default.Devices else Icons.Default.Add, null) },
                        modifier = Modifier.clickable { vendor = v })
                }
                item { Spacer(Modifier.height(22.dp)) }
            }
        }
    }
}

@Composable
private fun ProviderEditor(a: Assistant, v: Vendor, back: () -> Unit, close: () -> Unit) {
    val stored = a.data.profiles.find { it.vendor == v }
    val scope = rememberCoroutineScope()
    var endpoint by remember { mutableStateOf(stored?.endpoint ?: v.base) }
    var secret by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    var verified by remember { mutableStateOf<Profile?>(null) }
    var models by remember { mutableStateOf(emptyList<String>()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableIntStateOf(0) }
    val client = remember { AiTransport() }
    fun refresh() {
        if (loading) return
        val value = secret.ifEmpty { stored?.takeIf { it.endpoint == endpoint }?.key.orEmpty() }
        val p = Profile(v, endpoint, value, "")
        if (runCatching { p.check() }.isFailure) { error = R.string.ai_endpoint_error; return }
        loading = true
        error = 0
        verified = null
        scope.launch {
            try {
                models = withTimeout(30000) { client.models(p) }
                verified = p
            } catch (e: TimeoutCancellationException) { error = R.string.ai_network }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = ChatPolicy.failure(e) }
            finally { loading = false }
        }
    }
    val choices = remember(models, search) { models.filter { it.contains(search, true) } }
    LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 20.dp).imePadding(),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(back) { Icon(Icons.Default.ChevronLeft, stringResource(R.string.content_desc_back)) }
                Text(v.title, style = MaterialTheme.typography.headlineSmall)
            }
        }
        if (v == Vendor.OLLAMA || v == Vendor.CUSTOM) item {
            OutlinedTextField(endpoint, { endpoint = it.trim(); verified = null }, Modifier.fillMaxWidth(),
                enabled = !loading, label = { Text(stringResource(R.string.ai_base)) },
                placeholder = { Text("https://example.org/v1") }, singleLine = true)
            Text(stringResource(R.string.ai_local_info), style = MaterialTheme.typography.bodySmall)
        }
        if (v != Vendor.OLLAMA || endpoint.startsWith("https://")) item {
            OutlinedTextField(secret, { secret = it.trim().take(2048); verified = null }, Modifier.fillMaxWidth(),
                enabled = !loading, label = { Text(stringResource(if (stored == null) R.string.ai_key else R.string.ai_replace)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation(), singleLine = true)
        }
        item {
            Button(onClick = { refresh() }, enabled = !loading, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.ai_validate))
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error != 0) Text(stringResource(error), color = MaterialTheme.colorScheme.error)
        }
        verified?.let { p ->
            item {
                OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.ai_find_model)) },
                    leadingIcon = { Icon(Icons.Default.Search, null) })
                Text(stringResource(R.string.ai_model_help), style = MaterialTheme.typography.bodySmall)
            }
            items(choices, key = { it }) { name ->
                Row(Modifier.fillMaxWidth().clickable {
                    val chosen = p.select(name)
                    if (stored == null || secret.isNotEmpty() || endpoint != stored.endpoint) a.configure(chosen)
                    else a.current = chosen
                    close()
                }, verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f).padding(vertical = 12.dp), style = MaterialTheme.typography.bodyLarge)
                    IconButton({ a.configure(p.select(name)); close() }) {
                        Icon(if (a.data.profiles.firstOrNull()?.let { it.vendor == v && it.model == name } == true)
                            Icons.Default.Star else Icons.Default.StarOutline, stringResource(R.string.ai_default))
                    }
                }
            }
        }
        item { Spacer(Modifier.height(30.dp)) }
    }
}
