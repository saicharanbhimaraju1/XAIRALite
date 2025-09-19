package com.example.carassistant

import android.content.ContentValues.TAG
import android.content.Context
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.runtime.simulateHotReload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.InterpreterApi
import org.tensorflow.lite.gpu.CompatibilityList
import org.tensorflow.lite.gpu.GpuDelegate
import org.tensorflow.lite.gpu.GpuDelegateFactory
import org.tensorflow.lite.support.common.FileUtil
import org.tensorflow.lite.support.model.Model
import java.nio.ByteBuffer
import java.nio.ByteOrder


// Updated data classes for BERT processing
data class BERTVoiceCommand(
    val originalText: String,
    val intent: CarIntent,
    val confidence: Float,
    val entities: Map<String, String>,
    val processingTime: Long,
    val usedFallback: Boolean = false
)

data class TokenizedInput(
    val inputIds: IntArray,
    val attentionMask: IntArray,
    val tokens: List<String>
)

data class IntentResult(
    val intent: CarIntent,
    val confidence: Float
)

// Updated CarIntent enum with music intents
enum class CarIntent {
    OPEN_APP,
    CLIMATE_CONTROL,
    WINDOW_CONTROL,
    PLAY_MUSIC,
    PAUSE_MUSIC,
    NEXT_SONG,
    PREVIOUS_SONG,
    UNKNOWN
}
// commented out because not matching with trained dataset so loading tokenizer.json
// Enhanced BERT Tokenizer with music vocabulary
//class SimpleBERTTokenizer {
//    private val vocab = mapOf(
//        "[PAD]" to 0, "[UNK]" to 1, "[CLS]" to 101, "[SEP]" to 102,
//        // Core vocabulary for car commands
//        "i" to 1045, "m" to 1049, "feeling" to 3110, "warm" to 4010, "cold" to 3147,
//        "open" to 2330, "close" to 2485, "maps" to 7084, "spotify" to 28026,
//        "ac" to 9353, "air" to 2250, "conditioning" to 14999, "temperature" to 4937,
//        "window" to 3332, "windows" to 3645, "driver" to 4062, "passenger" to 7893,
//        "up" to 2039, "down" to 2091, "on" to 2006, "off" to 2125,
//        "turn" to 2735, "increase" to 3623, "decrease" to 9548, "make" to 2191,
//        "it" to 2009, "warmer" to 14358, "cooler" to 19442, "hot" to 2980,
//        "chilly" to 18178, "launch" to 4888, "start" to 2707, "music" to 2189,
//        "navigation" to 9163, "phone" to 3042, "contacts" to 5982, "camera" to 4950,
//        // Music-related vocabulary
//        "play" to 2377, "pause" to 16403, "stop" to 2644, "next" to 2279,
//        "previous" to 3025, "song" to 2345, "track" to 2650, "skip" to 8566,
//        "resume" to 16654, "continue" to 3613, "back" to 2067, "forward" to 2830,
//        "vol" to 8870, "volume" to 3884, "sound" to 2614, "audio" to 7791
//    )
//
//    fun tokenize(text: String, maxLength: Int): TokenizedInput {
//        val tokens = mutableListOf("[CLS]")
//
//        // Simple tokenization - split by spaces and punctuation
//        val words = text.lowercase()
//            .replace(Regex("[^a-zA-Z0-9\\s]"), " ")
//            .split(Regex("\\s+"))
//            .filter { it.isNotEmpty() }
//
//        for (word in words) {
//            if (tokens.size >= maxLength - 1) break // Leave space for [SEP]
//
//            if (vocab.containsKey(word)) {
//                tokens.add(word)
//            } else {
//                tokens.add("[UNK]")
//            }
//        }
//
//        tokens.add("[SEP]")
//
//        // Pad to maxLength
//        while (tokens.size < maxLength) {
//            tokens.add("[PAD]")
//        }
//
//        // Convert to IDs and create attention mask
//        val inputIds = tokens.map { vocab[it] ?: vocab["[PAD]"]!! }.toIntArray()
//        val attentionMask = IntArray(inputIds.size) { if (tokens[it] == "[PAD]") 0 else 1 }
//
//        return TokenizedInput(inputIds, attentionMask, tokens)
//    }
//}



class SimpleHFTokenizer(context: Context, tokenizerJsonFile: String = "tokenizer.json") {
    private val vocab: Map<String, Int>

    init {
        val jsonString = context.assets.open(tokenizerJsonFile).bufferedReader().use { it.readText() }
        val json = JSONObject(jsonString)
        val tokens = json.getJSONObject("model").getJSONObject("vocab")
        vocab = tokens.keys().asSequence().associateWith { tokens.getInt(it) }
    }

