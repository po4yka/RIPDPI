package com.poyka.ripdpi.ui.screens.diagnostics.tools.pcap

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.feedback.WarningBanner
import com.poyka.ripdpi.ui.components.foundation.RipDpiComponentPreview
import com.poyka.ripdpi.ui.components.foundation.ripDpiClickable
import com.poyka.ripdpi.ui.components.indicators.RipDpiSpinner
import com.poyka.ripdpi.ui.components.indicators.RipDpiSpinnerSize
import com.poyka.ripdpi.ui.components.navigation.RipDpiTopAppBar
import com.poyka.ripdpi.ui.components.scaffold.RipDpiScreenScaffold
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiExtendedColors
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.RipDpiCardVariant
import com.poyka.ripdpi.ui.theme.state.WarningBannerTone
import com.poyka.ripdpi.ui.theme.style.ripDpiFeatureSurface
import com.poyka.ripdpi.ui.theme.style.ripDpiScreenBackground
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

enum class PcapPacketProtocol { Tcp, Udp, Tls, Other }

data class PcapPacket(
    val index: Int,
    val timeLabel: String,
    val src: String,
    val dst: String,
    val protocol: PcapPacketProtocol,
    val summary: String,
    val hexDump: String,
    val rawBytes: ByteArray? = null,
    val capturedAtMicros: Long? = null,
    val tcpSequence: Long? = null,
    val payloadLength: Int = 0,
    val desyncAnnotations: ImmutableList<PcapDesyncAnnotation> = persistentListOf(),
)

private val PacketTableMinWidth = 600.dp
private const val WeightNo = 0.7f
private const val WeightTime = 1f
private const val WeightSrc = 1.3f
private const val WeightDst = 1.3f
private const val WeightSummary = 1.5f
private const val SelectedRowAlpha = 0.2f
private const val ProtocolBadgeAlpha = 0.2f
private const val AnnotationBadgeAlpha = 0.16f

@Composable
fun PcapViewerScreen(
    fileName: String,
    // Null until a capture has loaded, so loading and failed states never claim "Packets: 0".
    packetCount: Int?,
    packets: ImmutableList<PcapPacket>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    initiallySelectedIndex: Int = 0,
    message: String? = null,
    loading: Boolean = false,
    failureReason: String? = null,
    onRetry: (() -> Unit)? = null,
    exportAction: (@Composable () -> Unit)? = null,
) {
    val colors = RipDpiThemeTokens.colors
    val layout = RipDpiThemeTokens.layout
    val spacing = RipDpiThemeTokens.spacing
    var selectedIndex by rememberSaveable { mutableIntStateOf(initiallySelectedIndex) }
    val listState = rememberLazyListState()

    val topBarScrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    RipDpiScreenScaffold(
        scrollBehavior = topBarScrollBehavior,
        modifier = modifier.ripDpiTestTag(RipDpiTestTags.screen(Route.PcapViewer())),
        topBar = {
            RipDpiTopAppBar(
                scrollBehavior = topBarScrollBehavior,
                title = stringResource(R.string.title_pcap_viewer),
                navigationIcon = RipDpiIcons.Back,
                onNavigationClick = onBack,
            )
        },
    ) { innerPadding ->
        BoxWithConstraints(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .ripDpiScreenBackground(),
            contentAlignment = Alignment.TopCenter,
        ) {
            val width = maxWidth.coerceAtMost(layout.contentMaxWidth) - layout.horizontalPadding * 2
            val table = width >= PacketTableMinWidth * LocalDensity.current.fontScale.coerceAtLeast(1f)
            LazyColumn(
                modifier = Modifier.widthIn(max = layout.contentMaxWidth).fillMaxSize(),
                state = listState,
                contentPadding =
                    PaddingValues(
                        start = layout.horizontalPadding,
                        top = spacing.sm,
                        end = layout.horizontalPadding,
                        bottom = spacing.xl,
                    ),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                item(key = "pcap-header") { PcapFileHeader(fileName, packetCount) }
                if (exportAction != null) {
                    item(key = "pcap-export") { exportAction() }
                }
                if (loading) {
                    item(key = "pcap-loading") { PcapLoadingRow() }
                }
                if (failureReason != null) {
                    item(key = "pcap-failure") { PcapReadFailure(failureReason, onRetry, onBack) }
                }
                if (message != null) {
                    item(key = "pcap-message") {
                        Text(text = message, style = RipDpiThemeTokens.type.body, color = colors.mutedForeground)
                    }
                }
                if (packets.isNotEmpty()) {
                    if (table) item(key = "pcap-column-headers") { PcapColumnHeaders() }
                    items(packets, key = { it.index }) { packet ->
                        PcapPacketItem(packet, selectedIndex, table) { selectedIndex = packet.index }
                    }
                }
            }
        }
    }
}

