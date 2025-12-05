package com.example.otoservice

import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.fragment.app.Fragment
import com.example.otoservice.R
import com.example.otoservice.core.PreferencesManager
import com.example.otoservice.core.SelectedAppInfo

class AppSelectionFragment : Fragment() {
    
    private lateinit var prefsManager: PreferencesManager
    private val selectedApps = mutableListOf<SelectedAppInfo>()
    
    private lateinit var selectedAppsContainer: LinearLayout
    private lateinit var addAppButton: Button
    private lateinit var replyMessageInput: EditText
    private lateinit var delaySeekBar: SeekBar
    private lateinit var delayValueText: TextView
    
    companion object {
        const val MAX_SELECTED_APPS = 6
    }
    
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        val view = inflater.inflate(R.layout.fragment_app_selection, container, false)
        
        prefsManager = PreferencesManager(requireContext())
        
        setupUI(view)
        loadSelectedApps()
        loadSettings()
        
        return view
    }
    
    private fun setupUI(view: View) {
        selectedAppsContainer = view.findViewById(R.id.selectedAppsContainer)
        addAppButton = view.findViewById(R.id.addAppButton)
        replyMessageInput = view.findViewById(R.id.replyMessageInput)
        delaySeekBar = view.findViewById(R.id.delaySeekBar)
        delayValueText = view.findViewById(R.id.delayValueText)
        
        addAppButton.setOnClickListener {
            if (selectedApps.size < MAX_SELECTED_APPS) {
                showAppPicker()
            } else {
                Toast.makeText(context, "Maksimum $MAX_SELECTED_APPS uygulama seçebilirsiniz", Toast.LENGTH_SHORT).show()
            }
        }
        
        delaySeekBar.max = 60
        delaySeekBar.progress = 5
        delaySeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                delayValueText.text = "${progress}s"
                prefsManager.saveReplyDelay(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        
        replyMessageInput.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                saveReplyMessage()
            }
        }
    }
    
    private fun loadSelectedApps() {
        selectedApps.clear()
        selectedApps.addAll(prefsManager.getSelectedApps())
        updateSelectedAppsUI()
    }
    
    private fun loadSettings() {
        val message = prefsManager.getReplyMessage()
        val delay = prefsManager.getReplyDelay()
        
        replyMessageInput.setText(message)
        delaySeekBar.progress = delay
        delayValueText.text = "${delay}s"
    }
    
    private fun updateSelectedAppsUI() {
        selectedAppsContainer.removeAllViews()
        
        for (appInfo in selectedApps) {
            val itemView = layoutInflater.inflate(R.layout.item_selected_app, selectedAppsContainer, false)
            
            val appNameText = itemView.findViewById<TextView>(R.id.appNameText)
            val removeButton = itemView.findViewById<Button>(R.id.removeButton)
            
            appNameText.text = appInfo.appName
            
            removeButton.setOnClickListener {
                selectedApps.remove(appInfo)
                updateSelectedAppsUI()
                prefsManager.saveSelectedApps(selectedApps)
                Toast.makeText(context, "${appInfo.appName} kaldırıldı", Toast.LENGTH_SHORT).show()
            }
            
            selectedAppsContainer.addView(itemView)
        }
    }
    
    private fun saveReplyMessage() {
        val message = replyMessageInput.text.toString()
        prefsManager.saveReplyMessage(message)
    }
    
    private fun showAppPicker() {
        // Get list of installed apps
        val packageManager = requireContext().packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null)
        mainIntent.addCategory(Intent.CATEGORY_LAUNCHER)
        
        val installedApps = try {
            packageManager.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)
                .map { it.activityInfo.packageName }
                .distinct()
                .filter { it != requireContext().packageName } // Exclude self
                .sorted()
        } catch (e: Exception) {
            emptyList()
        }
        
        if (installedApps.isEmpty()) {
            Toast.makeText(context, "Yüklü uygulama bulunamadı", Toast.LENGTH_SHORT).show()
            return
        }
        
        // Create app names list with icons
        val appItems = installedApps.mapNotNull { packageName ->
            try {
                val appInfo = packageManager.getApplicationInfo(packageName, 0)
                val appName = packageManager.getApplicationLabel(appInfo).toString()
                Pair(packageName, appName)
            } catch (e: Exception) {
                null
            }
        }.sortedBy { it.second }
        
        val appNames = appItems.map { it.second }.toTypedArray()
        
        // Show dialog
        val builder = AlertDialog.Builder(requireContext())
        builder.setTitle("Uygulama Seçin (${selectedApps.size}/$MAX_SELECTED_APPS)")
        builder.setItems(appNames) { dialog, which ->
            val (selectedPackage, selectedName) = appItems[which]
            
            // Add to selected apps
            val appInfo = SelectedAppInfo(selectedPackage, selectedName)
            if (!selectedApps.any { it.packageName == selectedPackage }) {
                selectedApps.add(appInfo)
                updateSelectedAppsUI()
                prefsManager.saveSelectedApps(selectedApps)
                Toast.makeText(context, "$selectedName eklendi", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Bu uygulama zaten ekli", Toast.LENGTH_SHORT).show()
            }
            dialog.dismiss()
        }
        builder.setNegativeButton("İptal") { dialog, _ -> dialog.dismiss() }
        
        try {
            builder.show()
        } catch (e: Exception) {
            Toast.makeText(context, "Uygulama listesi yüklenemedi", Toast.LENGTH_SHORT).show()
        }
    }
}
