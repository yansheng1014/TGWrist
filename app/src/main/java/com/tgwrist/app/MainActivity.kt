package com.tgwrist.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import androidx.wear.compose.navigation.rememberSwipeDismissableNavHostState
import androidx.work.WorkManager
import com.tgwrist.app.data.AlertDialogItem
import com.tgwrist.app.data.SharedMessageInfoKey
import com.tgwrist.app.runtime.CALL_STATE_NONE
import com.tgwrist.app.runtime.Config
import com.tgwrist.app.runtime.GlobalEventBus
import com.tgwrist.app.runtime.OPEN_CALL_PAGE
import com.tgwrist.app.runtime.TdLibInitManage
import com.tgwrist.app.runtime.TgCallManager
import com.tgwrist.app.runtime.TgClient
import com.tgwrist.app.runtime.UserManager
import com.tgwrist.app.ui.AboutScreen
import com.tgwrist.app.ui.CallScreen
import com.tgwrist.app.ui.Destinations
import com.tgwrist.app.ui.DownloadsCacheScreen
import com.tgwrist.app.ui.IMGViewScreen
import com.tgwrist.app.ui.MediaPickerScreen
import com.tgwrist.app.ui.PasscodeLockScreen
import com.tgwrist.app.ui.PasscodeMode
import com.tgwrist.app.ui.TestScreen
import com.tgwrist.app.ui.TextViewScreen
import com.tgwrist.app.ui.VideoPlayerScreen
import com.tgwrist.app.ui.chat.ChatScreen
import com.tgwrist.app.ui.chat.MessageCommentsScreen
import com.tgwrist.app.ui.login.SplashLoginScreen
import com.tgwrist.app.ui.main.SplashMainScreen
import com.tgwrist.app.ui.message.info.MessageInfo
import com.tgwrist.app.ui.settings.AddProxyScreen
import com.tgwrist.app.ui.settings.NetworkSettingsScreen
import com.tgwrist.app.ui.settings.PasscodeSettingsScreen
import com.tgwrist.app.ui.settings.SplashSettingsScreen
import com.tgwrist.app.ui.theme.TGWristTheme
import com.tgwrist.app.utils.GlobalAppState
import com.tgwrist.app.utils.LocalGlobalAppState
import com.tgwrist.app.utils.MainViewModel
import com.tgwrist.app.utils.WifiNetworkRequester
import com.tgwrist.app.utils.getAppVersion
import com.tgwrist.app.utils.handleUrlNavigation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi
import kotlin.time.Duration.Companion.milliseconds
import androidx.core.content.edit

class MainActivity : ComponentActivity() {
    private lateinit var prefs: SharedPreferences
    private val viewModel: MainViewModel by viewModels()
    private var pendingOpenChatId by mutableLongStateOf(-1L)
    private var openCallPage by mutableStateOf(false)
    private var pendingDeepLinkUrl by mutableStateOf<String?>(null)
    private lateinit var wifiRequester: WifiNetworkRequester // 声明一个 wifiRequester 属性，但不初始化
    private var backgroundedAtElapsedMs: Long = 0L
    private var screenOffAtElapsedMs: Long = 0L
    private var pendingImmediateLockOnWake: Boolean = false
    private var screenOffReceiverRegistered = false

    private fun checkTimeoutAndLock(sinceElapsedMs: Long) {
        if (sinceElapsedMs <= 0L) return
        val elapsedMs = SystemClock.elapsedRealtime() - sinceElapsedMs
        val timeoutMs = Config.passcodeAutoLockMinutes * 60_000L
        if (elapsedMs >= timeoutMs) {
            Config.lockAppIfEnabled()
        }
    }

