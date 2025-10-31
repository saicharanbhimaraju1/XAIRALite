package com.myelin.xairalite.data.api

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.POST

interface VoiceApiService {
//    @POST("webhook-test/voice_message")
    @POST("webhook/text-input")
    suspend fun sendText(@Body request: TextRequest): Response<TextResponse>
}


