package com.zhuli.assistant.ui.screens

import android.content.Context
import android.graphics.drawable.Drawable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.zhuli.assistant.core.data.repository.SourceTypes
import com.zhuli.assistant.source.InstalledAppInfo
import com.zhuli.assistant.source.InstalledAppsProvider
import com.zhuli.assistant.source.SourceAccessManager
import com.zhuli.assistant.source.SourceAccessPolicy
import com.zhuli.assistant.ui.AppUiState

fun sourceLabel(type: String): String = when (type) {
    SourceTypes.NOTIFICATION -> "通知"
    SourceTypes.SMS -> "短信"
    SourceTypes.SHARE -> "分享/链接"
    SourceTypes.CALENDAR -> "日历"
    SourceTypes.LOCATION -> "位置"
    SourceTypes.HEALTH -> "健康数据"
    SourceTypes.CONTACTS -> "联系人"
    SourceTypes.CALL_LOG -> "通话记录元数据"
    SourceTypes.APP_USAGE -> "App 使用情况"
    SourceTypes.FILE -> "用户选择文件"
    else -> type
}

/**
 * 数据来源开关/保留期/API 处理授权/通知白名单。所有来源默认关闭，用户逐项授权；
 * 撤销只停止后续采集，不清历史（清理由 SourceRepository.softDelete/保留期维护执行）。
 *
 * 单一入口：内部委托给 [SourcesAndPermissionsSection]（权限中心 + 一键开启 + 同步 + 白名单）。
 * 旧调用方（SettingsScreen 现有三参调用）保持兼容：新回调均带默认值。
 */
@Composable
fun SourceSettingsCard(
    state: AppUiState,
    onUpdateSource: (String, Boolean?, Boolean?, Int?) -> Unit,
    onSetNotificationAllowed: (String, String?, Boolean) -> Unit,
    onSyncSource: (Context, String) -> Unit = { _, _ -> },
    onSyncAll: (Context) -> Unit = { _ -> },
    onSeedNotificationRules: (List<InstalledAppInfo>) -> Unit = {},
    onRefreshAccess: (Context) -> Unit = {},
) {
    SourcesAndPermissionsSection(
        state = state,
        onUpdateSource = onUpdateSource,
        onSetNotificationAllowed = onSetNotificationAllowed,
        onSyncSource = onSyncSource,
        onSyncAll = onSyncAll,
        onSeedNotificationRules = onSeedNotificationRules,
        onRefreshAccess = onRefreshAccess,
    )
}

/**
 * 权限与数据来源主区（供 lead 放入设置子页；也可直接替换 [SourceSettingsCard] 的实现）。
 *
 * 注意：本组件渲染在 SettingsScreen 的 LazyColumn item 内，禁止嵌套 LazyColumn/verticalScroll；
 * 应用白名单用普通 Column + 最多 [NOTIFICATION_LIST_MAX_ROWS] 行 + 搜索过滤。
 */
