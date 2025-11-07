package com.myelin.xairalite
import android.content.Context
import android.util.Log
import java.io.File
import kotlin.math.max


class VoiceNotesManager(private val context: Context)
{

    private val triggers = listOf(
        "take notes",
        "make a note",
        "please make note",
        "add to my todo",
        "add to my to do"
    )




    fun extractNoteFromSentence(sentence: String): String? {
        Log.d("VoiceNotesManager", "Raw input: '$sentence'")

        val lower = sentence.lowercase().trim()
        Log.d("VoiceNotesManager", "Lowercased input: '$lower'")

        var bestTrigger: String? = null
        var bestScore = 0.0

        for (trigger in triggers) {
            // Compare only the prefix of the sentence (equal to trigger length)
            val prefix = if (lower.length >= trigger.length) lower.substring(0, trigger.length) else lower
            val similarity = Utils.normalizedLevenshteinSimilarity(prefix, trigger)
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