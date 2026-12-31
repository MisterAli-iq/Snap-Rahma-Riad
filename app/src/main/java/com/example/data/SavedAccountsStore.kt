package com.example.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class SavedSnapchatAccount(
    val username: String,
    val customName: String = "",
    val isPinned: Boolean = false,
    val savedAtMs: Long = System.currentTimeMillis(),
) {
    val labelOrUsername: String
        get() = customName.ifBlank { "@$username" }
}

data class RecentSnapchatAccount(
    val username: String,
    val displayName: String = "",
    val viewedAtMs: Long = System.currentTimeMillis(),
) {
    val labelOrUsername: String
        get() = displayName.ifBlank { "@$username" }
}

/**
 * Device-local JSON store for user-saved Snapchat accounts (with custom labels and pinning)
 * plus a persistent "Recently Viewed" (تم عرضها مؤخراً) username history.
 * Temporary switches remain temporary for app-launch default behavior unless pinned,
 * while always being recorded in the recently viewed history.
 */
class SavedAccountsStore(private val context: Context) {

    private val file: File
        get() = File(context.filesDir, FILE_NAME)

    private val recentFile: File
        get() = File(context.filesDir, RECENT_FILE_NAME)

    suspend fun loadAccounts(): List<SavedSnapchatAccount> = withContext(Dispatchers.IO) {
        readAccountsBlocking()
    }

    suspend fun loadRecentAccounts(): List<RecentSnapchatAccount> = withContext(Dispatchers.IO) {
        readRecentBlocking()
    }

    suspend fun recordRecentView(
        username: String,
        displayName: String = "",
    ): List<RecentSnapchatAccount> = withContext(Dispatchers.IO) {
        val cleanUser = username.trim().lowercase(Locale.US)
        if (cleanUser.isBlank()) return@withContext readRecentBlocking()

        val current = readRecentBlocking().toMutableList()
        val existing = current.firstOrNull { it.username.equals(cleanUser, ignoreCase = true) }
        current.removeAll { it.username.equals(cleanUser, ignoreCase = true) }

        val cleanDisplay = displayName.trim()
            .takeIf { it.isNotBlank() && !it.equals("@$cleanUser", ignoreCase = true) }
            ?: existing?.displayName.orEmpty()

        val nextTimestamp = maxOf(
            System.currentTimeMillis(),
            (current.maxOfOrNull { it.viewedAtMs } ?: 0L) + 1L,
        )

        current.add(
            0,
            RecentSnapchatAccount(
                username = cleanUser,
                displayName = cleanDisplay,
                viewedAtMs = nextTimestamp,
            )
        )

        val trimmed = current.take(MAX_RECENT_ACCOUNTS)
        writeRecentBlocking(trimmed)
        trimmed
    }

    suspend fun updateRecentDisplayName(
        username: String,
        displayName: String,
    ): List<RecentSnapchatAccount> = withContext(Dispatchers.IO) {
        val cleanUser = username.trim().lowercase(Locale.US)
        val cleanDisplay = displayName.trim()
        if (cleanUser.isBlank() || cleanDisplay.isBlank() || cleanDisplay.equals("@$cleanUser", ignoreCase = true)) {
            return@withContext readRecentBlocking()
        }
        val current = readRecentBlocking()
        val idx = current.indexOfFirst { it.username.equals(cleanUser, ignoreCase = true) }
        if (idx < 0 || current[idx].displayName == cleanDisplay) {
            return@withContext current
        }
        val updated = current.toMutableList()
        updated[idx] = updated[idx].copy(displayName = cleanDisplay)
        writeRecentBlocking(updated)
        updated
    }

    suspend fun removeRecentAccount(username: String): List<RecentSnapchatAccount> = withContext(Dispatchers.IO) {
        val cleanUser = username.trim().lowercase(Locale.US)
        val updated = readRecentBlocking().filterNot { it.username.equals(cleanUser, ignoreCase = true) }
        writeRecentBlocking(updated)
        updated
    }

    suspend fun clearRecentAccounts(): List<RecentSnapchatAccount> = withContext(Dispatchers.IO) {
        writeRecentBlocking(emptyList())
        emptyList()
    }

    suspend fun saveOrUpdate(
        username: String,
        customName: String? = null,
        pin: Boolean? = null,
    ): List<SavedSnapchatAccount> = withContext(Dispatchers.IO) {
        val cleanUser = username.trim().lowercase(Locale.US)
        val current = readAccountsBlocking().toMutableList()
        val existingIdx = current.indexOfFirst { it.username.equals(cleanUser, ignoreCase = true) }

        val updatedList = if (pin == true) {
            current.map { it.copy(isPinned = false) }.toMutableList()
        } else {
            current
        }

        if (existingIdx >= 0) {
            val existing = updatedList[existingIdx]
            updatedList[existingIdx] = existing.copy(
                customName = customName?.trim() ?: existing.customName,
                isPinned = pin ?: existing.isPinned,
            )
        } else {
            updatedList.add(
                0,
                SavedSnapchatAccount(
                    username = cleanUser,
                    customName = customName?.trim().orEmpty(),
                    isPinned = pin == true,
                    savedAtMs = System.currentTimeMillis(),
                )
            )
        }

        val sorted = sortAccounts(updatedList)
        writeAccountsBlocking(sorted)
        sorted
    }