    // Regex to split common English contractions like "let's" -> "let s"
    private val contractionRegex = Regex("(\\w+)'(\\w+)")

    fun tokenize(text: String, maxLength: Int = 128): TokenizedInput {
        // Lowercase and remove unwanted punctuation except apostrophes
        var processedText = text.lowercase().replace(Regex("[^a-zA-Z0-9\\s']"), " ")

        // Split contractions
        processedText = contractionRegex.replace(processedText) { matchResult ->
            "${matchResult.groupValues[1]} ${matchResult.groupValues[2]}"
        }

        // Split words
        val words = processedText.split(Regex("\\s+")).filter { it.isNotEmpty() }

        val tokens = mutableListOf("[CLS]")
        words.forEach { tokens.add(if (vocab.containsKey(it)) it else "[UNK]") }
        tokens.add("[SEP]")

        // Pad to maxLength
        while (tokens.size < maxLength) tokens.add("[PAD]")

        val inputIds = tokens.map { vocab[it] ?: vocab["[PAD]"]!! }.toIntArray()
        val attentionMask = inputIds.map { if (it != vocab["[PAD]"]) 1 else 0 }.toIntArray()

        return TokenizedInput(inputIds, attentionMask, tokens)
    }
}


// Enhanced BERT Command Processor
class BERTCommandProcessor(private val context: ComponentActivity) {
    private var intentInterpreter: Interpreter? = null

//    private val tokenizer = SimpleBERTTokenizer()
        private val tokenizer = SimpleHFTokenizer(context, "tokenizer.json")


    // Updated intent labels to include music intents
    private val intentLabels = arrayOf(
        "CLIMATE_CONTROL",
        "OPEN_APP",
        "WINDOW_CONTROL",
        "PLAY_MUSIC",
        "PAUSE_MUSIC",
        "NEXT_SONG",
        "PREVIOUS_SONG",
        "UNKNOWN"
    )
    private val maxSequenceLength = 128

    suspend fun initialize() {
        var gpuDelegate: GpuDelegate? = null
        withContext(Dispatchers.IO) {
            try {
                val modelBuffer = FileUtil.loadMappedFile(context, "car_intent_model.tflite")
                val model = FileUtil.loadMappedFile(context, "lle_multiply_trained_192_192.tflite")

                val options = Interpreter.Options().apply {
                    // Check GPU compatibility and enable GPU delegate
                    val compatList = CompatibilityList()
                    if (compatList.isDelegateSupportedOnThisDevice) {
                        val delegateOptions = compatList.bestOptionsForThisDevice
                        gpuDelegate = GpuDelegate(delegateOptions).also { delegate ->
                            addDelegate(delegate)
                        }
                        Log.d(TAG, "GPU delegate enabled")
                    } else {
                        Log.w(TAG, "GPU delegate not supported, using CPU")
                        numThreads = 4 // Use 4 CPU threads
                    }

                    // Enable NNAPI for additional hardware acceleration
                    useNNAPI = true
                }



                intentInterpreter = Interpreter(modelBuffer, options)
                Log.d("BERT", "Models loaded successfully")
            } catch (e: Exception) {
                Log.e("BERT", "Failed to load models", e)
                throw e
            }
        }
    }

    suspend fun processCommand(text: String): BERTVoiceCommand {
        return withContext(Dispatchers.Default) {
            val startTime = System.currentTimeMillis()

            try {
                // Check if model is initialized
                val interpreter = intentInterpreter
                if (interpreter == null) {
                    Log.w("BERT", "Model not initialized, using fallback")
                    return@withContext fallbackToRuleBased(text)
                }

                // Tokenize input
                val tokenizedInput = tokenizer.tokenize(text, maxSequenceLength)

                // Run inference
                val intentProbabilities = runIntentClassification(tokenizedInput, interpreter)

                // Parse results
                val predictedIntent = parseIntentOutput(intentProbabilities)
                val entities = extractEntitiesRuleBased(text, predictedIntent.intent)

                val processingTime = System.currentTimeMillis() - startTime

                BERTVoiceCommand(
                    originalText = text,
                    intent = predictedIntent.intent,
                    confidence = predictedIntent.confidence,
                    entities = entities,
                    processingTime = processingTime,
                    usedFallback = false
                )
            } catch (e: Exception) {
                Log.e("BERT", "Error processing command: $text", e)
                // Fallback to rule-based processing
                fallbackToRuleBased(text)
            }
        }
    }

