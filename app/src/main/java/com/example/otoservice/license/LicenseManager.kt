package com.example.otoservice.license

import android.content.Context
import android.os.SystemClock
import com.example.otoservice.core.Constants
import com.example.otoservice.core.PreferencesManager
import com.example.otoservice.deviceinfo.DeviceInfoCollector
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.*

/**
 * Manages license validation and activation
 * Uses a custom proprietary algorithm for license generation/validation
 */
class LicenseManager(private val context: Context) {
    
    private val prefsManager = PreferencesManager(context)
    private val deviceInfoCollector = DeviceInfoCollector(context)
    
    /**
     * Result of license validation
     */
    sealed class LicenseResult {
        object Success : LicenseResult()
        data class Error(val message: String) : LicenseResult()
    }
    
    /**
     * Validates and activates a license code
     * Implements the custom license algorithm
     */
    fun validateAndActivateLicense(inputCode: String): LicenseResult {
        // First check if we're in a permanent locked state
        if (prefsManager.isCloneTamperLocked()) {
            return LicenseResult.Error("Bu uygulama klon, kopya veya desteklenmeyen bir ortamda çalıştırılamaz.")
        }
        
        if (prefsManager.isCodeTamperLocked()) {
            return LicenseResult.Error("Uygulama kodları ile oynandığı tespit edildi. Bu sürüm artık kullanılamaz.")
        }
        
        // Normalize the input code
        val normalizedCode = normalizeCode(inputCode)
        
        if (!isValidFormat(normalizedCode)) {
            return LicenseResult.Error("Lisans kodu geçersiz format.")
        }
        
        // Extract expiry date from license code
        val expiryDate = extractExpiryDate(normalizedCode)
        if (expiryDate == null) {
            return LicenseResult.Error("Lisans kodu geçersiz.")
        }
        
        // Get device fingerprint
        val deviceFingerprint = deviceInfoCollector.generateDeviceFingerprint()
        
        // Recompute expected license code using our algorithm
        val expectedCode = computeLicenseCode(deviceFingerprint, expiryDate)
        
        // Verify codes match
        if (normalizedCode != expectedCode) {
            return LicenseResult.Error("Lisans kodu geçersiz.")
        }
        
        // Convert expiry date to timestamp
        val expiryTimeMillis = parseExpiryDateToMillis(expiryDate)
        
        // Check if license is already expired
        val nowWall = System.currentTimeMillis()
        if (nowWall > expiryTimeMillis) {
            return LicenseResult.Error("Bu lisansın süresi dolmuştur.")
        }
        
        // All checks passed - activate license
        activateLicense(normalizedCode, expiryTimeMillis)
        
        return LicenseResult.Success
    }
    
    /**
     * Activates the license by storing it in preferences
     */
    private fun activateLicense(code: String, expiryTimeMillis: Long) {
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        
        prefsManager.licensePrefs.edit().apply {
            putString(Constants.KEY_LICENSE_CODE, code)
            putBoolean(Constants.KEY_LICENSE_ACTIVE, true)
            putLong(Constants.KEY_LICENSE_EXPIRY_TIME, expiryTimeMillis)
            putLong(Constants.KEY_LICENSE_ACTIVATION_TIME, nowWall)
            putLong(Constants.KEY_LAST_KNOWN_WALL_TIME, nowWall)
            putLong(Constants.KEY_LAST_KNOWN_ELAPSED_TIME, nowElapsed)
            putBoolean(Constants.KEY_TIME_TAMPER_LOCK, false) // Clear time tamper lock on new valid license
            apply()
        }
    }
    
    /**
     * Custom proprietary license algorithm
     * Combines SECRET_SEED + device fingerprint + expiry date
     */
    private fun computeLicenseCode(deviceFingerprint: String, expiryDate: String): String {
        // Get secret seed
        val seed = Constants.getSecretSeed()
        
        // Combine components in a specific order
        val combined = "$seed|$deviceFingerprint|$expiryDate"
        
        // Apply multiple hash iterations for security
        var hash = computeHash(combined)
        hash = computeHash(hash + seed) // Second iteration with seed
        
        // Extract 16 characters from hash
        val code16 = hash.take(16).uppercase()
        
        // Format as XXXX-XXXX-XXXX-XXXX
        // Also embed date checksum in last segment for validation
        val dateChecksum = computeDateChecksum(expiryDate)
        val modifiedCode = code16.substring(0, 12) + dateChecksum
        
        return formatAsLicenseCode(modifiedCode)
    }
    
    /**
     * Computes a 4-character checksum from date for validation
     */
    private fun computeDateChecksum(dateStr: String): String {
        // Parse YYYY-MM-DD
        val parts = dateStr.split("-")
        if (parts.size != 3) return "0000"
        
        val year = parts[0].toIntOrNull() ?: 2024
        val month = parts[1].toIntOrNull() ?: 1
        val day = parts[2].toIntOrNull() ?: 1
        
        // Create a checksum: (YEAR * 372 + MONTH * 31 + DAY) in hex
        val checksum = (year * 372 + month * 31 + day) and 0xFFFF
        return "%04X".format(checksum)
    }
    
    /**
     * Computes SHA-256 hash
     */
    private fun computeHash(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val hashBytes = digest.digest(input.toByteArray())
        return hashBytes.joinToString("") { "%02x".format(it) }
    }
    
    /**
     * Formats a 16-character string as XXXX-XXXX-XXXX-XXXX
     */
    private fun formatAsLicenseCode(code16: String): String {
        require(code16.length == 16) { "Code must be exactly 16 characters" }
        return "${code16.substring(0, 4)}-${code16.substring(4, 8)}-${code16.substring(8, 12)}-${code16.substring(12, 16)}"
    }
    
