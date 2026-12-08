package com.billbuddy.app.network

import okhttp3.MultipartBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Streaming

interface BillBuddyApiService {

    @POST("api/auth/register")
    suspend fun registerAccount(
        @Body request: AccountAuthRequest
    ): Response<AccountAuthResponse>

    @POST("api/auth/login")
    suspend fun loginAccount(
        @Body request: AccountAuthRequest
    ): Response<AccountAuthResponse>

    @GET("api/account/me")
    suspend fun getProfile(
        @Header("X-Sync-Code") syncCode: String,
        @Header("X-Sync-Pin") syncPin: String
    ): Response<AccountAuthResponse>

    @PUT("api/account/profile")
    suspend fun updateProfile(
        @Header("X-Sync-Code") syncCode: String,
        @Header("X-Sync-Pin") syncPin: String,
        @Body request: ProfileUpdateRequest
    ): Response<AccountAuthResponse>

    @Multipart
    @POST("api/account/avatar")
    suspend fun uploadAvatar(
        @Header("X-Sync-Code") syncCode: String,
        @Header("X-Sync-Pin") syncPin: String,
        @Part file: MultipartBody.Part
    ): Response<ResponseBody>

    @DELETE("api/account/avatar")
    suspend fun deleteAvatar(
        @Header("X-Sync-Code") syncCode: String,
        @Header("X-Sync-Pin") syncPin: String
    ): Response<ResponseBody>

    @PUT("api/account/sync-code")
    suspend fun updateSyncCode(
        @Header("X-Sync-Code") syncCode: String,
        @Header("X-Sync-Pin") syncPin: String,
        @Body request: SyncCodeUpdateRequest
    ): Response<AccountAuthResponse>

    @PUT("api/account/pin")
    suspend fun changePin(
        @Header("X-Sync-Code") syncCode: String,
        @Header("X-Sync-Pin") syncPin: String,
        @Body request: PinChangeRequest
    ): Response<ResponseBody>

    @POST("api/account/delete")
    suspend fun deleteAccount(
        @Header("X-Sync-Code") syncCode: String,
        @Header("X-Sync-Pin") syncPin: String,
        @Body request: DeleteAccountRequest
    ): Response<ResponseBody>

    @GET("api/friends")
    suspend fun getFriends(
        @Header("X-Sync-Code") syncCode: String,
        @Header("X-Sync-Pin") syncPin: String
    ): Response<FriendsListResponse>

    @POST("api/friends/request")
    suspend fun sendFriendRequest(
        @Header("X-Sync-Code") syncCode: String,
        @Header("X-Sync-Pin") syncPin: String,
        @Body request: FriendRequestBody
    ): Response<FriendRequestResponse>

    @POST("api/friends/{friendship_id}/accept")
    suspend fun acceptFriendRequest(
        @Header("X-Sync-Code") syncCode: String,
        @Header("X-Sync-Pin") syncPin: String,
        @Path("friendship_id") friendshipId: Int
    ): Response<ResponseBody>

    @DELETE("api/friends/{friendship_id}")
    suspend fun removeFriend(
        @Header("X-Sync-Code") syncCode: String,
        @Header("X-Sync-Pin") syncPin: String,
        @Path("friendship_id") friendshipId: Int
    ): Response<ResponseBody>

    @POST("api/groups/{group_uuid}/share")
    suspend fun shareGroup(
        @Header("X-Sync-Code") syncCode: String,
        @Header("X-Sync-Pin") syncPin: String,
        @Path("group_uuid") groupUuid: String,
        @Body request: ShareGroupRequest
    ): Response<ShareGroupResponse>

    @POST("api/groups/{group_uuid}/leave")
    suspend fun leaveGroup(
        @Header("X-Sync-Code") syncCode: String,
        @Header("X-Sync-Pin") syncPin: String,
        @Path("group_uuid") groupUuid: String
    ): Response<ResponseBody>

    @POST("api/sync")
    suspend fun syncData(
        @Header("X-Sync-Code") syncCode: String,
        @Header("X-Sync-Pin") syncPin: String,
        @Body request: BatchSyncRequest
    ): Response<BatchSyncResponse>

    @Multipart
    @POST("api/receipts/{expense_uuid}")
    suspend fun uploadReceipt(
        @Header("X-Sync-Code") syncCode: String,
        @Header("X-Sync-Pin") syncPin: String,
        @Path("expense_uuid") expenseUuid: String,
        @Part file: MultipartBody.Part
    ): Response<ReceiptUploadResponse>

    @Streaming
    @GET("api/receipts/{expense_uuid}")
    suspend fun downloadReceipt(
        @Path("expense_uuid") expenseUuid: String
    ): Response<ResponseBody>
}