@Composable
fun SourcesAndPermissionsSection(
    state: AppUiState,
    onUpdateSource: (String, Boolean?, Boolean?, Int?) -> Unit,
    onSetNotificationAllowed: (String, String?, Boolean) -> Unit,
    onSyncSource: (Context, String) -> Unit,
    onSyncAll: (Context) -> Unit,
    onSeedNotificationRules: (List<InstalledAppInfo>) -> Unit,
    onRefreshAccess: (Context) -> Unit,
) {
    val context = LocalContext.current

    // 进入页面与从系统设置/授权页返回时刷新权限状态（授权 launcher 回调后也会主动刷新）。
    LaunchedEffect(Unit) { onRefreshAccess(context) }
    // ComponentActivity 即 LifecycleOwner：直接观察 ON_RESUME，避免依赖特定版本的 LocalLifecycleOwner。
    val lifecycle = (context as? androidx.lifecycle.LifecycleOwner)?.lifecycle
    DisposableEffect(lifecycle) {
        if (lifecycle == null) {
            onDispose { }
        } else {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) onRefreshAccess(context)
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
    }

    // launcher 回调只写状态 holder；开启逻辑放 LaunchedEffect，避免回调捕获过期 composition 参数。
    // grantRound 保证「拒绝」也触发一次刷新（grantedNow 可能仍是空集）。
    var grantedNow by remember { mutableStateOf<Set<String>>(emptySet()) }
    var grantRound by remember { mutableStateOf(0) }
    var requestTargetTypes by remember { mutableStateOf<List<String>>(emptyList()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        grantedNow = results.filterValues { it }.keys
        grantRound++
    }
    LaunchedEffect(grantRound) {
        if (grantedNow.isEmpty()) {
            onRefreshAccess(context)
            return@LaunchedEffect
        }
        // 一键开启：只开启本次请求且运行时权限已齐备的来源；特殊权限不代开。
        for (type in requestTargetTypes) {
            val info = state.sourceAccess[type] ?: continue
            if (SourceAccessPolicy.canBeEnabledAfterGrant(type, grantedNow, info.state)) {
                onUpdateSource(type, true, null, null)
            }
        }
        onRefreshAccess(context)
        grantedNow = emptySet()
    }

    // 开启来源前先取得授权：运行时权限走 launcher；特殊权限跳系统设置页。
    fun requestAccessFor(type: String) {
        val permissions = SourceAccessManager.runtimePermissions(context, type)
        requestTargetTypes = listOf(type)
        if (permissions.isNotEmpty()) {
            launcher.launch(permissions.toTypedArray())
        } else {
            SourceAccessManager.specialSettingsIntent(context, type)?.let { context.startActivity(it) }
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        SourcePermissionHubCard(
            state = state,
            context = context,
            onRequestOneClick = { types ->
                val permissions = SourceAccessPolicy.oneClickRuntimePermissions(
                    state.sourceAccess.values.toList(),
                )
                requestTargetTypes = types
                if (permissions.isNotEmpty()) launcher.launch(permissions.toTypedArray())
            },
            onRefreshAccess = onRefreshAccess,
        )
        Spacer(Modifier.height(12.dp))
        SourceRowsCard(
            state = state,
            context = context,
            onRequestAccess = { requestAccessFor(it) },
            onUpdateSource = onUpdateSource,
            onSyncSource = onSyncSource,
            onSyncAll = onSyncAll,
        )
        Spacer(Modifier.height(12.dp))
        NotificationWhitelistCard(
            state = state,
            context = context,
            onSetNotificationAllowed = onSetNotificationAllowed,
            onSeedNotificationRules = onSeedNotificationRules,
        )
    }
}

/** 顶部「权限与一键开启」卡：各来源状态 + 一键申请运行时权限 + 特殊设置入口 + 刷新。 */
@Composable
private fun SourcePermissionHubCard(
    state: AppUiState,
    context: Context,
    onRequestOneClick: (List<String>) -> Unit,
    onRefreshAccess: (Context) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth().testTag("source_permission_hub")) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("权限与一键开启", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "运行时权限可一键申请；通知监听与使用情况访问是系统特殊权限，只能跳转设置页开启。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            SourceAccessPolicy.HUB_ORDER.forEach { type ->
                val info = state.sourceAccess[type]
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(sourceLabel(type), style = MaterialTheme.typography.bodyLarge)
                        val detail = when (info?.state) {
                            SourceAccessPolicy.SourceAccessState.READY -> "已就绪"
                            SourceAccessPolicy.SourceAccessState.NEEDS_RUNTIME_PERMISSION ->
                                "缺少 ${info?.missingRuntimePermissions?.size ?: 0} 项运行时权限"
                            SourceAccessPolicy.SourceAccessState.NEEDS_SPECIAL_SETTINGS -> "需要系统特殊设置"
                            SourceAccessPolicy.SourceAccessState.UNAVAILABLE -> "暂不可用"
                            null -> "检测中…"
                        }
                        Text(
                            detail,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    when (info?.state) {
                        SourceAccessPolicy.SourceAccessState.NEEDS_SPECIAL_SETTINGS -> {
                            val intent = SourceAccessManager.specialSettingsIntent(context, type)
                            if (intent != null) {
                                OutlinedButton(
                                    onClick = { context.startActivity(intent) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                ) {
                                    Text("打开设置", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                        else -> Text(
                            info?.statusText ?: "",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (info?.state == SourceAccessPolicy.SourceAccessState.READY) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        val types = state.sourceAccess.values
                            .filter { it.state == SourceAccessPolicy.SourceAccessState.NEEDS_RUNTIME_PERMISSION }
                            .map { it.sourceType }
                        onRequestOneClick(types)
                    },
                    enabled = state.sourceAccess.isNotEmpty(),
                    modifier = Modifier.weight(1f).testTag("source_permission_oneclick"),
                ) {
                    Text("一键申请运行时权限")
                }
                OutlinedButton(
                    onClick = { onRefreshAccess(context) },
                    modifier = Modifier.weight(1f).testTag("source_refresh_permissions"),
                ) {
                    Text("刷新权限状态")
                }
            }
            // 提醒可选能力：精确闹钟单独提示，不阻塞来源开启。
            SourceAccessManager.exactAlarmIntent(context)?.let { intent ->
                Spacer(Modifier.height(4.dp))
                OutlinedButton(
                    onClick = { context.startActivity(intent) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                ) {
                    Text("提醒：精确闹钟权限（如需准点提醒）", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

/** 最近同步状态展示用的本地短时间格式；只用于 UI，不落库。 */
private fun formatSourceSyncTime(millis: Long): String =
    java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(millis))

/** 「数据来源」区：开关（未授权先申请）+ API 授权 + 保留期 + 立即同步。 */
@Composable
private fun SourceRowsCard(
    state: AppUiState,
    context: Context,
    onRequestAccess: (String) -> Unit,
    onUpdateSource: (String, Boolean?, Boolean?, Int?) -> Unit,
    onSyncSource: (Context, String) -> Unit,
    onSyncAll: (Context) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth().testTag("source_settings")) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("数据来源", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "当前本地有效来源 ${state.sourceSummary.totalActive} 条。各来源默认关闭，按需开启并授予 Android 权限；关闭后适配器立即停止采集，诊断日志不保存正文。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            // 固定来源顺序，避免数据库查询顺序导致页面与一键开启测试不稳定。
            val orderedConfigs = state.sourceConfigs.sortedBy {
                val index = SourceAccessPolicy.HUB_ORDER.indexOf(it.sourceType)
                if (index < 0) Int.MAX_VALUE else index
            }
            orderedConfigs.forEach { config ->
                Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    val info = state.sourceAccess[config.sourceType]
                    val ready = info?.state == SourceAccessPolicy.SourceAccessState.READY
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(sourceLabel(config.sourceType), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "${config.sourceType} · 已存 ${state.sourceSummary.byType[config.sourceType] ?: 0} 条",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = config.enabled,
                            onCheckedChange = { desired ->
                                if (!desired) {
                                    onUpdateSource(config.sourceType, false, null, null)
                                } else if (ready) {
                                    onUpdateSource(config.sourceType, true, null, null)
                                } else {
                                    // 未授权不代开：先申请运行时权限（特殊权限跳设置页）。
                                    onRequestAccess(config.sourceType)
                                }
                            },
                            modifier = Modifier.testTag("source_enabled_${config.sourceType}"),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("允许云端 API 处理", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Switch(
                            checked = config.allowApiProcessing,
                            onCheckedChange = {
                                if (config.enabled && ready) onUpdateSource(config.sourceType, null, it, null)
                            },
                            enabled = config.enabled && ready,
                            modifier = Modifier.testTag("source_api_${config.sourceType}"),
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("保留", style = MaterialTheme.typography.bodySmall)
                        listOf(7, 30, 90).forEach { days ->
                            FilterChip(
                                selected = config.retentionDays == days,
                                onClick = { onUpdateSource(config.sourceType, null, null, days) },
                                label = { Text("${days}天") },
                            )
                        }
                    }
                    if (!ready && info != null && config.sourceType != SourceTypes.HEALTH) {
                        Text(
                            "需先完成上方授权（运行时权限或系统特殊设置），授权返回后自动刷新。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (SourceAccessPolicy.isBatchSyncable(config.sourceType)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Button(
                                onClick = { onSyncSource(context, config.sourceType) },
                                enabled = config.enabled && ready && !state.sourceSyncBusy,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.testTag("source_sync_${config.sourceType}"),
                            ) {
                                Text("立即同步", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        val syncStatus = state.sourceSyncStatuses[config.sourceType]
                        if (syncStatus == null) {
                            Text(
                                "尚未同步",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("source_last_success_${config.sourceType}"),
                            )
                        } else {
                            Text(
                                syncStatus.lastSuccessAt?.let {
                                    "最近成功同步：${formatSourceSyncTime(it)}（入库 ${syncStatus.lastSuccessCreated} 条）"
                                } ?: "尚无成功同步记录",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("source_last_success_${config.sourceType}"),
                            )
                            val attemptSucceeded = syncStatus.lastCode == SourceAccessPolicy.SyncCodes.SYNC_OK ||
                                syncStatus.lastCode == SourceAccessPolicy.SyncCodes.SYNC_EMPTY
                            if (!attemptSucceeded) {
                                Text(
                                    "最近同步失败：${formatSourceSyncTime(syncStatus.lastAttemptAt)} · " +
                                        SourceAccessPolicy.outcomeMessage(syncStatus.lastCode, syncStatus.lastCreated),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.testTag("source_last_failure_${config.sourceType}"),
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { onSyncAll(context) },
                enabled = !state.sourceSyncBusy,
                modifier = Modifier.fillMaxWidth().testTag("source_sync_all"),
            ) {
                Text("同步全部已开启来源")
            }
            state.sourceSyncMessage?.takeIf { it.isNotBlank() }?.let { message ->
                Spacer(Modifier.height(4.dp))
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 「通知来源白名单」卡：真实安装应用列表（LAUNCHER 查询）+ 搜索 + 开关；无嵌套滚动容器。 */
@Composable
private fun NotificationWhitelistCard(
    state: AppUiState,
    context: Context,
    onSetNotificationAllowed: (String, String?, Boolean) -> Unit,
    onSeedNotificationRules: (List<InstalledAppInfo>) -> Unit,
) {
    var apps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    // 修复白名单只显示前 30 个且无法看到其余应用：改为分页加载（每次 +30），搜索时从全部应用里筛。
    var visibleLimit by remember { mutableIntStateOf(NOTIFICATION_LIST_MAX_ROWS) }

    LaunchedEffect(Unit) {
        val loadedApps = InstalledAppsProvider.load(context)
        apps = loadedApps
        loaded = true
        val known = state.notificationRules.map { it.packageName }.toSet()
        if (loadedApps.any { it.packageName !in known }) onSeedNotificationRules(loadedApps)
    }

    Card(modifier = Modifier.fillMaxWidth().testTag("notification_app_list")) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("通知来源白名单（已安装应用）", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            if (!loaded) {
                Text("正在读取已安装应用…", style = MaterialTheme.typography.bodySmall)
                return@Column
            }
            if (apps.isEmpty()) {
                Text(
                    "未查询到带桌面入口的应用（Android 11+ 需清单 <queries> 过滤；若仍不可见，可手动输入包名加入）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        visibleLimit = NOTIFICATION_LIST_MAX_ROWS
                    },
                    label = { Text("搜索应用名称 / 包名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("notification_app_search"),
                )
                Spacer(Modifier.height(6.dp))
                val matched = SourceAccessPolicy.filterAndSortApps(apps, query)
                val visible = matched.take(visibleLimit)
                Text(
                    "共 ${apps.size} 个应用，符合 ${matched.size} 个，当前显示 ${visible.size} 个",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("notification_app_count"),
                )
                Spacer(Modifier.height(4.dp))
                visible.forEach { app ->
                    val rule = state.notificationRules.firstOrNull { it.packageName == app.packageName }
                    val enabled = rule?.enabled ?: SourceAccessPolicy.defaultNotificationAllowed(
                        app.packageName,
                        com.zhuli.assistant.platform.capture.DefaultPackageAllowlist.DEFAULT_PACKAGES,
                        com.zhuli.assistant.platform.capture.DefaultPackageAllowlist.SYSTEM_PACKAGES,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        AppIcon(packageName = app.packageName, modifier = Modifier.size(36.dp))
                        Spacer(Modifier.size(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(app.label, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                            Text(
                                app.packageName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        Switch(
                            checked = enabled,
                            onCheckedChange = { onSetNotificationAllowed(app.packageName, app.label, it) },
                        )
                    }
                }
                if (matched.size > visible.size) {
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = { visibleLimit += NOTIFICATION_LIST_MAX_ROWS },
                        modifier = Modifier.fillMaxWidth().testTag("notification_app_load_more"),
                    ) {
                        Text("显示更多应用（剩余 ${matched.size - visible.size} 个）")
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            var packageName by remember { mutableStateOf("") }
            var label by remember { mutableStateOf("") }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = packageName,
                    onValueChange = { packageName = it },
                    label = { Text("应用包名（手动添加）") },
                    singleLine = true,
                    modifier = Modifier.weight(1f).testTag("notification_pkg_input"),
                )
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("显示名") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = {
                    if (packageName.isNotBlank()) {
                        onSetNotificationAllowed(packageName, label, true)
                        packageName = ""
                        label = ""
                    }
                },
                enabled = packageName.isNotBlank(),
                modifier = Modifier.testTag("notification_pkg_add"),
            ) {
                Text("加入/启用此来源")
            }
        }
    }
}

/** 应用图标：失败时退化为首字母圆块（不把 Drawable 存进 StateFlow）。 */
@Composable
private fun AppIcon(packageName: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val bitmap = remember(packageName) {
        runCatching {
            val icon: Drawable = context.packageManager.getApplicationIcon(packageName)
            icon.toBitmap()
        }.getOrNull()
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            modifier = modifier,
        )
    } else {
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = packageName.firstOrNull()?.uppercase()?.toString() ?: "?",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

private const val NOTIFICATION_LIST_MAX_ROWS = 30
