package com.example.otoservice.security

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

/**
 * Validates system time against real world time
 * Detects if user has changed device time to bypass license
 */
class TimeValidator(private val context: Context) {
    
    companion object {
        private const val TAG = "TimeValidator"
        
        // Maximum allowed time difference: 5 minutes
        private const val MAX_TIME_DIFF_MS = 5 * 60 * 1000L
        
        // NTP servers to check real time
        private val TIME_SERVERS = listOf(
            "https://www.google.com",
            "https://www.cloudflare.com",
            "https://www.microsoft.com"
        )
    }
    
    /**
     * Checks if system time is valid (not manipulated)
     * Returns true if time is valid, false if manipulated
     */
    suspend fun isSystemTimeValid(): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val realTime = getRealTimeFromServer()
                
                if (realTime == null) {
                    // Could not get real time - allow for now but log
                    Log.w(TAG, "Could not verify system time - no internet connection")
                    return@withContext true
                }
                
                val systemTime = System.currentTimeMillis()
                val diff = abs(systemTime - realTime)
                
                if (diff > MAX_TIME_DIFF_MS) {
                    Log.e(TAG, "Time manipulation detected! Diff: ${diff}ms (${diff/1000}s)")
                    return@withContext false
                }
                
                Log.d(TAG, "System time is valid. Diff: ${diff}ms")
                return@withContext true
                
            } catch (e: Exception) {
                Log.e(TAG, "Error checking system time", e)
                // On error, allow for now
                return@withContext true
            }
        }
    }
    
    /**
     * Gets real world time from internet server
     * Returns timestamp in milliseconds, or null if failed
     */
    private fun getRealTimeFromServer(): Long? {
        for (serverUrl in TIME_SERVERS) {
            try {
                val url = URL(serverUrl)
                val connection = url.openConnection() as HttpURLConnection
                connection.requestMethod = "HEAD"
                connection.connectTimeout = 3000
                connection.readTimeout = 3000
                
                connection.connect()
                
                // Get Date header from server response
                val dateHeader = connection.getHeaderField("Date")
                
                if (dateHeader != null) {
                    val serverTime = parseHttpDate(dateHeader)
                    if (serverTime != null) {
                        Log.d(TAG, "Got real time from $serverUrl")
                        return serverTime
                    }
                }
                
                connection.disconnect()
                
            } catch (e: Exception) {
                Log.w(TAG, "Failed to get time from $serverUrl: ${e.message}")
                continue
            }
        }
        
        return null
    }
    
    /**
     * Parses HTTP Date header to timestamp
     */
    private fun parseHttpDate(dateStr: String): Long? {
        return try {
            val format = java.text.SimpleDateFormat(
                "EEE, dd MMM yyyy HH:mm:ss zzz",
                java.util.Locale.US
            )
            format.timeZone = java.util.TimeZone.getTimeZone("GMT")
            val date = format.parse(dateStr)
            date?.time
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse date: $dateStr", e)
            null
        }
    }
    
    /**
     * Quick check without network (uses previously stored real time)
     */
    fun quickTimeCheck(): Boolean {
        val prefs = context.getSharedPreferences("time_validator", Context.MODE_PRIVATE)
        val lastRealTime = prefs.getLong("last_real_time", 0L)
        val lastCheckTime = prefs.getLong("last_check_time", 0L)
        
        if (lastRealTime == 0L || lastCheckTime == 0L) {
            // First run, can't check yet
            return true
        }
        
        val currentSystemTime = System.currentTimeMillis()
        val expectedMinimumTime = lastRealTime
        
        // System time should not be before last known real time
        if (currentSystemTime < expectedMinimumTime - MAX_TIME_DIFF_MS) {
            Log.e(TAG, "Time went backwards! Current: $currentSystemTime, Expected min: $expectedMinimumTime")
            return false
        }
        
        return true
    }
    
    /**
     * Saves current real time for future quick checks
     */
    suspend fun saveCurrentRealTime() {
        withContext(Dispatchers.IO) {
            try {
                val realTime = getRealTimeFromServer()
                if (realTime != null) {
                    val prefs = context.getSharedPreferences("time_validator", Context.MODE_PRIVATE)
                    prefs.edit()
                        .putLong("last_real_time", realTime)
                        .putLong("last_check_time", System.currentTimeMillis())
                        .apply()
                    Log.d(TAG, "Saved real time: $realTime")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error saving real time", e)
            }
        }
    }
}
