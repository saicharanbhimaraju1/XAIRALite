package com.myelin.xairalite.data.api

data class TextRequest(val text: String, val sessionId: String)
data class TextResponse(
    val name: String,
    val parameters: Parameters
)

data class Parameters(
    val response: String
)