    private fun evaluatePendingLockOnReturn() {
        if (pendingImmediateLockOnWake) {
            pendingImmediateLockOnWake = false
            screenOffAtElapsedMs = 0L
            backgroundedAtElapsedMs = 0L
            Config.lockAppIfEnabled()
            return
        }
        if (backgroundedAtElapsedMs > 0L) {
            checkTimeoutAndLock(backgroundedAtElapsedMs)
            backgroundedAtElapsedMs = 0L
        }
        if (screenOffAtElapsedMs > 0L) {
            checkTimeoutAndLock(screenOffAtElapsedMs)
            screenOffAtElapsedMs = 0L
        }
    }

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    // 息屏瞬间绝不修改 UI 弹出密码界面（避免打断/阻挡系统正常黑屏息屏）！
                    // 仅静默记录息屏时间戳或待亮屏上锁标记，等下次亮屏/回前台再判定。
                    if (Config.isPasscodeLockEnabled && Config.hasPasscode()) {
                        if (Config.passcodeLockOnScreenOff) {
                            pendingImmediateLockOnWake = true
                        } else if (screenOffAtElapsedMs == 0L) {
                            screenOffAtElapsedMs = SystemClock.elapsedRealtime()
                        }
                    }
                }
                Intent.ACTION_SCREEN_ON -> {
                    evaluatePendingLockOnReturn()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingOpenChatId = intent.getLongExtra("chatId", -1L)
        if (intent.getBooleanExtra("openCallPage", false)) openCallPage = true
        if (intent.action == Intent.ACTION_VIEW) {
            intent.dataString?.let { pendingDeepLinkUrl = it }
        }
    }

    override fun onDestroy() {
        Config.isMainActivityAlive = false
        Config.isMainActivityOnFront = false
        // 仅标记离线，不在 Activity 销毁/划后台时强行调用 TgClient.close()：
        // 1) 避免划后台瞬间 TDLib 同步刷盘与三星 Watch 后台冻结/查杀撞车导致进程卡死在内核 D 状态；
        // 2) 避免进程复用热启动时新旧两个 TDLib C++ 实例并发争抢同一个 SQLite 数据库文件锁。
        if (TgCallManager.callState.value == CALL_STATE_NONE) {
            TgClient.send(TdApi.SetOption("online", TdApi.OptionValueBoolean(false)))
        }
        if (::wifiRequester.isInitialized) {
            wifiRequester.release()
        }
        if (screenOffReceiverRegistered) {
            runCatching { unregisterReceiver(screenOffReceiver) }
            screenOffReceiverRegistered = false
        }
        super.onDestroy()
    }

    override fun onPause() {
        super.onPause()
        Config.isMainActivityOnFront = false
    }

    override fun onResume() {
        super.onResume()
        Config.isMainActivityOnFront = true
    }

    override fun onStart() {
        super.onStart()
        Config.isMainActivityOnFront = true
        evaluatePendingLockOnReturn()
        TgClient.send(TdApi.SetOption("online", TdApi.OptionValueBoolean(true)))
    }

    override fun onStop() {
        super.onStop()
        Config.isMainActivityOnFront = false
        backgroundedAtElapsedMs = SystemClock.elapsedRealtime()
        TgClient.send(TdApi.SetOption("online", TdApi.OptionValueBoolean(false)))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // 初始化启动页
        val splashScreen = installSplashScreen()
        // 设置停留条件 (Condition)
        splashScreen.setKeepOnScreenCondition {
            // 只要 isLoading.value 是 true，就会一直显示启动图标
            viewModel.isLoading.value
        }

        super.onCreate(savedInstanceState)

        Config.isMainActivityAlive = true
        Config.isMainActivityOnFront = true

        // 监听息屏/亮屏广播，区分真正息屏与 AOD 变暗
        if (!screenOffReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenOffReceiver, filter, RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(screenOffReceiver, filter)
            }
            screenOffReceiverRegistered = true
        }

        // 将 WorkManager 初始化与 WiFi 请求移至 IO 线程，避免冷启动主线程 SQLite/系统服务阻塞
        val appContext = applicationContext
        wifiRequester = WifiNetworkRequester(this)
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                WorkManager.getInstance(appContext).cancelUniqueWork("notification_processing")
            }
            runCatching {
                val wifiManager = appContext.getSystemService(WifiManager::class.java)
                if (wifiManager?.isWifiEnabled == true) {
                    wifiRequester.requestWifi(
                        onAvailable = { _ -> },
                        onUnavailable = { }
                    )
                }
            }
        }

        // 版本更新检查：如果版本更新了，可以在这里执行一些一次性的更新逻辑
        prefs = getSharedPreferences("MainActivity", MODE_PRIVATE)
        val currentVersion = getAppVersion()
        if (prefs.getString("appVersion", null) != currentVersion) {
            prefs.edit { putString("appVersion", currentVersion) }
        }

        // 赋值传入的chatId
        pendingOpenChatId = intent?.getLongExtra("chatId", -1L) ?: -1L
        openCallPage = intent?.getBooleanExtra("openCallPage", false) ?: false
        if (intent?.action == Intent.ACTION_VIEW) {
            pendingDeepLinkUrl = intent?.dataString
        }

        // 让 Activity 能够在锁屏上显示，并点亮手表的屏幕
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }

        setContent {
            //val coroutineScope = rememberCoroutineScope()
            val navController = rememberSwipeDismissableNavController()
            val swipeState = rememberSwipeDismissableNavHostState()
            val lifecycleOwner = LocalLifecycleOwner.current
            val context = LocalContext.current
            val isCalling by TgCallManager.callState.collectAsState()
            val isAppLocked by Config.isAppLockedFlow.collectAsState()

            // 初始化“数据共享区域”
            val appState = remember { GlobalAppState() }
            appState.navController = navController
            // 获取当前用户信息
            val userInfo = UserManager.getActiveUser()

            // 全局对话框宿主状态：任意非 Composable 代码可通过 GlobalEventBus.send(AlertDialogItem(...)) 弹窗
            var isShowGlobalDialog by remember { mutableStateOf(false) }
            var globalDialogItem by remember { mutableStateOf(AlertDialogItem()) }

            // 获取是否打开预先传入会话
            var consumedChatId by rememberSaveable { mutableLongStateOf(-1L) }

            LaunchedEffect(isCalling) {
                // 通话进行中：保持屏幕常亮、允许锁屏上方显示并点亮屏幕，方便用户随时操作
                // 非通话状态：移除这些标志，遵循正常的息屏 / 锁屏行为
                val flags = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                        WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                if (isCalling != CALL_STATE_NONE) {
                    window.addFlags(flags)
                } else {
                    window.clearFlags(flags)
                }
            }

            LaunchedEffect(pendingOpenChatId, userInfo) {
                val chatId = pendingOpenChatId
                if (userInfo != null && chatId != -1L && chatId != consumedChatId) {
                    consumedChatId = chatId
                    pendingOpenChatId = -1L
                    intent.removeExtra("chatId")
                    navController.navigate(Destinations.chat(chatId))
                }
            }

            LaunchedEffect(Unit) {
                TdLibInitManage.navigateEvent.collect { navigationAction ->
                    // 把前台安全的 navController 交给这个动作去执行
                    navigationAction(navController)
                }
            }

            // tdlib 心跳（45s 间隔，远小于服务端 5 分钟在线超时，避免蓝牙射频每 10s 频繁唤醒导致手表发热耗电）
            LaunchedEffect(lifecycleOwner) {
                lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    while (isActive) {
                        delay(45_000.milliseconds)
                        TgClient.send(TdApi.SetOption("online", TdApi.OptionValueBoolean(true)))
                    }
                }
            }

            LaunchedEffect(openCallPage) {
                if (openCallPage) {
                    openCallPage = false
                    intent.removeExtra("openCallPage")
                    navController.navigate(Destinations.CALL) {
                        // 如果目标页面已经在栈顶，则不会重新创建和打开新页面
                        launchSingleTop = true
                    }
                }
            }

            // 处理 tg:// 等深链接跳转
            LaunchedEffect(pendingDeepLinkUrl, userInfo) {
                val url = pendingDeepLinkUrl
                if (userInfo != null && url != null) {
                    pendingDeepLinkUrl = null
                    intent.data = null
                    handleUrlNavigation(url, context, navController)
                }
            }

            LaunchedEffect(Unit) {
                GlobalEventBus.subscribe<String>(
                    scope = this,
                    lifecycleOwner = lifecycleOwner
                ) { event ->
                    // 处理打开通话页面事件
                    if (event == OPEN_CALL_PAGE) {
                        navController.navigate(Destinations.CALL) {
                            // 如果目标页面已经在栈顶，则不会重新创建和打开新页面
                            launchSingleTop = true
                        }
                    }
                }
            }

            // 订阅全局对话框事件：任意代码 GlobalEventBus.send(AlertDialogItem(...)) 即可弹窗
            LaunchedEffect(Unit) {
                GlobalEventBus.subscribe<AlertDialogItem>(
                    scope = this,
                    lifecycleOwner = lifecycleOwner
                ) { item ->
                    globalDialogItem = item
                    isShowGlobalDialog = true
                }
            }

            // Routes和UI
            TGWristTheme {
                // 注入数据共享
                CompositionLocalProvider(LocalGlobalAppState provides appState) {
                    // 全局对话框宿主：覆盖在所有页面之上，由 GlobalEventBus.send(AlertDialogItem(...)) 触发
                    AlertDialog(
                        visible = isShowGlobalDialog,
                        onDismissRequest = {
                            globalDialogItem.onDismissRequest()
                            isShowGlobalDialog = false
                        },
                        confirmButton = {
                            AlertDialogDefaults.ConfirmButton(
                                onClick = {
                                    globalDialogItem.confirmButton()
                                    isShowGlobalDialog = false
                                }
                            )
                        },
                        title = globalDialogItem.title,
                        modifier = globalDialogItem.modifier,
                        icon = globalDialogItem.icon,
                        text = globalDialogItem.text,
                        verticalArrangement = globalDialogItem.verticalArrangement,
                        contentPadding = globalDialogItem.contentPadding ?: if (globalDialogItem.icon != null) {
                            AlertDialogDefaults.confirmDismissWithIconContentPadding()
                        } else {
                            AlertDialogDefaults.confirmDismissContentPadding()
                        },
                        properties = globalDialogItem.properties,
                        content = globalDialogItem.content,
                    )

                    // Wear 的 curved layout 使用 lookahead 测量；SharedTransitionLayout
                    // 在页面切换时会让 CurvedLayout 的节点短暂失配，触发
                    // “LayoutNode not found in RectList”。导航宿主不需要该实验性包装。
                    Box(modifier = Modifier.fillMaxSize()) {
                        SwipeDismissableNavHost(
                            navController = navController,
                            state = swipeState,
                            startDestination = if (userInfo == null) Destinations.LOGIN else Destinations.HOME,
                            userSwipeEnabled = !isAppLocked
                        ) {

                            // 登录页面
                            composable(Destinations.LOGIN) {
                                SplashLoginScreen()
                            }

                            // 主页
                            composable(Destinations.HOME) {
                                SplashMainScreen()
                            }

                            // 关于
                            composable(Destinations.ABOUT) {
                                AboutScreen()
                            }

                            // 网络设置
                            composable(Destinations.NETWORK) {
                                NetworkSettingsScreen()
                            }

                            // 添加代理
                            composable(Destinations.ADD_PROXY) {
                                AddProxyScreen()
                            }

                            // 密码锁设置
                            composable(Destinations.PASSCODE_SETTINGS) {
                                PasscodeSettingsScreen()
                            }

                            // 下载与缓存文件管理
                            composable(Destinations.DOWNLOADS_CACHE) {
                                DownloadsCacheScreen()
                            }

                            // 消息评论区
                            composable(
                                route = Destinations.MESSAGE_COMMENTS,
                                arguments = listOf(
                                    navArgument("chatId") { type = NavType.LongType },
                                    navArgument("messageId") { type = NavType.LongType },
                                    navArgument("targetCommentId") {
                                        type = NavType.LongType
                                        defaultValue = 0L
                                    }
                                )
                            ) { backStackEntry ->
                                val chatId = backStackEntry.arguments?.getLong("chatId") ?: return@composable
                                val messageId = backStackEntry.arguments?.getLong("messageId") ?: return@composable
                                val targetCommentId = backStackEntry.arguments?.getLong("targetCommentId", 0L) ?: 0L
                                MessageCommentsScreen(
                                    sourceChatId = chatId,
                                    sourceMessageId = messageId,
                                    targetCommentId = targetCommentId
                                )
                            }

                            // 设置页面
                            composable(
                                route = Destinations.SETTINGS,
                                arguments = listOf(navArgument("index") { type = NavType.IntType })
                            ) { backStackEntry ->
                                val index = backStackEntry.arguments?.getInt("index") ?: 0
                                SplashSettingsScreen(index)
                            }

                            // 聊天页面
                            composable(
                                route = Destinations.CHAT,
                                arguments = listOf(
                                    navArgument("chatId") { type = NavType.LongType },
                                    navArgument("messageId") {
                                        type = NavType.LongType
                                        defaultValue = 0L
                                    }
                                ),
                            ) { backStackEntry ->
                                val chatId = backStackEntry.arguments?.getLong("chatId")
                                val messageId = backStackEntry.arguments?.getLong("messageId", 0L) ?: 0L
                                if (chatId != null) {
                                    ChatScreen(chatId = chatId, initialMessageId = messageId)
                                }
                            }

                            // 图片展示页面
                            composable(
                                route = Destinations.IMG_VIEW,
                                arguments = listOf(navArgument("path") { type = NavType.StringType }),
                            ) { backStackEntry ->
                                val path = backStackEntry.arguments?.getString("path")?.let { Uri.decode(it) }
                                IMGViewScreen(path)
                            }

                            // 视频播放页面
                            composable(
                                route = Destinations.VIDEO_VIEW,
                                arguments = listOf(
                                    navArgument("path") { type = NavType.StringType },
                                    navArgument("pos") {
                                        type = NavType.LongType
                                        defaultValue = 0L
                                    }
                                ),
                            ) { backStackEntry ->
                                val path = backStackEntry.arguments?.getString("path")?.let { Uri.decode(it) }
                                val startPositionMs = backStackEntry.arguments?.getLong("pos", 0L) ?: 0L
                                VideoPlayerScreen(path, startPositionMs = startPositionMs)
                            }

                            // 文本展示页面
                            composable(
                                route = Destinations.TEXT_VIEW,
                                arguments = listOf(
                                    navArgument("text") {
                                        type = NavType.StringType
                                        nullable = true
                                        defaultValue = null
                                    },
                                    navArgument("textId") {
                                        type = NavType.LongType
                                        defaultValue = -1L
                                    }
                                ),
                            ) { backStackEntry ->
                                val text = backStackEntry.arguments?.getString("text")?.let { Uri.decode(it) }
                                val textId = backStackEntry.arguments
                                    ?.getLong("textId", -1L)
                                    ?.takeIf { it != -1L }
                                TextViewScreen(text, textId)
                            }

                            // 消息详情展示
                            composable(
                                route = Destinations.MESSAGE_INFO,
                                arguments = listOf(
                                    navArgument("chatId") { type = NavType.LongType },
                                    navArgument("key") { type = NavType.LongType },
                                    navArgument("showMsgsInfo") {
                                        type = NavType.BoolType
                                        defaultValue = true
                                    }
                                )
                            ) { backStackEntry ->
                                val chatId = backStackEntry.arguments?.getLong("chatId")
                                val showMsgsInfo = backStackEntry.arguments?.getBoolean("showMsgsInfo") ?: true
                                val key = backStackEntry.arguments?.getLong("key")
                                if (chatId == null || key == null) {
                                    return@composable
                                }
                                val sharedData = appState.sharedMessageInfo[SharedMessageInfoKey(chatId, key)]
                                if (sharedData == null) {
                                    LaunchedEffect(chatId, key) {
                                        navController.popBackStack()
                                    }
                                    return@composable
                                }
                                MessageInfo(chatId, sharedData.msgIdList, showMsgsInfo)
                            }

                            // 通话页面
                            composable(Destinations.CALL) {
                                CallScreen()
                            }

                            // 媒体选择器
                            composable(Destinations.MEDIA_PICKER) {
                                MediaPickerScreen()
                            }

                            // 测试页面
                            composable(Destinations.TEST) {
                                TestScreen()
                            }
                        }

                        // 原生 4 位数字密码锁全屏遮罩（通话进行中让出界面，通话结束后自动恢复锁定）
                        AnimatedVisibility(
                            visible = isAppLocked && isCalling == CALL_STATE_NONE,
                            enter = fadeIn(),
                            exit = fadeOut(),
                        ) {
                            PasscodeLockScreen(
                                mode = PasscodeMode.UNLOCK,
                                onSuccess = { Config.unlockApp() },
                            )
                        }
                    }
                }
            }
        }
    }
}
