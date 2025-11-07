package com.myelin.xairalite

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.*
import kotlin.coroutines.resume

class TTSManager(
    private val context: Context,
    private val onInitialized: ((Boolean) -> Unit)? = null
) : TextToSpeech.OnInitListener {

    // TTS instance
    private var textToSpeech: TextToSpeech? = null

    // State management
    private var isInitialized = false
    private var isSpeaking = false
    private var isEnabled = true

    // Configuration
    private var speechRate = 0.9f
    private var pitch = 1.0f
    private var currentLanguage = Locale("en", "IN")

    // Callbacks
    private var onSpeechStart: (() -> Unit)? = null
    private var onSpeechComplete: (() -> Unit)? = null
    private var onSpeechError: ((String?) -> Unit)? = null
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())


    companion object {
        private const val TAG = "TTSManager"
        private const val UTTERANCE_ID_PREFIX = "tts_utterance_"
    }

    init {
        initializeTTS()
    }

    private fun initializeTTS() {
        try {
            textToSpeech = TextToSpeech(context, this)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize TTS", e)
            onInitialized?.invoke(false)
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            textToSpeech?.let { tts ->
                // Set language
                val languageResult = tts.setLanguage(currentLanguage)

                if (languageResult == TextToSpeech.LANG_MISSING_DATA ||
                    languageResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                    Log.e(TAG, "Language not supported: $currentLanguage")
                    // Fallback to default language
                    tts.setLanguage(Locale.getDefault())
                }

                // Configure TTS settings
                configureTTS()

                isInitialized = true
                Log.d(TAG, "TTS initialized successfully")
                onInitialized?.invoke(true)
            }
        } else {
            Log.e(TAG, "TTS initialization failed with status: $status")
            onInitialized?.invoke(false)
        }
    }

    private fun configureTTS() {
        textToSpeech?.let { tts ->
            // Set speech rate and pitch
            tts.setSpeechRate(speechRate)
            tts.setPitch(pitch)

            // Set up progress listener
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    isSpeaking = true
                    onSpeechStart?.invoke()
                    Log.d(TAG, "Speech started: $utteranceId")
                }

                override fun onDone(utteranceId: String?) {
                    isSpeaking = false
                    onSpeechComplete?.invoke()
                    Log.d(TAG, "Speech completed: $utteranceId")
                }

                override fun onError(utteranceId: String?) {
                    isSpeaking = false
                    onSpeechError?.invoke(utteranceId)
                    Log.e(TAG, "Speech error: $utteranceId")
                }

                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                    isSpeaking = false
                    Log.d(TAG, "Speech stopped: $utteranceId, interrupted: $interrupted")
                }
            })
        }
    }

    /**
     * Speak the given text
     * @param text The text to speak
     * @param queueMode How to handle the speech (QUEUE_FLUSH or QUEUE_ADD)
     * @param priority Priority of the speech (for interruption handling)
     */
    fun speak(
        text: String,
        queueMode: Int = TextToSpeech.QUEUE_FLUSH,
        priority: SpeechPriority = SpeechPriority.NORMAL
    ) {
        if (!isInitialized || !isEnabled) {
            Log.w(TAG, "TTS not ready or disabled. Cannot speak: $text")
            return
        }

        if (text.isBlank()) {
            Log.w(TAG, "Empty text provided")
            return
        }

        textToSpeech?.let { tts ->
            val utteranceId = generateUtteranceId()
            val params = Bundle().apply {
                putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)

                // Add priority-based parameters
                when (priority) {
                    SpeechPriority.HIGH -> {
                        putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
                    }
                    SpeechPriority.LOW -> {
                        putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 0.7f)
                    }
                    SpeechPriority.NORMAL -> {
                        putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 0.9f)
                    }
                }
            }

            val result = tts.speak(text, queueMode, params, utteranceId)

            if (result == TextToSpeech.ERROR) {
                Log.e(TAG, "Failed to speak text: $text")
            } else {
                Log.d(TAG, "Speaking: $text")
            }
        }
    }

    /**
     * Speak text and wait for completion (coroutine version)
     */
    suspend fun speakAndWait(
        text: String,
        queueMode: Int = TextToSpeech.QUEUE_FLUSH,
        priority: SpeechPriority = SpeechPriority.NORMAL
    ): Boolean = suspendCancellableCoroutine { continuation ->

        if (!isInitialized || !isEnabled) {
            continuation.resume(false)
            return@suspendCancellableCoroutine
        }

        var isResumed = false

        // Set up one-time listeners
        val originalOnComplete = onSpeechComplete
        val originalOnError = onSpeechError

        onSpeechComplete = {
            if (!isResumed) {
                isResumed = true
                onSpeechComplete = originalOnComplete
                onSpeechError = originalOnError
                continuation.resume(true)
            }
        }

        onSpeechError = { utteranceId ->
            if (!isResumed) {
                isResumed = true
                onSpeechComplete = originalOnComplete
                onSpeechError = originalOnError
                continuation.resume(false)
            }
        }

        // Handle cancellation
        continuation.invokeOnCancellation {
            stop()
            onSpeechComplete = originalOnComplete
            onSpeechError = originalOnError
        }

        // Start speaking
        speak(text, queueMode, priority)
    }

    /**
     * Stop current speech
     */
    fun stop() {
        textToSpeech?.stop()
        isSpeaking = false
        Log.d(TAG, "Speech stopped")
    }

    /**
     * Check if TTS is currently speaking
     */
    fun isSpeaking(): Boolean {
        return textToSpeech?.isSpeaking ?: false || isSpeaking
    }

    /**
     * Enable/disable TTS
     */
    fun setEnabled(enabled: Boolean) {
        isEnabled = enabled
        if (!enabled && isSpeaking()) {
            stop()
        }
        Log.d(TAG, "TTS enabled: $enabled")
    }

    /**
     * Set speech rate (0.5 = half speed, 1.0 = normal, 2.0 = double speed)
     */
    fun setSpeechRate(rate: Float) {
        speechRate = rate.coerceIn(0.1f, 3.0f)
        textToSpeech?.setSpeechRate(speechRate)
        Log.d(TAG, "Speech rate set to: $speechRate")
    }

    /**
     * Set pitch (0.5 = lower, 1.0 = normal, 2.0 = higher)
     */
    fun setPitch(pitch: Float) {
        this.pitch = pitch.coerceIn(0.1f, 2.0f)
        textToSpeech?.setPitch(this.pitch)
        Log.d(TAG, "Pitch set to: ${this.pitch}")
    }

    /**
     * Set language
     */
    fun setLanguage(locale: Locale): Boolean {
        currentLanguage = locale
        textToSpeech?.let { tts ->
            val result = tts.setLanguage(locale)
            val isSupported = result != TextToSpeech.LANG_MISSING_DATA &&
                    result != TextToSpeech.LANG_NOT_SUPPORTED

            if (!isSupported) {
                Log.w(TAG, "Language not supported: $locale")
            } else {
                Log.d(TAG, "Language set to: $locale")
            }

            return isSupported
        }
        return false
    }

    /**
     * Get available languages
     */
    fun getAvailableLanguages(): Set<Locale>? {
        return textToSpeech?.availableLanguages
    }

    /**
     * Set callbacks for speech events
     */
    fun setSpeechCallbacks(
        onStart: (() -> Unit)? = null,
        onComplete: (() -> Unit)? = null,
        onError: ((String?) -> Unit)? = null
    ) {
        onSpeechStart = onStart
        onSpeechComplete = onComplete
        onSpeechError = onError
    }

    /**
     * Quick speak with predefined settings for car scenarios
     */
    fun speakCarResponse(text: String) {
        speak(text, TextToSpeech.QUEUE_FLUSH, SpeechPriority.HIGH)
    }

    fun speakNotification(text: String) {
        speak(text, TextToSpeech.QUEUE_ADD, SpeechPriority.NORMAL)
    }

    fun speakBackground(text: String) {
        speak(text, TextToSpeech.QUEUE_ADD, SpeechPriority.LOW)
    }

    /**
     * Speak with emotional tone (simplified version)
     */
    fun speakWithEmotion(
        text: String,
        emotion: SpeechEmotion,
        onComplete: (() -> Unit)? = null
    ) {
        val originalRate = speechRate
        val originalPitch = pitch

        when (emotion) {
            SpeechEmotion.EXCITED -> { setSpeechRate(1.2f); setPitch(1.3f) }
            SpeechEmotion.CALM -> { setSpeechRate(0.8f); setPitch(0.9f) }
            SpeechEmotion.URGENT -> { setSpeechRate(1.3f); setPitch(1.1f) }
            SpeechEmotion.FRIENDLY -> { setSpeechRate(0.9f); setPitch(1.1f) }
            SpeechEmotion.NEUTRAL -> {}
        }

        val utteranceId = UUID.randomUUID().toString()

        textToSpeech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}

            override fun onDone(utteranceId: String?) {
                // Restore original pitch/rate
                setSpeechRate(originalRate)
                setPitch(originalPitch)

                // Post UI update on main thread
                onComplete?.let { handler.post { it() } }
            }

            override fun onError(utteranceId: String?) {
                setSpeechRate(originalRate)
                setPitch(originalPitch)
                onComplete?.let { handler.post { it() } }
            }
        })

        textToSpeech?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
    }




    /**
     * Get TTS status info
     */
    fun getStatusInfo(): TTSStatusInfo {
        return TTSStatusInfo(
            isInitialized = isInitialized,
            isEnabled = isEnabled,
            isSpeaking = isSpeaking(),
            currentLanguage = currentLanguage,
            speechRate = speechRate,
            pitch = pitch,
            availableLanguages = getAvailableLanguages()?.size ?: 0
        )
    }

    private fun generateUtteranceId(): String {
        return "$UTTERANCE_ID_PREFIX${System.currentTimeMillis()}"
    }

    /**
     * Clean up resources
     */
    fun shutdown() {
        textToSpeech?.let { tts ->
            tts.stop()
            tts.shutdown()
        }
        textToSpeech = null
        isInitialized = false
        isSpeaking = false
        Log.d(TAG, "TTS shutdown complete")
    }
}