    suspend fun togglePin(
        username: String,
        defaultNameIfNew: String = "",
    ): List<SavedSnapchatAccount> = withContext(Dispatchers.IO) {
        val cleanUser = username.trim().lowercase(Locale.US)
        val current = readAccountsBlocking()
        val existing = current.firstOrNull { it.username.equals(cleanUser, ignoreCase = true) }
        val newPinState = !(existing?.isPinned ?: false)

        val updated = current
            .map { acc ->
                if (acc.username.equals(cleanUser, ignoreCase = true)) {
                    acc.copy(isPinned = newPinState)
                } else if (newPinState) {
                    acc.copy(isPinned = false)
                } else {
                    acc
                }
            }
            .toMutableList()

        if (existing == null && newPinState) {
            updated.add(
                0,
                SavedSnapchatAccount(
                    username = cleanUser,
                    customName = defaultNameIfNew.trim(),
                    isPinned = true,
                    savedAtMs = System.currentTimeMillis(),
                )
            )
        }

        val sorted = sortAccounts(updated)
        writeAccountsBlocking(sorted)
        sorted
    }

    suspend fun unpinAll(): List<SavedSnapchatAccount> = withContext(Dispatchers.IO) {
        val updated = readAccountsBlocking().map { it.copy(isPinned = false) }
        val sorted = sortAccounts(updated)
        writeAccountsBlocking(sorted)
        sorted
    }

    suspend fun rename(username: String, newName: String): List<SavedSnapchatAccount> =
        saveOrUpdate(username = username, customName = newName)

    suspend fun delete(username: String): List<SavedSnapchatAccount> = withContext(Dispatchers.IO) {
        val cleanUser = username.trim().lowercase(Locale.US)
        val updated = readAccountsBlocking().filterNot { it.username.equals(cleanUser, ignoreCase = true) }
        val sorted = sortAccounts(updated)
        writeAccountsBlocking(sorted)
        sorted
    }

    private fun sortAccounts(items: List<SavedSnapchatAccount>): List<SavedSnapchatAccount> {
        return items.sortedWith(
            compareByDescending<SavedSnapchatAccount> { it.isPinned }
                .thenByDescending { it.savedAtMs }
        )
    }

    private fun readAccountsBlocking(): List<SavedSnapchatAccount> {
        return runCatching {
            val f = file
            if (!f.exists() || f.length() <= 2L) return emptyList()
            val arr = JSONArray(f.readText())
            val out = ArrayList<SavedSnapchatAccount>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val user = obj.optString("username").trim().lowercase(Locale.US)
                if (user.isBlank()) continue
                out.add(
                    SavedSnapchatAccount(
                        username = user,
                        customName = obj.optString("customName").orEmpty(),
                        isPinned = obj.optBoolean("isPinned", false),
                        savedAtMs = obj.optLong("savedAtMs", 0L),
                    )
                )
            }
            sortAccounts(out)
        }.getOrDefault(emptyList())
    }

    private fun writeAccountsBlocking(accounts: List<SavedSnapchatAccount>) {
        runCatching {
            val arr = JSONArray()
            accounts.forEach { acc ->
                arr.put(
                    JSONObject().apply {
                        put("username", acc.username)
                        put("customName", acc.customName)
                        put("isPinned", acc.isPinned)
                        put("savedAtMs", acc.savedAtMs)
                    }
                )
            }
            val tmp = File(context.filesDir, "$FILE_NAME.tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(file)) {
                file.writeText(arr.toString())
                tmp.delete()
            }
        }
    }

    private fun readRecentBlocking(): List<RecentSnapchatAccount> {
        return runCatching {
            val f = recentFile
            if (!f.exists() || f.length() <= 2L) return emptyList()
            val arr = JSONArray(f.readText())
            val out = ArrayList<RecentSnapchatAccount>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val user = obj.optString("username").trim().lowercase(Locale.US)
                if (user.isBlank()) continue
                out.add(
                    RecentSnapchatAccount(
                        username = user,
                        displayName = obj.optString("displayName").orEmpty(),
                        viewedAtMs = obj.optLong("viewedAtMs", 0L),
                    )
                )
            }
            out.sortedByDescending { it.viewedAtMs }
        }.getOrDefault(emptyList())
    }

    private fun writeRecentBlocking(items: List<RecentSnapchatAccount>) {
        runCatching {
            val arr = JSONArray()
            items.forEach { item ->
                arr.put(
                    JSONObject().apply {
                        put("username", item.username)
                        put("displayName", item.displayName)
                        put("viewedAtMs", item.viewedAtMs)
                    }
                )
            }
            val tmp = File(context.filesDir, "$RECENT_FILE_NAME.tmp")
            tmp.writeText(arr.toString())
            if (!tmp.renameTo(recentFile)) {
                recentFile.writeText(arr.toString())
                tmp.delete()
            }
        }
    }

    companion object {
        private const val FILE_NAME = "saved_snap_accounts_v1.json"
        private const val RECENT_FILE_NAME = "recent_snap_accounts_v1.json"
        private const val MAX_RECENT_ACCOUNTS = 60
    }
}