@Composable
private fun PcapFileHeader(
    fileName: String,
    packetCount: Int?,
) {
    val type = RipDpiThemeTokens.type
    val colors = RipDpiThemeTokens.colors
    RipDpiCard(variant = RipDpiCardVariant.Tonal) {
        Text(text = fileName, style = type.bodyEmphasis, color = colors.foreground)
        packetCount?.let {
            Text(
                text = stringResource(R.string.vpn_pcap_viewer_meta_format, it),
                style = type.caption,
                color = colors.mutedForeground,
            )
        }
    }
}

@Composable
private fun PcapLoadingRow() {
    Row(
        horizontalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RipDpiSpinner(size = RipDpiSpinnerSize.Standard)
        Text(
            text = stringResource(R.string.vpn_pcap_loading),
            style = RipDpiThemeTokens.type.body,
            color = RipDpiThemeTokens.colors.mutedForeground,
        )
    }
}

@Composable
private fun PcapReadFailure(
    reason: String,
    onRetry: (() -> Unit)?,
    onBack: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.sm)) {
        WarningBanner(
            title = stringResource(R.string.vpn_pcap_read_failed),
            message = reason,
            tone = WarningBannerTone.Error,
        )
        onRetry?.let {
            RipDpiButton(
                text = stringResource(R.string.startup_recovery_retry),
                onClick = it,
                modifier = Modifier.fillMaxWidth(),
                wrapLabel = true,
            )
        }
        RipDpiButton(
            text = stringResource(R.string.vpn_pcap_viewer_back),
            onClick = onBack,
            modifier = Modifier.fillMaxWidth(),
            variant = RipDpiButtonVariant.Outline,
            wrapLabel = true,
        )
    }
}

@Composable
private fun PcapColumnHeaders() {
    val spacing = RipDpiThemeTokens.spacing
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.sm, vertical = spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        HeaderCell(stringResource(R.string.vpn_pcap_viewer_col_no), Modifier.weight(WeightNo), TextAlign.End)
        HeaderCell(stringResource(R.string.vpn_pcap_viewer_col_time), Modifier.weight(WeightTime), TextAlign.End)
        HeaderCell(text = stringResource(R.string.vpn_pcap_viewer_col_src), modifier = Modifier.weight(WeightSrc))
        HeaderCell(text = stringResource(R.string.vpn_pcap_viewer_col_dst), modifier = Modifier.weight(WeightDst))
        HeaderCell(
            text = stringResource(R.string.vpn_pcap_viewer_col_summary),
            modifier = Modifier.weight(WeightSummary),
        )
    }
}

@Composable
private fun PcapPacketItem(
    packet: PcapPacket,
    selectedIndex: Int,
    table: Boolean,
    onSelect: () -> Unit,
) {
    val type = RipDpiThemeTokens.type
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing
    Column {
        PcapPacketRow(packet, packet.index == selectedIndex, table, onSelect)
        if (packet.index == selectedIndex) {
            RipDpiCard(variant = RipDpiCardVariant.Tonal, paddingValues = PaddingValues(spacing.md)) {
                if (packet.desyncAnnotations.isNotEmpty()) {
                    PcapPacketAnnotationDetails(packet.desyncAnnotations)
                }
                Text(
                    text = stringResource(R.string.vpn_pcap_viewer_hex_label),
                    style = type.smallLabel,
                    color = colors.mutedForeground,
                )
                val hexDump = remember(packet) { packet.rawBytes?.let(::formatPcapHex) ?: packet.hexDump }
                Text(
                    text = hexDump,
                    style = type.monoLog.copy(textDirection = TextDirection.Ltr),
                    color = colors.mutedForeground,
                )
            }
        }
    }
}

