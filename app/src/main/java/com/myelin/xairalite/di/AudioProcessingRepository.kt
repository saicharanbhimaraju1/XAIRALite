//package com.myelin.xairalite.di
//
//import android.content.BroadcastReceiver
//import android.content.Context
//import android.content.Intent
//import android.content.IntentFilter
//import android.content.pm.PackageManager
//import android.os.Build
//import android.util.Log
//import android.widget.Toast
//import androidx.core.content.ContextCompat
//import com.myelin.xaira.data.AudioRecorder
//import com.myelin.xaira.data.SilenceDetector
//import com.myelin.xaira.data.tts.TTSRepository
//import com.myelin.xaira.data.elevenLabs.ElevenLabsRepository
//import com.myelin.xaira.mqtt.XairaMqttBackgroundPublisher
//import com.myelin.xaira.overlay.XairaFloatingOverlayService
//import kotlinx.coroutines.Dispatchers
//import kotlinx.coroutines.delay
//import kotlinx.coroutines.launch
//import kotlinx.coroutines.withContext
//import org.json.JSONObject
//import java.io.File
//import java.io.FileOutputStream
//import javax.inject.Inject
//import javax.inject.Singleton
//
//@Singleton
//class AudioProcessingRepository @Inject constructor(
//    private val voiceRepository: VoiceRepository,
//    private val ttsRepository: TTSRepository,
//    private val elevenLabsRepository: ElevenLabsRepository,
//    private val mqttBackgroundPublisher: XairaMqttBackgroundPublisher
//) {
//    companion object {
//        private const val TAG = "AudioProcessingRepo"
//        private const val SAMPLE_RATE = 44100
//    }
//
//    private val audioRecorder = AudioRecorder()
//    private val silenceDetector = SilenceDetector()
//    private var isProcessing = false
//    private var userRequestedStop = false
//
//    // Track if we should auto-trigger next recording cycle
//    private var shouldAutoTriggerNext = false
//    private var autoTriggerContext: Context? = null
//    private var autoTriggerStateUpdate: ((String, String) -> Unit)? = null
//
//    private var stopProcessingReceiver: BroadcastReceiver? = null
//    private var isReceiverRegistered = false
//
//    init {
//        // Listen for TTS completion to trigger next recording cycle if needed
//        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
//            ttsRepository.ttsCompleted.collect {
//                if (shouldAutoTriggerNext && !userRequestedStop) {
//                    Log.d(TAG, "TTS completed - auto-triggering next recording cycle")
//                    shouldAutoTriggerNext = false
//
//                    val context = autoTriggerContext
//                    val stateUpdate = autoTriggerStateUpdate
//
//                    if (context != null) {
//                        delay(500)
//                        handleHarmanTrigger(context, stateUpdate ?: { _, _ -> })
//                    }
//                } else if (userRequestedStop) {
//                    Log.d(TAG, "TTS completed but user requested stop - not auto-triggering")
//                    // Hide overlay since user stopped
//                    autoTriggerContext?.let { ctx ->
//                        withContext(Dispatchers.Main) {
//                            hideOverlay(ctx)
//                        }
//                    }
//                    // Clear the auto-trigger state
//                    shouldAutoTriggerNext = false
//                }
//            }
//        }
//    }
//
//    fun registerStopListener(context: Context) {
//        if (isReceiverRegistered) {
//            Log.d(TAG, "Stop listener already registered, skipping")
//            return
//        }
//
//        Log.d(TAG, "════════════════════════════════════════")
//        Log.d(TAG, "📡 REGISTERING STOP LISTENER")
//        Log.d(TAG, "════════════════════════════════════════")
//
//        stopProcessingReceiver = object : BroadcastReceiver() {
//            override fun onReceive(ctx: Context?, intent: Intent?) {
//                Log.d(TAG, "════════════════════════════════════════")
//                Log.d(TAG, "🛑 BROADCAST RECEIVED IN AUDIO PROCESSING REPO")
//                Log.d(TAG, "  Action: ${intent?.action}")
//                Log.d(TAG, "  Context: $ctx")
//                Log.d(TAG, "════════════════════════════════════════")
//
//                if (intent?.action == "com.myelin.xaira.USER_STOPPED_PROCESSING") {
//                    Log.d(TAG, "✓ Action matched - handling user stop")
//                    handleUserStop(context)
//                } else {
//                    Log.w(TAG, "✗ Action did not match, received: ${intent?.action}")
//                }
//            }
//        }
//
//        try {
//            val filter = IntentFilter("com.myelin.xaira.USER_STOPPED_PROCESSING")
//            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
//                context.registerReceiver(
//                    stopProcessingReceiver,
//                    filter,
//                    Context.RECEIVER_NOT_EXPORTED
//                )
//                Log.d(TAG, "✓ Receiver registered (API 33+, NOT_EXPORTED)")
//            } else {
//                context.registerReceiver(
//                    stopProcessingReceiver,
//                    filter
//                )
//                Log.d(TAG, "✓ Receiver registered (API < 33)")
//            }
//            isReceiverRegistered = true
//            Log.d(TAG, "✓ Stop processing receiver registered successfully")
//            Log.d(TAG, "════════════════════════════════════════")
//        } catch (e: Exception) {
//            Log.e(TAG, "✗ CRITICAL: Failed to register receiver: ${e.message}", e)
//            Log.d(TAG, "════════════════════════════════════════")
//        }
//    }
//
//    fun unregisterStopListener(context: Context) {
//        if (isReceiverRegistered) {
//            try {
//                context.unregisterReceiver(stopProcessingReceiver)
//                isReceiverRegistered = false
//                Log.d(TAG, "Stop processing receiver unregistered")
//            } catch (e: Exception) {
//                Log.w(TAG, "Error unregistering receiver: ${e.message}")
//            }
//        }
//    }
//
//    private fun handleUserStop(context: Context) {
//        Log.d(TAG, "User requested stop - setting flags")
//        userRequestedStop = true
//        shouldAutoTriggerNext = false
//
//        // Stop all ongoing processes
//        stopProcessing()
//
//        // Hide overlay
//        kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch {
//            hideOverlay(context)
//        }
//
//        Log.d(TAG, "All processes stopped by user interaction")
//    }
//
//    suspend fun handleHarmanTrigger(
//        context: Context,
//        onStateUpdate: (String, String) -> Unit = { _, _ -> }
//    ) {
//        // Reset user stop flag on new trigger
//        userRequestedStop = false
//
//        if (!checkPermissions(context)) {
//            Log.e(TAG, "Microphone permission required")
//            return
//        }
//
//        // If already processing, ignore new trigger
//        if (isProcessing) {
//            Log.d(TAG, "Trigger ignored - already busy")
//            return
//        }
//
//        isProcessing = true
//        Log.d(TAG, "Starting new processing cycle - isProcessing = true")
//
//        try {
//            Log.d(TAG, "MQTT trigger: start silence detection recording")
//
//            // Register stop listener
//            registerStopListener(context)
//
//            // Show overlay at the start of recording cycle
//            withContext(Dispatchers.Main) {
//                showOverlay(context)
//            }
//
//            // Start listening with state update
//            onStateUpdate("listening", "Listening..")
//
//            // Use silence detection to record audio
//            val audioData = recordAudioWithSilenceDetection(context)
//
//            // Check if user stopped during recording
//            if (userRequestedStop) {
//                Log.d(TAG, "User stopped during recording - aborting")
//                onStateUpdate("hi", "Start Listening")
//                return
//            }
//
//            // Process the audio
//            if (audioData.isNotEmpty()) {
//                Log.d(TAG, "Audio recorded successfully, size: ${audioData.size} samples")
//                onStateUpdate("thinking", "Fetching..")
//                sendAudioToServer(context, audioData, onStateUpdate)
//            } else {
//                Log.e(TAG, "No audio data recorded")
//                onStateUpdate("hi", "Start Listening")
//                withContext(Dispatchers.Main) {
//                    hideOverlay(context)
//                }
//            }
//
//        } catch (e: Exception) {
//            Log.e(TAG, "Error in handleHarmanTrigger", e)
//            onStateUpdate("hi", "Start Listening")
//            withContext(Dispatchers.Main) {
//                hideOverlay(context)
//            }
//        } finally {
//            // FIXED: Always reset isProcessing to false after the cycle completes
//            // This allows auto-trigger to start a new cycle
//            isProcessing = false
//            Log.d(TAG, "Processing cycle complete - isProcessing = false")
//        }
//    }
//
//    private fun showOverlay(context: Context) {
//        try {
//            val overlayIntent = Intent(context, XairaFloatingOverlayService::class.java)
//            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
//                context.startForegroundService(overlayIntent)
//            } else {
//                context.startService(overlayIntent)
//            }
//
//            // Enable the GIF
//            val enableIntent = Intent(XairaFloatingOverlayService.ACTION_STOP_PROCESSING)
//            enableIntent.putExtra("should_stop", false)
//            context.sendBroadcast(enableIntent)
//
//            Log.d(TAG, "Overlay service started and GIF enabled")
//        } catch (e: Exception) {
//            Log.e(TAG, "Failed to start overlay service: ${e.message}")
//        }
//    }
//
//    private fun hideOverlay(context: Context) {
//        try {
//            val overlayIntent = Intent(context, XairaFloatingOverlayService::class.java)
//            context.stopService(overlayIntent)
//            Log.d(TAG, "Overlay service stopped")
//        } catch (e: Exception) {
//            Log.w(TAG, "Failed to stop overlay service: ${e.message}")
//        }
//    }
//
//    private suspend fun recordAudioWithSilenceDetection(context: Context): ShortArray = withContext(Dispatchers.IO) {
//        Log.d(TAG, "Starting silence detection recording")
//
//        try {
//            val audioData = silenceDetector.startListeningAndRecord(context)
//
//            // Check if user stopped during recording
//            if (userRequestedStop) {
//                Log.d(TAG, "User stopped - returning empty audio data")
//                return@withContext shortArrayOf()
//            }
//
//            Log.d(TAG, "Silence detection recording completed. Samples: ${audioData.size}")
//
//            val hasAudio = audioData.any { kotlin.math.abs(it.toInt()) > 50 }
//            Log.d(TAG, "Audio data contains sound: $hasAudio")
//
//            return@withContext audioData
//
//        } catch (e: SecurityException) {
//            Log.e(TAG, "SecurityException: Microphone access denied", e)
//            return@withContext shortArrayOf()
//        } catch (e: Exception) {
//            Log.e(TAG, "Error during audio recording", e)
//            return@withContext shortArrayOf()
//        }
//    }
//
//    private fun escapeForJson(input: String): String {
//        return buildString {
//            for (c in input) {
//                when (c) {
//                    '\"' -> append("\\\"")
//                    '\\' -> append("\\\\")
//                    '\b' -> append("\\b")
//                    '\u000C' -> append("\\f")
//                    '\n' -> append("\\n")
//                    '\r' -> append("\\r")
//                    '\t' -> append("\\t")
//                    else -> {
//                        if (c < ' ') {
//                            append(String.format("\\u%04x", c.code))
//                        } else {
//                            append(c)
//                        }
//                    }
//                }
//            }
//        }
//    }
//
//    private fun sanitizeJson(json: String): String {
//        val regex = Regex(""""response"\s*:\s*"([^"]*)"""", RegexOption.DOT_MATCHES_ALL)
//        return regex.replace(json) { match ->
//            val originalContent = match.groupValues[1]
//            val escapedContent = escapeForJson(originalContent)
//            """"response":"$escapedContent""""
//        }
//    }
//
//    private suspend fun sendAudioToServer(
//        context: Context,
//        audioData: ShortArray,
//        onStateUpdate: (String, String) -> Unit
//    ) {
//        // Check if user stopped before sending
//        if (userRequestedStop) {
//            Log.d(TAG, "User stopped - aborting server request")
//            return
//        }
//
//        try {
//            val tempFile = createTempWavFile(context, audioData)
//            Log.d(TAG, "Temp WAV: ${tempFile.absolutePath} size=${tempFile.length()}")
//
//            val response = voiceRepository.sendVoiceMessage(tempFile)
//
//            // Check if user stopped during request
//            if (userRequestedStop) {
//                Log.d(TAG, "User stopped during server request - aborting")
//                tempFile.delete()
//                return
//            }
//
//            if (response.isSuccessful && response.body() != null) {
//                var responseJson = response.body()!!.string().trim()
//                val openCount = responseJson.count { it == '{' }
//                val closeCount = responseJson.count { it == '}' }
//                Log.d(TAG, "Close count: $closeCount, Open count: $openCount")
//
//                if (closeCount < openCount) {
//                    responseJson += "}".repeat(openCount - closeCount)
//                }
//                Log.d(TAG, "Raw server response: $responseJson")
//
//                try {
//                    val fixedJson = sanitizeJson(responseJson)
//                    val jsonObj = JSONObject(fixedJson)
//                    val action = jsonObj.optString("name")
//                    val parameters = jsonObj.optJSONObject("parameters")
//                    val message = parameters?.let {
//                        if (it.length() > 0) {
//                            val firstKey = it.keys().next()
//                            it.optString(firstKey)
//                        } else null
//                    }
//
//                    // Check again before processing response
//                    if (userRequestedStop) {
//                        Log.d(TAG, "User stopped - not processing server response")
//                        tempFile.delete()
//                        return
//                    }
//
//                    when (action) {
//                        "suggest_entertainment_options", "suggest_wellness" -> {
//                            Log.d(TAG, "Action '$action' - will auto-trigger next recording after TTS")
//
//                            shouldAutoTriggerNext = true
//                            autoTriggerContext = context
//                            autoTriggerStateUpdate = onStateUpdate
//
//                            withContext(Dispatchers.Main) {
//                                speakResponse(message ?: "Okay", onStateUpdate)
//                            }
//                        }
//                        "chat", "tell_story", "word_games" -> {
//                            shouldAutoTriggerNext = false
//                            withContext(Dispatchers.Main) {
//                                speakResponse(message ?: "Okay", onStateUpdate)
//                            }
//                        }
//                        "open_antakshari", "open_karaoke", "open_beatgenie", "open_airconsole",
//                        "open_wellness_calm", "open_wellness_cheer" -> {
//                            shouldAutoTriggerNext = false
//                            withContext(Dispatchers.Main) {
//                                handleAction(action, context) { launched ->
//                                    if (launched) {
//                                        onStateUpdate("hi", "Start Listening")
//                                        hideOverlay(context)
//                                    } else {
//                                        Log.e(TAG, "App launch failed for action: $action")
//                                        onStateUpdate("hi", "Start Listening")
//                                        hideOverlay(context)
//                                    }
//                                }
//                            }
//                        }
//                        else -> {
//                            Log.w(TAG, "Unknown action: $action")
//                            shouldAutoTriggerNext = false
//                            withContext(Dispatchers.Main) {
//                                speakResponse(message ?: "Okay", onStateUpdate)
//                            }
//                        }
//                    }
//                } catch (e: Exception) {
//                    Log.e(TAG, "JSON parse failed", e)
//                    shouldAutoTriggerNext = false
//                    onStateUpdate("hi", "Start Listening")
//                    withContext(Dispatchers.Main) {
//                        hideOverlay(context)
//                    }
//                }
//            } else {
//                Log.e(TAG, "Server error ${response.code()} ${response.message()}")
//                shouldAutoTriggerNext = false
//                onStateUpdate("hi", "Start Listening")
//                withContext(Dispatchers.Main) {
//                    hideOverlay(context)
//                }
//            }
//
//            if (tempFile.exists()) {
//                tempFile.delete()
//                Log.d(TAG, "Deleted temp file")
//            }
//
//        } catch (e: Exception) {
//            Log.e(TAG, "Error sending audio", e)
//            shouldAutoTriggerNext = false
//            onStateUpdate("hi", "Start Listening")
//            withContext(Dispatchers.Main) {
//                hideOverlay(context)
//            }
//        }
//    }
//
//    private fun handleAction(action: String, context: Context, onAppLaunched: (Boolean) -> Unit) {
//        val packageName = when (action) {
//            "open_antakshari" -> "com.myelin.antakshari_android_8295"
//            "open_karaoke" -> "com.stingray.karaoke.car"
//            "open_beatgenie" -> "com.myelin.mag"
//            "open_airconsole" -> "com.airconsole.airconsoleautomotive"
//            "open_wellness" -> "com.harman.jbl_tata_phase_two"
//            "open_wellness_calm" -> "com.harman.jbl_tata_phase_two"
//            "open_wellness_cheer" -> "com.harman.jbl_tata_phase_two"
//            else -> null
//        }
//
//        if (packageName != null) {
//            val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
//            if (launchIntent != null) {
//                context.startActivity(launchIntent.apply {
//                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
//                })
//
//                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
//                    try {
//                        val success = mqttBackgroundPublisher.publishAppLaunch(
//                            action = action,
//                            context = context
//                        )
//                        if (success) {
//                            Log.d(TAG, "Background MQTT message sent successfully for action: $action")
//                        } else {
//                            Log.w(TAG, "Failed to send background MQTT message for action: $action")
//                        }
//                    } catch (e: Exception) {
//                        Log.e(TAG, "Error sending background MQTT message for action: $action", e)
//                    }
//                }
//
//                onAppLaunched(true)
//            } else {
//                Toast.makeText(context, "App not installed", Toast.LENGTH_SHORT).show()
//                onAppLaunched(false)
//            }
//        } else {
//            Log.w(TAG, "Unknown action received: $action")
//            onAppLaunched(false)
//        }
//    }
//
//    fun cleanup() {
//        mqttBackgroundPublisher.disconnect()
//        shouldAutoTriggerNext = false
//        autoTriggerContext?.let { unregisterStopListener(it) }
//        autoTriggerContext = null
//        autoTriggerStateUpdate = null
//    }
//
//    private suspend fun createTempWavFile(context: Context, audioData: ShortArray): File =
//        withContext(Dispatchers.IO) {
//            val tempFile = File(context.cacheDir, "temp_recording_${System.currentTimeMillis()}.wav")
//            val channels = 1
//            val sampleRate = SAMPLE_RATE
//            val bitsPerSample = 16
//            val byteRate = sampleRate * channels * bitsPerSample / 8
//            val totalAudioLen = audioData.size * 2
//            val totalDataLen = totalAudioLen + 36
//
//            FileOutputStream(tempFile).use { fos ->
//                fos.write(buildWavHeader(totalAudioLen.toLong(), totalDataLen.toLong(), sampleRate, channels, byteRate))
//                val buf = ByteArray(audioData.size * 2)
//                var i = 0
//                for (s in audioData) {
//                    buf[i++] = (s.toInt() and 0xFF).toByte()
//                    buf[i++] = ((s.toInt() shr 8) and 0xFF).toByte()
//                }
//                fos.write(buf)
//                fos.flush()
//            }
//            Log.d(TAG, "WAV created: ${tempFile.absolutePath}")
//            tempFile
//        }
//
//    private fun buildWavHeader(
//        totalAudioLen: Long,
//        totalDataLen: Long,
//        sampleRate: Int,
//        channels: Int,
//        byteRate: Int
//    ): ByteArray {
//        val header = ByteArray(44)
//        header[0] = 'R'.code.toByte()
//        header[1] = 'I'.code.toByte()
//        header[2] = 'F'.code.toByte()
//        header[3] = 'F'.code.toByte()
//        header[4] = (totalDataLen and 0xff).toByte()
//        header[5] = ((totalDataLen shr 8) and 0xff).toByte()
//        header[6] = ((totalDataLen shr 16) and 0xff).toByte()
//        header[7] = ((totalDataLen shr 24) and 0xff).toByte()
//        header[8] = 'W'.code.toByte()
//        header[9] = 'A'.code.toByte()
//        header[10] = 'V'.code.toByte()
//        header[11] = 'E'.code.toByte()
//        header[12] = 'f'.code.toByte()
//        header[13] = 'm'.code.toByte()
//        header[14] = 't'.code.toByte()
//        header[15] = ' '.code.toByte()
//        header[16] = 16
//        header[17] = 0
//        header[18] = 0
//        header[19] = 0
//        header[20] = 1
//        header[21] = 0
//        header[22] = channels.toByte()
//        header[23] = 0
//        header[24] = (sampleRate and 0xff).toByte()
//        header[25] = ((sampleRate shr 8) and 0xff).toByte()
//        header[26] = ((sampleRate shr 16) and 0xff).toByte()
//        header[27] = ((sampleRate shr 24) and 0xff).toByte()
//        header[28] = (byteRate and 0xff).toByte()
//        header[29] = ((byteRate shr 8) and 0xff).toByte()
//        header[30] = ((byteRate shr 16) and 0xff).toByte()
//        header[31] = ((byteRate shr 24) and 0xff).toByte()
//        header[32] = ((channels * 16) / 8).toByte()
//        header[33] = 0
//        header[34] = 16
//        header[35] = 0
//        header[36] = 'd'.code.toByte()
//        header[37] = 'a'.code.toByte()
//        header[38] = 't'.code.toByte()
//        header[39] = 'a'.code.toByte()
//        header[40] = (totalAudioLen and 0xff).toByte()
//        header[41] = ((totalAudioLen shr 8) and 0xff).toByte()
//        header[42] = ((totalAudioLen shr 16) and 0xff).toByte()
//        header[43] = ((totalAudioLen shr 24) and 0xff).toByte()
//        return header
//    }
//
//    private fun speakResponse(text: String, onStateUpdate: (String, String) -> Unit) {
//        // Check if user stopped before speaking
//        if (userRequestedStop) {
//            Log.d(TAG, "User stopped - not starting TTS")
//            return
//        }
//
//        Log.d(TAG, "Starting TTS: $text")
//        onStateUpdate("speaking", "Stop Speaking")
//        ttsRepository.speak(text)
//        val cleaned = text.replace("\n", " ")
//        val sentences = cleaned.split(Regex("[\\.!?]"))
//        for (sentence in sentences) {
//            if (sentence.isNotBlank()) {
//                elevenLabsRepository.sendText(sentence)
//            }
//        }
//        elevenLabsRepository.commit()
//    }
//
//    private fun checkPermissions(context: Context): Boolean {
//        return ContextCompat.checkSelfPermission(
//            context, android.Manifest.permission.RECORD_AUDIO
//        ) == PackageManager.PERMISSION_GRANTED
//    }
//
//    fun stopProcessing() {
//        Log.d(TAG, "Stopping all processing")
//
//        audioRecorder.stopRecording()
//        silenceDetector.stopRecording()
//        ttsRepository.stopSpeaking()
//        elevenLabsRepository.commit()
//        userRequestedStop = true
//        // Note: isProcessing is NOT reset here, it's managed by the finally block in handleHarmanTrigger
//    }
//}