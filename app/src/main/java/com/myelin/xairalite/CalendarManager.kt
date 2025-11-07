package com.myelin.xairalite

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.provider.CalendarContract
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.*
import android.accounts.Account
import android.content.ContentResolver
import android.content.ContentValues.TAG
import android.os.Build
import android.os.Bundle
import android.util.Log

// Data classes for parsed reminder
data class ParsedReminder(
    val time: String? = null,
    val date: Date? = null,
    val title: String? = null,
    val description: String? = null,
    val raw: String
)

// Data class for parsed meeting
data class ParsedMeeting(
    val time: String? = null,
    val date: Date? = null,
    val title: String? = null,
    val duration: Int = 60, // minutes
    val attendees: List<String> = emptyList(),
    val location: String? = null,
    val raw: String
)

class ReminderParser {

    // Enhanced time pattern to handle multiple formats
    private val absoluteTimePattern = Regex(
        """(\d{1,2})\s*[:.]?\s*(\d{2})?\s*([AaPp]\.?[Mm]\.?)""",
        RegexOption.IGNORE_CASE
    )
    private var relativeDatePattern = Regex("""(today|tomorrow|tonight)""", RegexOption.IGNORE_CASE)
    // if relative date specified


    // Specific date pattern: "Jan 5th", "February 5", "Dec 25th"
    private val specificDatePattern = Regex(
        """(jan|january|feb|february|mar|march|apr|april|may|jun|june|jul|july|aug|august|sep|september|oct|october|nov|november|dec|december)\s+(\d{1,2})(?:st|nd|rd|th)?""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Parse a reminder sentence and extract structured data
     */
    fun parse(sentence: String): ParsedReminder {
        var cleanedSentence = sentence
            .replace(Regex("""^set\s+a\s+reminder\s+""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""^remember\s+""", RegexOption.IGNORE_CASE), "")
            .trim()

        var date: Date? = null
        var time: String? = null

        // Try to extract specific date first (Jan 5th, Feb 5th, etc.)
        specificDatePattern.find(cleanedSentence)?.let { match ->
            date = parseSpecificDate(match.groupValues[1], match.groupValues[2].toInt())
            cleanedSentence = cleanedSentence.replace(match.value, "").trim()
        }

        // If no specific date, try relative date (today/tomorrow)
        if (date == null) {
            val match = relativeDatePattern.find(cleanedSentence)
            if (match != null) {
                date = parseDate(match.value.lowercase())
                cleanedSentence = cleanedSentence.replace(relativeDatePattern, "").trim()
            } else {
                // Default to today if no date mentioned
                date = Calendar.getInstance().time
            }
        }

        // Extract time (optional)
        absoluteTimePattern.find(cleanedSentence)?.let { match ->
            time = parseTime(match)
            cleanedSentence = cleanedSentence.replace(absoluteTimePattern, "").trim()
        }

        // Remove "for" prefix
        cleanedSentence = cleanedSentence.replace(Regex("""^for\s+""", RegexOption.IGNORE_CASE), "").trim()

        // Extract title and description
        var title = ""

        // Handle "is [description]" pattern (for birthday/anniversary style)
        val isIndex = cleanedSentence.lowercase().indexOf(" is ")
        if (isIndex != -1) {
            title = cleanedSentence.substring(isIndex + 4).trim()
        } else {
            // Handle "to [description]" pattern (for task style)
            val toIndex = cleanedSentence.lowercase().indexOf(" to ")
            if (toIndex != -1) {
                title = cleanedSentence.substring(toIndex + 4).trim()
            } else {
                title = cleanedSentence.trim()
            }
        }

        // Clean up any leading/trailing punctuation
        title = title.replace(Regex("""^[-–—]\s*"""), "").trim()

        // If no time specified for date-based reminders, default to 8:00 AM
        if (date != null && time == null) {
            time = "08:00"
        }

        return ParsedReminder(
            time = time,
            date = date,
            title = title,
            description = title,
            raw = sentence
        )
    }

    private fun parseDate(dateStr: String): Date {
        val calendar = Calendar.getInstance()

        when (dateStr) {
            "today", "tonight" -> {
                // Keep current date
            }
            "tomorrow" -> {
                calendar.add(Calendar.DAY_OF_MONTH, 1)
            }
        }

        return calendar.time
    }

    private fun parseSpecificDate(monthStr: String, day: Int): Date {
        val calendar = Calendar.getInstance()
        val currentYear = calendar.get(Calendar.YEAR)
        val currentMonth = calendar.get(Calendar.MONTH)
        val currentDay = calendar.get(Calendar.DAY_OF_MONTH)

        // Map month string to Calendar constant
        val month = when (monthStr.lowercase()) {
            "jan", "january" -> Calendar.JANUARY
            "feb", "february" -> Calendar.FEBRUARY
            "mar", "march" -> Calendar.MARCH
            "apr", "april" -> Calendar.APRIL
            "may" -> Calendar.MAY
            "jun", "june" -> Calendar.JUNE
            "jul", "july" -> Calendar.JULY
            "aug", "august" -> Calendar.AUGUST
            "sep", "september" -> Calendar.SEPTEMBER
            "oct", "october" -> Calendar.OCTOBER
            "nov", "november" -> Calendar.NOVEMBER
            "dec", "december" -> Calendar.DECEMBER
            else -> Calendar.JANUARY
        }

        // Determine if date is in current year or next year
        var year = currentYear
        if (month < currentMonth || (month == currentMonth && day < currentDay)) {
            // Date has passed this year, use next year
            year = currentYear + 1
        }

        calendar.set(year, month, day, 0, 0, 0)
        calendar.set(Calendar.MILLISECOND, 0)

        return calendar.time
    }

    private fun parseTime(match: MatchResult): String {
        var hours = match.groupValues[1].toInt()

        // Handle minutes - could be from either : or . separator
        val minutes = if (match.groupValues[2].isNotEmpty()) {
            match.groupValues[2].toInt()
        } else {
            0
        }

        // Handle AM/PM - strip periods and convert
        val period = match.groupValues[3]
            .replace(".", "")
            .uppercase()
            .take(2)  // Take first 2 chars (AM or PM)

        // Convert to 24-hour format
        when {
            period == "PM" && hours != 12 -> hours += 12
            period == "AM" && hours == 12 -> hours = 0
        }

        return String.format("%02d:%02d", hours, minutes)
    }
}

class MeetingParser {

    private val reminderParser = ReminderParser()

    // Attendee patterns
    private val attendeeKeywords = mapOf(
        "boss" to "vvadiraj@gmail.com",
        "manager" to "saicharanbhimaraju6@gmail.com",
        "team" to "team@email.com",
        "client" to "client@email.com"
    )

    /**
     * Parse meeting command and extract structured data
     * Examples:
     * - "schedule a meeting with boss tomorrow at 3PM"
     * - "set up a meeting with team today at 5PM for project discussion"
     * - "arrange meeting with client on Jan 15th at 2PM"
     */
    fun parse(sentence: String): ParsedMeeting {
        var cleanedSentence = sentence
            .replace(Regex("""^schedule\s+(a\s+)?meeting\s+""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""^set\s+up\s+(a\s+)?meeting\s+""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""^arrange\s+(a\s+)?meeting\s+""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""^book\s+(a\s+)?meeting\s+""", RegexOption.IGNORE_CASE), "")
            .trim()

        // Extract attendees first
        val attendees = mutableListOf<String>()

        // Look for "with [person]" pattern
        val withPattern = Regex("""with\s+(?:(?:my|the)\s+)?(\w+)""", RegexOption.IGNORE_CASE)
        withPattern.findAll(cleanedSentence).forEach { match ->
            val person = match.groupValues[1].lowercase()

            attendeeKeywords[person]?.let { email ->
                attendees.add(email)
            }

            cleanedSentence = cleanedSentence.replace(match.value, "").trim()
        }

        // Extract location (if "at [location]" or "in [location]" appears before time)
        var location: String? = null
        val locationPattern = Regex("""(?:at|in)\s+([a-zA-Z\s]+?)(?=\s+(?:tomorrow|today|on|at\s+\d))""", RegexOption.IGNORE_CASE)
        locationPattern.find(cleanedSentence)?.let { match ->
            location = match.groupValues[1].trim()
            cleanedSentence = cleanedSentence.replace(match.value, "").trim()
        }

        // Use ReminderParser to extract date/time
        val parsed = reminderParser.parse("set a reminder $cleanedSentence")

        // Extract duration (look for "for X minutes/hours")
        var duration = 60 // default 1 hour
        val durationPattern = Regex("""for\s+(\d+)\s+(minute|minutes|hour|hours)""", RegexOption.IGNORE_CASE)
        durationPattern.find(cleanedSentence)?.let { match ->
            val amount = match.groupValues[1].toInt()
            val unit = match.groupValues[2].lowercase()
            duration = if (unit.startsWith("hour")) amount * 60 else amount
            cleanedSentence = cleanedSentence.replace(match.value, "").trim()
        }

        // Extract title (remaining text after removing patterns)
        var title = parsed.title ?: "Meeting"

        // Remove "for" prefix if still present
        title = title.replace(Regex("""^for\s+""", RegexOption.IGNORE_CASE), "").trim()

        // If title is still generic, use "Meeting" with attendee
        if (title.isEmpty() || title.length < 3) {
            title = if (attendees.isNotEmpty()) {
                "Meeting with ${attendeeKeywords.entries.find { it.value == attendees[0] }?.key ?: "attendee"}"
            } else {
                "Meeting"
            }
        }

        return ParsedMeeting(
            time = parsed.time,
            date = parsed.date,
            title = title,
            duration = duration,
            attendees = attendees,
            location = location,
            raw = sentence
        )
    }
}

class CalendarManager {

    private val reminderParser = ReminderParser()
    private val meetingParser = MeetingParser()
    private val PREFS_NAME = "CalendarPrefs"
    private val KEY_SELECTED_CALENDAR_ID = "selected_calendar_id"
    private val KEY_SELECTED_ACCOUNT_NAME = "selected_account_name"

    /**
     * Parse voice command and create reminder in calendar
     */
    fun createReminderFromVoiceCommand(context: Context, voiceCommand: String): Boolean {
        // Parse the voice command
        val parsed = reminderParser.parse(voiceCommand)

        // Validate parsed data
        if (parsed.date == null || parsed.time == null || parsed.title.isNullOrEmpty()) {
            Toast.makeText(context, "❌ Could not understand the reminder. Please specify date, time, and task.", Toast.LENGTH_LONG).show()
            return false
        }

        // Get calendar ID
        val calendarDetails = getCalendarDetails(context) // This uses saved preference or primary
        if (calendarDetails == null) {
            Toast.makeText(context, "❌ No calendar found", Toast.LENGTH_SHORT).show()
            return false
        }
        val (calendarId, accountName) = calendarDetails

        // Combine date and time
        val calendar = Calendar.getInstance()
        calendar.time = parsed.date

        val (hours, minutes) = parsed.time.split(":").map { it.toInt() }
        calendar.set(Calendar.HOUR_OF_DAY, hours)
        calendar.set(Calendar.MINUTE, minutes)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)

        val startMillis = calendar.timeInMillis

        // End time is 30 minutes after start
        calendar.add(Calendar.MINUTE, 30)
        val endMillis = calendar.timeInMillis

        // Insert event
        val eventValues = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, parsed.title)
            put(CalendarContract.Events.DESCRIPTION, parsed.description ?: "")
            put(CalendarContract.Events.DTSTART, startMillis)
            put(CalendarContract.Events.DTEND, endMillis)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            put(CalendarContract.Events.HAS_ALARM, 1)
            put(CalendarContract.Events.AVAILABILITY, CalendarContract.Events.AVAILABILITY_FREE)
        }

        val eventUri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, eventValues)
        if (eventUri == null) {
            Toast.makeText(context, "❌ Failed to create reminder", Toast.LENGTH_SHORT).show()
            return false
        }

        val eventId = eventUri.lastPathSegment?.toLongOrNull() ?: return false

        // Add reminder notification (5 minutes before)
        val reminderValues = ContentValues().apply {
            put(CalendarContract.Reminders.EVENT_ID, eventId)
            put(CalendarContract.Reminders.MINUTES, 5)
            put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
        }

        context.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, reminderValues)

        // Format time for display
        val timeFormat = SimpleDateFormat("h:mm a", Locale.getDefault())
        val dateFormat = SimpleDateFormat("MMM d", Locale.getDefault())
        val formattedTime = timeFormat.format(Date(startMillis))
        val formattedDate = dateFormat.format(Date(startMillis))
        syncCalendar(context, accountName)
        Toast.makeText(
            context,
            "✅ Reminder set for $formattedDate at $formattedTime\n\"${parsed.title}\"",
            Toast.LENGTH_LONG
        ).show()

        return true
    }

    /**
     * Parse voice command and create meeting in calendar
     * Examples:
     * - "schedule a meeting with boss tomorrow at 3PM"
     * - "set up a meeting with team today at 5PM for project discussion"
     * - "arrange meeting with client on Jan 15th at 2PM for 2 hours"
     */
    fun createMeetingFromVoiceCommand(context: Context, voiceCommand: String): Boolean {
        // Parse the meeting command
        val parsed = meetingParser.parse(voiceCommand)

        // Validate parsed data
        if (parsed.date == null || parsed.time == null) {
            Toast.makeText(context, "❌ Could not understand the meeting. Please specify date and time.", Toast.LENGTH_LONG).show()
            return false
        }

        // Get calendar ID and account name
        val calendarDetails = getCalendarDetails(context) // This uses saved preference or primary
        if (calendarDetails == null) {
            Toast.makeText(context, "❌ No calendar found", Toast.LENGTH_SHORT).show()
            return false
        }
        val (calendarId, accountName) = calendarDetails

        // Combine date and time
        val calendar = Calendar.getInstance()
        calendar.time = parsed.date

        val (hours, minutes) = parsed.time.split(":").map { it.toInt() }
        calendar.set(Calendar.HOUR_OF_DAY, hours)
        calendar.set(Calendar.MINUTE, minutes)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)

        val startMillis = calendar.timeInMillis

        // End time based on duration
        calendar.add(Calendar.MINUTE, parsed.duration)
        val endMillis = calendar.timeInMillis

        // Insert meeting event
        val eventValues = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, parsed.title)
            put(CalendarContract.Events.DESCRIPTION, "Meeting")
            put(CalendarContract.Events.DTSTART, startMillis)
            put(CalendarContract.Events.DTEND, endMillis)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            put(CalendarContract.Events.HAS_ALARM, 1)
            put(CalendarContract.Events.AVAILABILITY, CalendarContract.Events.AVAILABILITY_BUSY)

            // Add location if provided
            parsed.location?.let {
                put(CalendarContract.Events.EVENT_LOCATION, it)
            }
        }

        val eventUri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, eventValues)
        if (eventUri == null) {
            Toast.makeText(context, "❌ Failed to create meeting", Toast.LENGTH_SHORT).show()
            return false
        }

        val eventId = eventUri.lastPathSegment?.toLongOrNull() ?: return false

        // Add attendees
        for (email in parsed.attendees) {
            val attendeeValues = ContentValues().apply {
                put(CalendarContract.Attendees.ATTENDEE_EMAIL, email)
                put(CalendarContract.Attendees.ATTENDEE_TYPE, CalendarContract.Attendees.TYPE_REQUIRED)
                put(CalendarContract.Attendees.ATTENDEE_STATUS, CalendarContract.Attendees.ATTENDEE_STATUS_INVITED)
                put(CalendarContract.Attendees.EVENT_ID, eventId)
            }
            context.contentResolver.insert(CalendarContract.Attendees.CONTENT_URI, attendeeValues)
        }

        // Add reminder notification (10 minutes before)
        val reminderValues = ContentValues().apply {
            put(CalendarContract.Reminders.EVENT_ID, eventId)
            put(CalendarContract.Reminders.MINUTES, 10)
            put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
        }

        context.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, reminderValues)

        // Format time for display
        val timeFormat = SimpleDateFormat("h:mm a", Locale.getDefault())
        val dateFormat = SimpleDateFormat("MMM d", Locale.getDefault())
        val formattedTime = timeFormat.format(Date(startMillis))
        val formattedDate = dateFormat.format(Date(startMillis))

        val attendeeInfo = if (parsed.attendees.isNotEmpty()) {
            "\nAttendees: ${parsed.attendees.size}"
        } else {
            ""
        }
        syncCalendar(context, accountName)

        Toast.makeText(
            context,
            "✅ Meeting scheduled for $formattedDate at $formattedTime\n\"${parsed.title}\"$attendeeInfo",
            Toast.LENGTH_LONG
        ).show()

        return true
    }

    /**
     * Add or update attendee email mapping
     */
    fun addAttendeeMapping(name: String, email: String) {
        // In production, store this in SharedPreferences or database
        // For now, it's handled in MeetingParser's attendeeKeywords map
    }

    fun insertCalendarEventWithDetails(context: Context) {
//        val calendarId = getPrimaryCalendarId(context)
        val calendarId = getCalendarIdForAccount(context, "B@gmail.com")
        if (calendarId == -1L) {
            Toast.makeText(context, "No calendar found", Toast.LENGTH_SHORT).show()
            return
        }

        val startMillis = Calendar.getInstance().apply {
            set(2025, Calendar.NOVEMBER, 5, 10, 0)
        }.timeInMillis

        val endMillis = Calendar.getInstance().apply {
            set(2025, Calendar.NOVEMBER, 5, 11, 0)
        }.timeInMillis

        val eventValues = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, "Team Sync Meeting")
            put(CalendarContract.Events.DESCRIPTION, "Discuss project status and next sprint.")
            put(CalendarContract.Events.EVENT_LOCATION, "Office Conference Room")
            put(CalendarContract.Events.DTSTART, startMillis)
            put(CalendarContract.Events.DTEND, endMillis)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            put(CalendarContract.Events.AVAILABILITY, CalendarContract.Events.AVAILABILITY_BUSY)
        }

        val eventUri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, eventValues)
        if (eventUri == null) {
            Toast.makeText(context, "❌ Failed to add event", Toast.LENGTH_SHORT).show()
            return
        }

        val eventId = eventUri.lastPathSegment?.toLongOrNull() ?: return
        Toast.makeText(context, "✅ Event added (ID: $eventId)", Toast.LENGTH_SHORT).show()

        val attendeeEmails = listOf("alice@example.com", "bob@example.com")
        for (email in attendeeEmails) {
            val attendeeValues = ContentValues().apply {
                put(CalendarContract.Attendees.ATTENDEE_EMAIL, email)
                put(CalendarContract.Attendees.ATTENDEE_TYPE, CalendarContract.Attendees.TYPE_REQUIRED)
                put(CalendarContract.Attendees.ATTENDEE_STATUS, CalendarContract.Attendees.ATTENDEE_STATUS_INVITED)
                put(CalendarContract.Attendees.EVENT_ID, eventId)
            }
            context.contentResolver.insert(CalendarContract.Attendees.CONTENT_URI, attendeeValues)
        }

        val reminderValues = ContentValues().apply {
            put(CalendarContract.Reminders.EVENT_ID, eventId)
            put(CalendarContract.Reminders.MINUTES, 10)
            put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
        }
        context.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, reminderValues)

        Toast.makeText(context, "✅ Attendees & reminder added", Toast.LENGTH_SHORT).show()
    }

    fun insertReminderTask(context: Context, title: String, description: String, minutesFromNow: Int = 15) {
//        val calendarId = getPrimaryCalendarId(context)
        val calendarId = getCalendarIdForAccount(context, "B@gmail.com")
        if (calendarId == -1L) {
            Toast.makeText(context, "No calendar found", Toast.LENGTH_SHORT).show()
            return
        }

        val startMillis = Calendar.getInstance().apply {
            add(Calendar.MINUTE, minutesFromNow)
        }.timeInMillis
        val endMillis = startMillis + 30 * 60 * 1000

        val eventValues = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, title)
            put(CalendarContract.Events.DESCRIPTION, description)
            put(CalendarContract.Events.DTSTART, startMillis)
            put(CalendarContract.Events.DTEND, endMillis)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            put(CalendarContract.Events.HAS_ALARM, 1)
            put(CalendarContract.Events.AVAILABILITY, CalendarContract.Events.AVAILABILITY_FREE)
        }

        val eventUri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, eventValues)
        if (eventUri == null) {
            Toast.makeText(context, "❌ Failed to create reminder task", Toast.LENGTH_SHORT).show()
            return
        }

        val eventId = eventUri.lastPathSegment?.toLongOrNull() ?: return

        val reminderValues = ContentValues().apply {
            put(CalendarContract.Reminders.EVENT_ID, eventId)
            put(CalendarContract.Reminders.MINUTES, 5)
            put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
        }

        context.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, reminderValues)
        Toast.makeText(context, "✅ Reminder task created!", Toast.LENGTH_SHORT).show()
    }
    fun getCalendarIdForAccount(context: Context, accountName: String): Long {
        val projection = arrayOf(CalendarContract.Calendars._ID)
        val selection = "${CalendarContract.Calendars.ACCOUNT_NAME} = ? AND ${CalendarContract.Calendars.ACCOUNT_TYPE} = ?"
        val selectionArgs = arrayOf(accountName, "com.google")

        val cursor = context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            null
        )

        cursor?.use {
            if (it.moveToFirst()) {
                return it.getLong(0)
            }
        }

        return -1L
    }

    private fun getPrimaryCalendarId(context: Context): Long {
        val projection = arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY)
        val uri = CalendarContract.Calendars.CONTENT_URI
        val cursor: Cursor? = context.contentResolver.query(uri, projection, null, null, null)

        cursor?.use {
            while (it.moveToNext()) {
                val calId = it.getLong(0)
                val isPrimary = it.getInt(1)
                if (isPrimary == 1) return calId
            }
            if (it.moveToFirst()) return it.getLong(0)
        }
        return -1L
    }
    /**
     * Get all available calendars
     */
//    fun getAllCalendars(context: Context): List<CalendarInfo> {
//        val calendars = mutableListOf<CalendarInfo>()
//        val projection = arrayOf(
//            CalendarContract.Calendars._ID,
//            CalendarContract.Calendars.ACCOUNT_NAME,
//            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
//            CalendarContract.Calendars.IS_PRIMARY
//        )
//
//        context.contentResolver.query(
//            CalendarContract.Calendars.CONTENT_URI,
//            projection,
//            null,
//            null,
//            null
//        )?.use { cursor ->
//            while (cursor.moveToNext()) {
//                calendars.add(
//                    CalendarInfo(
//                        id = cursor.getLong(0),
//                        accountName = cursor.getString(1),
//                        displayName = cursor.getString(2),
//                        isPrimary = cursor.getInt(3) == 1
//                    )
//                )
//            }
//        }
//
//        return calendars
//    }

    /**
     * Save user's calendar preference
     */
    fun saveCalendarPreference(context: Context, calendarId: Long, accountName: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_SELECTED_CALENDAR_ID, calendarId)
            .putString(KEY_SELECTED_ACCOUNT_NAME, accountName)
            .apply()
    }

    /**
     * Get saved or primary calendar details
     */
    private fun getCalendarDetails(context: Context): Pair<Long, String>? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedCalendarId = prefs.getLong(KEY_SELECTED_CALENDAR_ID, -1L)
        val savedAccountName = prefs.getString(KEY_SELECTED_ACCOUNT_NAME, null)

        // If user has saved a preference, use it
        if (savedCalendarId != -1L && !savedAccountName.isNullOrEmpty()) {
            // Verify calendar still exists
            if (calendarExists(context, savedCalendarId)) {
                return Pair(savedCalendarId, savedAccountName)
            }
        }

        // Otherwise, get primary calendar
        return getPrimaryCalendarDetails(context)
    }

    /**
     * Check if calendar exists
     */
    private fun calendarExists(context: Context, calendarId: Long): Boolean {
        val projection = arrayOf(CalendarContract.Calendars._ID)
        val selection = "${CalendarContract.Calendars._ID} = ?"
        val selectionArgs = arrayOf(calendarId.toString())

        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            null
        )?.use { cursor ->
            return cursor.moveToFirst()
        }

        return false
    }

    /**
     * Get primary calendar details (ID and account name)
     */
    private fun getPrimaryCalendarDetails(context: Context): Pair<Long, String>? {
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.IS_PRIMARY
        )

        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            null,
            null,
            null
        )?.use { cursor ->
            // First try to find primary calendar
            while (cursor.moveToNext()) {
                val calId = cursor.getLong(0)
                val accountName = cursor.getString(1)
                val isPrimary = cursor.getInt(2)

                if (isPrimary == 1) {
                    return Pair(calId, accountName)
                }
            }

            // If no primary, use first available
            if (cursor.moveToFirst()) {
                return Pair(cursor.getLong(0), cursor.getString(1))
            }
        }

        return null
    }

    /**
     * Force sync the calendar with Google servers
     */
    private fun syncCalendar(context: Context, accountName: String) {
        try {
            Log.d(TAG,"start of sync calendar")
            val account = Account(accountName, "com.google")
            val authority = CalendarContract.AUTHORITY

            // Request immediate sync
            val extras = Bundle().apply {
                putBoolean(ContentResolver.SYNC_EXTRAS_MANUAL, true)
                putBoolean(ContentResolver.SYNC_EXTRAS_EXPEDITED, true)
            }

            ContentResolver.requestSync(account, authority, extras)
            Log.d(TAG,"before notify calendar change")
            // Also notify calendar provider of change
            notifyCalendarChange(context)
            Log.d(TAG,"end of sync calendar")
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * Notify the system that calendar data has changed
     */
    private fun notifyCalendarChange(context: Context) {
        try {
            // Modern way - use flags parameter instead of boolean
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // Android 11 (API 30) and above
                context.contentResolver.notifyChange(
                    CalendarContract.Events.CONTENT_URI,
                    null,
                    ContentResolver.NOTIFY_SYNC_TO_NETWORK or ContentResolver.NOTIFY_SKIP_NOTIFY_FOR_DESCENDANTS
                )
            } else {
                // Fallback for older versions
                @Suppress("DEPRECATION")
                context.contentResolver.notifyChange(
                    CalendarContract.Events.CONTENT_URI,
                    null,
                    true // syncToNetwork
                )
            }

        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * Get the account name for the calendar
     */
    private fun getCalendarAccountName(context: Context, calendarId: Long): String? {
        val projection = arrayOf(CalendarContract.Calendars.ACCOUNT_NAME)
        val selection = "${CalendarContract.Calendars._ID} = ?"
        val selectionArgs = arrayOf(calendarId.toString())

        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.getString(0)
            }
        }
        return null
    }

}

// Example usage
/*
class MainActivity : AppCompatActivity() {
    private val calendarManager = CalendarManager()

    fun handleVoiceCommand(voiceInput: String) {
        when {
            // Meeting commands
            voiceInput.contains("schedule meeting", ignoreCase = true) ||
            voiceInput.contains("set up meeting", ignoreCase = true) ||
            voiceInput.contains("arrange meeting", ignoreCase = true) -> {
                calendarManager.createMeetingFromVoiceCommand(this, voiceInput)
            }

            // Reminder commands
            else -> {
                calendarManager.createReminderFromVoiceCommand(this, voiceInput)
            }
        }
    }
}
*/