@Composable
private fun HeaderCell(
    text: String,
    modifier: Modifier = Modifier,
    alignment: TextAlign = TextAlign.Start,
) {
    Text(
        text = text,
        textAlign = alignment,
        style = RipDpiThemeTokens.type.smallLabel,
        color = RipDpiThemeTokens.colors.mutedForeground,
        modifier = modifier,
    )
}

@Composable
private fun PcapPacketRow(
    packet: PcapPacket,
    isSelected: Boolean,
    table: Boolean,
    onClick: () -> Unit,
) {
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing
    val background = if (isSelected) colors.accent.copy(alpha = SelectedRowAlpha) else Color.Unspecified
    val modifier =
        Modifier
            .fillMaxWidth()
            .ripDpiClickable(onClick = onClick)
            .ripDpiFeatureSurface(background)
            .padding(horizontal = spacing.sm, vertical = spacing.xs)
    if (table) {
        PacketTableRow(packet, modifier)
    } else {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(spacing.lg),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                PacketField(R.string.vpn_pcap_viewer_col_no, packet.index.toString())
                PacketField(R.string.vpn_pcap_viewer_col_time, packet.timeLabel)
            }
            PacketField(R.string.vpn_pcap_viewer_col_src, packet.src)
            PacketField(R.string.vpn_pcap_viewer_col_dst, packet.dst)
            PacketSummary(packet)
        }
    }
    if (packet.desyncAnnotations.isNotEmpty()) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(start = spacing.sm, top = spacing.xs),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            packet.desyncAnnotations.forEach { annotation ->
                PcapDesyncAnnotationBadge(annotation)
            }
        }
    }
}

@Composable
private fun PacketField(
    @StringRes label: Int,
    value: String,
) {
    val spacing = RipDpiThemeTokens.spacing
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        HeaderCell(stringResource(label))
        Text(
            text = value,
            style = RipDpiThemeTokens.type.monoSmall.copy(textDirection = TextDirection.Ltr),
            color = RipDpiThemeTokens.colors.foreground,
        )
    }
}

@Composable
private fun PacketTableRow(
    packet: PcapPacket,
    modifier: Modifier,
) {
    val colors = RipDpiThemeTokens.colors
    val type = RipDpiThemeTokens.type
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.sm)) {
        Text(
            text = packet.index.toString(),
            style = type.monoSmall,
            color = colors.mutedForeground,
            modifier = Modifier.weight(WeightNo),
            textAlign = TextAlign.End,
        )
        Text(
            text = packet.timeLabel,
            style = type.monoSmall,
            color = colors.mutedForeground,
            modifier = Modifier.weight(WeightTime),
            textAlign = TextAlign.End,
        )
        Text(
            text = packet.src,
            style = type.monoSmall,
            color = colors.foreground,
            modifier = Modifier.weight(WeightSrc),
        )
        Text(
            text = packet.dst,
            style = type.monoSmall,
            color = colors.foreground,
            modifier = Modifier.weight(WeightDst),
        )
        PacketSummary(packet, Modifier.weight(WeightSummary))
    }
}

@Composable
private fun PacketSummary(
    packet: PcapPacket,
    modifier: Modifier = Modifier,
) {
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing
    val type = RipDpiThemeTokens.type
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        Surface(
            shape = RipDpiThemeTokens.shapes.sm,
            color = protocolColor(packet.protocol, colors).copy(alpha = ProtocolBadgeAlpha),
            contentColor = colors.foreground,
        ) {
            Text(
                text = protocolLabel(packet.protocol),
                style = type.monoSmall,
                color = protocolColor(packet.protocol, colors),
                modifier = Modifier.padding(horizontal = spacing.xs),
            )
        }
        Text(
            text = packet.summary,
            style = type.monoSmall,
            color = colors.foreground,
        )
    }
}

