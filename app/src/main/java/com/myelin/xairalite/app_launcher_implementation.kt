package com.myelin.xairalite// Add this to your MainActivity.kt

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log

class AppLauncher(private val context: Context) {
    
    companion object {
        private const val TAG = "AppLauncher"
        
        // Map of voice commands to package names
        private val appMappings = mapOf(
            // Google Apps
            "maps" to "com.google.android.apps.maps",
            "google maps" to "com.google.android.apps.maps",
            "navigation" to "com.google.android.apps.maps",
            "gps" to "com.google.android.apps.maps",
            
            // Music Apps
            "spotify" to "com.spotify.music",
            "music" to "com.spotify.music", // Default to Spotify
            "youtube music" to "com.google.android.apps.youtube.music",
            "youtube" to "com.google.android.youtube",
            
            // Communication Apps
            "phone" to "com.google.android.dialer",
            "dialer" to "com.google.android.dialer",
            "contacts" to "com.android.contacts",
            "messages" to "com.google.android.apps.messaging",
            "whatsapp" to "com.whatsapp",
            "telegram" to "org.telegram.messenger",
            
            // Camera & Gallery
            "camera" to "com.google.android.GoogleCamera",
            "gallery" to "com.google.android.apps.photos",
            "photos" to "com.google.android.apps.photos",
            
            // Utility Apps
            "settings" to "com.android.settings",
            "calculator" to "com.google.android.calculator",
            "calendar" to "com.google.android.calendar",
            "clock" to "com.google.android.deskclock",
            "weather" to "com.google.android.apps.weather",
            
            // Navigation Apps
            "waze" to "com.waze",
            "uber" to "com.ubercab",
            "google assistant" to "com.google.android.apps.googleassistant",
            
            // Browsers
            "chrome" to "com.android.chrome",
            "browser" to "com.android.chrome",
            
            // Social Media
            "instagram" to "com.instagram.android",
            "facebook" to "com.facebook.katana",
            "twitter" to "com.twitter.android"
        )
        
        // Alternative package names for different devices
        private val alternativePackages = mapOf(
            "com.google.android.GoogleCamera" to listOf(
                "com.android.camera2", 
                "com.samsung.android.camera",
                "com.huawei.camera"
            ),
            "com.google.android.dialer" to listOf(
                "com.android.dialer",
                "com.samsung.android.dialer"
            ),
            "com.android.contacts" to listOf(
                "com.google.android.contacts",
                "com.samsung.android.contacts"
            )
        )
    }
    
