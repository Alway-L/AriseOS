package com.droiddeck.launcher.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droiddeck.launcher.R
import com.droiddeck.launcher.session.LaunchAdvice

@Composable
internal fun LaunchAdviceDialog(
    items: List<LaunchAdvice.Item>, onFix: (LaunchAdvice.Item) -> Unit, onStart: (ignore: Boolean) -> Unit, onDismiss: () -> Unit,
) {
    var start by remember { mutableStateOf(false) }
    var never by remember { mutableStateOf(false) }
    val shown = rememberShown { if (start) onStart(never) else onDismiss() }
    val close = { shown.targetState = false }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val colors = MaterialTheme.colorScheme
    AppDialog(shown, close, "launchAdvice", wide = false, maxWidth = 560.dp) {
        DialogTitleRow(stringResource(R.string.advice_title), close) {
            Icon(Icons.Filled.Warning, null, tint = AttentionAmber, modifier = Modifier.size(20.dp))
        }
        Text(
            stringResource(if (items.isEmpty()) R.string.advice_clear else R.string.advice_body),
            fontSize = 13.sp, lineHeight = 18.sp, color = colors.onSurfaceVariant,
        )
        items.forEach { item ->
            Row(
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(item.title), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = colors.onBackground)
                    Text(
                        stringResource(if (item.effect == LaunchAdvice.Effect.SLOW) R.string.advice_slow else R.string.advice_incompatible),
                        fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = AttentionAmber,
                    )
                    Text(stringResource(item.detail, *item.detailArgs.toTypedArray()), fontSize = 12.5.sp, lineHeight = 17.sp, color = colors.onSurfaceVariant)
                }
                if (item.fix != null) SecondaryButton(stringResource(item.action), compact = true) { onFix(item) }
            }
        }
        if (items.isNotEmpty()) Row(
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth(),
        ) {
            val label = stringResource(R.string.advice_never)
            Text(label, fontSize = 13.sp, color = colors.onBackground, modifier = Modifier.weight(1f))
            ToggleSwitch(never, label = label) { never = it }
        }
        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
            PrimaryButton(
                stringResource(if (items.isEmpty()) R.string.advice_start else R.string.advice_start_anyway),
                modifier = Modifier.focusRequester(focus),
            ) { start = true; close() }
        }
    }
}
