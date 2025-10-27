package com.myelin.xairalite
import android.content.Context
import android.util.Log
import java.io.File
import kotlin.math.max

class VoiceNotesManager(private val context: Context) {

    private val triggers = listOf(
        "take notes",
        "make a note",
        "please make note",
        "add to my todo",
        "add to my to do"
    )

    private fun normalizedLevenshteinSimilarity(a: String, b: String): Double {
        val lenA = a.length
        val lenB = b.length
        if (lenA == 0 && lenB == 0) return 1.0
        if (lenA == 0 || lenB == 0) return 0.0

        val dp = Array(lenA + 1) { IntArray(lenB + 1) }
        for (i in 0..lenA) dp[i][0] = i
        for (j in 0..lenB) dp[0][j] = j

        for (i in 1..lenA) {
            for (j in 1..lenB) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[i][j] = minOf(
                    dp[i - 1][j] + 1,        // deletion
                    dp[i][j - 1] + 1,        // insertion
                    dp[i - 1][j - 1] + cost  // substitution
                )
            }
        }

        val distance = dp[lenA][lenB]
        val maxLen = max(lenA, lenB)
        return 1.0 - (distance.toDouble() / maxLen.toDouble())
    }


    fun extractNoteFromSentence(sentence: String): String? {
        Log.d("VoiceNotesManager", "Raw input: '$sentence'")

        val lower = sentence.lowercase().trim()
        Log.d("VoiceNotesManager", "Lowercased input: '$lower'")

        var bestTrigger: String? = null
        var bestScore = 0.0

        for (trigger in triggers) {
            // Compare only the prefix of the sentence (equal to trigger length)
            val prefix = if (lower.length >= trigger.length) lower.substring(0, trigger.length) else lower
            val similarity = normalizedLevenshteinSimilarity(prefix, trigger)
            Log.d("VoiceNotesManager", "Checking trigger '$trigger' → similarity: $similarity")

            if (similarity > bestScore) {
                bestScore = similarity
                bestTrigger = trigger
            }
        }

        Log.d("VoiceNotesManager", "Best match: '$bestTrigger' with score $bestScore")

        // Lower threshold to 0.75–0.8
        if (bestScore >= 0.75 && bestTrigger != null) {
            val extracted = sentence.substring(bestTrigger.length).trim()
            Log.d("VoiceNotesManager", "✅ Trigger matched: '$bestTrigger'")
            Log.d("VoiceNotesManager", "Extracted note: '$extracted'")
            return extracted
        }

        Log.d("VoiceNotesManager", "❌ No valid trigger detected.")
        return null
    }

    fun saveNoteToFile(noteText: String) {
        try {
            val file = File(context.filesDir, "voice_notes.txt")
            file.appendText("${noteText}\n")
            Log.d("VoiceNotesManager", "Note saved: $noteText")
        } catch (e: Exception) {
            Log.e("VoiceNotesManager", "Failed to save note", e)
        }
    }
}