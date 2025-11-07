package com.myelin.xairalite

import kotlin.math.max

class Utils {
    companion object{
        fun normalizedLevenshteinSimilarity(a: String, b: String): Double {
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

    }
    }