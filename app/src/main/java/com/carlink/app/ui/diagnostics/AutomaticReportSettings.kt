package com.carlink.app.ui.diagnostics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.carlink.app.R
import com.carlink.app.diagnostics.AutomaticReports
import com.carlink.app.diagnostics.GitHubDeviceFlow
import com.carlink.app.diagnostics.IssueReporter
import com.carlink.app.diagnostics.ReportCredential
import com.carlink.app.diagnostics.ReportProblem
import com.carlink.app.ui.components.CarSheet
import com.carlink.app.ui.components.QrCode
import com.carlink.app.ui.components.ltr
import com.carlink.app.ui.premium.GlassButton
import com.carlink.app.ui.premium.IonButton
import com.carlink.app.ui.settings.ChoiceRow
import com.carlink.app.ui.settings.GlassGroup
import com.carlink.app.update.ReleaseRepo
import kotlinx.coroutines.launch

private enum class ReportsPage { OVERVIEW, ISSUES, SETUP, PHONE, TOKEN, CREATE }

@Composable
internal fun AutomaticReportSettings() {
    val context = LocalContext.current
    val reports = remember(context) { AutomaticReports.get(context) } ?: return
    val status by reports.status.collectAsStateWithLifecycle()
    var page by remember { mutableStateOf<ReportsPage?>(null) }
    val title = stringResource(R.string.carlink_reports_title)
    val state = when {
        status.problem != null -> stringResource(R.string.carlink_reports_attention)
        status.queued > 0 -> stringResource(R.string.carlink_reports_queued, status.queued)
        status.enabled -> stringResource(R.string.carlink_reports_on)
        else -> stringResource(R.string.carlink_reports_off)
    }
    GlassGroup {
        ChoiceRow(title, state, { page = ReportsPage.OVERVIEW },
            description = stringResource(R.string.carlink_reports_summary), icon = R.drawable.carlink_ic_bug_report)
    }
    val current = page ?: return
    val header = when (current) {
        ReportsPage.OVERVIEW -> title
        ReportsPage.ISSUES -> stringResource(R.string.carlink_reports_view)
        ReportsPage.SETUP -> stringResource(R.string.carlink_reports_setup)
        ReportsPage.PHONE -> stringResource(R.string.carlink_reports_phone)
        ReportsPage.TOKEN -> stringResource(R.string.carlink_reports_enter)
        ReportsPage.CREATE -> stringResource(R.string.carlink_reports_create)
    }
    // A fresh sheet resets scroll position and discards the token and validation job on Back.
    key(current) {
        CarSheet(header, onDismiss = { page = null }, secure = current == ReportsPage.TOKEN || current == ReportsPage.PHONE,
            showBackArrow = current != ReportsPage.OVERVIEW,
            onBack = {
                page = when (current) {
                    ReportsPage.OVERVIEW -> null
                    ReportsPage.TOKEN, ReportsPage.PHONE -> ReportsPage.SETUP
                    ReportsPage.CREATE -> ReportsPage.TOKEN
                    else -> ReportsPage.OVERVIEW
                }
            }) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                when (current) {
                    ReportsPage.OVERVIEW -> {
                        Text(stringResource(if (status.enabled) R.string.carlink_reports_on else R.string.carlink_reports_off),
                            style = MaterialTheme.typography.titleLarge)
                        status.problem?.let { ReportError(it) }
                        if (status.queued > 0) Text(stringResource(R.string.carlink_reports_queued, status.queued))
                        Text(stringResource(R.string.carlink_reports_public))
                        Text(stringResource(R.string.carlink_reports_details))
                        if (status.enabled) {
                            if (status.problem == ReportProblem.SCHEDULER) {
                                IonButton(stringResource(R.string.carlink_reports_retry), { reports.schedule() })
                            }
                            GlassButton(stringResource(R.string.carlink_reports_disable), reports::disable, Modifier.fillMaxWidth())
                            Text(stringResource(R.string.carlink_reports_clear), style = MaterialTheme.typography.bodySmall)
                        } else {
                            IonButton(stringResource(R.string.carlink_reports_setup), { page = ReportsPage.SETUP }, Modifier.fillMaxWidth())
                        }
                        GlassButton(stringResource(R.string.carlink_reports_view), { page = ReportsPage.ISSUES }, Modifier.fillMaxWidth())
                    }
                    ReportsPage.ISSUES -> {
                        val list = ReleaseRepo.SHIRO.issuesUrl
                        val last = status.lastIssue
                        val url = if (last != null) "$list/$last" else list
                        Text(if (last != null) stringResource(R.string.carlink_reports_last, last)
                            else stringResource(R.string.carlink_reports_scan))
                        GitHubLink(url, header)
                    }
                    ReportsPage.SETUP -> {
                        Text(stringResource(R.string.carlink_reports_phone_help))
                        IonButton(stringResource(R.string.carlink_reports_phone), { page = ReportsPage.PHONE }, Modifier.fillMaxWidth())
                        GlassButton(stringResource(R.string.carlink_reports_enter), { page = ReportsPage.TOKEN }, Modifier.fillMaxWidth())
                    }
                    ReportsPage.PHONE -> PhoneSignIn(reports) { page = ReportsPage.OVERVIEW }
                    ReportsPage.TOKEN -> ReportTokenEntry(reports,
                        onCreate = { page = ReportsPage.CREATE }, onEnabled = { page = ReportsPage.OVERVIEW })
                    ReportsPage.CREATE -> {
                        Text(stringResource(R.string.carlink_reports_instructions))
                        val owner = ReleaseRepo.SHIRO.ownerRepo.substringBefore('/')
                        GitHubLink("https://github.com/settings/personal-access-tokens/new?name=CarLink+Shiro+reports&target_name=$owner&issues=write",
                            stringResource(R.string.carlink_reports_create))
                    }
                }
            }
        }
    }
}

