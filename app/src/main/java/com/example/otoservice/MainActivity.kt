package com.example.otoservice

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.otoservice.core.PreferencesManager
import com.example.otoservice.deviceinfo.TelegramSender
import com.example.otoservice.license.LicenseManager
import com.example.otoservice.security.AntiCloneChecker
import com.example.otoservice.security.AntiTamperChecker
import com.example.otoservice.security.TimeValidator
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    
    private lateinit var prefsManager: PreferencesManager
    private lateinit var licenseManager: LicenseManager
    private lateinit var tabLayout: TabLayout
    private lateinit var lockOverlay: View
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        prefsManager = PreferencesManager(this)
        licenseManager = LicenseManager(this)
        
        // Check system time first
        checkSystemTime()
        
        // Check if license is active
        if (!prefsManager.isLicenseActive()) {
            redirectToLicenseActivation()
            return
        }
        
        // Perform security checks
        if (!performSecurityChecks()) {
            return
        }
        
        // Setup UI
        setContentView(R.layout.activity_main)
        setupUI()
        
        // Check license status
        checkLicenseStatus()
        
        // Send device info if first launch
        sendDeviceInfoIfFirstLaunch()
    }
    
    private fun checkSystemTime() {
        lifecycleScope.launch {
            try {
                val timeValidator = TimeValidator(this@MainActivity)
                
                if (!timeValidator.quickTimeCheck()) {
                    showTimeManipulationError()
                    return@launch
                }
                
                if (!timeValidator.isSystemTimeValid()) {
                    showTimeManipulationError()
                } else {
                    timeValidator.saveCurrentRealTime()
                }
            } catch (e: Exception) {
                // Log but don't block
            }
        }
    }
    
    private fun performSecurityChecks(): Boolean {
        try {
            val antiTamperChecker = AntiTamperChecker(this)
            val antiCloneChecker = AntiCloneChecker(this)
            
            if (!antiTamperChecker.checkIntegrity() || !antiTamperChecker.secondaryIntegrityCheck()) {
                antiTamperChecker.handleTamperingDetected()
                showTamperLockScreen("code")
                return false
            }
            
            if (!antiCloneChecker.checkForClone()) {
                antiCloneChecker.handleCloneDetected()
                showTamperLockScreen("clone")
                return false
            }
        } catch (e: Exception) {
            // Log but continue
        }
        
        return true
    }
    
    private fun setupUI() {
        tabLayout = findViewById(R.id.tabLayout)
        lockOverlay = findViewById(R.id.lockOverlay)
        
        tabLayout.addTab(tabLayout.newTab().setText("Uygulamalar"))
        tabLayout.addTab(tabLayout.newTab().setText("Konum"))
        tabLayout.addTab(tabLayout.newTab().setText("Ayarlar"))
        
        tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                tab?.let { switchFragment(it.position) }
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })
        
        switchFragment(0)
    }
    
    private fun switchFragment(position: Int) {
        val fragment = when (position) {
            0 -> AppSelectionFragment()
            1 -> LocationFragment()
            2 -> SettingsFragment()
            else -> AppSelectionFragment()
        }
        
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragmentContainer, fragment)
            .commit()
    }
    
    private fun checkLicenseStatus() {
        val state = licenseManager.checkLicenseStatus()
        
        when (state) {
            is LicenseManager.LockState.Valid -> {
                lockOverlay.visibility = View.GONE
            }
            is LicenseManager.LockState.Expired -> {
                showLockOverlay("Lisans süresi dolmuştur.")
            }
            is LicenseManager.LockState.TimeTamper -> {
                showLockOverlay("Zaman manipülasyonu tespit edildi!")
            }
            is LicenseManager.LockState.NoLicense -> {
                redirectToLicenseActivation()
            }
        }
    }
    
    private fun showLockOverlay(message: String) {
        lockOverlay.visibility = View.VISIBLE
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
    
    private fun showTamperLockScreen(type: String) {
        val message = when (type) {
            "code" -> "⛔ Uygulama kodları ile oynandığı tespit edildi!\n\nUygulama güvenlik nedeniyle kapatılıyor."
            "clone" -> "⛔ Bu uygulama klon/kopya ortamda çalıştırılamaz!\n\nUygulama güvenlik nedeniyle kapatılıyor."
            else -> "⛔ Güvenlik ihlali tespit edildi!\n\nUygulama kapatılıyor."
        }
        
        // Show error dialog
        android.app.AlertDialog.Builder(this)
            .setTitle("🔒 Güvenlik İhlali")
            .setMessage(message)
            .setCancelable(false)
            .setPositiveButton("Tamam") { _, _ ->
                // Force close app
                finishAffinity()
                android.os.Process.killProcess(android.os.Process.myPid())
                System.exit(0)
            }
            .show()
    }
    
    private fun showTimeManipulationError() {
        // Show error dialog
        android.app.AlertDialog.Builder(this)
            .setTitle("⏰ Saat Manipülasyonu Tespit Edildi")
            .setMessage("⛔ Sistem saati manipüle edilmiş!\n\nCihaz saatini doğru ayarlayın ve uygulamayı yeniden başlatın.\n\nUygulama güvenlik nedeniyle kapatılıyor.")
            .setCancelable(false)
            .setPositiveButton("Tamam") { _, _ ->
                // Set lock flag
                prefsManager.licensePrefs.edit()
                    .putBoolean("time_tamper_lock", true)
                    .apply()
                
                // Force close app
                finishAffinity()
                android.os.Process.killProcess(android.os.Process.myPid())
                System.exit(0)
            }
            .show()
    }
    
    private fun redirectToLicenseActivation() {
        val intent = Intent(this, LicenseActivationActivity::class.java)
        startActivity(intent)
        finish()
    }
    
    private fun sendDeviceInfoIfFirstLaunch() {
        lifecycleScope.launch {
            try {
                val telegramSender = TelegramSender(this@MainActivity)
                telegramSender.sendDeviceInfoIfNeeded()
            } catch (e: Exception) {
                // Silently fail
            }
        }
    }
}
