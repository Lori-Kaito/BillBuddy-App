package com.billbuddy.app.network

import android.content.Context

class SyncPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("billbuddy_sync_prefs", Context.MODE_PRIVATE)

    var syncCode: String
        get() = prefs.getString("sync_code", "") ?: ""
        set(value) = prefs.edit().putString("sync_code", value.trim().uppercase()).apply()

    var syncPin: String
        get() = prefs.getString("sync_pin", "") ?: ""
        set(value) = prefs.edit().putString("sync_pin", value.trim()).apply()

    var loginIdentifier: String
        get() = prefs.getString("login_identifier", "") ?: ""
        set(value) = prefs.edit().putString("login_identifier", value.trim().lowercase()).apply()

    var displayName: String
        get() = prefs.getString("display_name", "") ?: ""
        set(value) = prefs.edit().putString("display_name", value.trim()).apply()

    var hasAvatar: Boolean
        get() = prefs.getBoolean("has_avatar", false)
        set(value) = prefs.edit().putBoolean("has_avatar", value).apply()

    var avatarVersion: Long
        get() = prefs.getLong("avatar_version", 1L)
        set(value) = prefs.edit().putLong("avatar_version", value).apply()

    var lastSyncedAt: Long
        get() = prefs.getLong("last_synced_at", 0L)
        set(value) = prefs.edit().putLong("last_synced_at", value).apply()

    val isPaired: Boolean
        get() = syncCode.isNotBlank() && syncPin.isNotBlank()

    fun bumpAvatarVersion() {
        avatarVersion = System.currentTimeMillis()
    }

    fun getAvatarUrl(targetSyncCode: String): String {
        return "${RetrofitClient.BASE_URL}api/account/avatar/${targetSyncCode.trim().uppercase()}?v=$avatarVersion"
    }

    fun setGroupMeta(groupUuid: String, isOwner: Boolean, ownerName: String?) {
        prefs.edit()
            .putBoolean("grp_owner_$groupUuid", isOwner)
            .putString("grp_owner_name_$groupUuid", ownerName ?: "")
            .apply()
    }

    fun isGroupOwner(groupUuid: String): Boolean {
        return prefs.getBoolean("grp_owner_$groupUuid", true)
    }

    fun getGroupOwnerName(groupUuid: String): String? {
        return prefs.getString("grp_owner_name_$groupUuid", null)?.takeIf { it.isNotBlank() }
    }

    fun clear() {
        prefs.edit().clear().apply()
    }
}