@Composable
private fun PcapDesyncAnnotationBadge(annotation: PcapDesyncAnnotation) {
    val colors = RipDpiThemeTokens.colors
    val shapes = RipDpiThemeTokens.shapes
    val spacing = RipDpiThemeTokens.spacing
    Surface(
        shape = shapes.sm,
        color = colors.accent.copy(alpha = AnnotationBadgeAlpha),
        contentColor = colors.accentForeground,
    ) {
        Text(
            text = annotation.summaryLabel(),
            style = RipDpiThemeTokens.type.monoSmall,
            color = colors.accentForeground,
            modifier = Modifier.padding(horizontal = spacing.xs),
        )
    }
}

@Composable
private fun PcapPacketAnnotationDetails(annotations: ImmutableList<PcapDesyncAnnotation>) {
    val type = RipDpiThemeTokens.type
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing
    Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
        Text(
            text = stringResource(R.string.vpn_pcap_viewer_desync_annotation_title),
            style = type.smallLabel,
            color = colors.mutedForeground,
        )
        annotations.forEach { annotation ->
            Text(
                text = annotation.detailLabel(),
                style = type.monoSmall,
                color = colors.foreground,
            )
        }
    }
}

private fun protocolColor(
    protocol: PcapPacketProtocol,
    colors: RipDpiExtendedColors,
): Color =
    when (protocol) {
        PcapPacketProtocol.Tcp -> colors.info
        PcapPacketProtocol.Udp -> colors.success
        PcapPacketProtocol.Tls -> colors.warning
        PcapPacketProtocol.Other -> colors.mutedForeground
    }

private fun protocolLabel(protocol: PcapPacketProtocol): String =
    when (protocol) {
        PcapPacketProtocol.Tcp -> "TCP"
        PcapPacketProtocol.Udp -> "UDP"
        PcapPacketProtocol.Tls -> "TLS"
        PcapPacketProtocol.Other -> "OTH"
    }

private fun PcapDesyncAnnotation.summaryLabel(): String =
    when (kind) {
        PcapDesyncActionKind.Split -> "split@${splitPoint ?: "?"}"
        PcapDesyncActionKind.FakePacket -> "fake TTL=${ttl ?: "?"}"
        PcapDesyncActionKind.SeqOverlap -> "seqovl"
        PcapDesyncActionKind.Disorder -> "disorder"
    }

@Composable
private fun PcapDesyncAnnotation.detailLabel(): String {
    val unknown = stringResource(R.string.diagnostics_field_unknown)
    return when (kind) {
        PcapDesyncActionKind.Split -> {
            stringResource(R.string.vpn_pcap_viewer_note_split, planActionIndex, "${splitPoint ?: unknown}")
        }

        PcapDesyncActionKind.FakePacket -> {
            stringResource(R.string.vpn_pcap_viewer_note_fake, planActionIndex, "${ttl ?: unknown}")
        }

        PcapDesyncActionKind.SeqOverlap -> {
            sequenceNote(R.string.vpn_pcap_viewer_note_overlap)
        }

        PcapDesyncActionKind.Disorder -> {
            sequenceNote(R.string.vpn_pcap_viewer_note_disorder)
        }
    }
}

@Composable
private fun PcapDesyncAnnotation.sequenceNote(
    @StringRes note: Int,
): String = stringResource(note, planActionIndex, "${sequenceStart ?: "?"}", "${sequenceEnd ?: "?"}")

private val sampleHexDump =
    """
    0000  45 00 02 1c 1a 2b 40 00  40 06 7c 35 0a 00 00 02
    0010  01 01 01 01 d4 31 01 bb  9f 8a 1c 22 00 00 00 00
    0020  a0 02 ff ff e8 4a 00 00  02 04 05 b4 04 02 08 0a
    0030  00 00 00 00 00 00 00 00  01 03 03 07
    """.trimIndent()

