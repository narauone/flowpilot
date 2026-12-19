package com.flowpilot.app.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.flowpilot.app.R
import com.flowpilot.app.places.PlacesAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun PlacesSettings(onDismiss: () -> Unit, onChanged: () -> Unit) {
    val context = LocalContext.current
    val browser = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val configured = remember { PlacesAccess.configured(context) }
    var key by remember { mutableStateOf("") }
    var error by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var cert by remember { mutableStateOf("") }
    LaunchedEffect(context) {
        cert = withContext(Dispatchers.IO) {
            runCatching { PlacesAccess.fingerprint(context).chunked(2).joinToString(":") }.getOrDefault("")
        }
    }
    fun save(value: String?) {
        if (saving) return
        if (value != null && !PlacesAccess.valid(value)) {
            error = R.string.places_invalid_key
            return
        }
        saving = true
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { PlacesAccess.save(context, value) }.getOrDefault(false)
            }
            saving = false
            if (ok) {
                key = ""
                onChanged()
            } else error = R.string.places_store_error
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(R.string.places_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.places_setup))
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it.trim().take(200); error = 0 },
                    label = { Text(stringResource(if (configured) R.string.places_replace else R.string.place_key)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(), isError = error != 0,
                    singleLine = true, enabled = !saving, modifier = Modifier.fillMaxWidth(),
                )
                if (error != 0) Text(stringResource(error), color = MaterialTheme.colorScheme.error)
                Text(stringResource(R.string.places_privacy_key), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = {
                    runCatching { browser.openUri("https://console.cloud.google.com/google/maps-apis/credentials") }
                        .onFailure { error = R.string.places_browser_error }
                }) { Text(stringResource(R.string.places_console)) }
                if (cert.isNotEmpty()) {
                    Text(stringResource(R.string.places_restrictions), style = MaterialTheme.typography.labelMedium)
                    SelectionContainer {
                        Text(context.packageName + "\n" + cert, style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (configured) TextButton(enabled = !saving, onClick = { save(null) }) {
                    Text(stringResource(R.string.places_remove), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(enabled = !saving && key.isNotBlank(), onClick = { save(key) }) {
            Text(stringResource(R.string.places_save))
        } },
        dismissButton = { TextButton(enabled = !saving, onClick = onDismiss) { Text(stringResource(R.string.btn_cancel)) } },
    )
}
