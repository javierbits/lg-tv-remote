package dev.jvr0x.lgtvremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.jvr0x.lgtvremote.LinkState
import dev.jvr0x.lgtvremote.RemoteViewModel

@Composable
fun RemoteApp(vm: RemoteViewModel) {
    val state by vm.state.collectAsState()
    var tab by remember { mutableStateOf(0) }
    var showLink by remember { mutableStateOf(false) }
    var manualIp by remember { mutableStateOf("") }

    LaunchedEffect(state.link) {
        if (state.link == LinkState.Linked) showLink = false
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 20.dp),
        ) {
            Spacer(Modifier.height(14.dp))
            Header(
                state = state,
                onPower = vm.service::togglePower,
                onLink = { showLink = true },
            )
            Spacer(Modifier.height(16.dp))

            if (showLink) {
                LinkPanel(
                    state = state,
                    manualIp = manualIp,
                    onManualIpChange = { manualIp = it },
                    onDiscover = vm.service::discover,
                    onPair = vm.service::pair,
                    onForget = vm.service::forget,
                    onReconnect = vm.service::reconnect,
                    onClose = { showLink = false },
                )
                Spacer(Modifier.height(16.dp))
            } else {
                ModeTabs(selected = tab, onSelect = { tab = it })
                Spacer(Modifier.height(16.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    when (tab) {
                        0 -> DpadPanel(onButton = vm.service::press)
                        1 -> NumpadPanel(onButton = vm.service::press)
                        else -> TouchPanel(
                            onMove = vm.service::movePointer,
                            onClick = vm.service::click,
                            onScroll = vm.service::scroll,
                        )
                    }
                }
                if (state.link == LinkState.Unlinked || state.link == LinkState.Error) {
                    LinkBanner(
                        state = state,
                        onLink = { showLink = true },
                        onRetry = vm.service::reconnect,
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }

        when (state.link) {
            LinkState.AwaitingPin -> PinDialog(
                message = state.message,
                onSubmit = vm.service::submitPin,
                onCancel = vm.service::cancelPairing,
            )
            LinkState.AwaitingApproval -> PairingDialog(onCancel = vm.service::cancelPairing)
            else -> Unit
        }
    }
}
