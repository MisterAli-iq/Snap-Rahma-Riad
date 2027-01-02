package com.example.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

data class AppUpdateReleaseInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val changelog: String,
    val publishedAtIso: String,
    val apkDownloadUrl: String?,
    val apkFileName: String?,
    val apkSizeBytes: Long,
    val releasePageUrl: String,
)

sealed interface AppUpdateCheckState {
    data object Idle : AppUpdateCheckState

    data object Checking : AppUpdateCheckState

    data class UpToDate(
        val currentVersionName: String,
        val latestRelease: AppUpdateReleaseInfo? = null,
        val checkedAtMs: Long = System.currentTimeMillis(),
    ) : AppUpdateCheckState

    data class UpdateAvailable(
        val currentVersionName: String,
        val release: AppUpdateReleaseInfo,
        val checkedAtMs: Long = System.currentTimeMillis(),
    ) : AppUpdateCheckState

    data class Error(
        val message: String,
        val httpCode: Int? = null,
        val checkedAtMs: Long = System.currentTimeMillis(),
    ) : AppUpdateCheckState
}

/**
 * Manages in-app GitHub Releases update checking, semantic version comparison,
 * throttled silent auto-checks, SharedPreferences caching, and Google Play-safe
 * system Intent.ACTION_VIEW update opening (no REQUEST_INSTALL_PACKAGES).
 */
object AppUpdateManager {

    const val GITHUB_OWNER = "MisterAli-iq"
    const val GITHUB_REPO = "Snap-Rahma-Riad"
    const val DEFAULT_REPO_SLUG = "$GITHUB_OWNER/$GITHUB_REPO"
    const val LATEST_RELEASE_API_URL =
        "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
    const val RELEASES_PAGE_URL =
        "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases"

