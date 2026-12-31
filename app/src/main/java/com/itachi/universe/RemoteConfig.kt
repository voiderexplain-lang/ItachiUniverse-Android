package com.itachi.universe

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Live server-driven Remote Config for Itachi Universe.
 * Cached in SharedPreferences so policies apply immediately on cold start,
 * and refreshed from GET /app-config whenever the app opens or resumes.
 */
object RemoteConfig {
    private const val PREF_NAME = "remote_config_v1"
    private const val KEY_RAW_JSON = "raw_json"

    @Volatile
    private var appCtx: Context? = null

    @Volatile
    private var current: JsonObject = JsonObject()

    @Volatile
    private var lastFetchMs: Long = 0L

    private val mainHandler = Handler(Looper.getMainLooper())

    /** Increments on every config update so Jetpack Compose screens recompose immediately. */
    var revision by mutableIntStateOf(0)
        private set

    @JvmStatic
    fun init(ctx: Context) {
        val c = ctx.applicationContext ?: ctx
        appCtx = c
        val raw = c.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getString(KEY_RAW_JSON, null)
        if (!raw.isNullOrBlank()) {
            try {
                val parsed = JsonParser.parseString(raw)
                if (parsed.isJsonObject) {
                    current = parsed.asJsonObject
                }
            } catch (_: Exception) {
            }
        }
    }

    @JvmStatic
    fun applyJson(ctx: Context?, obj: JsonObject?) {
        if (obj == null) return
        val c = ctx?.applicationContext ?: appCtx
        current = obj.deepCopy()
        lastFetchMs = System.currentTimeMillis()
        if (c != null) {
            try {
                c.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_RAW_JSON, current.toString())
                    .apply()
            } catch (_: Exception) {
            }
        }
        mainHandler.post { revision++ }
    }

    @JvmStatic
    @JvmOverloads
    fun refreshAsync(ctx: Context?, force: Boolean = false, onDone: Runnable? = null) {
        val c = ctx?.applicationContext ?: appCtx
        if (c != null && appCtx == null) init(c)
        val now = System.currentTimeMillis()
        if (!force && now - lastFetchMs < 20_000L && current.size() > 0) {
            onDone?.let { mainHandler.post(it) }
            return
        }
        Api.async(
            Api.Job<JsonObject> { Api.appConfig() },
            object : Api.Callback<JsonObject> {
                override fun onSuccess(r: JsonObject) {
                    applyJson(c, r)
                    onDone?.let { mainHandler.post(it) }
                }

                override fun onError(e: Api.ApiException) {
                    onDone?.let { mainHandler.post(it) }
                }
            },
        )
    }

    @JvmStatic
    fun snapshot(): JsonObject = current.deepCopy()

    @JvmStatic
    fun bool(key: String, def: Boolean): Boolean {
        val el = current.get(key)
        if (el == null || el.isJsonNull) return def
        return try {
            el.asBoolean
        } catch (_: Exception) {
            def
        }
    }

    @JvmStatic
    fun intVal(key: String, def: Int): Int {
        val el = current.get(key)
        if (el == null || el.isJsonNull) return def
        return try {
            el.asInt
        } catch (_: Exception) {
            def
        }
    }

    @JvmStatic
    fun str(key: String, def: String): String {
        val el = current.get(key)
        if (el == null || el.isJsonNull) return def
        return try {
            val s = el.asString
            if (s.isNullOrBlank()) def else s
        } catch (_: Exception) {
            def
        }
    }

    @JvmStatic
    fun rawStr(key: String, def: String = ""): String {
        val el = current.get(key)
        if (el == null || el.isJsonNull) return def
        return try {
            el.asString ?: def
        } catch (_: Exception) {
            def
        }
    }

    @JvmStatic
    fun text(key: String, def: String): String {
        val texts = current.getAsJsonObject("texts") ?: return def
        val el = texts.get(key)
        if (el == null || el.isJsonNull) return def
        return try {
            val s = el.asString
            if (s.isNullOrBlank()) def else s
        } catch (_: Exception) {
            def
        }
    }

    // ---- Typed convenience helpers for Java & Kotlin ----

    @JvmStatic fun blockScreenshotsGlobal(): Boolean = bool("block_screenshots_global", false)
    @JvmStatic fun blockPlayerScreenshots(): Boolean = bool("block_player_screenshots", true)
    @JvmStatic fun showPlayerWatermark(): Boolean = bool("show_player_watermark", true)
    @JvmStatic fun watermarkText(): String = rawStr("watermark_text", "")

    @JvmStatic fun enablePlayer2(): Boolean = bool("enable_player2", true)
    @JvmStatic fun defaultPlayerMode(): String = str("default_player_mode", "ask")
    @JvmStatic fun defaultThumbUrl(): String = str("default_video_thumb_url", "")
    @JvmStatic fun defaultThumbV(): String = str("default_thumb_v", "")
    @JvmStatic fun forcePlayerMode(): Boolean = bool("force_player_mode", false)

    @JvmStatic fun enableDownloader(): Boolean = bool("enable_downloader", true)
    @JvmStatic fun enableLectureDownloads(): Boolean = bool("enable_lecture_downloads", true)
    @JvmStatic fun enableGalleryExport(): Boolean = bool("enable_gallery_export", true)
    @JvmStatic fun enableTxtImport(): Boolean = bool("enable_txt_import", true)
    @JvmStatic fun enableSavedTab(): Boolean = bool("enable_saved_tab", true)
    @JvmStatic fun enableCopyStreamUrl(): Boolean = bool("enable_copy_stream_url", true)
    @JvmStatic fun enableDemoMode(): Boolean = bool("enable_demo_mode", true)

    @JvmStatic fun maintenanceMode(): Boolean = bool("maintenance_mode", false)
    @JvmStatic fun maintenanceTitle(): String = str("maintenance_title", "App Under Maintenance")
    @JvmStatic fun maintenanceMessage(): String = str("maintenance_message", "We are upgrading servers. Please check back shortly.")

    @JvmStatic fun minVersionCode(): Int = intVal("min_version_code", 0)
    @JvmStatic fun updateTitle(): String = str("update_title", "Update Available")
    @JvmStatic fun updateMessage(): String = str("update_message", "A new version of the app is required to continue.")
    @JvmStatic fun updateUrl(): String = rawStr("update_url", "")

    @JvmStatic fun adminTelegramUrl(): String = str("admin_telegram_url", BaseActivity.ADMIN_TELEGRAM_URL)
    @JvmStatic fun shopBot(): String = str("shop_bot", BaseActivity.SHOP_BOT)

    @JvmStatic fun webShellEnabled(): Boolean = bool("web_shell_enabled", false)
    @JvmStatic fun webLecturePlayerEnabled(): Boolean = bool("web_lecture_player_enabled", false)
    @JvmStatic fun webShellUrl(): String = rawStr("web_shell_url", "").trim()

    @JvmStatic fun otpBotUsername(): String = rawStr("otp_bot_username", "").trim().removePrefix("@")

    @JvmStatic fun categoryDownloadInApp(cat: String?): Boolean {
        val c = (cat ?: "courses").lowercase().trim()
        val def = c in listOf("courses", "ebooks", "more")
        return bool("dl_app_$c", def)
    }

    @JvmStatic fun categoryDownloadByTelegram(cat: String?): Boolean {
        val c = (cat ?: "courses").lowercase().trim()
        val def = c in listOf("anime", "movies", "drama")
        return bool("dl_tg_$c", def)
    }
}
