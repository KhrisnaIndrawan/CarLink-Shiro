package com.carlink.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.carlink.app.R
import com.carlink.app.ui.flow.flowColors
import com.carlink.app.ui.flow.flowSizes
import com.carlink.app.ui.flow.flowText
import com.carlink.app.ui.premium.GlassButton
import com.carlink.app.ui.premium.IonButton
import com.carlink.core.settings.ZLinkControl
import com.carlink.core.settings.ZLinkControl.Result
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

@Composable
private fun ZLinkControl.App.label() = stringResource(when (target) {
    ZLinkControl.Target.ZLINK -> R.string.carlink_zlink_name
    ZLinkControl.Target.ZLINK5 -> R.string.carlink_zlink5_name
})

@Composable
internal fun ZLinkRows(apps: List<ZLinkControl.App>, manage: (ZLinkControl.App) -> Unit) {
    if (apps.isEmpty()) {
        SettingsRow(stringResource(R.string.carlink_zlink_name), value = stringResource(R.string.carlink_zlink_absent))
    }
    apps.forEachIndexed { index, app ->
        if (index > 0) GroupDivider()
        val status = when {
            app.state == ZLinkControl.State.UNKNOWN -> R.string.carlink_zlink_unknown
            app.state == ZLinkControl.State.INACTIVE -> R.string.carlink_zlink_managed
            app.enabled -> R.string.carlink_zlink_on
            else -> R.string.carlink_zlink_off
        }
        ChoiceRow(app.label(), stringResource(status), { manage(app) },
            description = stringResource(when {
                app.command == null -> R.string.carlink_zlink_app_info
                app.enabled -> R.string.carlink_zlink_conflict
                else -> R.string.carlink_zlink_restore_hint
            }))
    }
}

@Composable
internal fun ZLinkSheet(
    app: ZLinkControl.App,
    active: Boolean,
    change: suspend (ZLinkControl.App) -> Result,
    openAppInfo: () -> Unit,
    refresh: () -> Unit,
    dismiss: () -> Unit,
) {
    // No saved operation. Recreating or reopening this screen must never replay a command.
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Result?>(null) }
    val name = app.label()
    val action = stringResource(if (app.enabled) R.string.carlink_zlink_disable else R.string.carlink_zlink_enable, name)
    val applied = result == Result.APPLIED
    val busy = active || result == Result.BUSY
    val manual = result == Result.NO_ADB || result == Result.NOT_APPROVED || result == Result.FAILED
    val command = app.command?.takeIf { !applied && !working && !busy && result != Result.CHANGED }
    val body = when {
        working -> R.string.carlink_zlink_working
        applied -> if (app.enabled) R.string.carlink_zlink_disabled else R.string.carlink_zlink_enabled
        result == Result.CHANGED -> R.string.carlink_zlink_changed
        busy -> R.string.carlink_zlink_busy
        app.command == null -> R.string.carlink_zlink_manual
        result == Result.NO_ADB -> R.string.carlink_zlink_no_adb
        result == Result.NOT_APPROVED -> R.string.carlink_zlink_denied
        result == Result.FAILED -> R.string.carlink_zlink_failed
        app.enabled -> R.string.carlink_zlink_disable_detail
        else -> R.string.carlink_zlink_enable_detail
    }
    val close = {
        scope.cancel() // Don't wait for the sheet exit animation to cancel pending ADB approval.
        dismiss()
        refresh()
    }
    SettingsSheet(close) {
        val title = when {
            applied -> stringResource(if (app.enabled) R.string.carlink_zlink_off_title else R.string.carlink_zlink_on_title, name)
            working || busy || app.command == null || result == Result.CHANGED -> name
            else -> stringResource(R.string.carlink_zlink_confirm, action)
        }
        SheetTitle(title, stringResource(body, name), nextConnection = false)
        if (command != null) {
            if (manual) {
                SelectionContainer {
                    Text(stringResource(R.string.carlink_zlink_command, command),
                        style = flowText(flowSizes.label), color = flowColors.fg)
                }
            } else {
                Text(stringResource(R.string.carlink_zlink_consent, app.target.packageName),
                    style = flowText(flowSizes.label), color = flowColors.dim)
            }
            Spacer(Modifier.height(20.dp))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (applied) {
                IonButton(stringResource(R.string.carlink_settings_done), close)
            } else {
                if (command != null) {
                    IonButton(action, {
                        if (!working) {
                            working = true
                            scope.launch {
                                result = change(app)
                                working = false
                                refresh()
                            }
                        }
                    })
                }
                if (!busy && !working && result != Result.CHANGED) {
                    GlassButton(stringResource(R.string.carlink_zlink_app_info), { close(); openAppInfo() })
                }
                GlassButton(stringResource(R.string.carlink_home_cancel), close)
            }
        }
    }
}