    private fun runIntentClassification(tokenizedInput: TokenizedInput, interpreter: Interpreter): FloatArray {
        try {
            // Build batch=1 arrays for input_ids and attention_mask
            val inputIds = Array(1) { IntArray(maxSequenceLength) { i ->
                if (i < tokenizedInput.inputIds.size) tokenizedInput.inputIds[i] else 0
            } }
            val attentionMask = Array(1) { IntArray(maxSequenceLength) { i ->
                if (i < tokenizedInput.attentionMask.size) tokenizedInput.attentionMask[i] else 0
            } }
            // unwrap the first row (batch 0)
            val idsRow = inputIds[0]
            val maskRow = attentionMask[0]

            // print nicely
            Log.d("Tokenizer", "Android input_ids: ${idsRow.joinToString(", ")}")
            Log.d("Tokenizer", "Android attention_mask: ${maskRow.joinToString(", ")}")
            Log.d("Tokenizer", "Tokens: ${tokenizedInput.tokens}")

            // Output: [1, number_of_labels]
            val output = Array(1) { FloatArray(intentLabels.size) }


            // Run inference with multiple inputs/outputs
            val inputs = arrayOf(inputIds, attentionMask)
            val outputs = mutableMapOf<Int, Any>()
            outputs[0] = output

            interpreter.runForMultipleInputsOutputs(inputs, outputs)

            // Get the first row of output
            val result = output[0]

            // Log raw output for debugging
            Log.d("BERT", "Model raw output = ${result.joinToString { "%.3f".format(it) }}")

            return result
        } catch (e: Exception) {
            Log.e("BERT", "Error running inference", e)
            throw e
        }
    }
// commented out because softmax is applied in the model itself
//    private fun parseIntentOutput(probabilities: FloatArray): IntentResult {
//        // Apply softmax
//        val softmaxProbs = applySoftmax(probabilities)
//        val maxIndex = softmaxProbs.indices.maxByOrNull { softmaxProbs[it] } ?: 0
//
//        val intent = when (maxIndex) {
//            0 -> CarIntent.CLIMATE_CONTROL
//            1 -> CarIntent.OPEN_APP
//            2 -> CarIntent.WINDOW_CONTROL
//            3 -> CarIntent.PLAY_MUSIC
//            4 -> CarIntent.PAUSE_MUSIC
//            5 -> CarIntent.NEXT_SONG
//            6 -> CarIntent.PREVIOUS_SONG
//            else -> CarIntent.UNKNOWN
//        }
//
//        Log.d("BERT", "Predicted intent: $intent with confidence: ${"%.3f".format(softmaxProbs[maxIndex])}")
//
//        return IntentResult(intent, softmaxProbs[maxIndex])
//    }
private fun parseIntentOutput(probabilities: FloatArray): IntentResult {
    // No need to apply softmax because model output is already probabilities
    val maxIndex = probabilities.indices.maxByOrNull { probabilities[it] } ?: 0
    val confidence = probabilities[maxIndex]

    val intent = when (maxIndex) {
        0 -> CarIntent.CLIMATE_CONTROL
        1 -> CarIntent.OPEN_APP
        2 -> CarIntent.WINDOW_CONTROL
        3 -> CarIntent.PLAY_MUSIC
        4 -> CarIntent.PAUSE_MUSIC
        5 -> CarIntent.NEXT_SONG
        6 -> CarIntent.PREVIOUS_SONG
        else -> CarIntent.UNKNOWN
    }

    // return both intent and confidence if you like
    return IntentResult(intent = intent, confidence = confidence)
}


