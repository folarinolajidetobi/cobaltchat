package com.example.viewmodel

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.crypto.E2eeCryptoManager
import com.example.data.CallRepository
import com.example.data.UserPreferencesStore
import com.example.media.WebRtcCallEngine
import com.example.model.CallStatus
import com.example.model.UiState
import com.example.model.UserPublicProfile
import com.example.model.VoiceCallSession
import com.example.security.ChatNotificationManager
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class CallsViewModel(
    private val appContext: Context,
    private val callRepo: CallRepository,
    private val prefsStore: UserPreferencesStore,
    private val crypto: E2eeCryptoManager,
    private val rtcEngine: WebRtcCallEngine,
    val currentUserId: String
) : ViewModel() {

    private var activeCallJob: Job? = null
    private var iceJob: Job? = null
    private var timerJob: Job? = null
    private var remoteAnswerApplied = false
    private val addedCandidateIds = mutableSetOf<String>()
    private var lastNotifiedCallId: String? = null

    private val _activeCall = MutableStateFlow<VoiceCallSession?>(null)
    val activeCall: StateFlow<VoiceCallSession?> = _activeCall.asStateFlow()

    private val _incomingRingingCall = MutableStateFlow<VoiceCallSession?>(null)
    val incomingRingingCall: StateFlow<VoiceCallSession?> = _incomingRingingCall.asStateFlow()

    private val _elapsedSec = MutableStateFlow(0L)
    val elapsedSec: StateFlow<Long> = _elapsedSec.asStateFlow()

    private val _verificationEmojis = MutableStateFlow<List<String>>(emptyList())
    val verificationEmojis: StateFlow<List<String>> = _verificationEmojis.asStateFlow()

    private val _callError = MutableStateFlow<String?>(null)
    val callError: StateFlow<String?> = _callError.asStateFlow()

    val rtcConnectionState: StateFlow<String> = rtcEngine.connectionState
    val isMuted: StateFlow<Boolean> = rtcEngine.isMuted
    val isSpeakerOn: StateFlow<Boolean> = rtcEngine.isSpeakerOn

    val callHistoryState: StateFlow<UiState<List<VoiceCallSession>>> = callRepo.observeCallHistory(currentUserId)
        .map<List<VoiceCallSession>, UiState<List<VoiceCallSession>>> { calls ->
            val ringing = calls.firstOrNull {
                it.calleeId == currentUserId && CallStatus.fromRaw(it.status) == CallStatus.RINGING
            }
            _incomingRingingCall.value = ringing
            if (ringing != null && ringing.id != lastNotifiedCallId && _activeCall.value?.id != ringing.id) {
                lastNotifiedCallId = ringing.id
                viewModelScope.launch {
                    val prefs = prefsStore.preferences.first()
                    if (prefs.notificationsEnabled) {
                        ChatNotificationManager.notifyIncomingCall(appContext, ringing.callerName, ringing.id)
                    }
                }
            }
            UiState.Success(calls)
        }
        .catch { error ->
            val fsErr = generateSequence(error) { it.cause }.filterIsInstance<FirebaseFirestoreException>().firstOrNull()
            if (fsErr == null && error is CancellationException) throw error
            val root = fsErr ?: error
            Log.w("CallsVM", "Error observing calls", root)
            emit(UiState.Error(root.message ?: "Failed to load call history"))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    fun clearCallError() {
        _callError.value = null
    }

    fun startOutgoingCall(callee: UserPublicProfile, callerName: String) {
        viewModelScope.launch {
            val prefs = prefsStore.preferences.first()
            val myPub = crypto.getPublicKeyBase64(currentUserId)
            val pendingCandidates = mutableListOf<Triple<String, Int, String>>()
            var createdCallId: String? = null
            val members = listOf(currentUserId, callee.userId)

            rtcEngine.startSession(
                stunUrl = prefs.customStunUrl,
                onIceCandidate = { cand ->
                    val cid = createdCallId
                    if (cid != null) {
                        viewModelScope.launch {
                            callRepo.addIceCandidate(cid, members, cand.sdpMid ?: "0", cand.sdpMLineIndex, cand.sdp)
                        }
                    } else {
                        pendingCandidates.add(Triple(cand.sdpMid ?: "0", cand.sdpMLineIndex, cand.sdp))
                    }
                },
                onConnected = { startTimer() },
                onDisconnected = { }
            )

            rtcEngine.createOffer(
                onOfferCreated = { sdpOffer ->
                    viewModelScope.launch {
                        callRepo.createCallOffer(
                            calleeId = callee.userId,
                            callerName = callerName,
                            calleeName = callee.displayName.ifBlank { callee.handle },
                            callerPublicKeyB64 = myPub,
                            sdpOffer = sdpOffer
                        ).onSuccess { callId ->
                            createdCallId = callId
                            pendingCandidates.forEach { (mid, idx, sdp) ->
                                callRepo.addIceCandidate(callId, members, mid, idx, sdp)
                            }
                            pendingCandidates.clear()
                            attachToCallSession(callId)
                        }.onFailure { err ->
                            rtcEngine.release()
                            _callError.value = err.localizedMessage ?: "Unable to start call"
                        }
                    }
                },
                onError = { err ->
                    rtcEngine.release()
                    _callError.value = err
                }
            )
        }
    }

    fun acceptIncomingCall(call: VoiceCallSession) {
        val offerSdp = call.sdpOffer ?: run {
            _callError.value = "Missing call SDP offer"
            return
        }
        viewModelScope.launch {
            val prefs = prefsStore.preferences.first()
            val myPub = crypto.getPublicKeyBase64(currentUserId)
            rtcEngine.startSession(
                stunUrl = prefs.customStunUrl,
                onIceCandidate = { cand ->
                    viewModelScope.launch {
                        callRepo.addIceCandidate(call.id, call.memberUids, cand.sdpMid ?: "0", cand.sdpMLineIndex, cand.sdp)
                    }
                },
                onConnected = { startTimer() },
                onDisconnected = { }
            )

            rtcEngine.handleOfferAndCreateAnswer(
                remoteOfferSdp = offerSdp,
                onAnswerCreated = { sdpAnswer ->
                    viewModelScope.launch {
                        callRepo.answerCall(call.id, myPub, sdpAnswer)
                            .onSuccess {
                                attachToCallSession(call.id)
                                startTimer()
                            }
                            .onFailure { err ->
                                rtcEngine.release()
                                _callError.value = err.localizedMessage ?: "Failed to answer call"
                            }
                    }
                },
                onError = { err ->
                    rtcEngine.release()
                    _callError.value = err
                }
            )
        }
    }

    fun declineIncomingCall(call: VoiceCallSession) {
        viewModelScope.launch {
            callRepo.endCall(call.id, CallStatus.DECLINED, 0L)
        }
    }

    fun hangUpActiveCall() {
        val call = _activeCall.value ?: return
        val status = if (CallStatus.fromRaw(call.status) == CallStatus.RINGING && call.callerId == currentUserId) {
            CallStatus.MISSED
        } else {
            CallStatus.ENDED
        }
        val duration = _elapsedSec.value
        cleanupCallLocally()
        viewModelScope.launch {
            callRepo.endCall(call.id, status, duration)
        }
    }

    fun toggleMute() = rtcEngine.toggleMute()
    fun toggleSpeaker() = rtcEngine.toggleSpeaker()

    private fun attachToCallSession(callId: String) {
        activeCallJob?.cancel()
        iceJob?.cancel()
        remoteAnswerApplied = false
        addedCandidateIds.clear()

        activeCallJob = viewModelScope.launch {
            callRepo.observeCall(callId).collect { session ->
                if (session == null) return@collect
                _activeCall.value = session
                _verificationEmojis.value = crypto.computeCallVerificationEmojis(
                    session.callerPublicKeyB64,
                    session.calleePublicKeyB64
                )

                val st = CallStatus.fromRaw(session.status)
                if (st == CallStatus.CONNECTED && !remoteAnswerApplied && session.callerId == currentUserId && !session.sdpAnswer.isNullOrBlank()) {
                    remoteAnswerApplied = true
                    rtcEngine.setRemoteAnswer(session.sdpAnswer)
                    startTimer()
                } else if (st == CallStatus.ENDED || st == CallStatus.DECLINED || st == CallStatus.MISSED) {
                    cleanupCallLocally()
                }
            }
        }

        iceJob = viewModelScope.launch {
            callRepo.observeIceCandidates(callId, currentUserId).collect { candidates ->
                candidates.filter { it.senderId != currentUserId && addedCandidateIds.add(it.id) }
                    .forEach { cand ->
                        rtcEngine.addRemoteIceCandidate(cand.sdpMid, cand.sdpMLineIndex.toInt(), cand.candidate)
                    }
            }
        }
    }

    private fun startTimer() {
        if (timerJob?.isActive == true) return
        _elapsedSec.value = 0L
        timerJob = viewModelScope.launch {
            while (isActive) {
                delay(1000L)
                _elapsedSec.value += 1L
            }
        }
    }

    private fun cleanupCallLocally() {
        timerJob?.cancel()
        timerJob = null
        activeCallJob?.cancel()
        activeCallJob = null
        iceJob?.cancel()
        iceJob = null
        rtcEngine.release()
        _activeCall.value = null
        _elapsedSec.value = 0L
    }

    override fun onCleared() {
        super.onCleared()
        cleanupCallLocally()
    }
}
