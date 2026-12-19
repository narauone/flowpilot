package com.flowpilot.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.flowpilot.app.R
import com.flowpilot.app.engine.LocationFetcher
import com.flowpilot.app.places.MapsInput
import com.flowpilot.app.places.MapsLinks
import com.flowpilot.app.places.Place
import com.flowpilot.app.places.PlaceLookup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay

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
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
    ) {
        Icon(Icons.Default.Search, null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(if (shared?.value == null) R.string.place_find else R.string.place_shared))
    }
    if (!open) return
    var near by remember { mutableStateOf<Place?>(null) }
    var locating by remember { mutableStateOf(false) }
    var noLocation by remember { mutableStateOf(false) }
    val context = LocalContext.current
    LaunchedEffect(locating) {
        if (locating) {
            near = LocationFetcher.getCoordinates(context)?.let { Place(it.first, it.second) }
            noLocation = near == null
            locating = false
        }
    }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.place_find)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shared?.value?.let { link ->
                    TextButton(onClick = { text = link; shared.value = null }) {
                        Text(stringResource(R.string.place_shared))
                    }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { if (it.length <= 8192) text = it },
                    label = { Text(stringResource(R.string.place_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = {
                        if (text.isNotEmpty()) IconButton(onClick = { text = "" }) {
                            Icon(Icons.Default.Clear, stringResource(R.string.btn_clear_search))
                        }
                    },
                )
                Text(stringResource(R.string.place_privacy), style = MaterialTheme.typography.bodySmall)
                if (MapsLinks.sharedLink(text) == null) FilterChip(
                    selected = near != null, enabled = !locating,
                    onClick = { if (near == null) locating = true else near = null },
                    label = { Text(stringResource(if (locating) R.string.geofence_getting_location else R.string.place_near)) },
                )
                if (noLocation) Text(stringResource(R.string.place_location_error))
                key(text.trim(), near) {
                    if (text.isNotBlank()) PlaceResults(text.trim(), near) {
                        onPick(it)
                        open = false
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { open = false }) { Text(stringResource(R.string.btn_cancel)) }
        },
    )
}

private enum class Source { ANDROID, OSM, DETAILS }

@Composable
private fun PlaceResults(text: String, near: Place?, onPick: (Place) -> Unit) {
    val context = LocalContext.current
    val link = remember(text) { MapsLinks.sharedLink(text) }
    var input by remember { mutableStateOf(MapsLinks.parse(text)) }
    var source by remember { mutableStateOf(Source.ANDROID) }
    var results by remember { mutableStateOf(emptyList<Place>()) }
    var keyText by remember { mutableStateOf("") }
    var attempt by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var estimated by remember { mutableStateOf(false) }
    var message by remember { mutableIntStateOf(0) }

    fun lookup(selected: Source) {
        source = selected
        attempt++
    }

    LaunchedEffect(attempt) {
        message = 0
        results = emptyList()
        estimated = false
        busy = true
        try {
            if (link != null && input !is MapsInput.Pin && source != Source.DETAILS) {
                delay(250)
                val resolved = PlaceLookup.resolve(link)
                if (resolved is MapsInput.Pin || resolved is MapsInput.Search) input = resolved
                else if ((input as? MapsInput.Search)?.placeId == null) {
                    message = R.string.place_link_unverified
                    return@LaunchedEffect
                }
            }
            when (val target = input) {
                is MapsInput.Pin -> results = listOf(target.place)
                MapsInput.Invalid -> message = R.string.place_invalid
                is MapsInput.Short -> message = R.string.place_link_unverified
                is MapsInput.Search -> {
                    when (source) {
                        Source.ANDROID -> {
                            if (link != null) {
                                val match = if (target.query.isBlank()) null else MapsLinks.namedMatch(
                                    target.query, PlaceLookup.suggestions(context, target.query, null, fromLink = true))
                                if (match == null) message = R.string.place_link_unverified
                                else {
                                    estimated = true
                                    results = listOf(match)
                                }
                                return@LaunchedEffect
                            }
                            if (target.query.isBlank() || (attempt == 0 && (target.query.length < 3 || target.placeId != null))) return@LaunchedEffect
                            delay(550)
                            results = PlaceLookup.suggestions(context, target.query, near)
                        }
                        Source.OSM -> results = PlaceLookup.osm(target.query, near)
                        Source.DETAILS -> {
                            val apiKey = keyText.trim()
                            keyText = ""
                            val exact = PlaceLookup.details(requireNotNull(target.placeId), apiKey)
                            results = listOf(exact.copy(label = exact.label.ifBlank { target.query.substringBefore(",").take(120) }))
                        }
                    }
                    if (results.isEmpty()) message = R.string.place_empty
                }
            }
        } catch (_: TimeoutCancellationException) {
            message = R.string.place_failed
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            message = R.string.place_failed
        } finally {
            busy = false
        }
    }

    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (message != 0) Text(stringResource(message), color = MaterialTheme.colorScheme.error)
    if (estimated) Text(stringResource(R.string.place_estimated), style = MaterialTheme.typography.bodySmall)
    for (place in results) {
        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
            Column(Modifier.fillMaxWidth().clickable { onPick(place) }.padding(12.dp)) {
                Text(place.label.ifBlank { stringResource(R.string.place_use) }, style = MaterialTheme.typography.titleSmall)
                if (place.address.isNotBlank()) {
                    Text(place.address, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(place.displayCoordinates(), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    when (val target = input) {
        is MapsInput.Search -> {
            if (source == Source.OSM) Text(stringResource(R.string.place_credit), style = MaterialTheme.typography.bodySmall)
            if (source == Source.DETAILS && results.isNotEmpty()) Text(stringResource(R.string.place_google))
            if (target.placeId != null && results.isEmpty() && !busy) {
                Text(stringResource(R.string.place_id_help), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = keyText, onValueChange = { keyText = it.take(160) }, singleLine = true,
                    label = { Text(stringResource(R.string.place_key)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(enabled = !busy && keyText.isNotBlank(), onClick = { lookup(Source.DETAILS) }) {
                    Text(stringResource(R.string.place_lookup_id))
                }
            }
            if (link == null && target.query.isNotBlank()) {
                if (target.placeId != null || source == Source.OSM || message != 0 || target.query.length < 3) {
                    TextButton(enabled = !busy, onClick = { lookup(Source.ANDROID) }) {
                        Text(stringResource(R.string.place_android, target.query))
                    }
                }
                TextButton(enabled = !busy, onClick = { lookup(Source.OSM) }) {
                    Text(stringResource(R.string.place_osm))
                }
            }
        }
        else -> Unit
    }
}
