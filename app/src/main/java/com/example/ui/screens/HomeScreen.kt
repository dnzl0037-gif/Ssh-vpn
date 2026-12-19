package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SettingsEthernet
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.config.StoredProfile
import com.example.stats.LiveStatsSnapshot
import com.example.ui.FormatUtils
import com.example.ui.theme.LocalVpnColors
import com.example.vpn.VpnRuntimeSnapshot
import com.example.vpn.VpnState
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(
    snapshot: VpnRuntimeSnapshot,
    selectedProfile: StoredProfile?,
    liveStats: LiveStatsSnapshot,
    onMainButtonClick: () -> Unit,
    onRetryHealthCheck: () -> Unit,
    onOpenProfiles: () -> Unit,
    onOpenConnectionModes: () -> Unit,
    onOpenVpnSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val vpnColors = LocalVpnColors.current
    val context = LocalContext.current
    val reducedMotion = remember(context) { FormatUtils.isReducedMotionEnabled(context) }

    val stateColorTarget: Color = when (snapshot.state) {
        is VpnState.Disconnected -> vpnColors.disconnected
        is VpnState.PreparingPermission, is VpnState.Connecting, is VpnState.Reconnecting -> vpnColors.connecting
        is VpnState.Connected -> vpnColors.connected
        is VpnState.Degraded -> vpnColors.degraded
        is VpnState.Disconnecting -> vpnColors.disconnecting
        is VpnState.Error -> vpnColors.error
    }

    val stateColor by animateColorAsState(
        targetValue = stateColorTarget,
        animationSpec = if (reducedMotion) tween(0) else spring(stiffness = Spring.StiffnessLow),
        label = "vpnStateColor"
    )

    val stateIcon: ImageVector = when (snapshot.state) {
        is VpnState.Disconnected -> Icons.Rounded.PowerSettingsNew
        is VpnState.PreparingPermission, is VpnState.Connecting, is VpnState.Reconnecting -> Icons.Rounded.Refresh
        is VpnState.Connected -> Icons.Rounded.CheckCircle
        is VpnState.Degraded -> Icons.Rounded.WarningAmber
        is VpnState.Disconnecting -> Icons.Rounded.PowerSettingsNew
        is VpnState.Error -> Icons.Rounded.ErrorOutline
    }

    val isConnectingState = snapshot.state is VpnState.Connecting ||
        snapshot.state is VpnState.Reconnecting ||
        snapshot.state is VpnState.PreparingPermission
    val isDisconnectingState = snapshot.state is VpnState.Disconnecting
    val isConnectedState = snapshot.state is VpnState.Connected

    // Track state transitions for one-shot connect burst & stop collapse animations
    var previousState by remember { mutableStateOf(snapshot.state) }
    val rippleProgress = remember { Animatable(0f) }
    val rippleAlpha = remember { Animatable(0f) }
    val buttonPopScale = remember { Animatable(1f) }
    var burstColor by remember { mutableStateOf(vpnColors.connected) }
    var isCollapseBurst by remember { mutableStateOf(false) }

    LaunchedEffect(snapshot.state, reducedMotion) {
        val prev = previousState
        val curr = snapshot.state
        previousState = curr

        if (reducedMotion || prev::class == curr::class) return@LaunchedEffect

        val transitionedToConnected = curr is VpnState.Connected
        val transitionedToStopping = curr is VpnState.Disconnecting ||
            (curr is VpnState.Disconnected && (prev is VpnState.Connected || prev is VpnState.Connecting || prev is VpnState.Degraded || prev is VpnState.Reconnecting || prev is VpnState.Disconnecting))

        when {
            transitionedToConnected -> {
                burstColor = vpnColors.connected
                isCollapseBurst = false
                rippleProgress.snapTo(0f)
                rippleAlpha.snapTo(0.85f)
                launch {
                    rippleProgress.animateTo(1f, tween(durationMillis = 780, easing = FastOutSlowInEasing))
                }
                launch {
                    rippleAlpha.animateTo(0f, tween(durationMillis = 780, easing = FastOutSlowInEasing))
                }
                launch {
                    buttonPopScale.snapTo(0.92f)
                    buttonPopScale.animateTo(
                        targetValue = 1.07f,
                        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)
                    )
                    buttonPopScale.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessLow)
                    )
                }
            }
            transitionedToStopping -> {
                burstColor = if (curr is VpnState.Disconnecting) vpnColors.disconnecting else vpnColors.disconnected
                isCollapseBurst = true
                rippleProgress.snapTo(1f)
                rippleAlpha.snapTo(0.75f)
                launch {
                    rippleProgress.animateTo(0f, tween(durationMillis = 520, easing = FastOutSlowInEasing))
                }
                launch {
                    rippleAlpha.animateTo(0f, tween(durationMillis = 520, easing = FastOutSlowInEasing))
                }
                launch {
                    buttonPopScale.animateTo(0.91f, tween(durationMillis = 160))
                    buttonPopScale.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow)
                    )
                }
            }
        }
    }

    // Continuous radar sweep & breathing animations
    val infiniteTransition = rememberInfiniteTransition(label = "vpnLoopTransition")
    val radarAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "radarAngle"
    )
    val breatheScale by infiniteTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breatheScale"
    )
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.18f,
        targetValue = 0.56f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (isConnectedState) 2100 else 850,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (isPressed && !reducedMotion) 0.93f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "pressScale"
    )

    val isActiveSession = snapshot.state is VpnState.Connected || snapshot.state is VpnState.Degraded
    val actionHint = when (snapshot.state) {
        is VpnState.Disconnected, is VpnState.Error -> "Tap to Connect"
        is VpnState.PreparingPermission -> "Authorizing…"
        is VpnState.Connecting -> snapshot.state.stage
        is VpnState.Connected -> "Tap to Disconnect"
        is VpnState.Degraded -> "Tap to Disconnect"
        is VpnState.Reconnecting -> "Attempt ${snapshot.state.attempt} • ${snapshot.state.nextRetrySeconds}s"
        is VpnState.Disconnecting -> "Closing Tunnel…"
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Column(
            modifier = Modifier.widthIn(max = 560.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top bar with updated cloud logo + status pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(id = R.drawable.ssh_vpn_logo),
                        contentDescription = "SSH VPN logo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(8.dp))
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "SSH VPN",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = stateColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, stateColor.copy(alpha = 0.45f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = stateIcon,
                            contentDescription = null,
                            tint = stateColor,
                            modifier = Modifier
                                .size(15.dp)
                                .graphicsLayer {
                                    rotationZ = when {
                                        reducedMotion -> 0f
                                        isConnectingState -> radarAngle
                                        isDisconnectingState -> -radarAngle
                                        else -> 0f
                                    }
                                }
                        )
                        Spacer(Modifier.width(6.dp))
                        AnimatedContent(
                            targetState = snapshot.state.displayLabel,
                            transitionSpec = {
                                if (reducedMotion) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                                else (fadeIn(tween(180)) + scaleIn(initialScale = 0.9f)) togetherWith
                                    (fadeOut(tween(120)) + scaleOut(targetScale = 0.9f))
                            },
                            label = "statusPillLabel"
                        ) { label ->
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                color = stateColor
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(28.dp))

            // Hero Circular Connect/Disconnect Control with animated rings
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(252.dp)
                    .semantics {
                        contentDescription = snapshot.state.contentDescription
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val maxR = size.minDimension / 2f - 4.dp.toPx()
                    val innerBaseR = maxR - 18.dp.toPx()

                    // Outer ambient ring (breathes softly when connected)
                    val ambientScale = if (!reducedMotion && (isConnectedState || isConnectingState)) breatheScale else 1f
                    drawCircle(
                        color = stateColor.copy(
                            alpha = if (!reducedMotion && (isConnectedState || isConnectingState || isDisconnectingState)) {
                                pulseAlpha * 0.42f
                            } else {
                                0.18f
                            }
                        ),
                        radius = (maxR * ambientScale).coerceAtMost(maxR),
                        center = center,
                        style = Stroke(width = 2.5.dp.toPx())
                    )

                    // Inner halo ring
                    drawCircle(
                        color = stateColor.copy(
                            alpha = if (!reducedMotion && (isConnectedState || isConnectingState)) pulseAlpha else 0.25f
                        ),
                        radius = innerBaseR,
                        center = center,
                        style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round)
                    )

                    // Connecting / Disconnecting sweeping radar arcs
                    if (!reducedMotion && (isConnectingState || isDisconnectingState)) {
                        val arcDiameter = (innerBaseR + 8.dp.toPx()) * 2f
                        val topLeft = Offset(center.x - arcDiameter / 2f, center.y - arcDiameter / 2f)
                        val sweep = if (isDisconnectingState) -95f else 95f
                        val start = if (isDisconnectingState) -radarAngle else radarAngle
                        drawArc(
                            color = stateColor,
                            startAngle = start,
                            sweepAngle = sweep,
                            useCenter = false,
                            topLeft = topLeft,
                            size = Size(arcDiameter, arcDiameter),
                            style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round)
                        )
                        drawArc(
                            color = stateColor.copy(alpha = 0.55f),
                            startAngle = start + 180f,
                            sweepAngle = sweep * 0.6f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = Size(arcDiameter, arcDiameter),
                            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                        )
                    }

                    // One-shot expanding shockwave (on Connected) or contracting collapse ring (on Stop)
                    if (rippleAlpha.value > 0.01f) {
                        val progress = rippleProgress.value
                        val ringRadius = innerBaseR * 0.78f + (maxR - innerBaseR * 0.78f) * progress
                        drawCircle(
                            color = burstColor.copy(alpha = rippleAlpha.value),
                            radius = ringRadius,
                            center = center,
                            style = Stroke(
                                width = if (isCollapseBurst) {
                                    (4.dp.toPx() + 6.dp.toPx() * (1f - progress))
                                } else {
                                    (8.dp.toPx() * (1f - progress)).coerceAtLeast(1.5.dp.toPx())
                                }
                            )
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(2.5.dp, stateColor),
                    tonalElevation = 4.dp,
                    modifier = Modifier
                        .size(176.dp)
                        .graphicsLayer {
                            val s = pressScale * buttonPopScale.value
                            scaleX = s
                            scaleY = s
                        }
                        .clip(CircleShape)
                        .testTag("main_connect_button")
                        .clickable(
                            interactionSource = interactionSource,
                            indication = androidx.compose.material3.ripple(bounded = true),
                            role = Role.Button,
                            onClick = onMainButtonClick
                        )
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(16.dp)
                    ) {
                        AnimatedContent(
                            targetState = stateIcon,
                            transitionSpec = {
                                if (reducedMotion) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                                else (scaleIn(spring(dampingRatio = Spring.DampingRatioMediumBouncy)) + fadeIn(tween(180))) togetherWith
                                    (scaleOut(tween(120)) + fadeOut(tween(120)))
                            },
                            label = "heroStateIcon"
                        ) { icon ->
                            Icon(
                                imageVector = icon,
                                contentDescription = snapshot.state.displayLabel,
                                tint = stateColor,
                                modifier = Modifier
                                    .size(54.dp)
                                    .graphicsLayer {
                                        rotationZ = when {
                                            reducedMotion -> 0f
                                            isConnectingState -> radarAngle
                                            isDisconnectingState -> -radarAngle
                                            else -> 0f
                                        }
                                    }
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        AnimatedContent(
                            targetState = snapshot.state.displayLabel.uppercase(),
                            transitionSpec = {
                                if (reducedMotion) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                                else fadeIn(tween(200)) togetherWith fadeOut(tween(120))
                            },
                            label = "heroStateLabel"
                        ) { label ->
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = stateColor
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = actionHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            // Protocol & Capability Matrix badges
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .testTag("home_mode_badge")
                        .clickable(onClick = onOpenConnectionModes)
                ) {
                    Text(
                        text = selectedProfile?.modeBadgeLabel() ?: snapshot.activeProtocolLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        maxLines = 1
                    )
                }
                CapabilityBadge(
                    label = "TCP Only",
                    accent = MaterialTheme.colorScheme.secondary
                )
                CapabilityBadge(
                    label = "UDP Off",
                    accent = vpnColors.degraded
                )
                CapabilityBadge(
                    label = "IPv6 Guard",
                    accent = vpnColors.connected
                )
            }

            Spacer(Modifier.height(20.dp))

            // Error / Degraded diagnostic banner
            AnimatedVisibility(visible = snapshot.state is VpnState.Error || snapshot.state is VpnState.Degraded) {
                val (title, body, diagId, isDegraded) = when (val st = snapshot.state) {
                    is VpnState.Error -> Quad("Connection Error", st.userMessage, st.diagnosticId, false)
                    is VpnState.Degraded -> Quad("Tunnel Degraded", st.reason, st.diagnosticId, true)
                    else -> Quad("", "", "", false)
                }
                val bannerColor = if (isDegraded) vpnColors.degraded else vpnColors.error
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp),
                    colors = CardDefaults.cardColors(containerColor = bannerColor.copy(alpha = 0.12f)),
                    border = BorderStroke(1.dp, bannerColor.copy(alpha = 0.45f))
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (isDegraded) Icons.Rounded.WarningAmber else Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = bannerColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleSmall,
                                color = bannerColor
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                text = "REF: $diagId",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = body,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = if (isDegraded) onRetryHealthCheck else onMainButtonClick,
                                border = BorderStroke(1.dp, bannerColor),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = bannerColor),
                                modifier = Modifier.testTag("error_retry_button")
                            ) {
                                Text(if (isDegraded) "Retry Check" else "Retry Connect")
                            }
                            if (isDegraded) {
                                TextButton(
                                    onClick = onMainButtonClick,
                                    modifier = Modifier.testTag("degraded_disconnect_button")
                                ) {
                                    Text("Disconnect")
                                }
                            }
                        }
                    }
                }
            }

            // Selected Profile Card (masks locked metadata)
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("selected_profile_card")
                    .clickable(onClick = onOpenProfiles),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (selectedProfile?.isLocked == true) Icons.Rounded.Lock else Icons.Rounded.SettingsEthernet,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = selectedProfile?.displayTitle() ?: "No profile configured",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = selectedProfile?.displaySubtitle() ?: "Tap to add an SSH server profile",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(
                        onClick = onOpenProfiles,
                        modifier = Modifier.testTag("change_profile_button")
                    ) {
                        Text(if (selectedProfile == null) "Add" else "Switch")
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // Live session stats row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile(
                    icon = Icons.Rounded.Timer,
                    label = "Session",
                    value = if (isActiveSession) FormatUtils.formatDuration(liveStats.durationSeconds) else "00:00:00",
                    subLabel = if (snapshot.sessionResumed) "Resumed" else "New",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    icon = Icons.Rounded.ArrowDownward,
                    label = "Download",
                    value = FormatUtils.formatRate(if (isActiveSession) liveStats.downloadRateBps else 0L),
                    subLabel = FormatUtils.formatBytes(liveStats.totalDownloadedBytes),
                    tint = vpnColors.downloadSeries,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    icon = Icons.Rounded.ArrowUpward,
                    label = "Upload",
                    value = FormatUtils.formatRate(if (isActiveSession) liveStats.uploadRateBps else 0L),
                    subLabel = FormatUtils.formatBytes(liveStats.totalUploadedBytes),
                    tint = vpnColors.uploadSeries,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.height(16.dp))

            // OS VPN settings shortcut + honest always-on note
            OutlinedButton(
                onClick = onOpenVpnSettings,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("open_vpn_settings_button"),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Android VPN Settings (Always-on / Block without VPN)")
            }

            Spacer(Modifier.height(8.dp))
            Text(
                text = "Connected state requires a verified HTTPS health check routed through the SSH tunnel. Standard SSH direct-tcpip supports TCP + DNS-over-TCP only; non-DNS UDP is dropped and counted.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
    }
}

@Composable
private fun CapabilityBadge(label: String, accent: Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = accent.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f))
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = accent,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            maxLines = 1
        )
    }
}

@Composable
private fun MetricTile(
    icon: ImageVector,
    label: String,
    value: String,
    subLabel: String,
    tint: Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
