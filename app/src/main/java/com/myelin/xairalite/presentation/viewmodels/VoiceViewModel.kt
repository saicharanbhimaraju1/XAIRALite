//package com.myelin.xaira.presentation.viewmodels
//
//import android.util.Log
//import androidx.lifecycle.ViewModel
//import androidx.lifecycle.viewModelScope
//import com.myelin.xairalite.data.api.TextRequest
//import com.myelin.xairalite.data.api.VoiceApiService
////import dagger.hilt.android.lifecycle.HiltViewModel
//import kotlinx.coroutines.launch
//import javax.inject.Inject
//
//@HiltViewModel
//class VoiceViewModel @Inject constructor(
//    private val voiceApiService: VoiceApiService
//) : ViewModel() {
//
//    fun sendTextToServer(text: String) {
//        viewModelScope.launch {
//            try {
//                val response = voiceApiService.sendText(TextRequest(text))
//                if (response.isSuccessful) {
//                    Log.d("VoiceAPI", "Response: ${response.body()?.result}")
//                } else {
//                    Log.e("VoiceAPI", "Error: ${response.code()} - ${response.message()}")
//                }
//            } catch (e: Exception) {
//                Log.e("VoiceAPI", "Exception: ${e.localizedMessage}")
//            }
//        }
//    }
//}
//
//annotation class HiltViewModel
