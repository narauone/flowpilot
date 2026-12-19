package com.flowpilot.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.flowpilot.app.R
import com.flowpilot.app.engine.LocationFetcher
import com.flowpilot.app.places.*
import java.util.UUID
import kotlinx.coroutines.*

internal val LocalSharedMap = compositionLocalOf<MutableState<String?>?> { null }

@Composable
internal fun PlacePicker(enabled: Boolean, onPick: (Place) -> Unit) {
    val shared = LocalSharedMap.current
    var open by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    OutlinedButton(
        onClick = {
            text = shared?.value.orEmpty()
            shared?.value = null
            open = true
        },
        enabled = enabled, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)
    ) {
        Icon(Icons.Default.Search, null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(if (shared?.value == null) R.string.place_find else R.string.place_shared))
    }
    if (!open) return
    Dialog(onDismissRequest = { open = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val context = LocalContext.current
        var configuring by remember { mutableStateOf(false) }
        var revision by remember { mutableIntStateOf(0) }
        var near by remember { mutableStateOf<Place?>(null) }
        var locating by remember { mutableStateOf(false) }
        var noLocation by remember { mutableStateOf(false) }
        var client by remember(revision) { mutableStateOf<PlacesClient?>(null) }
        var loaded by remember(revision) { mutableStateOf(false) }
        var unreadable by remember(revision) { mutableStateOf(false) }
        LaunchedEffect(revision) {
            val key = withContext(Dispatchers.IO) { runCatching { PlacesAccess.read(context) }.getOrNull() }
            client = key?.let { PlacesClient(context, it) }
            unreadable = key == null && PlacesAccess.configured(context)
            loaded = true
        }
        if (configuring) PlacesSettings(
            onDismiss = { configuring = false },
            onChanged = { configuring = false; revision++ },
        )
        LaunchedEffect(locating) {
            if (locating) {
                near = LocationFetcher.getCoordinates(context)?.let { Place(it.first, it.second) }
                noLocation = near == null
                locating = false
            }
        }
        val trimmed = text.trim()
        val link = remember(trimmed) { MapsLinks.sharedLink(trimmed) }
        val input = remember(trimmed) { MapsLinks.parse(trimmed) }
        val typed = link == null && (input is MapsInput.Search && input.placeId == null || trimmed.isEmpty())
        val token = remember(client, trimmed.isBlank(), typed) { UUID.randomUUID() }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 18.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { open = false }) { Icon(Icons.Default.Close, stringResource(R.string.btn_cancel)) }
                    Text(stringResource(R.string.place_find), Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    IconButton(onClick = { configuring = true }) {
                        Icon(Icons.Default.Settings, stringResource(R.string.places_title))
                    }
                }
                OutlinedTextField(
                    value = text, onValueChange = { text = it.take(8192) },
                    label = { Text(stringResource(R.string.place_hint)) },
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    trailingIcon = {
                        if (text.isNotEmpty()) IconButton(onClick = { text = "" }) {
                            Icon(Icons.Default.Clear, stringResource(R.string.btn_clear_search))
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)
                )
                Spacer(Modifier.height(10.dp))
                if (unreadable) Text(stringResource(R.string.places_unreadable))
                shared?.value?.let { url ->
                    TextButton(onClick = { text = url; shared.value = null }) { Text(stringResource(R.string.place_shared)) }
                }
                if (typed) {
                    FilterChip(selected = near != null, enabled = !locating,
                        onClick = { if (near == null) locating = true else near = null },
                        label = { Text(stringResource(if (locating) R.string.geofence_getting_location else R.string.place_near)) },
                        leadingIcon = { Icon(Icons.Default.NearMe, null, Modifier.size(18.dp)) })
                    if (noLocation) Text(stringResource(R.string.place_location_error))
                }
                if (trimmed.isEmpty()) {
                    Text(stringResource(if (client != null) R.string.places_live_hint else R.string.place_privacy),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (loaded && client == null) TextButton(onClick = { configuring = true }) {
                        Text(stringResource(R.string.places_setup_hint))
                    }
                } else if (loaded) {
                    key(trimmed, near, client) {
                        PlaceResults(input, link, client, near, token, { configuring = true }, { text = "" }) {
                            onPick(it)
                            open = false
                        }
                    }
                }
            }
        }
    }
}

private enum class Source { AUTO, ANDROID, OSM }

