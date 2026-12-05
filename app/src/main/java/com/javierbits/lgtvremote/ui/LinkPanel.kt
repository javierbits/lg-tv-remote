package com.javierbits.lgtvremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javierbits.lgtvremote.BuildConfig
import com.javierbits.lgtvremote.LinkState
import com.javierbits.lgtvremote.RemoteState

@Composable
fun LinkPanel(
    state: RemoteState,
    manualIp: String,
    onManualIpChange: (String) -> Unit,
    onDiscover: () -> Unit,
    onPair: (String) -> Unit,
    onForget: () -> Unit,
    onReconnect: () -> Unit,
    onClose: () -> Unit,
) {
    LaunchedEffect(Unit) { onDiscover() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Link a TV",
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onClose) {
                Text("DONE", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp, letterSpacing = 1.sp)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "The phone and the TV must be on the same network. When you pair, the TV shows a PIN — type it into the app.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
        )

        Spacer(Modifier.height(24.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("FOUND ON THIS NETWORK")
            Spacer(Modifier.width(10.dp))
            if (state.scanning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 1.5.dp,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        if (state.discovered.isEmpty()) {
            Text(
                text = if (state.scanning) "Scanning…" else "No TV found yet.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                modifier = Modifier.padding(vertical = 14.dp),
            )
        }
        state.discovered.forEach { ip ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
                    .clickable { onPair(ip) }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(StatusGreen)
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = ip,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.sp,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "PAIR",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 11.sp,
                    letterSpacing = 1.sp,
                )
            }
        }
        TextButton(onClick = onDiscover, enabled = !state.scanning) {
            Text(
                text = "SCAN AGAIN",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
                letterSpacing = 1.sp,
            )
        }

        Spacer(Modifier.height(22.dp))
        SectionTitle("OR ENTER THE ADDRESS")
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = manualIp,
            onValueChange = onManualIpChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("192.168.1.42", fontSize = 15.sp) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            shape = RoundedCornerShape(14.dp),
            textStyle = MaterialTheme.typography.bodyLarge,
        )
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { onPair(manualIp.trim()) },
            enabled = manualIp.trim().isNotEmpty(),
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp),
        ) {
            Text("PAIR WITH THIS ADDRESS", fontSize = 12.sp, letterSpacing = 1.sp)
        }

        if (state.paired && state.ip != null) {
            Spacer(Modifier.height(26.dp))
            SectionTitle("SAVED TV")
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(18.dp))
                    .padding(18.dp),
            ) {
                Text(
                    text = state.tvName ?: "LG webOS TV",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = state.ip + " · " + statusLabel(state),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    TextButton(onClick = onReconnect) {
                        Text("RECONNECT", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp, letterSpacing = 1.sp)
                    }
                    TextButton(onClick = onForget) {
                        Text("FORGET", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, letterSpacing = 1.sp)
                    }
                }
            }
        }

        state.message?.let { message ->
            if (state.link == LinkState.Error) {
                Spacer(Modifier.height(18.dp))
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.error,
                    fontSize = 12.sp,
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(
            text = "Tip: the TV address is shown in the TV's network settings.",
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            fontSize = 11.sp,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "LG Remote v${BuildConfig.VERSION_NAME}",
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            fontSize = 10.sp,
        )
        if (state.log.isNotEmpty()) {
            Spacer(Modifier.height(22.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("DIAGNOSTICS")
                Spacer(Modifier.width(12.dp))
                val clipboard = LocalClipboardManager.current
                TextButton(
                    onClick = { clipboard.setText(AnnotatedString(state.log.joinToString("\n"))) },
                ) {
                    Text(
                        text = "COPY",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 10.sp,
                        letterSpacing = 1.sp,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            SelectionContainer {
                Text(
                    text = state.log.joinToString("\n"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 14.sp,
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 10.sp,
        letterSpacing = 1.5.sp,
        fontWeight = FontWeight.Medium,
    )
}
