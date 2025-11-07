package com.myelin.xairalite

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat
import java.util.*
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.contentValuesOf
import androidx.lifecycle.lifecycleScope

import com.myelin.xairalite.data.api.TextRequest
import com.myelin.xairalite.data.api.VoiceApiService
import com.myelin.xairalite.data.utils.parseResponse
import com.myelin.xairalite.presentation.MainScreenUiState
import com.myelin.xairalite.presentation.RecordingState
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var voiceApiService: VoiceApiService
    private lateinit var ttsManager: TTSManager
    private lateinit var speechRecognizer: SpeechRecognizer
    private lateinit var bertProcessor: BERTCommandProcessor
    private lateinit var spotifyManager: SpotifyRemoteManager
    private lateinit var appLauncher: AppLauncher
    private lateinit var voiceNotesManager: VoiceNotesManager
    private lateinit var calendarManager: CalendarManager



    private var isListening = false
    private var isProcessing = false
    private var isSpeaking = false


    private var isSpotifyConnected = false

    private val CLIENT_ID = "c39b6cde9f76448cb030b8d9991cc415"
    private val REDIRECT_URI = "com.example.carassistant://callback"

    private var uiState by mutableStateOf(MainScreenUiState())
    val sessionId = UUID.randomUUID().toString()
    companion object {
        private const val TAG = "MainActivity"
    }

    private val requestAllPermissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
            val denied = permissions.filterValues { !it }.keys
            if (denied.isEmpty()) {
                Toast.makeText(this, "All permissions granted!", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Some permissions denied: $denied", Toast.LENGTH_SHORT).show()
            }
        }
    private fun checkAndRequestPermissions() {
        val requiredPermissions = arrayOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR
        )

        val missingPermissions = requiredPermissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        if (missingPermissions.isNotEmpty()) {
            requestAllPermissionsLauncher.launch(missingPermissions.toTypedArray())
        }
    }


    @RequiresApi(Build.VERSION_CODES.P)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appLauncher = AppLauncher(this)
        checkAndRequestPermissions()

        // Initialize components
        initializeComponents()

        // Set up UI
        setContent {
            MainScreen(
                uiState = uiState,
                onStartListening = { callback ->
                    startListening { recognizedText ->
                        processVoiceCommandWithBERT(recognizedText) { result ->
                            // update uiState if needed
                        }
                    }
                }
            )
        }


        // Initialize services
        initializeBERT()
        initializeTTS()
        voiceNotesManager = VoiceNotesManager(this)
        calendarManager = CalendarManager()
        initializeSpotify()

    }
    private fun updateUiState(
        recordingState: RecordingState = uiState.recordingState,
        currentGif: String = uiState.currentGif,
        buttonText: String = uiState.buttonText,
        isLoading: Boolean = uiState.isLoading,
        errorMessage: String? = null
    ) {
        uiState = uiState.copy(
            recordingState = recordingState,
            currentGif = currentGif,
            buttonText = buttonText,
            isLoading = isLoading,
            errorMessage = errorMessage
        )
    }

    private fun initializeComponents() {
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
        bertProcessor = BERTCommandProcessor(this)
        spotifyManager = SpotifyRemoteManager(this, CLIENT_ID, REDIRECT_URI)

        Log.d(TAG, "Components initialized")
    }

    private fun initializeBERT() {
        // Initialize BERT models
        lifecycleScope.launch {
            try {
                bertProcessor.initialize()
                Log.d("BERT", "BERT models initialized successfully")
            } catch (e: Exception) {
                Log.e("BERT", "Failed to initialize BERT models", e)
                Toast.makeText(this@MainActivity,
                    "Failed to load AI models - using fallback", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun initializeTTS() {
        // Initialize TTS
        ttsManager = TTSManager(this) { isInitialized ->
            if (isInitialized) {
                // TTS is ready
                ttsManager.speakCarResponse("Car assistant ready")

                // Set callbacks
                ttsManager.setSpeechCallbacks(
                    onStart = { Log.d("TTS", "Speaking started") },
                    onComplete = { Log.d("TTS", "Speaking completed") },
                    onError = { Log.e("TTS", "Speaking error") }
                )
            } else {
                Log.e("TTS", "TTS initialization failed")
            }
        }
    }

    private var isReconnecting = false
    private var isInitialConnection = true
    private fun initializeSpotify() {
        // Start Spotify login
        spotifyManager.login(
            onConnected = {
                isSpotifyConnected = true
                isReconnecting = false
                isInitialConnection = false
                Log.d("SpotifyLogin", "Spotify connected!")
                Toast.makeText(this, "Connected to Spotify!", Toast.LENGTH_SHORT).show()
            },
            onError = {
                val wasConnected = isSpotifyConnected
                isSpotifyConnected = false

                // If this was a disconnection (not initial connection failure)
                if (!isInitialConnection && wasConnected) {
                    Log.w("Spotify", "Spotify disconnected, attempting auto-reconnect...")
                    attemptSilentReconnect()
                } else if (isInitialConnection) {
                    // Only show toast for initial connection failure
                    Log.e("SpotifyLogin", "Error connecting to Spotify", it)
                    Toast.makeText(this, "Failed to connect to Spotify: ${it.message}", Toast.LENGTH_LONG).show()
                    isInitialConnection = false
                }

                isReconnecting = false
            }
        )
    }

    private fun attemptSilentReconnect() {
        if (isReconnecting) return

        isReconnecting = true
        Log.d("SpotifyReconnect", "Attempting silent reconnection...")

        spotifyManager.login(
            onConnected = {
                isSpotifyConnected = true
                isReconnecting = false
                Log.d("SpotifyReconnect", "✅ Silently reconnected to Spotify")
                // No toast - silent reconnection
            },
            onError = {
                isSpotifyConnected = false
                isReconnecting = false
                Log.e("SpotifyReconnect", "❌ Silent reconnection failed", it)
                // No toast - will show on next user action if needed
            }
        )
    }

    // Delegate activity result to Spotify manager
    override fun onActivityResult(requestCode: Int, resultCode: Int, intent: Intent?) {
        super.onActivityResult(requestCode, resultCode, intent)
        spotifyManager.handleActivityResult(requestCode, resultCode, intent)
    }


    private fun startListening(onResult: (String) -> Unit) {
        if (isListening) return

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
//            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")

            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }

        speechRecognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListening = true
                updateUiState(
                    recordingState = RecordingState.Recording,
                    currentGif = "listening",
                    buttonText = "Listening"
                )
                Log.d(TAG, "Ready for speech")
            }

            override fun onResults(results: Bundle?) {
                isListening = false
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                matches?.firstOrNull()?.let { recognizedText ->
                    Log.d(TAG, "Speech recognized: $recognizedText")

                    val isTrigger= containsTrigger(recognizedText)
                    if(!isTrigger) {
                        // Not a note → process normally with BERT
                        onResult(recognizedText)
                    }


                }
            }

            override fun onError(error: Int) {
                isListening = false
                val errorMessage = when (error) {
                    SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
                    SpeechRecognizer.ERROR_CLIENT -> "Client side error"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Insufficient permissions"
                    SpeechRecognizer.ERROR_NETWORK -> "Network error"
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network timeout"
                    SpeechRecognizer.ERROR_NO_MATCH -> "No speech input"
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recognition service busy"
                    SpeechRecognizer.ERROR_SERVER -> "Server error"
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech input"
                    else -> "Unknown error"
                }
                Log.e(TAG, "Speech recognition error: $errorMessage")
                Toast.makeText(this@MainActivity, "Speech recognition error: $errorMessage",
                    Toast.LENGTH_SHORT).show()
                onResult("")
            }

            override fun onBeginningOfSpeech() {
                Log.d(TAG, "Speech input started")
            }
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                Log.d(TAG, "Speech input ended")
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        speechRecognizer.startListening(intent)
    }

    @SuppressLint("SuspiciousIndentation")
    private fun processVoiceCommandWithBERT(
        recognizedText: String,
        onCommandMapped: (BERTVoiceCommand) -> Unit
    ) {
        lifecycleScope.launch {
            try {
                updateUiState(
                    recordingState = RecordingState.Processing,
                    currentGif = "thinking",
                    buttonText = "Fetching..."
                )
                // Process command in background
                val command = withContext(Dispatchers.Default) {
                    bertProcessor.processCommand(recognizedText)
                }





                // Handle the command (play music, open app, etc.)
                onCommandMapped(command)
                handleCommand(command)
                isProcessing = false
                isSpeaking = true
                // Update UI to show speaking state
                updateUiState(
                    recordingState = RecordingState.Playing,
                    currentGif = "speaking",
                    buttonText = "Speaking"
                )
                Log.d(TAG, "response copied: ${command.response}")
                // Generate response
                val response = if (recognizedText.isNotEmpty()) {
                    if (command.intent == CarIntent.UNKNOWN) {
                        command.response
                    } else {
                        TTSHelper.createCarResponse(command.intent, command.entities)
                    }
                } else {
                    "No speech input"
                }

                // Speak response with callback when done
                ttsManager.speakWithEmotion(
                    text = response,
                    emotion = SpeechEmotion.CALM,
                    onComplete = {
                        // Reset UI after speaking finishes
                        updateUiState(
                            recordingState = RecordingState.Idle,
                            currentGif = "hi",
                            buttonText = "Start Listening"
                        )
                        isSpeaking = false
                    }
                )

                Log.d(TAG, "Command processed: ${command.intent} (Fallback: ${command.usedFallback})")

            } catch (e: Exception) {
                Log.e("BERT", "Command processing failed", e)
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@MainActivity,
                        "Failed to process command",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                // Ensure UI is reset if something goes wrong
                updateUiState(
                    recordingState = RecordingState.Idle,
                    currentGif = "hi",
                    buttonText = "Start Listening"
                )
                isSpeaking = false
            }
        }
    }

    fun containsTrigger(command: String): Boolean {
        val meetingTriggers = listOf(
            "schedule meeting",
            "set up meeting",
            "arrange meeting",
            "create meeting invite"
        )

        val notesTriggers = listOf(
            "take notes",
            "make a note",
            "please make note",
            "add to my todo",
            "add to my to do"
        )

        val lower = command.lowercase().trim()

        // --- Check Meeting Triggers ---
        for (trigger in meetingTriggers) {
            val prefix = if (lower.length >= trigger.length) lower.substring(0, trigger.length) else lower
            val similarity = Utils.normalizedLevenshteinSimilarity(prefix, trigger)

            if (similarity >= 0.75) {
                Log.d("TriggerDetector", "✅ Meeting trigger detected: '$trigger' (score=$similarity)")
                handleMeetingInvite(command)
                return true
            }
        }

        // --- Check Notes Triggers ---
        for (trigger in notesTriggers) {
            val prefix = if (lower.length >= trigger.length) lower.substring(0, trigger.length) else lower
            val similarity = Utils.normalizedLevenshteinSimilarity(prefix, trigger)

            if (similarity >= 0.75) {
                Log.d("TriggerDetector", "✅ Notes trigger detected: '$trigger' (score=$similarity)")
                handleVoiceNotes(command)
                return true
            }
        }

        Log.d("TriggerDetector", "❌ No valid trigger found.")
        return false
    }

    private fun handleVoiceNotes(command: String)
    {
        // Check if user said a voice note command
        val note = voiceNotesManager.extractNoteFromSentence(command)
        if (note != null) {
            // Save note and provide TTS feedback
            voiceNotesManager.saveNoteToFile(note)
            Toast.makeText(this@MainActivity, "Note saved: $note", Toast.LENGTH_SHORT).show()
            ttsManager.speakWithEmotion(
                text = "Got it, I've saved your note.",
                emotion = SpeechEmotion.CALM,
                onComplete = {
                    // Reset UI after speaking finishes
                    updateUiState(
                        recordingState = RecordingState.Idle,
                        currentGif = "hi",
                        buttonText = "Start Listening"
                    )
                    isSpeaking = false
                }
            )
        }
    }
    private fun handleMeetingInvite(command: String)
    {

                Log.d(TAG, "creating meeting invite")
                calendarManager.createMeetingFromVoiceCommand(this, command)
                ttsManager.speakWithEmotion(
                    text = "Got it, Meeting is scheduled.",
                    emotion = SpeechEmotion.CALM,
                    onComplete = {
                        // Reset UI after speaking finishes
                        updateUiState(
                            recordingState = RecordingState.Idle,
                            currentGif = "hi",
                            buttonText = "Start Listening"
                        )
                        isSpeaking = false
                    }
                )


//            // Reminder commands
//            else -> {
//                Log.d(TAG, "creating reminder")
//                calendarManager.createReminderFromVoiceCommand(this, command)
//            }
        }

    @SuppressLint("SuspiciousIndentation")
    private suspend fun handleCommand(command: BERTVoiceCommand) {
        Log.d(TAG, "confidence in handle command: ${command.confidence}")
        if (command.confidence<0.7)//
        {
            Log.d(TAG, "confidence is less")
            command.intent = CarIntent.UNKNOWN
                handleUnknownCommand(command)
            return
        }

            when (command.intent) {
                CarIntent.PLAY_MUSIC -> handlePlayMusic(command)
                CarIntent.PAUSE_MUSIC -> handlePauseMusic(command)
                CarIntent.NEXT_SONG -> handleNextSong(command)
                CarIntent.PREVIOUS_SONG -> handlePreviousSong(command)
                CarIntent.OPEN_APP -> handleOpenApp(command)
                CarIntent.CLIMATE_CONTROL -> handleClimateControl(command)
                CarIntent.WINDOW_CONTROL -> handleWindowControl(command)
                CarIntent.UNKNOWN -> handleUnknownCommand(command)
                CarIntent.REMINDER -> handleReminderCommand(command)
            }



    }

    private fun handlePlayMusic(command: BERTVoiceCommand) {
        // If disconnected, try reconnecting first
        if (!isSpotifyConnected && !isReconnecting) {
            Log.d(TAG, "Spotify not connected, attempting reconnect before play...")
            attemptSilentReconnect()

            // Wait briefly and retry
            lifecycleScope.launch {
                kotlinx.coroutines.delay(1500)
                if (isSpotifyConnected) {
                    executePlayMusic(command)
                } else {
                    Toast.makeText(this@MainActivity, "Spotify is not connected", Toast.LENGTH_SHORT).show()
                }
            }
            return
        }

        executePlayMusic(command)
    }

    private fun executePlayMusic(command: BERTVoiceCommand) {
        val songName = command.entities["song_name"]
        val artistName = command.entities["artist_name"]

        if (songName != null) {
            lifecycleScope.launch {
                spotifyManager.playTrackByName(
                    songName = songName,
                    artistName = artistName
                ) { success, message ->
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
                        ttsManager.speakCarResponse(message)
                    }
                }
            }
        } else {
            spotifyManager.resume()
            Toast.makeText(this, "Resuming music", Toast.LENGTH_SHORT).show()
        }
    }

    private fun handlePauseMusic(command: BERTVoiceCommand) {
        if (!isSpotifyConnected) {
            Log.w(TAG, "Spotify not connected, cannot pause music")
            return
        }

        Log.d(TAG, "Handling pause music command")
        spotifyManager.pause()
    }

    private fun handleNextSong(command: BERTVoiceCommand) {
        if (!isSpotifyConnected) {
            Log.w(TAG, "Spotify not connected, cannot skip to next song")
            return
        }

        Log.d(TAG, "Handling next song command")
        spotifyManager.skipNext()
    }

    private fun handlePreviousSong(command: BERTVoiceCommand) {
        if (!isSpotifyConnected) {
            Log.w(TAG, "Spotify not connected, cannot go to previous song")
            return
        }

        Log.d(TAG, "Handling previous song command")
        spotifyManager.skipPrevious()
    }

    fun handleOpenApp(command: BERTVoiceCommand) {
        val appName = command.entities["app"] ?: command.entities["app_name"] ?: "unknown"

        Log.d(TAG, "Handling open app command for: $appName")

        if (appName == "unknown" || appName.isEmpty()) {
            val message = "Please specify which app you'd like to open"
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            ttsManager.speakCarResponse(message)
            return
        }

        val result = appLauncher.launchApp(appName)

        val message = when (result) {
            is AppLaunchResult.Success -> {
                "Opening ${result.appName}"
            }
            is AppLaunchResult.NotInstalled -> {
                "Sorry, ${result.requestedApp} is not installed on this device"
            }
            is AppLaunchResult.NotFound -> {
                val suggestions = appLauncher.getAppSuggestions(result.requestedApp)
                if (suggestions.isNotEmpty()) {
                    "I couldn't find ${result.requestedApp}. Did you mean ${suggestions.first()}?"
                } else {
                    "I couldn't find an app called ${result.requestedApp}"
                }
            }
            is AppLaunchResult.NoLaunchIntent -> {
                "Sorry, I can't launch ${result.requestedApp}"
            }
            is AppLaunchResult.Error -> {
                "There was an error opening ${result.requestedApp}"
            }
        }

        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        Log.d(TAG, "App launch result: $message")
    }

    private fun handleClimateControl(command: BERTVoiceCommand) {
        val action = command.entities["action"] ?: "unknown"
        val temperature = command.entities["temperature"]

        Log.d(TAG, "Handling climate control: action=$action, temperature=$temperature")

        val message = when (action) {
            "increase" -> "Increasing temperature"
            "decrease" -> "Decreasing temperature"
            "turn_on" -> "Turning on AC"
            "turn_off" -> "Turning off AC"
            else -> "Adjusting climate control"
        }

        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun handleWindowControl(command: BERTVoiceCommand) {
        val action = command.entities["action"] ?: "unknown"
        val position = command.entities["position"] ?: "all"

        Log.d(TAG, "Handling window control: action=$action, position=$position")

        val message = when (action) {
            "open" -> "Opening $position window(s)"
            "close" -> "Closing $position window(s)"
            else -> "Adjusting $position window(s)"
        }

        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private suspend fun handleUnknownCommand(command: BERTVoiceCommand) {
        Log.d(TAG, "Handling unknown command: ${command.originalText}")
        if(command.originalText=="")
            return

        // UI feedback
        Toast.makeText(this, "Sending to cloud for clarification...", Toast.LENGTH_SHORT).show()

//        lifecycleScope.launch(Dispatchers.IO) {
            try {

                val request = TextRequest(
                    text = command.originalText,
                    sessionId = sessionId
                )
                val response = voiceApiService.sendText(request)

                val (action, message)  = parseResponse(
                    response = response,
                    context = this@MainActivity,
                    onStateUpdate = { state, text ->
                        // Handle UI state changes (custom callback)
                        Log.d(TAG, "State: $state, Text: $text")
                    }
                )

                if (message != null) {
                    Log.d(TAG, "message: $message")
                    command.response = message
                }
                else{
                    Log.d(TAG, "message is empty")
                }

//                if (response.isSuccessful) {
//                    val body = response.body()
//                    withContext(Dispatchers.Main) {
//                        val message = body?.message ?: "No response from server"
//                        Log.d(TAG, "Response: $message")
//                        Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
//
//                        // Optionally speak it out
//                        ttsManager.speakCarResponse(message)
//                    }
//                } else {
//                    withContext(Dispatchers.Main) {
//                        Log.e(TAG, "Server error: ${response.code()}")
//                        Toast.makeText(
//                            this@MainActivity,
//                            "Server error: ${response.code()}",
//                            Toast.LENGTH_SHORT
//                        ).show()
//                    }
//                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Log.e(TAG, "API call failed: ${e.message}")
                    Toast.makeText(
                        this@MainActivity,
                        "Network error: ${e.message}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
//        }
    }
    private fun handleReminderCommand(command: BERTVoiceCommand)
    {

        calendarManager.createReminderFromVoiceCommand(this, command.originalText)
    }

    override fun onDestroy() {
        super.onDestroy()
        speechRecognizer.destroy()
        ttsManager.shutdown()
        spotifyManager.disconnect()
        bertProcessor.cleanup()
    }
}





