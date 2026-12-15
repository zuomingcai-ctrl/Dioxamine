package io.github.rhythmcache.dioxamine.scrcpy

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ScreenShare
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.rhythmcache.dioxamine.R
import io.github.rhythmcache.dioxamine.adb.AdbViewModel
import io.github.rhythmcache.dioxamine.core.ConnectionState
import io.github.rhythmcache.dioxamine.core.DeviceConnection
import kotlinx.serialization.encodeToString

private class PhoneDragState {
    var key by mutableStateOf<String?>(null)
    var offsetY by mutableFloatStateOf(0f)
    var autoScroll by mutableFloatStateOf(0f)

    fun stop() {
        key = null
        offsetY = 0f
        autoScroll = 0f
    }
}

private val configSaver = Saver<ScrcpyConfig, String>(
    save = { it.toJson() },
    restore = { ScrcpyConfig.fromJson(it) }
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MirrorHome(adb: AdbViewModel, player: ScrcpyViewModel, onClassic: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("mirror_home", Context.MODE_PRIVATE) }
    var profiles by remember {
        mutableStateOf(runCatching {
            mirrorJson.decodeFromString<List<MirrorProfile>>(prefs.getString("profiles", null) ?: "[]")
        }.getOrDefault(emptyList()))
    }
    fun save(updated: List<MirrorProfile>) {
        prefs.edit().putString("profiles", mirrorJson.encodeToString(updated)).apply()
        profiles = updated
    }

    val request = player.request
    if (request != null) {
        // A manually entered network address acquires its identity on first connection.
        LaunchedEffect(request) {
            val saved = profiles.firstOrNull { it.deviceId == request.deviceId }
            if (saved != null && saved.uniqueId == null && request.uniqueId != null) {
                save(profiles.replaceProfile(saved.deviceId, saved.copy(uniqueId = request.uniqueId)))
            }
        }
        ScrcpyScreen(adb, player, quick = true)
        return
    }

    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<MirrorProfile?>(null) }
    if (editing != null) {
        val original = profiles.firstOrNull { it.deviceId == editing }
        ProfileEditor(
            original, profiles, adb.devices.values.filter { it.state is ConnectionState.Connected },
            onCancel = { editing = null },
            onSave = {
                save(profiles.replaceProfile(original?.deviceId, it))
                editing = null
            }
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.mirror_phones)) },
                actions = {
                    TextButton(onClick = onClassic) {
                        Icon(Icons.Default.Dashboard, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.mirror_classic))
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { editing = "" },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text(stringResource(R.string.mirror_add)) }
            )
        }
    ) { padding ->
        if (profiles.isEmpty()) {
            Column(
                Modifier.padding(padding).fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(Icons.AutoMirrored.Filled.ScreenShare, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.height(20.dp))
                Text(stringResource(R.string.mirror_empty), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.mirror_hint), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            val listState = rememberLazyListState()
            val drag = remember { PhoneDragState() }
            val profilesState = rememberUpdatedState(profiles)
            LaunchedEffect(drag.key) {
                while (drag.key != null) {
                    val amount = drag.autoScroll
                    if (amount != 0f) drag.offsetY += listState.scrollBy(amount)
                    kotlinx.coroutines.delay(16)
                }
            }
            LazyColumn(
                Modifier.padding(padding).fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(profiles, key = { it.deviceId }) { profile ->
                    val device = adb.devices[profile.deviceId]
                    val connected = device?.state is ConnectionState.Connected &&
                        profile.matches(device.id, device.uniqueId)
                    val dragging = drag.key == profile.deviceId
                    val dragOffset = if (dragging) drag.offsetY else 0f
                    val index = profiles.indexOfFirst { it.deviceId == profile.deviceId }
                    val blockClick = remember(profile.deviceId) { mutableStateOf(false) }
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateItem(placementSpec = if (dragging) snap() else spring())
                            .zIndex(if (dragging) 1f else 0f)
                            .graphicsLayer { translationY = dragOffset },
                        elevation = CardDefaults.cardElevation(defaultElevation = if (dragging) 8.dp else 1.dp)
                    ) {
                        Box {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .pointerInput(profile.deviceId) {
                                        if (profilesState.value.size < 2) return@pointerInput
                                        val edge = 72.dp.toPx()
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = {
                                                blockClick.value = true
                                                drag.key = profile.deviceId
                                                drag.offsetY = 0f
                                                drag.autoScroll = 0f
                                            },
                                            onDragEnd = { drag.stop() },
                                            onDragCancel = { drag.stop() },
                                            onDrag = { change, amount ->
                                                change.consume()
                                                drag.offsetY += amount.y
                                                val ordered = profilesState.value
                                                val from = ordered.indexOfFirst { it.deviceId == profile.deviceId }
                                                val itemsInfo = listState.layoutInfo.visibleItemsInfo
                                                val current = itemsInfo.firstOrNull { it.key == profile.deviceId }
                                                if (from < 0 || current == null) return@detectDragGesturesAfterLongPress
                                                val center = current.offset + current.size / 2f + drag.offsetY
                                                val neighbor = when {
                                                    center > current.offset + current.size -> from + 1
                                                    center < current.offset -> from - 1
                                                    else -> -1
                                                }
                                                if (neighbor in ordered.indices) {
                                                    val target = itemsInfo.firstOrNull { it.key == ordered[neighbor].deviceId }
                                                    if (target != null) {
                                                        val midpoint = target.offset + target.size / 2f
                                                        val crossed = if (neighbor > from) center > midpoint else center < midpoint
                                                        if (crossed) {
                                                            drag.offsetY -= (target.offset - current.offset)
                                                            save(ordered.moveItem(from, neighbor))
                                                        }
                                                    }
                                                }
                                                val top = current.offset + drag.offsetY
                                                val bottom = top + current.size
                                                drag.autoScroll = when {
                                                    top < edge && listState.canScrollBackward -> -36f
                                                    bottom > listState.layoutInfo.viewportEndOffset - edge && listState.canScrollForward -> 36f
                                                    else -> 0f
                                                }
                                            }
                                        )
                                    }
                                    .clickable {
                                        if (blockClick.value) blockClick.value = false
                                        else player.open(context, adb, profile)
                                    }
                                    .semantics {
                                        val actions = buildList {
                                            if (index > 0) add(CustomAccessibilityAction(context.getString(R.string.mirror_move_up)) {
                                                save(profilesState.value.moveItem(index, index - 1))
                                                true
                                            })
                                            if (index < profiles.lastIndex) add(CustomAccessibilityAction(context.getString(R.string.mirror_move_down)) {
                                                save(profilesState.value.moveItem(index, index + 1))
                                                true
                                            })
                                        }
                                        if (actions.isNotEmpty()) customActions = actions
                                    }
                                    .padding(start = 16.dp, top = 16.dp, end = 96.dp, bottom = 16.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        if (connected) Icons.AutoMirrored.Filled.ScreenShare else Icons.Default.PhoneAndroid,
                                        stringResource(if (connected) R.string.status_connected else R.string.status_disconnected),
                                        tint = if (connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(profile.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(profile.deviceId, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                val config = profile.config
                                val size = if (config.maxSize == 0) stringResource(R.string.res_auto) else "${config.maxSize}p"
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    "$size   ·   ${config.maxFps} FPS   ·   ${config.bitRateMbps} Mbps   ·   ${config.videoCodec.uppercase()}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Row(Modifier.align(Alignment.TopEnd)) {
                                IconButton(onClick = { editing = profile.deviceId }) {
                                    Icon(Icons.Default.Edit, stringResource(R.string.mirror_edit))
                                }
                                IconButton(onClick = { deleting = profile }) {
                                    Icon(Icons.Default.DeleteOutline, stringResource(R.string.btn_delete))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    deleting?.let { profile ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.mirror_delete, profile.name)) },
            confirmButton = {
                TextButton(onClick = {
                    save(profiles - profile)
                    deleting = null
                }) { Text(stringResource(R.string.btn_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.btn_cancel)) } }
        )
    }
    player.errorMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { player.errorMessage = null },
            title = { Text(stringResource(R.string.scrcpy_mirroring_failed)) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { player.errorMessage = null }) { Text(stringResource(R.string.btn_close)) }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileEditor(
    original: MirrorProfile?,
    profiles: List<MirrorProfile>,
    devices: List<DeviceConnection>,
    onCancel: () -> Unit,
    onSave: (MirrorProfile) -> Unit
) {
    BackHandler(onBack = onCancel)
    val context = LocalContext.current
    val initial = original?.deviceId?.let(NetworkTarget::parse)
    var name by rememberSaveable { mutableStateOf(original?.name.orEmpty()) }
    var host by rememberSaveable { mutableStateOf(initial?.host.orEmpty()) }
    var port by rememberSaveable { mutableStateOf(initial?.port?.toString() ?: "5555") }
    var usb by rememberSaveable { mutableStateOf(original?.deviceId?.takeIf { it.startsWith("usb:") }) }
    var tls by rememberSaveable { mutableStateOf(initial?.tls ?: false) }
    var config by rememberSaveable(stateSaver = configSaver) { mutableStateOf(original?.config ?: ScrcpyConfig()) }
    val target = NetworkTarget.parse((if (tls) "tls:" else "") + "${host.trim()}:${port.trim()}")
    val id = usb ?: target?.id
    val connection = devices.firstOrNull { it.id == id }
    val duplicate = id != original?.deviceId && profiles.any { it.deviceId == id }
    val error = when {
        duplicate -> stringResource(R.string.mirror_duplicate)
        usb == null && host.isNotBlank() && target == null -> stringResource(R.string.mirror_invalid_address)
        !config.videoEnabled -> stringResource(R.string.mirror_requires_video)
        else -> config.validate(connection?.apiLevel ?: 33).firstOrNull()
    }

    Scaffold(
        modifier = Modifier.imePadding(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (original == null) R.string.mirror_add else R.string.mirror_edit)) },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.btn_back))
                    }
                },
                actions = {
                    TextButton(
                        enabled = id != null && error == null,
                        onClick = {
                            if (id != null) {
                                val identity = connection?.uniqueId ?: original?.takeIf { it.deviceId == id }?.uniqueId
                                onSave(MirrorProfile(name.trim().ifEmpty { connection?.label ?: id }, id, config, identity))
                            }
                        }
                    ) { Text(stringResource(R.string.mirror_save)) }
                }
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Text(stringResource(R.string.mirror_target_hint), style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (usb != null || tls) {
                    AssistChip(onClick = { usb = null; tls = false }, label = { Text(stringResource(R.string.label_ip_address)) })
                }
                devices.forEach { device ->
                    FilterChip(
                        selected = device.id == id,
                        onClick = {
                            val network = NetworkTarget.parse(device.id)
                            usb = if (network == null) device.id else null
                            tls = network?.tls ?: false
                            host = network?.host.orEmpty()
                            port = network?.port?.toString() ?: "5555"
                            if (original == null) {
                                config = ScrcpyConfigStore.load(context, device.uniqueId ?: device.id) ?: ScrcpyConfig()
                            }
                        },
                        label = { Text("${device.label} · ${device.id}") }
                    )
                }
            }
            OutlinedTextField(
                name, { name = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(stringResource(R.string.mirror_name)) }
            )
            if (usb != null) {
                Text(usb.orEmpty(), Modifier.padding(vertical = 12.dp))
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        host, { host = it }, Modifier.weight(1f), singleLine = true,
                        label = { Text(stringResource(R.string.label_ip_address)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
                    )
                    OutlinedTextField(
                        port, { port = it }, Modifier.width(104.dp), singleLine = true,
                        label = { Text(stringResource(R.string.label_port)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Spacer(Modifier.height(20.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    ScrcpyOptions(connection, config, onConfigChange = { config = it })
                }
            }
        }
    }
}
