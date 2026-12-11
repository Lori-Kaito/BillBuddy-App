package com.billbuddy.app.network

import android.content.Context
import com.billbuddy.app.BillBuddyDatabase
import com.billbuddy.app.Category
import com.billbuddy.app.Expense
import com.billbuddy.app.ExpenseGroup
import com.billbuddy.app.ExpenseSplit
import com.billbuddy.app.GroupMember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class SyncManager(context: Context) {

    private val appContext = context.applicationContext
    private val db = BillBuddyDatabase.getDatabase(appContext)
    private val prefs = SyncPrefs(appContext)

    private val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    private fun formatIso(date: Date): String = isoFormat.format(date)

    private fun parseErrorDetail(errorBody: String?, fallback: String): String {
        if (errorBody.isNullOrBlank()) return fallback
        return try {
            JSONObject(errorBody).optString("detail", fallback).ifBlank { fallback }
        } catch (_: Exception) {
            fallback
        }
    }

    private fun parseIso(raw: String?): Date {
        if (raw.isNullOrBlank()) return Date()
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSSSS",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSS",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd"
        )
        val cleaned = raw.substringBefore("+")
        for (pattern in patterns) {
            try {
                val parser = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                return parser.parse(cleaned) ?: continue
            } catch (_: Exception) {
            }
        }
        return Date()
    }

    private suspend fun deleteLocalGroupCompletely(group: ExpenseGroup) {
        val grpExpenses = db.expenseDao().getGroupExpensesSync(group.id)
        for (exp in grpExpenses) {
            db.expenseSplitDao().deleteSplitsForExpense(exp.id)
            db.expenseDao().delete(exp)
        }
        db.groupMemberDao().deleteAllGroupMembers(group.id)
        db.groupDao().delete(group)
    }

    private suspend fun downloadReceiptToLocal(expenseUuid: String): String? {
        return try {
            val res = RetrofitClient.api.downloadReceipt(expenseUuid)
            if (res.isSuccessful && res.body() != null) {
                val dir = File(appContext.filesDir, "receipts").apply { mkdirs() }
                val targetFile = File(dir, "$expenseUuid.jpg")
                res.body()!!.byteStream().use { input ->
                    targetFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                targetFile.absolutePath
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * authMode: "login" or "register" (email/username)
     */
    suspend fun pairAccount(
        identifier: String,
        pin: String,
        authMode: String,
        displayName: String = "BillBuddy User"
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val cleanId = identifier.trim()
            val cleanPin = pin.trim()
            val isCreate = authMode == "register"
            val req = AccountAuthRequest(
                syncCode = cleanId,
                loginId = cleanId,
                pin = cleanPin,
                displayName = displayName.trim().ifBlank { "BillBuddy User" },
                mode = "account"
            )
            val response = if (isCreate) {
                RetrofitClient.api.registerAccount(req)
            } else {
                RetrofitClient.api.loginAccount(req)
            }

            if (response.isSuccessful && response.body() != null) {
                val body = response.body()!!
                prefs.syncCode = body.syncCode
                prefs.syncPin = cleanPin
                prefs.loginIdentifier = body.loginIdentifier ?: ""
                prefs.displayName = body.displayName
                prefs.hasAvatar = body.hasAvatar
                prefs.bumpAvatarVersion()
                Result.success(body.displayName)
            } else {
                val fallback = if (isCreate) {
                    "Account already exists or invalid (min 4 chars)."
                } else {
                    "Invalid Email/Username/Sync Code or PIN."
                }
                Result.failure(Exception(parseErrorDetail(response.errorBody()?.string(), fallback)))
            }
        } catch (e: Exception) {
            Result.failure(Exception("Server waking up or offline: ${e.localizedMessage}"))
        }
    }

    suspend fun updateProfile(displayName: String, loginId: String): Result<AccountAuthResponse> =
        withContext(Dispatchers.IO) {
            try {
                val res = RetrofitClient.api.updateProfile(
                    syncCode = prefs.syncCode,
                    syncPin = prefs.syncPin,
                    request = ProfileUpdateRequest(loginId = loginId.trim(), displayName = displayName.trim())
                )
                if (res.isSuccessful && res.body() != null) {
                    val body = res.body()!!
                    prefs.displayName = body.displayName
                    prefs.loginIdentifier = body.loginIdentifier ?: ""
                    prefs.hasAvatar = body.hasAvatar
                    Result.success(body)
                } else {
                    Result.failure(Exception(parseErrorDetail(res.errorBody()?.string(), "Failed to update profile")))
                }
            } catch (e: Exception) {
                Result.failure(Exception("Network error: ${e.localizedMessage}"))
            }
        }

    suspend fun uploadAvatar(jpegBytes: ByteArray): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val reqBody = jpegBytes.toRequestBody("image/jpeg".toMediaTypeOrNull())
            val part = MultipartBody.Part.createFormData("file", "avatar.jpg", reqBody)
            val res = RetrofitClient.api.uploadAvatar(prefs.syncCode, prefs.syncPin, part)
            if (res.isSuccessful) {
                prefs.hasAvatar = true
                prefs.bumpAvatarVersion()
                Result.success(Unit)
            } else {
                Result.failure(Exception(parseErrorDetail(res.errorBody()?.string(), "Failed to upload photo")))
            }
        } catch (e: Exception) {
            Result.failure(Exception("Network error: ${e.localizedMessage}"))
        }
    }

    suspend fun deleteAvatar(): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val res = RetrofitClient.api.deleteAvatar(prefs.syncCode, prefs.syncPin)
            if (res.isSuccessful) {
                prefs.hasAvatar = false
                prefs.bumpAvatarVersion()
                Result.success(Unit)
            } else {
                Result.failure(Exception(parseErrorDetail(res.errorBody()?.string(), "Failed to remove photo")))
            }
        } catch (e: Exception) {
            Result.failure(Exception("Network error: ${e.localizedMessage}"))
        }
    }

    suspend fun updateSyncCode(newSyncCode: String): Result<AccountAuthResponse> = withContext(Dispatchers.IO) {
        try {
            val res = RetrofitClient.api.updateSyncCode(
                syncCode = prefs.syncCode,
                syncPin = prefs.syncPin,
                request = SyncCodeUpdateRequest(newSyncCode = newSyncCode.trim().uppercase())
            )
            if (res.isSuccessful && res.body() != null) {
                val body = res.body()!!
                prefs.syncCode = body.syncCode
                prefs.bumpAvatarVersion()
                Result.success(body)
            } else {
                Result.failure(Exception(parseErrorDetail(res.errorBody()?.string(), "Failed to update Sync Code")))
            }
        } catch (e: Exception) {
            Result.failure(Exception("Network error: ${e.localizedMessage}"))
        }
    }

    suspend fun changePin(currentPin: String, newPin: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val cleanNew = newPin.trim()
            val res = RetrofitClient.api.changePin(
                syncCode = prefs.syncCode,
                syncPin = prefs.syncPin,
                request = PinChangeRequest(currentPin = currentPin.trim(), newPin = cleanNew)
            )
            if (res.isSuccessful) {
                prefs.syncPin = cleanNew
                Result.success(Unit)
            } else {
                Result.failure(Exception(parseErrorDetail(res.errorBody()?.string(), "Failed to change PIN")))
            }
        } catch (e: Exception) {
            Result.failure(Exception("Network error: ${e.localizedMessage}"))
        }
    }

    suspend fun deleteAccount(pin: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val res = RetrofitClient.api.deleteAccount(
                syncCode = prefs.syncCode,
                syncPin = prefs.syncPin,
                request = DeleteAccountRequest(pin = pin.trim())
            )
            if (res.isSuccessful) {
                prefs.clear()
                AppNotificationHelper.resetBaseline(appContext)
                Result.success(Unit)
            } else {
                Result.failure(Exception(parseErrorDetail(res.errorBody()?.string(), "Incorrect PIN or deletion failed")))
            }
        } catch (e: Exception) {
            Result.failure(Exception("Network error: ${e.localizedMessage}"))
        }
    }

    suspend fun fetchFriends(): Result<FriendsListResponse> = withContext(Dispatchers.IO) {
        try {
            val res = RetrofitClient.api.getFriends(prefs.syncCode, prefs.syncPin)
            if (res.isSuccessful && res.body() != null) {
                Result.success(res.body()!!)
            } else {
                Result.failure(Exception(parseErrorDetail(res.errorBody()?.string(), "Failed to load friends")))
            }
        } catch (e: Exception) {
            Result.failure(Exception("Network error: ${e.localizedMessage}"))
        }
    }

    suspend fun sendFriendRequest(identifier: String): Result<FriendRequestResponse> = withContext(Dispatchers.IO) {
        try {
            val res = RetrofitClient.api.sendFriendRequest(
                prefs.syncCode,
                prefs.syncPin,
                FriendRequestBody(identifier.trim())
            )
            if (res.isSuccessful && res.body() != null) {
                Result.success(res.body()!!)
            } else {
                Result.failure(Exception(parseErrorDetail(res.errorBody()?.string(), "Could not send request")))
            }
        } catch (e: Exception) {
            Result.failure(Exception("Network error: ${e.localizedMessage}"))
        }
    }

    suspend fun acceptFriendRequest(friendshipId: Int): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val res = RetrofitClient.api.acceptFriendRequest(prefs.syncCode, prefs.syncPin, friendshipId)
            if (res.isSuccessful) Result.success(Unit)
            else Result.failure(Exception("Failed to accept request"))
        } catch (e: Exception) {
            Result.failure(Exception("Network error: ${e.localizedMessage}"))
        }
    }

    suspend fun removeFriend(friendshipId: Int): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val res = RetrofitClient.api.removeFriend(prefs.syncCode, prefs.syncPin, friendshipId)
            if (res.isSuccessful) Result.success(Unit)
            else Result.failure(Exception("Failed to remove friend"))
        } catch (e: Exception) {
            Result.failure(Exception("Network error: ${e.localizedMessage}"))
        }
    }

    suspend fun shareGroupWithFriend(
        groupUuid: String,
        friendSyncCode: String,
        existingMemberUuid: String?
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            if (groupUuid.isBlank()) {
                return@withContext Result.failure(Exception("Invalid group ID (missing UUID)."))
            }

            // 1. Push any newly created local group & members to the cloud first
            val preSync = syncNow()
            if (preSync.isFailure) {
                return@withContext Result.failure(
                    Exception(preSync.exceptionOrNull()?.message ?: "Could not sync group to cloud before sharing")
                )
            }

            // 2. Share the group on the server
            val res = RetrofitClient.api.shareGroup(
                syncCode = prefs.syncCode,
                syncPin = prefs.syncPin,
                groupUuid = groupUuid.trim(),
                request = ShareGroupRequest(friendSyncCode.trim(), existingMemberUuid)
            )
            if (res.isSuccessful && res.body() != null) {
                // 3. Pull the updated linkedSyncCode back into local Room
                syncNow()
                Result.success(res.body()!!.friendName)
            } else {
                Result.failure(Exception(parseErrorDetail(res.errorBody()?.string(), "Failed to share group")))
            }
        } catch (e: Exception) {
            Result.failure(Exception("Network error: ${e.localizedMessage}"))
        }
    }

    suspend fun leaveSharedGroup(groupUuid: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val res = RetrofitClient.api.leaveGroup(prefs.syncCode, prefs.syncPin, groupUuid)
            if (res.isSuccessful || res.code() == 404) {
                val existing = db.groupDao().getAllGroupsSync().firstOrNull { it.groupUuid == groupUuid }
                if (existing != null) {
                    deleteLocalGroupCompletely(existing)
                } else {
                    db.groupDao().deleteByGroupUuid(groupUuid)
                }
                Result.success(Unit)
            } else {
                Result.failure(Exception(parseErrorDetail(res.errorBody()?.string(), "Failed to leave group")))
            }
        } catch (e: Exception) {
            Result.failure(Exception("Network error: ${e.localizedMessage}"))
        }
    }

    suspend fun syncNow(): Result<Int> = withContext(Dispatchers.IO) {
        if (!prefs.isPaired) {
            return@withContext Result.failure(Exception("Not signed in yet"))
        }

        try {
            val expenseDao = db.expenseDao()
            val categoryDao = db.categoryDao()
            val groupDao = db.groupDao()
            val memberDao = db.groupMemberDao()
            val splitDao = db.expenseSplitDao()
            val tombstoneDao = db.syncTombstoneDao()

            val tombstones = tombstoneDao.getAllSync()
            val deletedExpenseUuids = tombstones.filter { it.entityType == "EXPENSE" }.map { it.uuid }
            val deletedGroupUuids = tombstones.filter { it.entityType == "GROUP" }.map { it.uuid }

            val localCategories = categoryDao.getAllCategoriesSync()
            val idToCategoryName = localCategories.associate { it.id to it.name }
            val categoryPayloads = localCategories.map {
                CategorySyncPayload(
                    name = it.name,
                    icon = it.icon,
                    color = it.color,
                    isDefault = it.isDefault
                )
            }

            val localExpenses = expenseDao.getAllExpensesSync()
            val localExpenseUuids = localExpenses.map { it.clientUuid }.toSet()

            val personalPayloads = localExpenses.filter { it.isPersonal }.map { exp ->
                ExpensePayload(
                    clientUuid = exp.clientUuid,
                    title = exp.title,
                    amount = exp.amount,
                    categoryName = idToCategoryName[exp.categoryId] ?: "Others",
                    date = formatIso(exp.date),
                    notes = exp.notes,
                    hasReceipt = !exp.receiptImagePath.isNullOrBlank(),
                    isPersonal = true,
                    isLoan = exp.isLoan,
                    loanFrequency = exp.loanFrequency,
                    totalInstallments = exp.totalInstallments,
                    paidInstallments = exp.paidInstallments,
                    nextDueDate = exp.nextDueDate?.let { formatIso(it) },
                    isDeleted = false,
                    updatedAt = formatIso(exp.updatedAt)
                )
            }

            val localGroups = groupDao.getAllGroupsSync()
            val locallyPaidSplitKeys = mutableSetOf<String>()

            val groupPayloads = localGroups.map { grp ->
                val members = memberDao.getGroupMembersSync(grp.id)
                val memberIdToUuid = members.associate { it.id to it.memberUuid }
                val grpExpenses = expenseDao.getGroupExpensesSync(grp.id)

                val expPayloads = grpExpenses.map { exp ->
                    val splits = splitDao.getExpenseSplitsSync(exp.id).mapNotNull { s ->
                        val mUuid = memberIdToUuid[s.memberId] ?: return@mapNotNull null
                        if (s.isPaid) {
                            locallyPaidSplitKeys.add("${exp.clientUuid}_$mUuid")
                        }
                        SplitSyncPayload(
                            memberUuid = mUuid,
                            amount = s.amount,
                            isPaid = s.isPaid
                        )
                    }
                    GroupExpenseSyncPayload(
                        clientUuid = exp.clientUuid,
                        title = exp.title,
                        amount = exp.amount,
                        categoryName = idToCategoryName[exp.categoryId] ?: "Others",
                        date = formatIso(exp.date),
                        notes = exp.notes,
                        hasReceipt = !exp.receiptImagePath.isNullOrBlank(),
                        updatedAt = formatIso(exp.updatedAt),
                        splits = splits
                    )
                }

                GroupSyncPayload(
                    groupUuid = grp.groupUuid,
                    name = grp.name,
                    description = grp.description,
                    members = members.map {
                        GroupMemberSyncPayload(
                            memberUuid = it.memberUuid,
                            name = it.name,
                            linkedSyncCode = it.linkedSyncCode
                        )
                    },
                    expenses = expPayloads
                )
            }

            val response = RetrofitClient.api.syncData(
                syncCode = prefs.syncCode,
                syncPin = prefs.syncPin,
                request = BatchSyncRequest(
                    expenses = personalPayloads,
                    groups = groupPayloads,
                    categories = categoryPayloads,
                    deletedExpenseUuids = deletedExpenseUuids,
                    deletedGroupUuids = deletedGroupUuids
                )
            )

            if (!response.isSuccessful || response.body() == null) {
                return@withContext Result.failure(Exception("Sync failed (${response.code()})"))
            }

            val body = response.body()!!

            val confirmedUuids = (deletedExpenseUuids + deletedGroupUuids).filter { uuid ->
                uuid in body.deletedExpenseUuids || uuid in body.deletedGroupUuids
            }
            if (confirmedUuids.isNotEmpty()) {
                tombstoneDao.deleteByUuids(confirmedUuids)
            }

            for (delExpUuid in body.deletedExpenseUuids) {
                expenseDao.deleteByClientUuid(delExpUuid)
            }
            for (delGrpUuid in body.deletedGroupUuids) {
                val existing = groupDao.getAllGroupsSync().firstOrNull { it.groupUuid == delGrpUuid }
                if (existing != null) {
                    deleteLocalGroupCompletely(existing)
                } else {
                    groupDao.deleteByGroupUuid(delGrpUuid)
                }
            }

            // Remove any local groups that no longer exist on the server (e.g. deleted by owner)
            val activeServerGroupUuids = body.groups.map { it.groupUuid }.toSet()
            for (localGrp in groupDao.getAllGroupsSync()) {
                if (localGrp.groupUuid !in activeServerGroupUuids) {
                    deleteLocalGroupCompletely(localGrp)
                }
            }

            val existingCatNames = categoryDao.getAllCategoriesSync().map { it.name.lowercase().trim() }.toMutableSet()
            for (remoteCat in body.categories) {
                val key = remoteCat.name.lowercase().trim()
                if (key.isNotBlank() && key !in existingCatNames) {
                    categoryDao.insert(
                        Category(
                            name = remoteCat.name.trim(),
                            icon = remoteCat.icon,
                            color = remoteCat.color,
                            isDefault = remoteCat.isDefault
                        )
                    )
                    existingCatNames.add(key)
                }
            }

            val updatedCategories = categoryDao.getAllCategoriesSync()
            val nameToCategoryId = updatedCategories.associate { it.name.lowercase().trim() to it.id }
            val defaultCategoryId = updatedCategories.firstOrNull {
                it.name.equals("Others", ignoreCase = true)
            }?.id ?: updatedCategories.firstOrNull()?.id ?: 1L

            for (remote in body.expenses) {
                if (remote.isDeleted) {
                    expenseDao.deleteByClientUuid(remote.clientUuid)
                    continue
                }

                val existing = expenseDao.getExpenseByClientUuid(remote.clientUuid)
                val remoteUpdated = parseIso(remote.updatedAt)
                val mappedCategoryId = nameToCategoryId[remote.categoryName.lowercase().trim()] ?: defaultCategoryId

                if (existing != null) {
                    var receiptPath = existing.receiptImagePath
                    if (receiptPath.isNullOrBlank() && remote.hasReceipt) {
                        receiptPath = downloadReceiptToLocal(remote.clientUuid)
                    }
                    if (remoteUpdated.after(existing.updatedAt) || receiptPath != existing.receiptImagePath) {
                        expenseDao.update(
                            existing.copy(
                                title = remote.title,
                                amount = remote.amount,
                                categoryId = mappedCategoryId,
                                date = parseIso(remote.date),
                                notes = remote.notes,
                                receiptImagePath = receiptPath,
                                isLoan = remote.isLoan,
                                loanFrequency = remote.loanFrequency,
                                totalInstallments = remote.totalInstallments,
                                paidInstallments = remote.paidInstallments,
                                nextDueDate = remote.nextDueDate?.let { parseIso(it) },
                                updatedAt = if (remoteUpdated.after(existing.updatedAt)) remoteUpdated else existing.updatedAt
                            )
                        )
                    }
                } else if (remote.isPersonal) {
                    val downloadedReceipt = if (remote.hasReceipt) downloadReceiptToLocal(remote.clientUuid) else null
                    expenseDao.insert(
                        Expense(
                            title = remote.title,
                            amount = remote.amount,
                            categoryId = mappedCategoryId,
                            date = parseIso(remote.date),
                            notes = remote.notes,
                            receiptImagePath = downloadedReceipt,
                            isPersonal = true,
                            isLoan = remote.isLoan,
                            loanFrequency = remote.loanFrequency,
                            totalInstallments = remote.totalInstallments,
                            paidInstallments = remote.paidInstallments,
                            nextDueDate = remote.nextDueDate?.let { parseIso(it) },
                            updatedAt = remoteUpdated,
                            clientUuid = remote.clientUuid
                        )
                    )
                }
            }

            // Collect notification events while merging server groups
            val phpFormat = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-PH"))
            val sharedGroupNotifs = mutableListOf<Pair<String, String>>()
            val groupExpenseNotifs = mutableListOf<Pair<String, String>>()
            val paidSplitNotifs = mutableListOf<Pair<String, String>>()

            // Merge server groups (including groups shared with this user by friends)
            val refreshedGroups = groupDao.getAllGroupsSync().associateBy { it.groupUuid }
            for (remoteGrp in body.groups) {
                prefs.setGroupMeta(remoteGrp.groupUuid, remoteGrp.isOwner, remoteGrp.ownerName)

                if (!remoteGrp.isOwner) {
                    sharedGroupNotifs.add(
                        remoteGrp.groupUuid to "${remoteGrp.name}|${remoteGrp.ownerName ?: "A friend"}"
                    )
                }

                val remoteMemberNames = remoteGrp.members.associate {
                    it.memberUuid to (it.linkedDisplayName?.takeIf { n -> n.isNotBlank() } ?: it.name)
                }
                val remoteMemberSyncCodes = remoteGrp.members.associate { it.memberUuid to it.linkedSyncCode }

                val existingGrp = refreshedGroups[remoteGrp.groupUuid]
                val localGrpId = if (existingGrp != null) {
                    if (existingGrp.name != remoteGrp.name || existingGrp.description != remoteGrp.description) {
                        groupDao.update(
                            existingGrp.copy(
                                name = remoteGrp.name,
                                description = remoteGrp.description
                            )
                        )
                    }
                    existingGrp.id
                } else {
                    groupDao.insert(
                        ExpenseGroup(
                            name = remoteGrp.name,
                            description = remoteGrp.description,
                            groupUuid = remoteGrp.groupUuid
                        )
                    )
                }

                val existingMembers = memberDao.getGroupMembersSync(localGrpId).associateBy { it.memberUuid }
                val uuidToMemberId = mutableMapOf<String, Long>()
                for (rm in remoteGrp.members) {
                    val existingM = existingMembers[rm.memberUuid]
                    val mId = if (existingM != null) {
                        if (existingM.name != rm.name || existingM.linkedSyncCode != rm.linkedSyncCode) {
                            memberDao.update(
                                existingM.copy(
                                    name = rm.name,
                                    linkedSyncCode = rm.linkedSyncCode
                                )
                            )
                        }
                        existingM.id
                    } else {
                        memberDao.insert(
                            GroupMember(
                                groupId = localGrpId,
                                name = rm.name,
                                memberUuid = rm.memberUuid,
                                linkedSyncCode = rm.linkedSyncCode
                            )
                        )
                    }
                    uuidToMemberId[rm.memberUuid] = mId
                }

                for (rexp in remoteGrp.expenses) {
                    if (rexp.clientUuid !in localExpenseUuids) {
                        groupExpenseNotifs.add(
                            rexp.clientUuid to "${rexp.title}|${remoteGrp.name}|${phpFormat.format(rexp.amount)}"
                        )
                    }

                    for (s in rexp.splits) {
                        val splitKey = "${rexp.clientUuid}_${s.memberUuid}"
                        if (s.isPaid && splitKey !in locallyPaidSplitKeys && remoteMemberSyncCodes[s.memberUuid] != prefs.syncCode) {
                            val memberName = remoteMemberNames[s.memberUuid] ?: "A member"
                            paidSplitNotifs.add(
                                splitKey to "$memberName|${remoteGrp.name}|${phpFormat.format(s.amount)}"
                            )
                        }
                    }

                    val existingExp = expenseDao.getExpenseByClientUuid(rexp.clientUuid)
                    val remoteUpdated = parseIso(rexp.updatedAt)
                    val mappedCategoryId = nameToCategoryId[rexp.categoryName.lowercase().trim()] ?: defaultCategoryId

                    if (existingExp != null) {
                        var receiptPath = existingExp.receiptImagePath
                        if (receiptPath.isNullOrBlank() && rexp.hasReceipt) {
                            receiptPath = downloadReceiptToLocal(rexp.clientUuid)
                        }
                        if (remoteUpdated.after(existingExp.updatedAt) || receiptPath != existingExp.receiptImagePath) {
                            expenseDao.update(
                                existingExp.copy(
                                    title = rexp.title,
                                    amount = rexp.amount,
                                    categoryId = mappedCategoryId,
                                    date = parseIso(rexp.date),
                                    notes = rexp.notes,
                                    receiptImagePath = receiptPath,
                                    isPersonal = false,
                                    groupId = localGrpId,
                                    updatedAt = if (remoteUpdated.after(existingExp.updatedAt)) remoteUpdated else existingExp.updatedAt
                                )
                            )
                            splitDao.deleteSplitsForExpense(existingExp.id)
                            val newSplits = rexp.splits.mapNotNull { s ->
                                val mId = uuidToMemberId[s.memberUuid] ?: return@mapNotNull null
                                ExpenseSplit(
                                    expenseId = existingExp.id,
                                    memberId = mId,
                                    amount = s.amount,
                                    isPaid = s.isPaid,
                                    paidAt = if (s.isPaid) remoteUpdated else null
                                )
                            }
                            splitDao.insertAll(newSplits)
                        }
                    } else {
                        val downloadedReceipt = if (rexp.hasReceipt) downloadReceiptToLocal(rexp.clientUuid) else null
                        val insertedId = expenseDao.insert(
                            Expense(
                                title = rexp.title,
                                amount = rexp.amount,
                                categoryId = mappedCategoryId,
                                date = parseIso(rexp.date),
                                notes = rexp.notes,
                                receiptImagePath = downloadedReceipt,
                                isPersonal = false,
                                groupId = localGrpId,
                                updatedAt = remoteUpdated,
                                clientUuid = rexp.clientUuid
                            )
                        )
                        val newSplits = rexp.splits.mapNotNull { s ->
                            val mId = uuidToMemberId[s.memberUuid] ?: return@mapNotNull null
                            ExpenseSplit(
                                expenseId = insertedId,
                                memberId = mId,
                                amount = s.amount,
                                isPaid = s.isPaid,
                                paidAt = if (s.isPaid) remoteUpdated else null
                            )
                        }
                        splitDao.insertAll(newSplits)
                    }
                }
            }

            // Refresh profile silently so displayName/loginIdentifier/hasAvatar stay up to date
            try {
                val meRes = RetrofitClient.api.getProfile(prefs.syncCode, prefs.syncPin)
                if (meRes.isSuccessful && meRes.body() != null) {
                    val me = meRes.body()!!
                    prefs.displayName = me.displayName
                    prefs.loginIdentifier = me.loginIdentifier ?: ""
                    prefs.hasAvatar = me.hasAvatar
                }
            } catch (_: Exception) {
            }

            // Check friends & trigger local tray notifications for new social/group events
            try {
                val friendsRes = RetrofitClient.api.getFriends(prefs.syncCode, prefs.syncPin)
                val friendsBody = if (friendsRes.isSuccessful) friendsRes.body() else null
                val incomingReqNotifs = friendsBody?.incomingRequests
                    ?.map { it.friendshipId.toString() to it.displayName }
                    .orEmpty()
                val friendNotifs = friendsBody?.friends
                    ?.map { it.syncCode to it.displayName }
                    .orEmpty()

                AppNotificationHelper.processSyncUpdates(
                    context = appContext,
                    incomingRequests = incomingReqNotifs,
                    friends = friendNotifs,
                    sharedGroups = sharedGroupNotifs,
                    groupExpenses = groupExpenseNotifs,
                    paidSplits = paidSplitNotifs
                )
            } catch (_: Exception) {
            }

            // Upload local receipt photos not yet on server
            val serverReceiptMap = (body.expenses + body.groups.flatMap { g ->
                g.expenses.map {
                    ExpensePayload(
                        clientUuid = it.clientUuid,
                        title = it.title,
                        amount = it.amount,
                        categoryName = it.categoryName,
                        date = it.date,
                        hasReceipt = it.hasReceipt
                    )
                }
            }).associate { it.clientUuid to it.hasReceipt }

            for (local in localExpenses) {
                val path = local.receiptImagePath ?: continue
                if (serverReceiptMap[local.clientUuid] == true) continue
                val file = File(path)
                if (file.exists()) {
                    val reqFile = file.asRequestBody("image/*".toMediaTypeOrNull())
                    val part = MultipartBody.Part.createFormData("file", file.name, reqFile)
                    RetrofitClient.api.uploadReceipt(
                        syncCode = prefs.syncCode,
                        syncPin = prefs.syncPin,
                        expenseUuid = local.clientUuid,
                        file = part
                    )
                }
            }

            prefs.lastSyncedAt = System.currentTimeMillis()
            val totalSynced = body.expenses.count { !it.isDeleted } + body.groups.sumOf { it.expenses.size }
            Result.success(totalSynced)
        } catch (e: Exception) {
            Result.failure(Exception("Sync error: ${e.localizedMessage}"))
        }
    }
}