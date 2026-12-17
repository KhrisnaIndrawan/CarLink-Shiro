package com.carlink.app.ui.diagnostics

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.maxLengthReject
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.carlink.app.R
import com.carlink.app.diagnostics.AutomaticReports
import com.carlink.app.diagnostics.ReportCredential
import com.carlink.app.diagnostics.ReportTokenImport
import com.carlink.app.ui.premium.GlassButton
import com.carlink.app.ui.premium.IonButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private object LocalFile : ActivityResultContracts.GetContent() {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

@Composable
internal fun ReportTokenEntry(reports: AutomaticReports, onCreate: () -> Unit, onEnabled: () -> Unit) {
    // Credentials must never enter saved state. Imported values also stay out of the keyboard.
    val token = remember { TextFieldState() }
    var credential by remember { mutableStateOf<ReportCredential?>(null) }
    var reading by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Int?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun load(value: ReportCredential?) {
        token.clearText()
        credential = value
        problem = if (value == null) R.string.carlink_reports_import_error else null
    }
    val picker = rememberLauncherForActivityResult(LocalFile) { uri ->
        if (uri != null) {
            reading = true
            scope.launch {
                load(withContext(Dispatchers.IO) { ReportTokenImport.document(context.contentResolver, uri) })
                reading = false
            }
        }
    }
    val ready = credential
    if (ready != null) {
        Text(stringResource(R.string.carlink_reports_token_ready))
        EnableReports(reports, ready, onEnabled) { credential = null }
    } else if (reading) {
        Text(stringResource(R.string.carlink_reports_reading))
    } else {
        Text(stringResource(R.string.carlink_reports_import))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassButton(stringResource(R.string.carlink_reports_file), {
                token.clearText()
                problem = null
                try {
                    picker.launch("*/*")
                } catch (_: ActivityNotFoundException) {
                    problem = R.string.carlink_reports_no_picker
                } catch (_: SecurityException) {
                    problem = R.string.carlink_reports_no_picker
                }
            }, Modifier.weight(1f))
            GlassButton(stringResource(R.string.carlink_reports_paste), {
                load(ReportTokenImport.clipboard(context))
            }, Modifier.weight(1f))
        }
        problem?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
        OutlinedSecureTextField(state = token, modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.carlink_reports_token)) },
            inputTransformation = InputTransformation.maxLengthReject(256), textObfuscationMode = TextObfuscationMode.Hidden)
        IonButton(stringResource(R.string.carlink_reports_continue), {
            load(ReportCredential.personal(token.text.toString().trim()))
        }, Modifier.fillMaxWidth())
        GlassButton(stringResource(R.string.carlink_reports_create), onCreate, Modifier.fillMaxWidth())
    }
}
