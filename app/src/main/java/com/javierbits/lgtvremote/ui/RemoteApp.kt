package com.javierbits.lgtvremote.ui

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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.javierbits.lgtvremote.LinkState
import com.javierbits.lgtvremote.RemoteState
import com.javierbits.lgtvremote.RemoteViewModel

/** Remote commands the UI can trigger; implemented by the TV client and by tests. */
interface RemoteActions {
    fun togglePower()
    fun discover()
    fun pair(address: String)
    fun forget()
    fun reconnect()
    fun press(name: String)
    fun movePointer(dx: Int, dy: Int)
    fun click()
    fun scroll(steps: Int)
    fun insertText(text: String)
    fun deleteCharacters(count: Int)
    fun sendEnterKey()
    fun submitPin(pin: String)
    fun cancelPairing()
}

@Composable
fun RemoteApp(vm: RemoteViewModel) {
    val state by vm.state.collectAsState()
    RemoteScreen(state = state, actions = vm.service)
}

@Composable
fun RemoteScreen(state: RemoteState, actions: RemoteActions) {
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
                onPower = actions::togglePower,
                onLink = { showLink = true },
            )
            Spacer(Modifier.height(16.dp))

            if (showLink) {
                LinkPanel(
                    state = state,
                    manualIp = manualIp,
                    onManualIpChange = { manualIp = it },
                    onDiscover = actions::discover,
                    onPair = actions::pair,
                    onForget = actions::forget,
                    onReconnect = actions::reconnect,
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
                        0 -> DpadPanel(onButton = actions::press)
                        1 -> InputPanel(
                            onButton = actions::press,
                            onInsertText = actions::insertText,
                            onDelete = actions::deleteCharacters,
                            onEnter = actions::sendEnterKey,
                        )
                        else -> TouchPanel(
                            onMove = actions::movePointer,
                            onClick = actions::click,
                            onScroll = actions::scroll,
                        )
                    }
                }
                if (state.link == LinkState.Unlinked || state.link == LinkState.Error) {
                    LinkBanner(
                        state = state,
                        onLink = { showLink = true },
                        onRetry = actions::reconnect,
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }

        when (state.link) {
            LinkState.AwaitingPin -> PinDialog(
                // The prompt text is already part of the dialog; only show real errors.
                message = state.message?.takeIf { it != "Enter the PIN shown on the TV" },
                onSubmit = actions::submitPin,
                onCancel = actions::cancelPairing,
            )
            LinkState.AwaitingApproval -> PairingDialog(onCancel = actions::cancelPairing)
            else -> Unit
        }
    }
}