@Composable
private fun GitHubLink(url: String, label: String) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        QrCode(url, 240.dp, label)
        if (remember(context, url) { IssueReporter.browserAvailable(context, url) }) {
            GlassButton(label, { IssueReporter.open(context, url) }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun PhoneSignIn(reports: AutomaticReports, onEnabled: () -> Unit) {
    var attempt by remember { mutableStateOf(0) }
    var code by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<GitHubDeviceFlow.Result?>(null) }
    // The keyed sheet cancels polling and discards both the code and approval when closed.
    LaunchedEffect(attempt) {
        result = GitHubDeviceFlow().signIn { code = it }
        code = null
    }
    when (val outcome = result) {
        null -> {
            val current = code
            if (current == null) {
                Text(stringResource(R.string.carlink_reports_request_code))
            } else {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.carlink_reports_scan_code))
                    Text(ltr(GitHubDeviceFlow.VERIFY.removePrefix("https://")), style = MaterialTheme.typography.titleMedium)
                    QrCode(GitHubDeviceFlow.VERIFY, 200.dp, stringResource(R.string.carlink_reports_phone))
                    Text(ltr(current), style = MaterialTheme.typography.headlineLarge, fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp, color = MaterialTheme.colorScheme.onSurface)
                }
                Text(stringResource(R.string.carlink_reports_enter_code))
            }
        }
        is GitHubDeviceFlow.Approved -> {
            Text(stringResource(R.string.carlink_reports_authorized), style = MaterialTheme.typography.titleLarge)
            EnableReports(reports, outcome.credential, onEnabled)
        }
        is GitHubDeviceFlow.Error -> {
            Text(stringResource(when (outcome) {
                GitHubDeviceFlow.Error.EXPIRED -> R.string.carlink_reports_expired
                GitHubDeviceFlow.Error.DENIED -> R.string.carlink_reports_denied
                GitHubDeviceFlow.Error.NETWORK -> R.string.carlink_reports_offline
                GitHubDeviceFlow.Error.UNAVAILABLE -> R.string.carlink_reports_unavailable
            }), color = MaterialTheme.colorScheme.error)
            IonButton(stringResource(R.string.carlink_reports_new_code), {
                result = null
                attempt++
            }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
internal fun EnableReports(
    reports: AutomaticReports,
    credential: ReportCredential,
    onEnabled: () -> Unit,
    onChange: (() -> Unit)? = null,
) {
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<ReportProblem?>(null) }
    val scope = rememberCoroutineScope()
    Text(stringResource(R.string.carlink_reports_consent))
    error?.let { ReportError(it, setup = true) }
    if (busy) {
        Text(stringResource(R.string.carlink_reports_checking))
    } else {
        IonButton(stringResource(R.string.carlink_reports_enable), {
            if (!busy) {
                busy = true
                error = null
                scope.launch {
                    error = reports.enable(credential)
                    busy = false
                    if (error == null) onEnabled()
                }
            }
        }, Modifier.fillMaxWidth())
        if (onChange != null) {
            GlassButton(stringResource(R.string.carlink_reports_change), onChange, Modifier.fillMaxWidth())
        }
    }
    Text(stringResource(R.string.carlink_reports_storage), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun ReportError(problem: ReportProblem, setup: Boolean = false) {
    Text(stringResource(when (problem) {
        ReportProblem.ACCESS -> R.string.carlink_reports_access_error
        ReportProblem.STORAGE -> R.string.carlink_reports_storage_error
        ReportProblem.REJECTED -> R.string.carlink_reports_rejected
        ReportProblem.RETRY -> if (setup) R.string.carlink_reports_offline else R.string.carlink_reports_network
        ReportProblem.SCHEDULER -> R.string.carlink_reports_schedule_error
    }), color = MaterialTheme.colorScheme.error)
}
