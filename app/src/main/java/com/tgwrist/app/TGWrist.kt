package com.tgwrist.app

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import androidx.lifecycle.LifecycleObserver
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.tgwrist.app.notification.Push
import com.tgwrist.app.runtime.ChatMessagesRepository
import com.tgwrist.app.runtime.ChatsRepository
import com.tgwrist.app.runtime.Config
import com.tgwrist.app.runtime.TgCallManager
import com.tgwrist.app.runtime.UserManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.thunderdog.challegram.voip.VoIP
import java.io.File

class TGWrist : Application(), LifecycleObserver, ImageLoaderFactory {
    // 伴生对象，相当于 Java 的 static
    companion object {
        // application 变量用于保存 Application 实例，提供全局访问
        private lateinit var application: Application
        fun getApplication(): Application = application

        // 使用 late init 延迟初始化，确保不为空
        @SuppressLint("StaticFieldLeak")
        lateinit var context: Context
            private set // 外部只读，内部可改

        // 应用级协程作用域：用于跨页面/脱离 Composable 生命周期仍需继续执行的任务
        val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        @Volatile
        private var voipInitialized = false
        private val voipInitLock = Any()

        /**
         * 按需加载通话（VoIP / WebRTC）原生库并初始化 VoIP 子系统。
         * 冷启动主线程不再同步加载 tgcallsjni / tgxjni 等重型库，大幅缩短进入 App 的等待时间。
         */
        fun ensureVoipInitialized() {
            if (voipInitialized) return
            synchronized(voipInitLock) {
                if (voipInitialized) return
                try {
                    System.loadLibrary("cryptox")
                    System.loadLibrary("sslx")
                    System.loadLibrary("leveldbjni")
                    System.loadLibrary("tgcallsjni")
                    System.loadLibrary("tgxjni")
                    VoIP.initialize(context)
                    voipInitialized = true
                } catch (e: Throwable) {
                    e.printStackTrace()
                }
            }
        }
    }

    override fun newImageLoader(): ImageLoader {
        // 针对 Wear OS / 三星 One UI Watch 内存限制优化 Coil：
        // 1. 限制内存缓存占比 15%，避免被系统后台策略激进查杀或频繁 GC；
        // 2. 开启 RGB_565，大幅降低不透明缩略图显存占用；
        // 3. 默认关闭 crossfade 减少手表 60Hz 合成器掉帧。
        return ImageLoader.Builder(this)
            .allowRgb565(true)
            .crossfade(false)
            .respectCacheHeaders(false)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.15)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "image_cache"))
                    .maxSizeBytes(32L * 1024L * 1024L)
                    .build()
            }
            .build()
    }

    override fun onCreate() {
        super.onCreate()
        application = this
        // 在应用启动时，将 applicationContext 赋值给静态变量
        context = applicationContext
        // 清理上次会话遗留的媒体选择器临时文件，避免 cacheDir/picker_share 无限膨胀
        applicationScope.launch(Dispatchers.IO) {
            clearPickerShareCache()
        }
        UserManager.init(this) // 初始化 UserManager
        ChatsRepository.init() // 初始化 ChatsRepository
        ChatMessagesRepository.init() // 初始化聊天消息仓库
        Config.init(this) // 初始化 Config
        Push.init() // 初始化消息通知全局单例
        TgCallManager.init() // 初始化通话管理器

        // 首屏渲染稳定后再在后台低优先级静默预热 VoIP 原生库，既不拖慢冷启动又不影响通话响应
        applicationScope.launch(Dispatchers.IO) {
            delay(4_000L)
            ensureVoipInitialized()
        }
    }

    /**
     * 删除 cacheDir/picker_share 下的所有文件。
     */
    private fun clearPickerShareCache() {
        runCatching {
            val dir = File(cacheDir, "picker_share")
            if (!dir.exists()) return@runCatching
            dir.listFiles()?.forEach { file ->
                runCatching { file.deleteRecursively() }
            }
        }
    }

    init {
        // 冷启动仅同步加载 TDLib 必需的最小原生库集合；
        // VoIP / WebRTC 相关重型库（cryptox/sslx/leveldbjni/tgcallsjni/tgxjni）延后至 ensureVoipInitialized()。
        System.loadLibrary("c++_shared")
        System.loadLibrary("crypto3")
        System.loadLibrary("ssl3")
        System.loadLibrary("tdjni")
    }
}