    private fun extractEntitiesRuleBased(text: String, intent: CarIntent): Map<String, String> {
        val entities = mutableMapOf<String, String>()
        val lowerText = text.lowercase()

        when (intent) {
            CarIntent.CLIMATE_CONTROL -> {
                // Extract temperature
                val tempRegex = """(\d+)\s*(?:degree|°|celsius|fahrenheit|c|f)?""".toRegex()
                tempRegex.find(lowerText)?.groupValues?.get(1)?.let {
                    entities["temperature"] = it
                }

                // Extract action
                entities["action"] = when {
                    lowerText.contains("feeling warm") || lowerText.contains("hot") -> "decrease"
                    lowerText.contains("feeling cold") || lowerText.contains("chilly") -> "increase"
                    lowerText.contains("increase") || lowerText.contains("up") -> "increase"
                    lowerText.contains("decrease") || lowerText.contains("down") -> "decrease"
                    lowerText.contains("turn on") -> "turn_on"
                    lowerText.contains("turn off") -> "turn_off"
                    else -> "unknown"
                }
            }

            CarIntent.OPEN_APP -> {
                val appName = when {
                    lowerText.contains("open ") -> extractAfterKeyword(lowerText, "open ")
                    lowerText.contains("launch ") -> extractAfterKeyword(lowerText, "launch ")
                    lowerText.contains("start ") -> extractAfterKeyword(lowerText, "start ")
                    lowerText.contains("run ") -> extractAfterKeyword(lowerText, "run ")
                    lowerText.contains("show ") -> extractAfterKeyword(lowerText, "show ")
                    else -> null
                }

                if (appName != null && appName.length > 1) {
                    val cleanAppName = appName
                        .replace(Regex("\\s+app$"), "") // Remove "app" suffix
                        .replace(Regex("^the\\s+"), "") // Remove "the" prefix
                        .replace(Regex("\\s+please$"), "") // Remove "please" suffix
                        .trim()

                    if (cleanAppName.isNotEmpty()) {
                        entities["app"] = cleanAppName
                        entities["app_name"] = cleanAppName
                    }
                }
            }

            CarIntent.WINDOW_CONTROL -> {
                entities["action"] = when {
                    lowerText.contains("open") || lowerText.contains("down") -> "open"
                    lowerText.contains("close") || lowerText.contains("up") -> "close"
                    else -> "toggle"
                }

                entities["position"] = when {
                    lowerText.contains("driver") -> "driver"
                    lowerText.contains("passenger") -> "passenger"
                    lowerText.contains("front") -> "front"
                    lowerText.contains("back") || lowerText.contains("rear") -> "rear"
                    else -> "all"
                }
            }

            // Music-related intents
            CarIntent.PLAY_MUSIC -> {
                entities["action"] = "play"

                // Extract song name patterns
                val songName = when {
                    lowerText.contains("play ") -> extractAfterKeyword(lowerText, "play ")
                    lowerText.contains("put on ") -> extractAfterKeyword(lowerText, "put on ")
                    lowerText.contains("start ") -> extractAfterKeyword(lowerText, "start ")
                    lowerText.contains("music ") -> extractAfterKeyword(lowerText, "music ")
                    else -> null
                }

                if (songName != null && songName.length > 2) {
                    // Check if "by" is mentioned to separate song and artist
                    if (songName.contains(" by ")) {
                        val parts = songName.split(" by ", limit = 2)
                        entities["song_name"] = parts[0].trim()
                        entities["artist_name"] = parts[1].trim()
                    } else {
                        entities["song_name"] = songName
                    }
                }
            }

            CarIntent.PAUSE_MUSIC -> {
                entities["action"] = "pause"
                entities["type"] = "current"
            }

            CarIntent.NEXT_SONG -> {
                entities["action"] = "next"
                entities["type"] = "song"
            }

            CarIntent.PREVIOUS_SONG -> {
                entities["action"] = "previous"
                entities["type"] = "song"
            }

            CarIntent.UNKNOWN -> {
                // No entities for unknown commands
            }
        }

        return entities
    }
    private fun extractAfterKeyword(text: String, keyword: String): String? {
        val startIndex = text.indexOf(keyword) + keyword.length
        if (startIndex >= text.length) return null

        return text.substring(startIndex)
            .replace(Regex("\\s+please$"), "") // Remove "please"
            .replace(Regex("\\s+now$"), "") // Remove "now"
            .trim()
            .takeIf { it.isNotEmpty() }
    }

    private fun fallbackToRuleBased(text: String): BERTVoiceCommand {
        // Use the enhanced VoiceCommandMapper for fallback processing
        val command = VoiceCommandMapper.mapCommand(text)

        return BERTVoiceCommand(
            originalText = text,
            intent = command.intent,
            confidence = command.confidence * 0.7f, // Lower confidence for fallback
            entities = command.parameters,
            processingTime = System.currentTimeMillis(),
            usedFallback = true
        )
    }

    private fun applySoftmax(logits: FloatArray): FloatArray {
        val maxLogit = logits.maxOrNull() ?: 0f
        val expValues = logits.map { kotlin.math.exp((it - maxLogit).toDouble()).toFloat() }
        val sumExp = expValues.sum()
        return expValues.map { it / sumExp }.toFloatArray()
    }

    fun cleanup() {
        intentInterpreter?.close()
        intentInterpreter = null
    }
}

// Enhanced VoiceCommandMapper with music support
object VoiceCommandMapper {
    private val appKeywords = listOf("open", "launch", "start", "app", "run")
    private val climateKeywords = listOf("ac", "air conditioning", "temperature", "heat", "cool", "climate", "warm", "cold", "hot")
    private val windowKeywords = listOf("window", "windows")
    private val musicKeywords = listOf("music", "song", "play", "pause", "stop", "next", "previous", "spotify", "track")

