package com.billbuddy.app.network

import com.google.gson.annotations.SerializedName

data class AccountAuthRequest(
    @SerializedName("sync_code") val syncCode: String? = null,
    @SerializedName("login_id") val loginId: String? = null,
    @SerializedName("pin") val pin: String,
    @SerializedName("display_name") val displayName: String? = "BillBuddy User",
    @SerializedName("mode") val mode: String = "account"
)

data class AccountAuthResponse(
    @SerializedName("sync_code") val syncCode: String,
    @SerializedName("login_identifier") val loginIdentifier: String? = null,
    @SerializedName("display_name") val displayName: String,
    @SerializedName("has_avatar") val hasAvatar: Boolean = false
)

data class ProfileUpdateRequest(
    @SerializedName("login_id") val loginId: String? = null,
    @SerializedName("display_name") val displayName: String? = null
)

data class SyncCodeUpdateRequest(
    @SerializedName("new_sync_code") val newSyncCode: String
)

data class PinChangeRequest(
    @SerializedName("current_pin") val currentPin: String,
    @SerializedName("new_pin") val newPin: String
)

data class DeleteAccountRequest(
    @SerializedName("pin") val pin: String
)

data class FriendItem(
    @SerializedName("friendship_id") val friendshipId: Int,
    @SerializedName("sync_code") val syncCode: String,
    @SerializedName("login_identifier") val loginIdentifier: String? = null,
    @SerializedName("display_name") val displayName: String,
    @SerializedName("has_avatar") val hasAvatar: Boolean = false
)

data class FriendsListResponse(
    @SerializedName("friends") val friends: List<FriendItem> = emptyList(),
    @SerializedName("incoming_requests") val incomingRequests: List<FriendItem> = emptyList(),
    @SerializedName("outgoing_requests") val outgoingRequests: List<FriendItem> = emptyList()
)

data class FriendRequestBody(
    @SerializedName("identifier") val identifier: String
)

data class FriendRequestResponse(
    @SerializedName("status") val status: String,
    @SerializedName("display_name") val displayName: String
)

data class ShareGroupRequest(
    @SerializedName("friend_sync_code") val friendSyncCode: String,
    @SerializedName("existing_member_uuid") val existingMemberUuid: String? = null
)

data class ShareGroupResponse(
    @SerializedName("shared") val shared: Boolean,
    @SerializedName("friend_name") val friendName: String
)

data class ExpensePayload(
    @SerializedName("client_uuid") val clientUuid: String,
    @SerializedName("title") val title: String,
    @SerializedName("amount") val amount: Double,
    @SerializedName("category_name") val categoryName: String,
    @SerializedName("date") val date: String,
    @SerializedName("notes") val notes: String? = null,
    @SerializedName("has_receipt") val hasReceipt: Boolean = false,
    @SerializedName("is_personal") val isPersonal: Boolean = true,
    @SerializedName("group_uuid") val groupUuid: String? = null,
    @SerializedName("is_loan") val isLoan: Boolean = false,
    @SerializedName("loan_frequency") val loanFrequency: String? = null,
    @SerializedName("total_installments") val totalInstallments: Int = 0,
    @SerializedName("paid_installments") val paidInstallments: Int = 0,
    @SerializedName("next_due_date") val nextDueDate: String? = null,
    @SerializedName("is_deleted") val isDeleted: Boolean = false,
    @SerializedName("updated_at") val updatedAt: String? = null
)

data class SplitSyncPayload(
    @SerializedName("member_uuid") val memberUuid: String,
    @SerializedName("amount") val amount: Double,
    @SerializedName("is_paid") val isPaid: Boolean = false
)

data class GroupMemberSyncPayload(
    @SerializedName("member_uuid") val memberUuid: String,
    @SerializedName("name") val name: String,
    @SerializedName("linked_sync_code") val linkedSyncCode: String? = null,
    @SerializedName("linked_display_name") val linkedDisplayName: String? = null
)

data class GroupExpenseSyncPayload(
    @SerializedName("client_uuid") val clientUuid: String,
    @SerializedName("title") val title: String,
    @SerializedName("amount") val amount: Double,
    @SerializedName("category_name") val categoryName: String = "Others",
    @SerializedName("date") val date: String,
    @SerializedName("notes") val notes: String? = null,
    @SerializedName("has_receipt") val hasReceipt: Boolean = false,
    @SerializedName("updated_at") val updatedAt: String? = null,
    @SerializedName("splits") val splits: List<SplitSyncPayload> = emptyList()
)

data class GroupSyncPayload(
    @SerializedName("group_uuid") val groupUuid: String,
    @SerializedName("name") val name: String,
    @SerializedName("description") val description: String? = "",
    @SerializedName("is_owner") val isOwner: Boolean = true,
    @SerializedName("owner_name") val ownerName: String? = null,
    @SerializedName("is_shared") val isShared: Boolean = false,
    @SerializedName("members") val members: List<GroupMemberSyncPayload> = emptyList(),
    @SerializedName("expenses") val expenses: List<GroupExpenseSyncPayload> = emptyList()
)

data class BatchSyncRequest(
    @SerializedName("expenses") val expenses: List<ExpensePayload>,
    @SerializedName("groups") val groups: List<GroupSyncPayload> = emptyList(),
    @SerializedName("categories") val categories: List<CategorySyncPayload> = emptyList(),
    @SerializedName("deleted_expense_uuids") val deletedExpenseUuids: List<String> = emptyList(),
    @SerializedName("deleted_group_uuids") val deletedGroupUuids: List<String> = emptyList()
)

data class BatchSyncResponse(
    @SerializedName("expenses") val expenses: List<ExpensePayload>,
    @SerializedName("groups") val groups: List<GroupSyncPayload> = emptyList(),
    @SerializedName("categories") val categories: List<CategorySyncPayload> = emptyList(),
    @SerializedName("deleted_expense_uuids") val deletedExpenseUuids: List<String> = emptyList(),
    @SerializedName("deleted_group_uuids") val deletedGroupUuids: List<String> = emptyList(),
    @SerializedName("server_time") val serverTime: String
)

data class ReceiptUploadResponse(
    @SerializedName("uploaded") val uploaded: Boolean,
    @SerializedName("expense_uuid") val expenseUuid: String
)

data class CategorySyncPayload(
    @SerializedName("name") val name: String,
    @SerializedName("icon") val icon: String? = "ic_category",
    @SerializedName("color") val color: String? = "#2196F3",
    @SerializedName("is_default") val isDefault: Boolean = false
)