package com.myelin.xairalite

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.tensorflow.lite.Interpreter

import org.tensorflow.lite.support.common.FileUtil
import com.qualcomm.qti.QnnDelegate;


// Updated data classes for BERT processing
data class BERTVoiceCommand(
    val originalText: String,
    var intent: CarIntent,
    val confidence: Float,
    val entities: Map<String, String>,
    val processingTime: Long,
    val usedFallback: Boolean = false,
    var response: String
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
    REMINDER,
    UNKNOWN
}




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

    fun tokenize(text: String, maxLength: Int = 64): TokenizedInput {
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
    private var qnnDelegate: QnnDelegate? = null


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
        "REMINDER",
        "UNKNOWN"
    )
    private val maxSequenceLength = 64

    suspend fun initialize() {
        withContext(Dispatchers.IO) {
            try {
                // Load the model (choose only one)
//                val modelBuffer = FileUtil.loadMappedFile(context, "car_intent_model_.tflite")
                val modelBuffer = FileUtil.loadMappedFile(context, "car_intent_model_v4_fix.tflite")
                // Default: CPU options
                var tfliteOptions = Interpreter.Options()

                try {
                    // Try creating QNN delegate with HTP backend
                    val qnnOptions = QnnDelegate.Options().apply {
                        setBackendType(QnnDelegate.Options.BackendType.HTP_BACKEND)
                        skelLibraryDir = context.applicationInfo.nativeLibraryDir
                    }

                    val qnnDelegate = QnnDelegate(qnnOptions)
                    tfliteOptions.addDelegate(qnnDelegate)
                    Log.d("BERT", "QNN HTP delegate successfully added")

                } catch (e: Exception) {
                    // Fallback to CPU if delegate creation fails
                    Log.e("BERT", "Failed to create QNN delegate, falling back to CPU", e)
                    tfliteOptions = Interpreter.Options().apply {
                        numThreads = 4
                    }
                }

                // Try creating the interpreter
                try {
                    intentInterpreter = Interpreter(modelBuffer, tfliteOptions)
                    Log.d("BERT", "Model loaded successfully using ${if (tfliteOptions.delegates.isEmpty()) "CPU" else "QNN HTP"} backend")
                } catch (e: Exception) {
                    Log.e("BERT", "Interpreter creation failed, retrying CPU-only mode", e)
                    // Final fallback: CPU only
                    intentInterpreter = Interpreter(modelBuffer, Interpreter.Options().apply { numThreads = 4 })
                }

            } catch (e: Exception) {
                Log.e("BERT", "Failed to load model or initialize interpreter", e)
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
                // before calling
                val startTime = SystemClock.elapsedRealtime()

                val intentProbabilities = runIntentClassification(tokenizedInput, interpreter)

                val endTime = SystemClock.elapsedRealtime()
                val durationMs = endTime - startTime
                Log.d("Perf", "runIntentClassification took $durationMs ms")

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
                    usedFallback = false,
                    response = ""
                )
            } catch (e: Exception) {
                Log.e("BERT", "Error processing command: $text", e)
                // Fallback to rule-based processing
                fallbackToRuleBased(text)
            }
        }
    }

    private fun runIntentClassification(
        tokenizedInput: TokenizedInput,
        interpreter: Interpreter
    ): FloatArray {
        try {
            // Build batch=1 arrays for input_ids and attention_mask
            val inputIds = Array(1) { IntArray(maxSequenceLength) { i ->
                if (i < tokenizedInput.inputIds.size) tokenizedInput.inputIds[i] else 0
            } }
            val attentionMask = Array(1) { IntArray(maxSequenceLength) { i ->
                if (i < tokenizedInput.attentionMask.size) tokenizedInput.attentionMask[i] else 0
            } }

            // Debug print
            Log.d("Tokenizer", "input_ids: ${inputIds[0].joinToString(", ")}")
            Log.d("Tokenizer", "attention_mask: ${attentionMask[0].joinToString(", ")}")

            // Identify the logits tensor (Identity_2)
            val logitsIndex = 0
            val logitsTensor = interpreter.getOutputTensor(logitsIndex)
            val shape = logitsTensor.shape()  // e.g., [1, numLabels]
            val numLabels = shape[1]

            // Allocate output buffer according to tensor type
            val output: Any = when (logitsTensor.dataType()) {
                org.tensorflow.lite.DataType.INT8, org.tensorflow.lite.DataType.UINT8 ->
                    Array(shape[0]) { ByteArray(shape[1]) }
                org.tensorflow.lite.DataType.FLOAT32 ->
                    Array(shape[0]) { FloatArray(shape[1]) }
                else -> throw IllegalArgumentException("Unsupported tensor type: ${logitsTensor.dataType()}")
            }

            // Map output index to buffer
            val outputs = mutableMapOf<Int, Any>()
            outputs[logitsIndex] = output

            // Run inference
            interpreter.runForMultipleInputsOutputs(arrayOf(inputIds, attentionMask), outputs)

            // Convert to FloatArray
            val logits: FloatArray = when (logitsTensor.dataType()) {
                org.tensorflow.lite.DataType.INT8, org.tensorflow.lite.DataType.UINT8 -> {
                    val quantParams = logitsTensor.quantizationParams()
                    val scale = quantParams.scale
                    val zeroPoint = quantParams.zeroPoint
                    val raw = (output as Array<ByteArray>)[0]
                    FloatArray(numLabels) { i -> (raw[i] - zeroPoint) * scale }
                }
                org.tensorflow.lite.DataType.FLOAT32 -> {
                    (output as Array<FloatArray>)[0]
                }
                else -> throw IllegalArgumentException("Unsupported tensor type")
            }

            // Apply softmax
//            val probabilities = softmax(logits)
            val probabilities = logits

            // Debug log
            Log.d("BERT", "Model output (softmax): ${probabilities.joinToString { "%.3f".format(it) }}")

            return probabilities

        } catch (e: Exception) {
            Log.e("BERT", "Error running inference", e)
            throw e
        }
    }

    // Softmax helper
    private fun softmax(logits: FloatArray): FloatArray {
        val maxLogit = logits.maxOrNull() ?: 0f
        val exps = logits.map { Math.exp((it - maxLogit).toDouble()) }
        val sumExps = exps.sum()
        return FloatArray(logits.size) { (exps[it] / sumExps).toFloat() }
    }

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
            7 -> CarIntent.REMINDER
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

            CarIntent.REMINDER -> {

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
            usedFallback = true,
            response = ""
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