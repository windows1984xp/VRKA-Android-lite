package com.mvrk.vrka

import android.content.Intent
import android.text.format.Formatter as AndroidFormatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.CircularProgressIndicator
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Geometry for the compact floating configuration card. It never covers the whole screen and
 * never exceeds a comfortable reading width, so the originating app stays visible around it.
 */
internal const val SHARE_CARD_WIDTH_FRACTION = 0.90f
internal const val SHARE_CARD_MAX_WIDTH_DP = 420
internal const val SHARE_CARD_MAX_HEIGHT_FRACTION = 0.85f
private const val SHARE_CARD_SCRIM_ALPHA = 0.55f

internal fun shareCardWidth(availableWidth: Dp): Dp =
    minOf(availableWidth * SHARE_CARD_WIDTH_FRACTION, SHARE_CARD_MAX_WIDTH_DP.dp)

internal fun shareCardMaxHeight(availableHeight: Dp): Dp =
    availableHeight * SHARE_CARD_MAX_HEIGHT_FRACTION

@Composable
internal fun ShareConfigSheet(
    link: SharedLinkRequest,
    settings: AppSettings,
    repository: SettingsRepository,
    onEstimateSize: suspend (DownloadRequest, Boolean) -> SizeEstimate,
    onEnqueue: (DownloadRequest, SizeEstimate?) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val initial = settings.shareSheetPreferences ?: ShareSheetPreferences(
        mode = settings.defaultMode,
        quality = settings.defaultQuality,
        audioFormat = settings.defaultAudioFormat,
        mp3Bitrate = settings.defaultMp3Bitrate,
    )

    var type by remember(link.id) {
        mutableStateOf(
            // RE-Grab: the custom-command entry point was removed from this sheet;
            // command templates remain available outside it.
            when {
                initial.mode == MediaMode.AUDIO -> ShareMediaType.AUDIO
                else -> ShareMediaType.VIDEO
            },
        )
    }
    // Only the listed rows exist; any other remembered value starts on the nearest listed row.
    var quality by remember(link.id) {
        mutableStateOf(if (initial.quality in SHEET_QUALITIES) initial.quality else VideoQuality.P1080)
    }
    var audioFormat by remember(link.id) {
        mutableStateOf(if (initial.audioFormat in SHEET_AUDIO) initial.audioFormat else AudioFormat.MP3)
    }
    var bitrate by remember(link.id) { mutableStateOf(initial.mp3Bitrate) }
    var embedThumbnail by remember(link.id) { mutableStateOf(initial.embedThumbnail) }
    var rememberChoices by remember(link.id) { mutableStateOf(false) }
    var submitted by remember(link.id) { mutableStateOf(false) }
    val configuredTreeValid = OutputPublisher.isDestinationValid(context, settings.outputTreeUri)
    val needsLocation = !configuredTreeValid || settings.saveLocationMode == SaveLocationMode.ASK_EVERY_TIME
    var locationUri by remember(link.id) {
        mutableStateOf(if (needsLocation && configuredTreeValid) settings.outputTreeUri else "")
    }
    var rememberLocation by remember(link.id) { mutableStateOf(true) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            locationUri = uri.toString()
        }
    }

    val preferences = ShareSheetPreferences(
        mode = if (type == ShareMediaType.AUDIO) MediaMode.AUDIO else MediaMode.VIDEO,
        quality = quality,
        audioFormat = audioFormat,
        mp3Bitrate = bitrate,
        embedThumbnail = embedThumbnail,
        useCommands = type == ShareMediaType.COMMANDS,
    )
    val previewRequest = ShareRequestBuilder.build(link.url, preferences, type)

    // Per-row size estimates, keyed by AudioFormat/VideoQuality name. Every row is built
    // from the same initial preferences the sheet opened with, so the estimate for the
    // selected row describes exactly the request that will be enqueued. A row whose size
    // is unknown simply shows no size.
    var rowEstimates by remember(link.id) { mutableStateOf<Map<String, SizeEstimate>>(emptyMap()) }
    var finishedRows by remember(link.id) { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(link.id) {
        val audioRows = SHEET_AUDIO.map { format ->
            format.name to ShareRequestBuilder.build(
                link.url,
                initial.copy(mode = MediaMode.AUDIO, audioFormat = format),
                ShareMediaType.AUDIO,
            )
        }
        val videoRows = SHEET_QUALITIES.map { item ->
            item.name to ShareRequestBuilder.build(
                link.url,
                initial.copy(mode = MediaMode.VIDEO, quality = item),
                ShareMediaType.VIDEO,
            )
        }
        val all = if (type == ShareMediaType.AUDIO) audioRows + videoRows else videoRows + audioRows
        suspend fun fetch(key: String, request: DownloadRequest) {
            val result = runCatching { onEstimateSize(request, false) }
                .getOrElse { SizeEstimate.unavailable("error") }
            if (result.isAvailable) {
                rowEstimates = rowEstimates + (key to result)
            }
            finishedRows = finishedRows + key
        }
        // Start immediately. The first row does the one real lookup; the rest reuse its
        // cached format table, so they are launched together as soon as it returns.
        all.firstOrNull()?.let { (key, request) -> fetch(key, request) }
        coroutineScope {
            all.drop(1).forEach { (key, request) ->
                launch { fetch(key, request) }
            }
        }
    }

    val totalRows = SHEET_AUDIO.size + SHEET_QUALITIES.size
    var timedOut by remember(link.id) { mutableStateOf(false) }
    LaunchedEffect(link.id) {
        delay(12_000)
        timedOut = true
    }
    // The list appears only once every size is known (or the lookup took too long), so
    // sizes never show up as "Calculating".
    val sizesReady = finishedRows.size >= totalRows || timedOut

    val selectedKey = if (type == ShareMediaType.AUDIO) audioFormat.name else quality.name
    val selectedEstimate = rowEstimates[selectedKey]

    val locationReady = !needsLocation ||
        (locationUri.isNotBlank() && OutputPublisher.isDestinationValid(context, locationUri))
    // Size metadata is informational; a slow or failed preflight must not block the download.
    val canDownload = locationReady && !submitted

    fun submit() {
        if (!canDownload) return
        submitted = true
        val destination = if (needsLocation) locationUri else settings.outputTreeUri
        if (needsLocation) {
            scope.launch {
                repository.setDownloadLocation(
                    uri = locationUri,
                    mode = if (rememberLocation) {
                        SaveLocationMode.REMEMBER_LOCATION
                    } else {
                        SaveLocationMode.ASK_EVERY_TIME
                    },
                    configured = true,
                )
            }
        }
        if (rememberChoices) {
            scope.launch { repository.setShareSheetPreferences(preferences) }
        }
        onEnqueue(
            previewRequest.copy(destinationTreeUri = destination),
            selectedEstimate,
        )
        onDismiss()
    }

    BackHandler { onDismiss() }

    val entryState = remember { MutableTransitionState(false).apply { targetState = true } }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val cardWidth = shareCardWidth(maxWidth)
        val cardMaxHeight = shareCardMaxHeight(maxHeight)
        AnimatedVisibility(
            visibleState = entryState,
            enter = fadeIn(tween(160)) + slideInVertically(tween(220)) { height -> height / 12 },
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = SHARE_CARD_SCRIM_ALPHA))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismiss,
                        ),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(bottom = 12.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(28.dp),
                        color = VrkaTokens.SurfaceElevated,
                        contentColor = VrkaTokens.TextPrimary,
                        shadowElevation = 24.dp,
                        modifier = Modifier
                            .width(cardWidth)
                            .heightIn(max = cardMaxHeight)
                            // Surface draws its background to the shape but does not clip
                            // children; without this the scrolling content escapes the card.
                            .clip(RoundedCornerShape(28.dp)),
                    ) {
                        Column {
                            Column(
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 16.dp, vertical = 16.dp),
                            ) {
                                Text(
                                    stringResource(R.string.download_video_as),
                                    style = MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp),
                                    fontWeight = FontWeight.Bold,
                                    color = VrkaTokens.TextPrimary,
                                )

                                if (!sizesReady) {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(18.dp),
                                                strokeWidth = 2.dp,
                                                color = VrkaTokens.Accent,
                                            )
                                            Spacer(Modifier.width(12.dp))
                                            Text(
                                                stringResource(R.string.getting_video_info),
                                                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                                                color = VrkaTokens.TextSecondary,
                                            )
                                        }
                                    }
                                } else {
                                Spacer(Modifier.height(14.dp))
                                ShareSectionLabel(stringResource(R.string.section_music))
                                SHEET_AUDIO.forEach { item ->
                                    FormatRow(
                                        iconRes = R.drawable.ic_music_note,
                                        label = item.label.substringBefore(" ("),
                                        estimate = rowEstimates[item.name],
                                        pending = false,
                                        selected = type == ShareMediaType.AUDIO &&
                                            audioFormat == item,
                                        onClick = {
                                            type = ShareMediaType.AUDIO
                                            audioFormat = item
                                        },
                                    )
                                }

                                Spacer(Modifier.height(14.dp))
                                ShareSectionLabel(stringResource(R.string.media_mode_video))
                                SHEET_QUALITIES.forEach { item ->
                                    FormatRow(
                                        iconRes = R.drawable.ic_video_play,
                                        label = videoRowLabel(item),
                                        estimate = rowEstimates[item.name],
                                        pending = false,
                                        selected = type == ShareMediaType.VIDEO &&
                                            quality == item,
                                        onClick = {
                                            type = ShareMediaType.VIDEO
                                            quality = item
                                        },
                                    )
                                }

                                }
                                if (needsLocation) {
                                    Spacer(Modifier.height(12.dp))
                                    Text(
                                        stringResource(R.string.dialog_download_location_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = VrkaTokens.TextSecondary,
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = VrkaTokens.SurfaceCard,
                                        border = BorderStroke(1.dp, VrkaTokens.BorderSubtle),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Column(
                                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Column {
                                                Text(
                                                    stringResource(R.string.label_destination),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = VrkaTokens.TextTertiary,
                                                )
                                                Spacer(Modifier.height(2.dp))
                                                Text(
                                                    OutputPublisher.formatDisplayPath(locationUri),
                                                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = VrkaMonoFamily),
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = VrkaTokens.TextPrimary,
                                                )
                                            }
                                            VrkaOutlinedButton(
                                                text = stringResource(R.string.btn_choose_location),
                                                onClick = { folderPicker.launch(null) },
                                                modifier = Modifier.fillMaxWidth(),
                                                height = 36.dp,
                                            )
                                        }
                                    }
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp, top = 4.dp),
                            ) {
                                VrkaPrimaryButton(
                                    text = stringResource(R.string.btn_download),
                                    onClick = { submit() },
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = canDownload,
                                    height = 52.dp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun videoRowLabel(item: VideoQuality): String = when (item) {
    VideoQuality.P1080 -> "1080p"
    VideoQuality.P720 -> stringResource(R.string.video_quality_720_high)
    VideoQuality.P480 -> stringResource(R.string.video_quality_480_fast)
    else -> item.label
}

private val SHEET_QUALITIES = listOf(
    VideoQuality.P1080,
    VideoQuality.P720,
    VideoQuality.P480,
    VideoQuality.P360,
    VideoQuality.P240,
    VideoQuality.P144,
)

private val SHEET_AUDIO = listOf(AudioFormat.M4A, AudioFormat.MP3)

@Composable
private fun ShareSectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall.copy(
            fontFamily = VrkaMonoFamily,
            fontSize = 10.sp,
            letterSpacing = 1.1.sp,
            fontWeight = FontWeight.Bold,
        ),
        color = VrkaTokens.TextTertiary,
        modifier = Modifier.padding(start = 2.dp, bottom = 4.dp),
    )
}