    /**
     * Launch an app by name
     */
    fun launchApp(appName: String): AppLaunchResult {
        val normalizedName = appName.lowercase().trim()
        Log.d(TAG, "Attempting to launch app: $normalizedName")

        // 1️⃣ Check if the command contains "settings"
        if (normalizedName.contains("settings")) {
            // Extract the keyword before "settings"
            val keyword = normalizedName.replace("settings", "").trim()
            return try {
                // Try to match keyword with known Settings pages
                val settingsMap = getAvailableSettingsMap(context)
                val matchedAction = settingsMap.entries.find { (key, _) ->
                    key.contains(keyword)
                }?.value

                val intent = if (matchedAction != null) {
                    Intent(matchedAction)
                } else {
                    // fallback to search if no exact match
                    Intent(Settings.ACTION_SEARCH_SETTINGS).apply {
                        putExtra("query", keyword) // generic search fallback
                    }
                }

                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

                if (intent.resolveActivity(context.packageManager) != null) {
                    context.startActivity(intent)
                    Log.d(TAG, "Opened settings for: $keyword")
                    AppLaunchResult.Success("Settings", keyword)
                } else {
                    Log.w(TAG, "No settings page found for: $keyword")
                    AppLaunchResult.NotFound(appName)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error opening settings for: $keyword", e)
                AppLaunchResult.Error(appName, e.message ?: "Cannot open settings")
            }
        }

        // 2️⃣ Exact mapping for apps
        val packageName = appMappings[normalizedName]
        if (packageName != null) {
            return launchAppByPackage(packageName, appName)
        }

        // 3️⃣ Partial matching
        val partialMatch = appMappings.entries.find { (key, _) ->
            key.contains(normalizedName) || normalizedName.contains(key)
        }
        if (partialMatch != null) {
            return launchAppByPackage(partialMatch.value, appName)
        }

        // 4️⃣ Search installed apps by name
        return searchAndLaunchApp(normalizedName, appName)
    }
    fun getAvailableSettingsMap(context: Context): Map<String, String> {
        val pm = context.packageManager
        val settingsActions = listOf(
            Settings.ACTION_SETTINGS,
            Settings.ACTION_WIFI_SETTINGS,
            Settings.ACTION_BLUETOOTH_SETTINGS,
            Settings.ACTION_LOCATION_SOURCE_SETTINGS,
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Settings.ACTION_BATTERY_SAVER_SETTINGS,
            Settings.ACTION_DISPLAY_SETTINGS,
            Settings.ACTION_SECURITY_SETTINGS,
            Settings.ACTION_SOUND_SETTINGS,
            Settings.ACTION_DATE_SETTINGS,
            Settings.ACTION_NIGHT_DISPLAY_SETTINGS,
            Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
            Settings.ACTION_DEVICE_INFO_SETTINGS
            // Add more known constants here
        )

        val availableMap = mutableMapOf<String, String>()

        for (action in settingsActions) {
            val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val resolveInfo = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            if (resolveInfo.isNotEmpty()) {
                // Map keyword from action name
                val keyword = action.substringAfterLast(".").replace("_SETTINGS", "").lowercase()
                availableMap[keyword] = action
            }
        }

        return availableMap
    }






    private fun launchAppByPackage(packageName: String, originalName: String): AppLaunchResult {
        try {
            // Check if app is installed
            if (!isAppInstalled(packageName)) {
                // Try alternative packages
                val alternatives = alternativePackages[packageName] ?: emptyList()
                for (altPackage in alternatives) {
                    if (isAppInstalled(altPackage)) {
                        return launchAppByPackage(altPackage, originalName)
                    }
                }

                Log.w(TAG, "App not installed: $packageName")
                return AppLaunchResult.NotInstalled(originalName, packageName)
            }
            
            val intent = context.packageManager.getLaunchIntentForPackage(packageName)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                
                val appInfo = context.packageManager.getApplicationInfo(packageName, 0)
                val appLabel = context.packageManager.getApplicationLabel(appInfo).toString()
                
                Log.d(TAG, "Successfully launched: $appLabel ($packageName)")
                return AppLaunchResult.Success(appLabel, packageName)
            } else {
                Log.w(TAG, "No launch intent found for: $packageName")
                return AppLaunchResult.NoLaunchIntent(originalName, packageName)
            }
            
        } catch (e: Exception) {
            Log.e(TAG, "Error launching app: $packageName", e)
            return AppLaunchResult.Error(originalName, e.message ?: "Unknown error")
        }
    }

    private fun searchAndLaunchApp(searchName: String, originalName: String): AppLaunchResult {
        return try {
            val pm = context.packageManager

            // Only get apps that have a MAIN/LAUNCHER activity
            val launcherIntent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val resolvedApps = pm.queryIntentActivities(launcherIntent, 0)

            var normalizedSearch = searchName.lowercase()
            // temp search for beat genie
            if(normalizedSearch.contains("beat") || normalizedSearch.contains("genie"))
            {
                normalizedSearch = "beatgenie"
            }

            for (ri in resolvedApps) {
                val appLabel = ri.loadLabel(pm).toString().lowercase()

                Log.d("InstalledApps", appLabel)

                if (appLabel.contains(normalizedSearch) || normalizedSearch.contains(appLabel)) {
                val pkg = ri.activityInfo.packageName
                val launchIntent = pm.getLaunchIntentForPackage(pkg)

                if (launchIntent != null) {
                    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(launchIntent)

                        Log.d(TAG, "Found and launched: $appLabel ($pkg)")
                    return AppLaunchResult.Success(appLabel, pkg)
                }
            }
            }

            Log.w(TAG, "No matching app found for: $searchName")
            AppLaunchResult.NotFound(originalName)

        } catch (e: Exception) {
            Log.e(TAG, "Error searching for app: $searchName", e)
            AppLaunchResult.Error(originalName, e.message ?: "Search error")
        }
    }




    private fun isAppInstalled(packageName: String): Boolean {
        return try {
            context.packageManager.getApplicationInfo(packageName, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }
    
    /**
     * Get suggestions for app names that might match the query
     */
    fun getAppSuggestions(query: String): List<String> {
        val normalizedQuery = query.lowercase().trim()
        
        return appMappings.keys.filter { appName ->
            appName.contains(normalizedQuery) || normalizedQuery.contains(appName)
        }.take(5)
    }
}

/**
 * Result of app launch attempt
 */
sealed class AppLaunchResult {
    data class Success(val appName: String, val packageName: String) : AppLaunchResult()
    data class NotInstalled(val requestedApp: String, val packageName: String) : AppLaunchResult()
    data class NotFound(val requestedApp: String) : AppLaunchResult()
    data class NoLaunchIntent(val requestedApp: String, val packageName: String) : AppLaunchResult()
    data class Error(val requestedApp: String, val errorMessage: String) : AppLaunchResult()
}



