package com.example.myapplication

import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Query

interface WhisperService {
    @POST("speech")
    suspend fun translateAudio(
        @Header("Authorization") auth: String,
        @Query("v") version: String = "20260412",
        @Header("Content-Type") contentType: String = "audio/wav",
        @Body audio: RequestBody
    ): ResponseBody
}