private val samplePackets =
    persistentListOf(
        PcapPacket(
            index = 1,
            timeLabel = "0.000 423",
            src = "10.0.0.2:54321",
            dst = "1.1.1.1:443",
            protocol = PcapPacketProtocol.Tcp,
            summary = "SYN",
            hexDump = sampleHexDump,
            capturedAtMicros = 423,
            tcpSequence = 0,
        ),
        PcapPacket(
            index = 2,
            timeLabel = "0.012 117",
            src = "1.1.1.1:443",
            dst = "10.0.0.2:54321",
            protocol = PcapPacketProtocol.Tcp,
            summary = "SYN+ACK",
            hexDump = sampleHexDump,
        ),
        PcapPacket(
            index = 3,
            timeLabel = "0.014 902",
            src = "10.0.0.2:54321",
            dst = "1.1.1.1:443",
            protocol = PcapPacketProtocol.Tls,
            summary = "ClientHello · SNI=youtube.com",
            hexDump = sampleHexDump,
            capturedAtMicros = 14_902,
            tcpSequence = 1,
            payloadLength = 517,
        ),
        PcapPacket(
            index = 4,
            timeLabel = "0.029 581",
            src = "1.1.1.1:443",
            dst = "10.0.0.2:54321",
            protocol = PcapPacketProtocol.Tls,
            summary = "ServerHello",
            hexDump = sampleHexDump,
        ),
        PcapPacket(
            index = 5,
            timeLabel = "0.041 002",
            src = "10.0.0.2:55001",
            dst = "8.8.8.8:53",
            protocol = PcapPacketProtocol.Udp,
            summary = "DNS A youtube.com",
            hexDump = sampleHexDump,
            capturedAtMicros = 41_002,
        ),
        PcapPacket(
            index = 6,
            timeLabel = "0.055 117",
            src = "8.8.8.8:53",
            dst = "10.0.0.2:55001",
            protocol = PcapPacketProtocol.Udp,
            summary = "DNS reply 142.250.x.x",
            hexDump = sampleHexDump,
        ),
    ).withSampleDesyncAnnotations()

internal fun ImmutableList<PcapPacket>.withSampleDesyncAnnotations(): ImmutableList<PcapPacket> =
    annotatePcapPackets(
        packets = this,
        planActions =
            listOf(
                PcapDesyncPlanAction(
                    planActionIndex = 1,
                    kind = PcapDesyncActionKind.Split,
                    packetIndex = 3,
                    timestampMicros = 14_900,
                    sequenceStart = 1,
                    sequenceEnd = 258,
                    splitPoint = 257,
                ),
                PcapDesyncPlanAction(
                    planActionIndex = 2,
                    kind = PcapDesyncActionKind.FakePacket,
                    timestampMicros = 15_050,
                    sequenceStart = 258,
                    sequenceEnd = 517,
                    ttl = 8,
                ),
                PcapDesyncPlanAction(
                    planActionIndex = 3,
                    kind = PcapDesyncActionKind.SeqOverlap,
                    sequenceStart = 300,
                    sequenceEnd = 360,
                ),
                PcapDesyncPlanAction(
                    planActionIndex = 4,
                    kind = PcapDesyncActionKind.Disorder,
                    sequenceStart = 430,
                    sequenceEnd = 517,
                ),
            ),
    )

@Preview(showBackground = true)
@Composable
private fun PcapViewerScreenLightPreview() {
    RipDpiComponentPreview {
        PcapViewerScreen(
            fileName = "ripdpi-2026-05-19.pcap",
            packetCount = samplePackets.size,
            packets = samplePackets,
            onBack = {},
            initiallySelectedIndex = 3,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PcapViewerScreenDarkPreview() {
    RipDpiComponentPreview(themePreference = "dark") {
        PcapViewerScreen(
            fileName = "ripdpi-2026-05-19.pcap",
            packetCount = samplePackets.size,
            packets = samplePackets,
            onBack = {},
            initiallySelectedIndex = 3,
        )
    }
}
