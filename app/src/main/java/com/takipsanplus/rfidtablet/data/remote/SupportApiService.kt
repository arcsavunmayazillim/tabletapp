package com.takipsanplus.rfidtablet.data.remote

import com.google.gson.JsonObject
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query
import retrofit2.http.QueryMap
import retrofit2.http.Url

interface SupportApiService {
    @GET
    suspend fun get(
        @Url path: String,
        @Query("token") token: String,
        @QueryMap parameters: Map<String, String>
    ): Response<JsonObject>

    @POST
    suspend fun post(
        @Url path: String,
        @Query("token") token: String,
        @QueryMap parameters: Map<String, String>,
        @Body body: JsonObject
    ): Response<JsonObject>
}