    private val appNames = mapOf(
        "maps" to "Google Maps",
        "navigation" to "Google Maps",
        "waze" to "Waze",
        "music" to "Spotify",
        "spotify" to "Spotify",
        "youtube music" to "YouTube Music",
        "phone" to "Phone",
        "contacts" to "Contacts"
    )

    fun mapCommand(text: String): VoiceCommand {
        val lowerText = text.lowercase()
        val words = lowerText.split(" ")

        return when {
            // Music commands - check first for higher priority
            containsAny(words, musicKeywords) -> {
                val musicAction = extractMusicAction(lowerText)
                VoiceCommand(
                    originalText = text,
                    intent = musicAction,
                    parameters = mapOf("action" to musicAction.name.lowercase()),
                    confidence = 0.85f
                )
            }

            // App opening commands
            containsAny(words, appKeywords) -> {
                val appName = findAppName(lowerText)
                VoiceCommand(
                    originalText = text,
                    intent = CarIntent.OPEN_APP,
                    parameters = mapOf("app" to (appName ?: "unknown")),
                    confidence = if (appName != null) 0.9f else 0.6f
                )
            }

            // Climate control commands
            containsAny(words, climateKeywords) -> {
                val temperature = extractTemperature(lowerText)
                val action = extractClimateAction(lowerText)
                VoiceCommand(
                    originalText = text,
                    intent = CarIntent.CLIMATE_CONTROL,
                    parameters = mapOf(
                        "temperature" to (temperature ?: "unknown"),
                        "action" to (action ?: "unknown")
                    ),
                    confidence = 0.8f
                )
            }

            // Window control commands
            containsAny(words, windowKeywords) -> {
                val action = when {
                    lowerText.contains("open") -> "open"
                    lowerText.contains("close") -> "close"
                    else -> "toggle"
                }
                val position = extractWindowPosition(lowerText)
                VoiceCommand(
                    originalText = text,
                    intent = CarIntent.WINDOW_CONTROL,
                    parameters = mapOf(
                        "action" to action,
                        "position" to (position ?: "all")
                    ),
                    confidence = 0.8f
                )
            }

            else -> VoiceCommand(
                originalText = text,
                intent = CarIntent.UNKNOWN,
                confidence = 0.0f
            )
        }
    }

    private fun extractMusicAction(text: String): CarIntent {
        return when {
            text.contains("play") && !text.contains("pause") -> CarIntent.PLAY_MUSIC
            text.contains("pause") || text.contains("stop") -> CarIntent.PAUSE_MUSIC
            text.contains("next") || text.contains("skip") -> CarIntent.NEXT_SONG
            text.contains("previous") || text.contains("back") -> CarIntent.PREVIOUS_SONG
            text.contains("music") -> CarIntent.PLAY_MUSIC // Default for generic "music"
            else -> CarIntent.PLAY_MUSIC // Default fallback
        }
    }

    private fun containsAny(words: List<String>, keywords: List<String>): Boolean {
        return words.any { word -> keywords.any { keyword -> word.contains(keyword) || keyword.contains(word) } }
    }

    private fun findAppName(text: String): String? {
        return appNames.entries.find { text.contains(it.key) }?.value
    }

    private fun extractTemperature(text: String): String? {
        val tempRegex = """(\d+)\s*(?:degree|°|celsius|fahrenheit|c|f)?""".toRegex()
        return tempRegex.find(text)?.groupValues?.get(1)
    }

    private fun extractClimateAction(text: String): String? {
        return when {
            text.contains("increase") || text.contains("raise") || text.contains("up") || text.contains("warmer") || text.contains("hot") -> "increase"
            text.contains("decrease") || text.contains("lower") || text.contains("down") || text.contains("cooler") || text.contains("cold") -> "decrease"
            text.contains("turn on") || text.contains("start") -> "turn_on"
            text.contains("turn off") || text.contains("stop") -> "turn_off"
            text.contains("warm") || text.contains("heat") -> "increase"
            text.contains("cool") || text.contains("cold") -> "decrease"
            else -> null
        }
    }

    private fun extractWindowPosition(text: String): String? {
        return when {
            text.contains("driver") -> "driver"
            text.contains("passenger") -> "passenger"
            text.contains("front") -> "front"
            text.contains("back") || text.contains("rear") -> "rear"
            text.contains("all") -> "all"
            else -> null
        }
    }
}

// Data class for the fallback system
data class VoiceCommand(
    val originalText: String,
    val intent: CarIntent,
    val parameters: Map<String, String> = emptyMap(),
    val confidence: Float = 0f
)