    /**
     * Normalizes license code input
     */
    private fun normalizeCode(input: String): String {
        return input.trim()
            .replace(" ", "")
            .replace("–", "-") // Replace en-dash with hyphen
            .replace("—", "-") // Replace em-dash with hyphen
            .uppercase()
    }
    
    /**
     * Checks if code has valid format (XXXX-XXXX-XXXX-XXXX)
     */
    private fun isValidFormat(code: String): Boolean {
        val regex = Regex("^[A-Z0-9]{4}-[A-Z0-9]{4}-[A-Z0-9]{4}-[A-Z0-9]{4}$")
        return regex.matches(code)
    }
    
    /**
     * Extracts expiry date from license code
     * The expiry date is embedded in the last 8 characters (after removing dashes)
     * Format: YYYYMMDD encoded in the hash
     * 
     * For this implementation, we'll decode it from the last segment
     */
    private fun extractExpiryDate(code: String): String? {
        return try {
            // Extract date checksum from last 4 characters
            val parts = code.split("-")
            if (parts.size != 4) return null
            
            val checksumHex = parts[3]
            val checksum = checksumHex.toIntOrNull(16) ?: return null
            
            // Reverse the checksum formula: checksum = (YEAR * 372 + MONTH * 31 + DAY)
            // We'll try to decode it
            var year = 2024
            var month = 1
            var day = 1
            
            // Brute force decode (small search space)
            for (y in 2024..2034) {
                for (m in 1..12) {
                    for (d in 1..31) {
                        val testChecksum = (y * 372 + m * 31 + d) and 0xFFFF
                        if (testChecksum == checksum) {
                            year = y
                            month = m
                            day = d
                            break
                        }
                    }
                }
            }
            
            String.format("%04d-%02d-%02d", year, month, day)
        } catch (e: Exception) {
            null
        }
    }
    
    /**
     * Parses expiry date string (YYYY-MM-DD) to epoch millis (end of day)
     */
    private fun parseExpiryDateToMillis(dateStr: String): Long {
        return try {
            val format = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            format.timeZone = TimeZone.getTimeZone("UTC")
            val date = format.parse(dateStr) ?: return 0L
            
            // Set to end of day (23:59:59)
            val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
            calendar.time = date
            calendar.set(Calendar.HOUR_OF_DAY, 23)
            calendar.set(Calendar.MINUTE, 59)
            calendar.set(Calendar.SECOND, 59)
            calendar.set(Calendar.MILLISECOND, 999)
            
            calendar.timeInMillis
        } catch (e: Exception) {
            0L
        }
    }
    
    /**
     * Checks license status on app startup
     * Handles time tamper detection and expiry
     */
    fun checkLicenseOnStartup(): LockState {
        // Check for permanent locks first
        if (prefsManager.isCloneTamperLocked()) {
            return LockState.CloneTamper
        }
        
        if (prefsManager.isCodeTamperLocked()) {
            return LockState.CodeTamper
        }
        
        // Check if license is active
        if (!prefsManager.isLicenseActive()) {
            return LockState.NoLicense
        }
        
        // Perform time tamper detection
        val timeTamperDetected = detectTimeTamper()
        if (timeTamperDetected) {
            // Set permanent time tamper lock
            prefsManager.licensePrefs.edit()
                .putBoolean(Constants.KEY_TIME_TAMPER_LOCK, true)
                .apply()
            return LockState.TimeTamper
        }
        
        // Update time tracking
        updateTimeTracking()
        
        // Check expiry
        val nowWall = System.currentTimeMillis()
        val expiryTime = prefsManager.getLicenseExpiryTime()
        
        if (nowWall > expiryTime) {
            // License expired
            prefsManager.licensePrefs.edit()
                .putBoolean(Constants.KEY_LICENSE_ACTIVE, false)
                .apply()
            return LockState.Expired
        }
        
        // All checks passed
        return LockState.Valid
    }
    
    /**
     * Detects time manipulation
     */
    private fun detectTimeTamper(): Boolean {
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        
        val lastWall = prefsManager.licensePrefs.getLong(Constants.KEY_LAST_KNOWN_WALL_TIME, 0L)
        val lastElapsed = prefsManager.licensePrefs.getLong(Constants.KEY_LAST_KNOWN_ELAPSED_TIME, 0L)
        
        // Check 1: Clock moved backwards
        if (nowWall + Constants.BACKWARD_THRESHOLD_MS < lastWall) {
            return true
        }
        
        // Check 2: Clock jumped too far forward
        if (nowWall > lastWall + Constants.MAX_FORWARD_JUMP_MS) {
            return true
        }
        
        // Check 3: elapsedRealtime went backwards (impossible)
        if (lastElapsed > 0 && nowElapsed + Constants.BACKWARD_THRESHOLD_MS < lastElapsed) {
            return true
        }
        
        return false
    }
    
    /**
     * Updates time tracking values
     */
    private fun updateTimeTracking() {
        val nowWall = System.currentTimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        
        prefsManager.licensePrefs.edit().apply {
            putLong(Constants.KEY_LAST_KNOWN_WALL_TIME, nowWall)
            putLong(Constants.KEY_LAST_KNOWN_ELAPSED_TIME, nowElapsed)
            apply()
        }
    }
    
    /**
     * License lock states
     */
    enum class LockState {
        Valid,
        NoLicense,
        Expired,
        TimeTamper,
        CloneTamper,
        CodeTamper
    }
}