// Supporting enums and data classes
enum class SpeechPriority {
    LOW,
    NORMAL,
    HIGH
}

enum class SpeechEmotion {
    NEUTRAL,
    EXCITED,
    CALM,
    URGENT,
    FRIENDLY
}

data class TTSStatusInfo(
    val isInitialized: Boolean,
    val isEnabled: Boolean,
    val isSpeaking: Boolean,
    val currentLanguage: Locale,
    val speechRate: Float,
    val pitch: Float,
    val availableLanguages: Int
)

// Usage examples and helper extensions
object TTSHelper {

    /**
     * Create TTS responses for car commands
     */
    fun createCarResponse(intent: CarIntent, entities: Map<String, String>): String {
        return when (intent) {
            CarIntent.CLIMATE_CONTROL -> {
                val action = entities["action"] ?: "unknown"
                val temp = entities["temperature"]

                when (action) {
                    "increase" -> if (temp != null) {
                        "Increasing temperature to $temp degrees"
                    } else {
                        "Making it warmer for you"
                    }
                    "decrease" -> if (temp != null) {
                        "Decreasing temperature to $temp degrees"
                    } else {
                        "Making it cooler for you"
                    }
                    "turn_on" -> "Air conditioning is now on"
                    "turn_off" -> "Air conditioning is now off"
                    else -> "Climate control adjusted"
                }
            }

            CarIntent.OPEN_APP -> {
                val app = entities["app"] ?: "the requested app"
                when (app.lowercase()) {
                    "spotify", "music" -> "Opening Spotify for you"
                    "google maps", "navigation" -> "Opening navigation"
                    "phone" -> "Opening phone app"
                    "contacts" -> "Opening your contacts"
                    else -> "Opening $app"
                }
            }

            CarIntent.WINDOW_CONTROL -> {
                val action = entities["action"] ?: "adjusting"
                val position = entities["position"] ?: "all"

                val positionText = when (position) {
                    "driver" -> "driver side"
                    "passenger" -> "passenger side"
                    "front" -> "front"
                    "rear", "back" -> "rear"
                    "all" -> ""
                    else -> position
                }

                when (action) {
                    "open" -> "Opening ${if (positionText.isNotEmpty()) "$positionText " else ""}windows"
                    "close" -> "Closing ${if (positionText.isNotEmpty()) "$positionText " else ""}windows"
                    else -> "Adjusting ${if (positionText.isNotEmpty()) "$positionText " else ""}windows"
                }
            }

            CarIntent.PLAY_MUSIC -> {
                val type = entities["type"] ?: "music"
                val action = entities["action"] ?: "play"

                when (type) {
                    "song", "track" -> "Playing your song"
                    "playlist" -> "Starting your playlist"
                    "album" -> "Playing the album"
                    "general" -> "Starting music for you"
                    else -> "Music is now playing"
                }
            }

            CarIntent.PAUSE_MUSIC -> {
                "Music paused"
            }

            CarIntent.NEXT_SONG -> {
                "Skipping to the next track"
            }

            CarIntent.PREVIOUS_SONG -> {
                "Going back to the previous track"
            }

            CarIntent.UNKNOWN -> {
                listOf(
                    "I didn't catch that. Could you try again?",
                    "I'm not sure what you mean. Try asking about climate, apps, windows, or music.",
                    "Sorry, I don't understand. You can ask me to control temperature, open apps, adjust windows, or play music."
                ).random()

            }

            CarIntent.REMINDER -> {
                "added reminder"
            }
        }
    }

    /**
     * Get random confirmation phrases
     */
    fun getConfirmationPhrase(): String {
        val phrases = listOf(
            "Got it",
            "On it",
            "Sure thing",
            "Right away",
            "Consider it done",
            "No problem"
        )
        return phrases.random()
    }

    /**
     * Get error messages
     */
    fun getErrorMessage(errorType: String): String {
        return when (errorType) {
            "no_match" -> "I didn't understand that. Could you repeat?"
            "timeout" -> "I didn't hear anything. Please try again."
            "network" -> "Having trouble with voice recognition. Please check your connection."
            else -> "Sorry, there was an issue. Please try again."
        }
    }
}