@Composable
private fun PlaceResults(input: MapsInput, link: String?, client: PlacesClient?, near: Place?, token: UUID,
                         configure: () -> Unit, clear: () -> Unit, onPick: (Place) -> Unit) {
    val context = LocalContext.current
    var source by remember { mutableStateOf(Source.AUTO) }
    var choices by remember { mutableStateOf(emptyList<Prediction>()) }
    var selected by remember { mutableStateOf<Prediction?>(null) }
    var results by remember { mutableStateOf(emptyList<Place>()) }
    var google by remember { mutableStateOf(false) }
    var estimated by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    val pick by rememberUpdatedState(onPick)
    val search = input as? MapsInput.Search
    val typed = link == null && search != null && search.placeId == null

    fun failure(e: Exception) = when ((e as? PlacesFailure)?.status) {
        400, 401, 403 -> R.string.places_access_error
        429 -> R.string.places_quota
        else -> R.string.place_failed
    }

    LaunchedEffect(source, retry, selected) {
        val target = selected
        busy = true
        notice = 0
        results = emptyList()
        choices = emptyList()
        estimated = false
        google = false
        try {
            when {
                input is MapsInput.Pin -> results = listOf(input.place)
                link != null -> {
                    delay(240)
                    val resolved = withTimeout(24000) { PlaceLookup.resolve(context, link, client) }
                    if (resolved == null) notice = R.string.place_link_unverified
                    else {
                        results = listOf(resolved.place)
                        estimated = resolved.estimated
                        google = resolved.google
                    }
                }
                search == null -> notice = R.string.place_invalid
                search.placeId != null -> {
                    if (client == null) notice = R.string.place_id_help
                    else {
                        results = listOf(client.details(search.placeId))
                        google = true
                    }
                }
                target != null && client != null -> {
                    val exact = client.details(target.id, token)
                    ensureActive()
                    pick(exact.copy(label = exact.label.ifBlank { target.name }))
                }
                source == Source.OSM -> results = PlaceLookup.osm(search.query, near)
                else -> {
                    if (search.query.length < 2 && source == Source.AUTO) return@LaunchedEffect
                    delay(350)
                    if (client != null && source == Source.AUTO) {
                        try {
                            choices = client.suggest(search.query, near, token)
                            google = choices.isNotEmpty()
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { notice = failure(e) }
                    }
                    if (choices.isEmpty()) results = PlaceLookup.suggestions(context, search.query, near)
                }
            }
            if (results.isEmpty() && choices.isEmpty() && notice == 0 && target == null) notice = R.string.place_empty
        } catch (_: TimeoutCancellationException) {
            notice = R.string.place_failed
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (notice == 0) notice = failure(e)
        } finally {
            busy = false
        }
    }
    if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (notice != 0) {
            Text(stringResource(notice), style = MaterialTheme.typography.bodyMedium)
            Row {
                if (notice != R.string.place_id_help) TextButton(onClick = { retry++ }) {
                    Text(stringResource(R.string.places_retry))
                }
                if (link != null) TextButton(onClick = clear) { Text(stringResource(R.string.places_by_name)) }
                else if (notice == R.string.places_access_error || notice == R.string.place_id_help)
                    TextButton(onClick = configure) { Text(stringResource(R.string.places_title)) }
            }
        }
        if (estimated) Text(stringResource(R.string.place_estimated), style = MaterialTheme.typography.bodySmall)
        if (google) Text(stringResource(R.string.place_google), style = MaterialTheme.typography.labelLarge)
        else if (source == Source.OSM) Text(stringResource(R.string.place_credit), style = MaterialTheme.typography.bodySmall)
        else if (typed && results.isNotEmpty()) Text(stringResource(R.string.places_android_source), style = MaterialTheme.typography.labelLarge)
        choices.forEach { item ->
            ResultRow(item.name, item.address, null) { selected = item }
        }
        results.forEach { point ->
            ResultRow(point.label.ifBlank { stringResource(R.string.place_use) }, point.address,
                point.displayCoordinates()) { onPick(point) }
        }
        if (typed && !busy && choices.isEmpty() && selected == null && (client == null || results.isEmpty())) {
            if (source != Source.OSM) TextButton(onClick = { source = Source.OSM }) {
                Text(stringResource(R.string.place_osm))
            } else TextButton(onClick = { source = Source.ANDROID }) {
                Text(stringResource(R.string.places_android_source))
            }
        }
        if (selected != null && !busy && notice != 0) TextButton(onClick = { selected = null }) {
            Text(stringResource(R.string.places_back))
        }
    }
}

@Composable
private fun ResultRow(name: String, address: String, coordinates: String?, select: () -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.fillMaxWidth().clickable(onClick = select).padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Place, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (address.isNotBlank()) Text(address, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (coordinates != null) Text(coordinates, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
