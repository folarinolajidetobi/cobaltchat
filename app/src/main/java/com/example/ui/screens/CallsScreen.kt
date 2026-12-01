package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMade
import androidx.compose.material.icons.automirrored.filled.CallMissed
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.model.CallStatus
import com.example.model.PresenceStatus
import com.example.model.UiState
import com.example.model.UserPublicProfile
import com.example.model.VoiceCallSession
import com.example.ui.theme.LocalCobaltColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CallsScreen(
    callHistoryState: UiState<List<VoiceCallSession>>,
    discoverableUsers: List<UserPublicProfile>,
    currentUserId: String,
    onStartAudioCall: (UserPublicProfile) -> Unit
) {
    val context = LocalContext.current
    val cobalt = LocalCobaltColors.current
    var pendingCallTarget by remember { mutableStateOf<UserPublicProfile?>(null) }

    val audioPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            pendingCallTarget?.let(onStartAudioCall)
        }
        pendingCallTarget = null
    }

    fun initiateCall(peer: UserPublicProfile) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            onStartAudioCall(peer)
        } else {
            pendingCallTarget = peer
            audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val contacts = discoverableUsers.filter { it.userId != currentUserId }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Encrypted Calls", style = MaterialTheme.typography.headlineSmall)
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(color = cobalt.verifiedContainer, shape = RoundedCornerShape(50)) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Filled.Lock, contentDescription = null, tint = cobalt.verifiedBadge, modifier = Modifier.size(12.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("SRTP", style = MaterialTheme.typography.labelSmall, color = cobalt.verifiedBadge)
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            if (contacts.isNotEmpty()) {
                Text(
                    text = "Quick Audio Call",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    items(contacts, key = { it.userId }) { contact ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clickable { initiateCall(contact) }
                                .padding(4.dp)
                                .testTag("quick_call_${contact.userId}")
                        ) {
                            CobaltAvatar(
                                name = contact.displayName,
                                photoUrl = contact.photoUrl,
                                presence = PresenceStatus.fromRaw(contact.presence),
                                size = 56.dp
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = contact.displayName.substringBefore(" "),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            }

            when (callHistoryState) {
                is UiState.Loading -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                is UiState.Error -> {
                    EmptyIllustrationView(title = "Unable to load calls", subtitle = callHistoryState.message)
                }
                is UiState.Success -> {
                    if (callHistoryState.data.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            EmptyIllustrationView(
                                title = "No voice calls yet",
                                subtitle = "Place an end-to-end encrypted audio call from any direct chat or Quick Audio Call above."
                            )
                        }
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(callHistoryState.data, key = { it.id }) { session ->
                                val isOutgoing = session.callerId == currentUserId
                                val peerId = if (isOutgoing) session.calleeId else session.callerId
                                val peerName = if (isOutgoing) session.calleeName else session.callerName
                                val status = CallStatus.fromRaw(session.status)
                                val icon = when {
                                    status == CallStatus.MISSED || status == CallStatus.DECLINED -> Icons.AutoMirrored.Filled.CallMissed
                                    isOutgoing -> Icons.AutoMirrored.Filled.CallMade
                                    else -> Icons.AutoMirrored.Filled.CallReceived
                                }
                                val tint = if (status == CallStatus.MISSED || status == CallStatus.DECLINED) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    cobalt.verifiedBadge
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    CobaltAvatar(name = peerName, size = 48.dp)
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(peerName, style = MaterialTheme.typography.titleMedium)
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "${status.raw.replaceFirstChar { it.uppercase() }} • ${formatDurationMmSs(session.durationSec)} • ${formatTimestampShort(session.createdAt)}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    val peerProfile = contacts.firstOrNull { it.userId == peerId }
                                    if (peerProfile != null) {
                                        IconButton(
                                            onClick = { initiateCall(peerProfile) },
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Icon(Icons.Filled.Call, contentDescription = "Call $peerName", tint = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                }
                                HorizontalDivider(modifier = Modifier.padding(start = 76.dp, end = 16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