/**
 * One SnapTube-style option row: icon, plain label, right-aligned size (blank while the
 * size is unknown), and a radio circle at the far right.
 */
@Composable
private fun FormatRow(
    iconRes: Int,
    label: String,
    estimate: SizeEstimate?,
    pending: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = VrkaTokens.TextSecondary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
            color = VrkaTokens.TextPrimary,
            modifier = Modifier.weight(1f),
        )
        if (pending) {
            Text(
                stringResource(R.string.size_calculating),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = VrkaMonoFamily, fontSize = 11.sp),
                color = VrkaTokens.TextTertiary,
            )
            Spacer(Modifier.width(12.dp))
        }
        val available = estimate?.takeIf { it.isAvailable }
        val bytes = available?.bytes
        if (available != null && bytes != null && bytes > 0L) {
            val marker = if (available.kind == SizeEstimateKind.EXACT) "" else "~"
            Text(
                marker + AndroidFormatter.formatFileSize(context, bytes),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = VrkaMonoFamily, fontSize = 11.sp),
                color = VrkaTokens.TextSecondary,
            )
            Spacer(Modifier.width(12.dp))
        }
        RadioMark(selected = selected)
    }
}

@Composable
private fun RadioMark(selected: Boolean) {
    Box(
        modifier = Modifier
            .size(20.dp)
            .clip(CircleShape)
            .background(if (selected) VrkaTokens.Accent else Color.Transparent)
            .border(
                2.dp,
                if (selected) VrkaTokens.Accent else VrkaTokens.TextTertiary,
                CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                painter = painterResource(R.drawable.ic_check),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}
