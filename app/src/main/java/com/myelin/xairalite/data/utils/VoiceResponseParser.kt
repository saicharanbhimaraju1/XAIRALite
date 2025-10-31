package com.myelin.xairalite.data.utils

import android.util.Log
import com.myelin.xairalite.MainActivity
import com.myelin.xairalite.SpeechEmotion
import com.myelin.xairalite.TTSManager
import com.myelin.xairalite.data.api.TextResponse
import com.myelin.xairalite.presentation.RecordingState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import retrofit2.Response

suspend fun parseResponse(
    response: Response<TextResponse>,
    context: MainActivity,
    onStateUpdate: (String, String) -> Unit
): Pair<String?, String?> {
    var parsedAction: String? = null
    var parsedMessage: String? = null
    val TAG = "VoiceResponseParser"

    try {
        if (!response.isSuccessful && response.body()!=null) {
            Log.e(TAG, "Server error: ${response.code()} ${response.message()}")
            withContext(Dispatchers.Main) {
                onStateUpdate("hi", "Start Listening")
//                hideOverlay(context)
            }
            return Pair(null, null) // ✅ function must return Pair
        }

        val body = response.body()
        if (body == null) {
            Log.e(TAG, "Empty response body from server")
            withContext(Dispatchers.Main) {
                onStateUpdate("hi", "Start Listening")
//                hideOverlay(context)
            }
            return Pair(null, null) // ✅ function must return Pair
        }

        // ✅ Directly access parsed fields from TextResponse
        val action = body.name
        val message = body.parameters.response

        parsedAction = action
        parsedMessage = message

        Log.d(TAG, "Parsed Action: $action")
        Log.d(TAG, "Parsed Message: $message")

        when (action) {
            "suggest_entertainment_options", "suggest_wellness" -> {
                Log.d(TAG, "Action '$action' - will auto-trigger next recording after TTS")

//                shouldAutoTriggerNext = true
//                autoTriggerContext = context
//                autoTriggerStateUpdate = onStateUpdate

                withContext(Dispatchers.Main) {
//                    speakResponse(message, onStateUpdate)
                }
            }

            "chat", "tell_story", "word_games" -> {
//                shouldAutoTriggerNext = false
                withContext(Dispatchers.Main) {
//                    speakResponse(message, onStateUpdate)

                }
            }

            "open_antakshari", "open_karaoke", "open_beatgenie", "open_airconsole",
            "open_wellness_calm", "open_wellness_cheer" -> {
////                shouldAutoTriggerNext = false
//                withContext(Dispatchers.Main) {
//                    handleAction(action, context) { launched ->
//                        onStateUpdate("hi", "Start Listening")
//                        hideOverlay(context)
//                        if (!launched) {
//                            Log.e(TAG, "App launch failed for action: $action")
//                        }
//                    }
//                }

            }

            else -> {
//                Log.w(TAG, "Unknown action: $action")
//                shouldAutoTriggerNext = false
//                withContext(Dispatchers.Main) {
//                    speakResponse(message, onStateUpdate)
//                }
            }
        }

    } catch (e: Exception) {
//        Log.e(TAG, "Failed to parse response", e)
//        shouldAutoTriggerNext = false
//        withContext(Dispatchers.Main) {
//            onStateUpdate("hi", "Start Listening")
//            hideOverlay(context)
//        }
    }

    return Pair(parsedAction, parsedMessage) // ✅ always return a Pair
}
