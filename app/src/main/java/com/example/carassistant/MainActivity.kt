package com.example.carassistant

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.util.*
import android.util.Log
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private lateinit var ttsManager: TTSManager
    private lateinit var speechRecognizer: SpeechRecognizer
    private lateinit var bertProcessor: BERTCommandProcessor
    private lateinit var spotifyManager: SpotifyRemoteManager
    private lateinit var appLauncher: AppLauncher

    private var isListening = false
    private var isSpotifyConnected = false

    private val CLIENT_ID = "c39b6cde9f76448cb030b8d9991cc415"
    private val REDIRECT_URI = "com.example.carassistant://callback"

    companion object {
        private const val TAG = "MainActivity"
    }

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (!isGranted) {
            Toast.makeText(this, "Microphone permission required", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appLauncher = AppLauncher(this)
        // Request microphone permission
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            requestPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }

        // Initialize components
        initializeComponents()

        // Set up UI
        setContent {
            BERTCarVoiceApp { onCommandMapped ->
                startListening { recognizedText ->
//                    if(recognizedText.isNotEmpty()){
                        processVoiceCommandWithBERT(recognizedText, onCommandMapped)
//                    }
//                    else{
//                        Log.d("No speech","No speech")
//                    }
                    isListening = false
                }
            }
        }

        // Initialize services
        initializeBERT()
        initializeTTS()
        initializeSpotify()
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

    private fun initializeSpotify() {
        // Start Spotify login
        spotifyManager.login(
            onConnected = {
                isSpotifyConnected = true
                Log.d("SpotifyLogin", "Spotify connected!")
                Toast.makeText(this, "Connected to Spotify!", Toast.LENGTH_SHORT).show()
            },
            onError = {
                isSpotifyConnected = false
                Log.e("SpotifyLogin", "Error connecting to Spotify", it)
                Toast.makeText(this, "Failed to connect to Spotify: ${it.message}", Toast.LENGTH_LONG).show()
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
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }

        speechRecognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListening = true
                Log.d(TAG, "Ready for speech")
            }

            override fun onResults(results: Bundle?) {
                isListening = false
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                matches?.firstOrNull()?.let {
                    Log.d(TAG, "Speech recognized: $it")
                    onResult(it)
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
    private fun processVoiceCommandWithBERT(recognizedText: String, onCommandMapped: (BERTVoiceCommand) -> Unit) {

        lifecycleScope.launch {
            try {

                    val command = withContext(Dispatchers.Default) {
                        bertProcessor.processCommand(recognizedText)
                    }

                    // Handle the command on main thread
                    withContext(Dispatchers.Main) {
                        onCommandMapped(command)

                        // Handle different intents
                        handleCommand(command)

                        var response = ""
                        // Generate and speak response
                        if(recognizedText.isNotEmpty()){
                            response = TTSHelper.createCarResponse(command.intent, command.entities)
                        }
                        else{
                            response = "No speech input"
                        }
                        ttsManager.speakWithEmotion(response, SpeechEmotion.CALM)

                        Log.d(TAG, "Command processed: ${command.intent} (Fallback: ${command.usedFallback})")
                    }



            } catch (e: Exception) {
                Log.e("BERT", "Command processing failed", e)
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity,
                        "Failed to process command", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun handleCommand(command: BERTVoiceCommand) {
        when (command.intent) {
            CarIntent.PLAY_MUSIC -> handlePlayMusic(command)
            CarIntent.PAUSE_MUSIC -> handlePauseMusic(command)
            CarIntent.NEXT_SONG -> handleNextSong(command)
            CarIntent.PREVIOUS_SONG -> handlePreviousSong(command)
            CarIntent.OPEN_APP -> handleOpenApp(command)
            CarIntent.CLIMATE_CONTROL -> handleClimateControl(command)
            CarIntent.WINDOW_CONTROL -> handleWindowControl(command)
            CarIntent.UNKNOWN -> handleUnknownCommand(command)
        }
    }

    private fun handlePlayMusic(command: BERTVoiceCommand) {
        if (!isSpotifyConnected) {
            Toast.makeText(this, "Spotify is not connected", Toast.LENGTH_SHORT).show()
            return
        }

        val songName = command.entities["song_name"]
        val artistName = command.entities["artist_name"]

        if (songName != null) {
            // User specified a song name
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
            // Generic play music - just resume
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

    private fun handleOpenApp(command: BERTVoiceCommand) {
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
//        ttsManager.speakCarResponse(message)

        Log.d(TAG, "App launch result: $message")
    }

    private fun handleClimateControl(command: BERTVoiceCommand) {
        val action = command.entities["action"] ?: "unknown"
        val temperature = command.entities["temperature"]

        Log.d(TAG, "Handling climate control: action=$action, temperature=$temperature")

        // Here you would implement actual climate control logic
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

        // Here you would implement actual window control logic
        val message = when (action) {
            "open" -> "Opening ${position} window(s)"
            "close" -> "Closing ${position} window(s)"
            else -> "Adjusting ${position} window(s)"
        }

        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun handleUnknownCommand(command: BERTVoiceCommand) {
        Log.d(TAG, "Handling unknown command: ${command.originalText}")
        Toast.makeText(this, "Sorry, I didn't understand that command", Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        super.onDestroy()
        speechRecognizer.destroy()
        ttsManager.shutdown()
        spotifyManager.disconnect()
        bertProcessor.cleanup()
    }
}

// Enhanced UI Components
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BERTCarVoiceApp(onStartListening: ((BERTVoiceCommand) -> Unit) -> Unit) {
    var voiceCommands by remember { mutableStateOf<List<BERTVoiceCommand>>(emptyList()) }
    var isListening by remember { mutableStateOf(false) }
    var processingTime by remember { mutableStateOf(0L) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Header
        Text(
            text = "🤖 BERT Car Voice Control",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp)
        )

        Text(
            text = "AI-Powered Natural Language Understanding",
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 24.dp)
        )

        // Processing time indicator
        if (processingTime > 0) {
            Text(
                text = "⚡ Processed in ${processingTime}ms",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 16.dp)
            )
        }

        // Microphone Button
        Button(
            onClick = {
                isListening = true
                val startTime = System.currentTimeMillis()
                onStartListening { command ->

                        voiceCommands = voiceCommands + command
                        processingTime = System.currentTimeMillis() - startTime
                        isListening = false

                }

            },
            modifier = Modifier
                .size(100.dp)
                .clip(CircleShape),
            enabled = !isListening,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isListening) Color.Red else MaterialTheme.colorScheme.primary
            )
        ) {
            Text(
                text = if (isListening) "🎤" else "🗣️",
                fontSize = 32.sp
            )
        }

        Text(
            text = if (isListening) "Listening..." else "Tap to speak naturally",
            modifier = Modifier.padding(top = 8.dp, bottom = 24.dp)
        )

        // Enhanced Sample Commands
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "🧠 Try these natural commands:",
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                Text("🎵 \"Play some music\"")
                Text("⏸️ \"Pause the music\"")
                Text("⏭️ \"Next song please\"")
                Text("⏮️ \"Go back to previous song\"")
                Text("💨 \"I'm feeling warm\"")
                Text("🌡️ \"It's getting cold in here\"")
                Text("🗺️ \"I'm lost, open navigation\"")
                Text("🪟 \"It's stuffy, open windows\"")
            }
        }

        // Command History with Enhanced Display
        if (voiceCommands.isNotEmpty()) {
            Text(
                text = "Command History:",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            LazyColumn {
                items(voiceCommands.reversed()) { command ->
                    BERTCommandCard(command = command)
                }
            }
        }
    }
}

@Composable
fun BERTCommandCard(command: BERTVoiceCommand) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        shape = RoundedCornerShape(8.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Original text with AI indicator
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "\"${command.originalText}\"",
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f)
                )

                // Processing method indicator
                Text(
                    text = if (command.usedFallback) "🔄" else "🤖",
                    fontSize = 16.sp
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Intent with confidence
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Intent: ${command.intent.name}",
                    fontSize = 14.sp
                )

                // Enhanced confidence indicator
                Box(
                    modifier = Modifier
                        .background(
                            color = when {
                                command.confidence > 0.8f -> Color(0xFF4CAF50) // Green
                                command.confidence > 0.6f -> Color(0xFFFFC107) // Amber
                                command.confidence > 0.4f -> Color(0xFFFF9800) // Orange
                                else -> Color(0xFFF44336) // Red
                            },
                            shape = RoundedCornerShape(4.dp)
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "${(command.confidence * 100).toInt()}%",
                        fontSize = 12.sp,
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Entities
            if (command.entities.isNotEmpty()) {
                Spacer(modifier = Modifier.height(4.dp))
                command.entities.forEach { (key, value) ->
                    Text(
                        text = "📋 $key: $value",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Processing method indicator
            if (command.usedFallback) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "⚠️ Used fallback processing",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}