    private val GITHUB_OWNER_REGEX = Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})$")
    private val GITHUB_REPO_REGEX = Regex("^[A-Za-z0-9._-]{1,100}$")

    private const val PREFS_NAME = "app_update_prefs_v1"
    private const val KEY_AUTO_CHECK_ENABLED = "auto_check_enabled"
    private const val KEY_LAST_CHECKED_AT_MS = "last_checked_at_ms"
    private const val KEY_LAST_RELEASE_JSON = "last_release_json"
    private const val KEY_REPO_SLUG = "github_repo_slug"
    private const val AUTO_CHECK_INTERVAL_MS = 30L * 60L * 1000L // 30 minutes

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val _updateState = MutableStateFlow<AppUpdateCheckState>(AppUpdateCheckState.Idle)
    val updateState: StateFlow<AppUpdateCheckState> = _updateState.asStateFlow()

    private val _autoCheckEnabled = MutableStateFlow(true)
    val autoCheckEnabled: StateFlow<Boolean> = _autoCheckEnabled.asStateFlow()

    private val _lastCheckedAtMs = MutableStateFlow(0L)
    val lastCheckedAtMs: StateFlow<Long> = _lastCheckedAtMs.asStateFlow()

    private val _configuredRepoSlug = MutableStateFlow(DEFAULT_REPO_SLUG)
    val configuredRepoSlug: StateFlow<String> = _configuredRepoSlug.asStateFlow()

    private var initialized = false

    fun initialize(context: Context) {
        val prefs = prefs(context)
        val enabled = prefs.getBoolean(KEY_AUTO_CHECK_ENABLED, true)
        val lastChecked = prefs.getLong(KEY_LAST_CHECKED_AT_MS, 0L)
        // Always lock to the official repository and clear any previously saved custom override.
        if (prefs.contains(KEY_REPO_SLUG)) {
            prefs.edit().remove(KEY_REPO_SLUG).apply()
        }
        _autoCheckEnabled.value = enabled
        _lastCheckedAtMs.value = lastChecked
        _configuredRepoSlug.value = DEFAULT_REPO_SLUG

        if (!initialized || _updateState.value is AppUpdateCheckState.Idle) {
            val cachedJson = prefs.getString(KEY_LAST_RELEASE_JSON, null)
            if (!cachedJson.isNullOrBlank()) {
                val cachedRelease = parseReleaseJson(cachedJson)
                if (cachedRelease != null) {
                    val current = BuildConfig.VERSION_NAME
                    _updateState.value = if (isRemoteNewer(cachedRelease.versionName, current)) {
                        AppUpdateCheckState.UpdateAvailable(
                            currentVersionName = current,
                            release = cachedRelease,
                            checkedAtMs = lastChecked,
                        )
                    } else {
                        AppUpdateCheckState.UpToDate(
                            currentVersionName = current,
                            latestRelease = cachedRelease,
                            checkedAtMs = lastChecked,
                        )
                    }
                }
            }
            initialized = true
        }
    }

    fun isAutoCheckEnabled(context: Context): Boolean {
        val enabled = prefs(context).getBoolean(KEY_AUTO_CHECK_ENABLED, true)
        _autoCheckEnabled.value = enabled
        return enabled
    }

    fun setAutoCheckEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_CHECK_ENABLED, enabled).apply()
        _autoCheckEnabled.value = enabled
    }

    fun getLastCheckedAtMs(context: Context): Long {
        val value = prefs(context).getLong(KEY_LAST_CHECKED_AT_MS, 0L)
        _lastCheckedAtMs.value = value
        return value
    }

    fun getLastSuccessfulReleaseJson(context: Context): String? {
        return prefs(context).getString(KEY_LAST_RELEASE_JSON, null)
    }

    fun getConfiguredRepoSlug(context: Context): String {
        val appPrefs = prefs(context)
        if (appPrefs.contains(KEY_REPO_SLUG)) {
            appPrefs.edit().remove(KEY_REPO_SLUG).apply()
        }
        _configuredRepoSlug.value = DEFAULT_REPO_SLUG
        return DEFAULT_REPO_SLUG
    }

    /**
     * Parses and strictly validates a GitHub repository URL or `owner/repo` slug.
     * Supports: `owner/repo`, `https://github.com/owner/repo`, `.../releases`, `.../.git`.
     */
    fun parseGitHubRepoSlug(rawInput: String): String? {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return null

        val pathPart = when {
            trimmed.startsWith("https://", ignoreCase = true) ||
                trimmed.startsWith("http://", ignoreCase = true) -> {
                val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return null
                val host = uri.host?.lowercase(Locale.US).orEmpty()
                if (host != "github.com" && host != "www.github.com") return null
                uri.encodedPath.orEmpty()
            }
            trimmed.startsWith("github.com/", ignoreCase = true) ||
                trimmed.startsWith("www.github.com/", ignoreCase = true) -> {
                trimmed.substringAfter('/')
            }
            trimmed.contains("://") || trimmed.contains(' ') -> return null
            else -> trimmed
        }

        val cleanedPath = pathPart
            .substringBefore('?')
            .substringBefore('#')
            .trim('/')
        if (cleanedPath.isBlank()) return null

        val segments = cleanedPath.split('/').filter { it.isNotBlank() }
        if (segments.size < 2) return null

        val owner = segments[0]
        val repo = segments[1].removeSuffix(".git")
        if (!GITHUB_OWNER_REGEX.matches(owner)) return null
        if (!GITHUB_REPO_REGEX.matches(repo) || repo == "." || repo == "..") return null

        return "$owner/$repo"
    }

    fun latestReleaseApiUrl(): String = LATEST_RELEASE_API_URL

    fun releasesListApiUrl(): String =
        "https://api.github.com/repos/$DEFAULT_REPO_SLUG/releases?per_page=5"

    fun releasesPageUrl(): String = RELEASES_PAGE_URL

    /**
     * Quiet background check throttled to at most once every 30 minutes.
     * Automatically skipped inside Robolectric / unit test environments.
     */
    suspend fun checkForUpdatesIfDue(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
    ): AppUpdateCheckState {
        initialize(context)
        if (isRunningInTestEnvironment()) {
            return _updateState.value
        }
        if (!isAutoCheckEnabled(context)) {
            return _updateState.value
        }
        val lastChecked = getLastCheckedAtMs(context)
        if (lastChecked > 0L && (nowMs - lastChecked) < AUTO_CHECK_INTERVAL_MS) {
            return _updateState.value
        }
        return checkForUpdates(context = context, silent = true)
    }

    /**
     * Checks GitHub Releases API for the latest published non-draft release.
     */
    suspend fun checkForUpdates(
        context: Context,
        silent: Boolean = false,
        currentVersionName: String = BuildConfig.VERSION_NAME,
    ): AppUpdateCheckState {
        initialize(context)
        if (_updateState.value is AppUpdateCheckState.Checking) {
            return _updateState.value
        }

        val previousState = _updateState.value
        if (!silent) {
            _updateState.value = AppUpdateCheckState.Checking
        }

        val activeRepoSlug = _configuredRepoSlug.value
        val result = withContext(Dispatchers.IO) {
            fetchLatestReleaseBlocking(currentVersionName, activeRepoSlug)
        }

        val nowMs = System.currentTimeMillis()
        val appPrefs = prefs(context)

        return when (result) {
            is FetchOutcome.Success -> {
                appPrefs.edit()
                    .putLong(KEY_LAST_CHECKED_AT_MS, nowMs)
                    .putString(KEY_LAST_RELEASE_JSON, result.rawJson)
                    .apply()
                _lastCheckedAtMs.value = nowMs

                val release = result.release
                val newState = if (release != null && isRemoteNewer(release.versionName, currentVersionName)) {
                    AppUpdateCheckState.UpdateAvailable(
                        currentVersionName = currentVersionName,
                        release = release,
                        checkedAtMs = nowMs,
                    )
                } else {
                    AppUpdateCheckState.UpToDate(
                        currentVersionName = currentVersionName,
                        latestRelease = release,
                        checkedAtMs = nowMs,
                    )
                }
                _updateState.value = newState
                newState
            }

            is FetchOutcome.Failure -> {
                if (silent) {
                    // Don't disturb the user or overwrite a cached result on silent background failures
                    _updateState.value = previousState
                    previousState
                } else {
                    appPrefs.edit().putLong(KEY_LAST_CHECKED_AT_MS, nowMs).apply()
                    _lastCheckedAtMs.value = nowMs
                    val errState = AppUpdateCheckState.Error(
                        message = result.message,
                        httpCode = result.httpCode,
                        checkedAtMs = nowMs,
                    )
                    _updateState.value = errState
                    errState
                }
            }
        }
    }

    private sealed interface FetchOutcome {
        data class Success(val release: AppUpdateReleaseInfo?, val rawJson: String) : FetchOutcome
        data class Failure(val message: String, val httpCode: Int? = null) : FetchOutcome
    }

    private fun fetchLatestReleaseBlocking(
        currentVersionName: String,
        repoSlug: String,
    ): FetchOutcome {
        val validSlug = DEFAULT_REPO_SLUG
        val fallbackPageUrl = RELEASES_PAGE_URL
        val request = Request.Builder()
            .url(LATEST_RELEASE_API_URL)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "$GITHUB_REPO-Android/$currentVersionName")
            .get()
            .build()

        return try {
            httpClient.newCall(request).execute().use { response ->
                val code = response.code
                val body = response.body?.string().orEmpty()
                when {
                    code == 404 -> fetchFallbackReleaseFromList(
                        currentVersionName = currentVersionName,
                        validSlug = validSlug,
                        fallbackPageUrl = fallbackPageUrl,
                    )

                    code == 403 || code == 429 -> FetchOutcome.Failure(
                        message = "تم الوصول إلى حد الفحص المؤقت لـ GitHub. يرجى المحاولة لاحقاً.",
                        httpCode = code,
                    )

                    !response.isSuccessful -> FetchOutcome.Failure(
                        message = "تعذّر فحص التحديثات حالياً (رمز الخطأ: $code).",
                        httpCode = code,
                    )

                    body.isBlank() -> FetchOutcome.Failure(
                        message = "استجابة فارغة من خادم التحديثات.",
                        httpCode = code,
                    )

                    else -> {
                        val parsed = parseReleaseJson(body, fallbackPageUrl)
                        FetchOutcome.Success(release = parsed, rawJson = body)
                    }
                }
            }
        } catch (_: IOException) {
            FetchOutcome.Failure(
                message = "تعذّر الاتصال بالإنترنت. يرجى التحقق من الشبكة ثم إعادة المحاولة.",
                httpCode = null,
            )
        } catch (_: Exception) {
            FetchOutcome.Failure(
                message = "حدث خطأ غير متوقع أثناء فحص التحديثات.",
                httpCode = null,
            )
        }
    }

    /**
     * When `/releases/latest` returns 404 (e.g., repo has only pre-releases or doesn't exist),
     * query `/releases?per_page=5` to distinguish an empty repo from an invalid/private link.
     */
    private fun fetchFallbackReleaseFromList(
        currentVersionName: String,
        validSlug: String,
        fallbackPageUrl: String,
    ): FetchOutcome {
        val listRequest = Request.Builder()
            .url(releasesListApiUrl())
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "$GITHUB_REPO-Android/$currentVersionName")
            .get()
            .build()

        return try {
            httpClient.newCall(listRequest).execute().use { response ->
                val code = response.code
                val body = response.body?.string().orEmpty()
                when {
                    response.isSuccessful && body.isNotBlank() -> {
                        val arr = runCatching { JSONArray(body) }.getOrNull()
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val obj = arr.optJSONObject(i) ?: continue
                                val rawItem = obj.toString()
                                val parsed = parseReleaseJson(rawItem, fallbackPageUrl)
                                if (parsed != null) {
                                    return FetchOutcome.Success(release = parsed, rawJson = rawItem)
                                }
                            }
                            FetchOutcome.Failure(
                                message = "تم الوصول إلى المستودع ($validSlug)، لكن لا توجد إصدارات منشورة بعد.",
                                httpCode = 404,
                            )
                        } else {
                            FetchOutcome.Failure(
                                message = "رابط المستودع غير صحيح أو تعذّرت قراءة الإصدارات.",
                                httpCode = 404,
                            )
                        }
                    }

                    code == 404 -> FetchOutcome.Failure(
                        message = "تعذّر الوصول إلى صفحة الإصدارات الرسمية ($validSlug) حالياً. يمكنك فتحها مباشرة من الزر أدناه.",
                        httpCode = 404,
                    )

                    else -> FetchOutcome.Failure(
                        message = "تعذّر العثور على إصدارات لهذا المستودع (رمز الخطأ: $code).",
                        httpCode = code,
                    )
                }
            }
        } catch (_: IOException) {
            FetchOutcome.Failure(
                message = "تعذّر الاتصال بـ GitHub. يرجى التحقق من الشبكة ثم المحاولة مجدداً.",
                httpCode = null,
            )
        } catch (_: Exception) {
            FetchOutcome.Failure(
                message = "رابط المستودع ($validSlug) غير صحيح أو خاص. يمكنك تعديله من الخانة أدناه.",
                httpCode = 404,
            )
        }
    }

    /**
     * Parses a GitHub Release JSON object.
     * Draft releases are ignored (returns null).
     * Picks the first asset whose name ends with `.apk` and download URL starts with `https://`.
     */
    fun parseReleaseJson(
        rawJson: String,
        fallbackReleasesUrl: String = releasesPageUrl(),
    ): AppUpdateReleaseInfo? {
        return runCatching {
            val root = JSONObject(rawJson)
            if (root.optBoolean("draft", false)) return null

            val tagName = root.optString("tag_name").trim()
            if (tagName.isBlank()) return null

            val versionName = normalizeVersionString(tagName)
            val title = root.optString("name").trim().ifBlank { tagName }
            val changelog = root.optString("body").trim()
            val publishedAtIso = root.optString("published_at").trim()
            val htmlUrl = root.optString("html_url").trim()
                .takeIf { it.startsWith("https://", ignoreCase = true) }
                ?: fallbackReleasesUrl

            var apkUrl: String? = null
            var apkName: String? = null
            var apkSize = 0L

            val assets = root.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name").trim()
                    val url = asset.optString("browser_download_url").trim()
                    if (
                        name.endsWith(".apk", ignoreCase = true) &&
                        url.startsWith("https://", ignoreCase = true)
                    ) {
                        apkUrl = url
                        apkName = name
                        apkSize = asset.optLong("size", 0L).coerceAtLeast(0L)
                        break
                    }
                }
            }

            AppUpdateReleaseInfo(
                tagName = tagName,
                versionName = versionName,
                title = title,
                changelog = changelog,
                publishedAtIso = publishedAtIso,
                apkDownloadUrl = apkUrl,
                apkFileName = apkName,
                apkSizeBytes = apkSize,
                releasePageUrl = htmlUrl,
            )
        }.getOrNull()
    }

    /**
     * Strips leading 'v'/'V' and whitespace from a version string.
     */
    fun normalizeVersionString(raw: String): String {
        return raw.trim().removePrefix("v").removePrefix("V").trim()
    }

    /**
     * Numeric Semantic Version comparison.
     * Example: "v1.10" > "1.2", "2.0.1" > "2.0", "v1.1.0" == "1.1".
     * Returns > 0 if [remoteVersion] > [localVersion], < 0 if smaller, 0 if equal.
     */
    fun compareVersions(remoteVersion: String, localVersion: String): Int {
        val remoteParts = parseNumericVersionParts(remoteVersion)
        val localParts = parseNumericVersionParts(localVersion)
        val maxLen = maxOf(remoteParts.size, localParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val l = localParts.getOrElse(i) { 0 }
            if (r != l) return r.compareTo(l)
        }
        return 0
    }

    fun isRemoteNewer(remoteVersion: String, localVersion: String): Boolean {
        return compareVersions(remoteVersion, localVersion) > 0
    }

    private fun parseNumericVersionParts(raw: String): List<Int> {
        val cleaned = normalizeVersionString(raw)
            .substringBefore('-')
            .substringBefore('+')
            .trim()
        if (cleaned.isBlank()) return listOf(0)
        return cleaned.split('.').map { segment ->
            val digits = segment.takeWhile { it.isDigit() }
            digits.toIntOrNull() ?: 0
        }
    }

    /**
     * Formats APK size cleanly in MB or KB.
     */
    fun formatApkSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        return if (mb >= 1.0) {
            String.format(Locale.US, "%.1f MB", mb)
        } else {
            String.format(Locale.US, "%.0f KB", kb.coerceAtLeast(1.0))
        }
    }

    /**
     * Formats last checked timestamp as a natural relative Arabic label.
     */
    fun formatLastCheckedArabic(
        lastCheckedMs: Long,
        nowMs: Long = System.currentTimeMillis(),
    ): String {
        if (lastCheckedMs <= 0L) return "لم يتم الفحص بعد"
        val diffMs = (nowMs - lastCheckedMs).coerceAtLeast(0L)
        val diffMin = diffMs / 60_000L
        val diffHours = diffMin / 60L
        val diffDays = diffHours / 24L

        return when {
            diffMin < 1L -> "الآن"
            diffMin == 1L -> "منذ دقيقة واحدة"
            diffMin == 2L -> "منذ دقيقتين"
            diffMin in 3L..10L -> "منذ $diffMin دقائق"
            diffMin < 60L -> "منذ $diffMin دقيقة"
            diffHours == 1L -> "منذ ساعة واحدة"
            diffHours == 2L -> "منذ ساعتين"
            diffHours in 3L..10L -> "منذ $diffHours ساعات"
            diffHours < 24L -> "منذ $diffHours ساعة"
            diffDays == 1L -> "منذ يوم واحد"
            diffDays == 2L -> "منذ يومين"
            diffDays in 3L..10L -> "منذ $diffDays أيام"
            else -> "منذ $diffDays يوماً"
        }
    }

    fun openApkDownload(context: Context, release: AppUpdateReleaseInfo): Boolean {
        val targetUrl = release.apkDownloadUrl?.takeIf { it.startsWith("https://", ignoreCase = true) }
            ?: release.releasePageUrl
        return openUrlSafely(context, targetUrl)
    }

    fun openReleasesPage(context: Context, url: String = releasesPageUrl()): Boolean {
        val defaultUrl = releasesPageUrl()
        val safeUrl = url.takeIf { it.startsWith("https://", ignoreCase = true) } ?: defaultUrl
        return openUrlSafely(context, safeUrl)
    }

    /**
     * Safely delegates URL/APK opening to Android system browser / handler via Intent.ACTION_VIEW.
     */
    fun openUrlSafely(context: Context, url: String): Boolean {
        if (!url.startsWith("https://", ignoreCase = true)) return false
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    internal fun isRunningInTestEnvironment(): Boolean {
        if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) return true
        if (System.getProperty("robolectric.offline") != null) return true
        return try {
            Class.forName("org.robolectric.Robolectric")
            true
        } catch (_: ClassNotFoundException) {
            false
        }
    }

    internal fun resetForTest() {
        initialized = false
        _updateState.value = AppUpdateCheckState.Idle
        _autoCheckEnabled.value = true
        _lastCheckedAtMs.value = 0L
        _configuredRepoSlug.value = DEFAULT_REPO_SLUG
    }

    private fun prefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
}
