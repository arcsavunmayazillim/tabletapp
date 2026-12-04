package com.takipsanplus.rfidtablet.data.remote

import com.google.gson.JsonObject
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query
import retrofit2.http.Url

/** Profile paths are supplied only by [OperationProfile], never from remote content. */
interface OperationApiService {
    @GET("read/getEanFromCompany")
    suspend fun eanList(
        @Query("token") token: String,
        @Query("companyID") companyId: Int
    ): Response<JsonObject>

    @GET
    suspend fun listPackages(
        @Url path: String,
        @Query("token") token: String,
        @Query("consignmentID") consignmentId: Int
    ): Response<JsonObject>

    @POST
    suspend fun storePackage(
        @Url path: String,
        @Query("token") token: String,
        @Query("companyID") companyId: Int,
        @Body body: JsonObject
    ): Response<JsonObject>

    @POST
    suspend fun storeConsignment(
        @Url path: String,
        @Query("token") token: String,
        @Query("companyID") companyId: Int,
        @Body body: JsonObject
    ): Response<JsonObject>

    @POST("read/deletePackagesDc")
    suspend fun deleteDcPackages(
        @Query("token") token: String,
        @Query("companyID") companyId: Int,
        @Body body: JsonObject
    ): Response<JsonObject>
}
