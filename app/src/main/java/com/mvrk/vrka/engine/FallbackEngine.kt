package com.mvrk.vrka.engine

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.mvrk.vrka.ChallengeSignal
import com.mvrk.vrka.HeaderValidation
import com.mvrk.vrka.NetworkTargetPolicy
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Configuration for the fallback observation loop.
 */
data class FallbackConfig(
    /** Maximum total seconds to wait for user interaction and media discovery (120s design maximum). */
    val interactionWaitSeconds: Double = 120.0,
    /** Maximum total seconds to wait for candidate stabilization. */
    val stabilizationWaitSeconds: Double = 12.0,
    /** Maximum number of candidate handoff attempts before failing. */
    val maxHandoffAttempts: Int = 3,
    /** Interval between observation polls (ms). */
    val pollIntervalMs: Long = 1000L,
    /** Seconds to delay after uBlock installation before navigating (superseded by deterministic ensureExtensionsReady gate). */
    val contentBlockingWarmupSeconds: Double = 0.0,
    /** Reserved exclusively for JVM mock-server unit tests using loopback 127.0.0.1. */
    val allowLoopbackForTest: Boolean = false,
)

/** Result of the fallback engine execution. */
sealed class FallbackResult {
    data class Success(
        val bundle: HandoffBundle,
        val candidates: List<HandoffBundle> = listOf(bundle),
    ) : FallbackResult()
    data class Failed(val reason: String) : FallbackResult()
    data object Cancelled : FallbackResult()
}

data class CandidateDestinationPrompt(
    val origin: String,
    val host: String,
    val isPrivateOrLocal: Boolean,
    val hasCredentials: Boolean,
)

data class CandidateConfirmationDecision(
    val allowCandidate: Boolean,
    val allowPrivateHostOnce: Boolean = false,
    val allowCredentialsCrossOrigin: Boolean = false,
)

/**
 * Stand-in for the removed browser fallback. It never opens a browser: [execute] always
 * reports that the fallback is unavailable, so yt-dlp is the only download path.
 */
class FallbackEngine(
    @Suppress("unused") private val context: android.content.Context,
    val taskId: String,
    val targetUrl: String,
    @Suppress("unused") private val config: FallbackConfig = FallbackConfig(),
    @Suppress("UNUSED_PARAMETER") initialApprovedPrivateHosts: Set<String> = emptySet(),
    @Suppress("unused") private val dnsResolver: (String) -> List<java.net.InetAddress> = { emptyList() },
    @Suppress("unused") private val candidateConfirmationHandler: (suspend (CandidateDestinationPrompt) -> CandidateConfirmationDecision)? = null,
    @Suppress("unused") private val onPrivateHostApproved: ((String) -> Unit)? = null,
) {
    private val _engineState = kotlinx.coroutines.flow.MutableStateFlow(EngineDownloadState.DIRECT_FAILED_ELIGIBLE_FOR_FALLBACK)
    val engineState: kotlinx.coroutines.flow.StateFlow<EngineDownloadState> = _engineState

    private val _candidateCount = kotlinx.coroutines.flow.MutableStateFlow(0)
    val candidateCount: kotlinx.coroutines.flow.StateFlow<Int> = _candidateCount

    private val _verificationChallenge = kotlinx.coroutines.flow.MutableStateFlow<com.mvrk.vrka.ChallengeSignal?>(null)
    val verificationChallenge: kotlinx.coroutines.flow.StateFlow<com.mvrk.vrka.ChallengeSignal?> = _verificationChallenge

    private val _pendingCandidateConfirmation = kotlinx.coroutines.flow.MutableStateFlow<CandidateDestinationPrompt?>(null)
    val pendingCandidateConfirmation: kotlinx.coroutines.flow.StateFlow<CandidateDestinationPrompt?> = _pendingCandidateConfirmation

    internal fun setOverlayAttached(@Suppress("UNUSED_PARAMETER") attached: Boolean) = Unit

    fun respondToCandidateConfirmation(
        @Suppress("UNUSED_PARAMETER") allowCandidate: Boolean,
        @Suppress("UNUSED_PARAMETER") allowCredentialsCrossOrigin: Boolean = false,
    ) = Unit

    fun cancel() = Unit

    suspend fun execute(): FallbackResult = FallbackResult.Failed("Browser fallback is not available")

    fun dismiss() = Unit

    fun cleanup() = Unit
}
