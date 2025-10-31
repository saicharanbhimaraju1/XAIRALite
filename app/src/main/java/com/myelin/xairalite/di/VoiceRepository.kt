//package com.myelin.xairalite.di
//
//import android.os.Build
//import android.util.Log
//import com.myelin.xaira.data.api.VoiceApiService
//import okhttp3.MediaType.Companion.toMediaTypeOrNull
//import okhttp3.MultipartBody
//import okhttp3.RequestBody.Companion.asRequestBody
//import okhttp3.ResponseBody
//import retrofit2.Response
//import java.io.File
//import javax.inject.Inject
//import javax.inject.Singleton
//
//@Singleton
//class VoiceRepository @Inject constructor(
//    private val apiService: VoiceApiService
//) {
//    companion object {
//        private const val TAG = "VoiceRepository"
//        private val DEMO_DEVICE_MODELS = setOf(
//            "SM-T730",
//            "SM-T733",
//            "SM-T736B",
//            "SM-T735",
//            "SM-X510",
//            "SM-X516B",
//            "SM-X610",
//            "SM-X616B"
//        )
//    }
//
//    suspend fun sendVoiceMessage(audioFile: File): Response<ResponseBody> {
//        return try {
//            val requestFile = audioFile.asRequestBody("audio/wav".toMediaTypeOrNull())
//            val body = MultipartBody.Part.createFormData("voice_prompt", audioFile.name, requestFile)
//
//            val deviceModel = Build.MODEL
//            val isDemoDevice = DEMO_DEVICE_MODELS.contains(deviceModel)
//
//            Log.d(TAG, "Device Model: $deviceModel")
//            Log.d(TAG, "Is Demo Device: $isDemoDevice")
//            Log.d(TAG, "Sending voice message: ${audioFile.name}")
//
//            if (isDemoDevice) {
//                Log.d(TAG, "Using voice_message_demo endpoint")
//                apiService.sendVoiceMessageDemo(body)
//            } else {
//                Log.d(TAG, "Using voice_message endpoint")
//                apiService.sendVoiceMessage(body)
//            }
//        } catch (e: Exception) {
//            Log.e(TAG, "Error sending voice message", e)
//            throw e
//        }
//    }
//
//    // Helper function to save response to file
//    suspend fun saveVoiceResponse(response: ResponseBody, outputFile: File): Boolean {
//        return try {
//            outputFile.outputStream().use { fileOut ->
//                response.byteStream().use { inputStream ->
//                    inputStream.copyTo(fileOut)
//                }
//            }
//            true
//        } catch (e: Exception) {
//            Log.e(TAG, "Error saving voice response", e)
//            false
//        }
//    }
//}