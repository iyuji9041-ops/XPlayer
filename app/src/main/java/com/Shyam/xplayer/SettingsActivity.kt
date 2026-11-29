package com.Shyam.xplayer

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.RelativeLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.Shyam.xplayer.util.AppThemeMode
import com.Shyam.xplayer.util.PlaybackProgressStore
import com.Shyam.xplayer.util.ThemeManager
import com.Shyam.xplayer.vault.VaultActivity
import com.Shyam.xplayer.vault.VaultSecurityManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : AppCompatActivity() {

    private lateinit var settingsRoot: ViewGroup

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_settings)

        settingsRoot = findViewById(R.id.settingsRoot)
        val settingsHeader = findViewById<View>(R.id.settingsHeader)

        ViewCompat.setOnApplyWindowInsetsListener(settingsRoot) { _, insets ->
            val statusBar = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            val navBar = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            val density = resources.displayMetrics.density
            settingsHeader.setPadding(
                (16 * density).toInt(),
                statusBar.top + (8 * density).toInt(),
                (16 * density).toInt(),
                (12 * density).toInt()
            )
            settingsRoot.setPadding(0, 0, 0, navBar.bottom)
            insets
        }

        findViewById<ImageButton>(R.id.btnBackSettings).setOnClickListener { finish() }

        val sharedPref = getSharedPreferences("XPlayerSettings", Context.MODE_PRIVATE)
        val editor = sharedPref.edit()

        // 1. Default Playback Speed
        val speedOptions = arrayOf("0.5x", "0.75x", "1.0x", "1.25x", "1.5x", "2.0x")
        var currentSpeedIndex = sharedPref.getInt("default_speed_index", 2).coerceIn(0, speedOptions.lastIndex)
        val tvSpeedSubtitle = findViewById<TextView>(R.id.tvSpeedSubtitle)
        tvSpeedSubtitle.text = "Currently set to ${speedOptions[currentSpeedIndex]}"

        findViewById<RelativeLayout>(R.id.panelSpeed).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Default Playback Speed")
                .setSingleChoiceItems(speedOptions, currentSpeedIndex) { dialog, which ->
                    currentSpeedIndex = which
                    editor.putInt("default_speed_index", which).apply()
                    tvSpeedSubtitle.text = "Currently set to ${speedOptions[which]}"
                    dialog.dismiss()
                }.show()
        }

        // 2. Auto-Resume Control
        val resumeOptions = arrayOf("Always resume from last position", "Ask before resuming", "Start from beginning")
        var currentResumeIndex = sharedPref.getInt("auto_resume_mode", 0).coerceIn(0, resumeOptions.lastIndex)
        val tvResumeSubtitle = findViewById<TextView>(R.id.tvResumeSubtitle)
        tvResumeSubtitle.text = resumeOptions[currentResumeIndex]

        findViewById<RelativeLayout>(R.id.panelResume).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Auto-Resume Control")
                .setSingleChoiceItems(resumeOptions, currentResumeIndex) { dialog, which ->
                    currentResumeIndex = which
                    editor.putInt("auto_resume_mode", which).apply()
                    tvResumeSubtitle.text = resumeOptions[which]
                    dialog.dismiss()
                }.show()
        }

        // 3. Hardware Decoder
        val hwOptions = arrayOf("Hardware Acceleration (HW)", "Software Decoding (SW)")
        var currentHwIndex = sharedPref.getInt("hw_decoder_mode", 0).coerceIn(0, hwOptions.lastIndex)
        val tvHwSubtitle = findViewById<TextView>(R.id.tvHwSubtitle)
        tvHwSubtitle.text = hwOptions[currentHwIndex]

        findViewById<RelativeLayout>(R.id.panelHwDecoder).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Hardware Decoder")
                .setSingleChoiceItems(hwOptions, currentHwIndex) { dialog, which ->
                    currentHwIndex = which
                    editor.putInt("hw_decoder_mode", which).apply()
                    tvHwSubtitle.text = hwOptions[which]
                    dialog.dismiss()
                }.show()
        }

        // 4. UI Timeout
        val timeoutOptions = arrayOf("Auto-hide after 3 seconds", "Auto-hide after 5 seconds", "Never hide (Always visible)")
        var currentTimeoutIndex = sharedPref.getInt("ui_timeout_mode", 1).coerceIn(0, timeoutOptions.lastIndex)
        val tvTimeoutSubtitle = findViewById<TextView>(R.id.tvTimeoutSubtitle)
        tvTimeoutSubtitle.text = timeoutOptions[currentTimeoutIndex]

        findViewById<RelativeLayout>(R.id.panelTimeout).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("UI Timeout Duration")
                .setSingleChoiceItems(timeoutOptions, currentTimeoutIndex) { dialog, which ->
                    currentTimeoutIndex = which
                    editor.putInt("ui_timeout_mode", which).apply()
                    tvTimeoutSubtitle.text = timeoutOptions[which]
                    dialog.dismiss()
                }.show()
        }

        // 5. Double Tap Time
        val tapOptions = arrayOf("5 seconds", "10 seconds", "15 seconds")
        var currentTapIndex = sharedPref.getInt("double_tap_time", 1).coerceIn(0, tapOptions.lastIndex)
        val tvDoubleTapSubtitle = findViewById<TextView>(R.id.tvDoubleTapSubtitle)
        tvDoubleTapSubtitle.text = tapOptions[currentTapIndex]

        findViewById<RelativeLayout>(R.id.panelDoubleTap).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Double Tap Seek Timing")
                .setSingleChoiceItems(tapOptions, currentTapIndex) { dialog, which ->
                    currentTapIndex = which
                    editor.putInt("double_tap_time", which).apply()
                    tvDoubleTapSubtitle.text = tapOptions[which]
                    dialog.dismiss()
                }.show()
        }

        // 6. Themes (Applied immediately across all screens)
        val themeOptions = arrayOf("Deep AMOLED Dark", "Material Dark", "Light Mode")
        var currentThemeIndex = sharedPref.getInt("app_theme_mode", 0).coerceIn(0, themeOptions.lastIndex)
        val tvThemeSubtitle = findViewById<TextView>(R.id.tvThemeSubtitle)
        tvThemeSubtitle.text = themeOptions[currentThemeIndex]

        findViewById<RelativeLayout>(R.id.panelTheme).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("App Theme Mode")
                .setSingleChoiceItems(themeOptions, currentThemeIndex) { dialog, which ->
                    currentThemeIndex = which
                    ThemeManager.setThemeMode(this, AppThemeMode.fromId(which))
                    tvThemeSubtitle.text = themeOptions[which]
                    applyThemeToSettingsScreen()
                    Toast.makeText(this, "Theme applied: ${themeOptions[which]}", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                }.show()
        }

        // 7. Subtitle Size
        val subSizes = arrayOf("Small (75%)", "Medium (100%)", "Large (135%)", "Extra Large (175%)")
        val tvSubSubtitle = findViewById<TextView>(R.id.tvSubtitleText)
        val currentSubSize = sharedPref.getInt("subtitle_size", 1).coerceIn(0, subSizes.lastIndex)
        tvSubSubtitle?.text = "Font scale: ${subSizes[currentSubSize]}"

        findViewById<RelativeLayout>(R.id.panelSubtitle).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Subtitle Text Size")
                .setSingleChoiceItems(subSizes, sharedPref.getInt("subtitle_size", 1).coerceIn(0, subSizes.lastIndex)) { dialog, which ->
                    editor.putInt("subtitle_size", which).apply()
                    tvSubSubtitle?.text = "Font scale: ${subSizes[which]}"
                    Toast.makeText(this, "Subtitle size updated", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                }.show()
        }

        // 8. Audio Sync Delay
        val syncOptions = arrayOf("-1000 ms", "-500 ms", "-250 ms", "0 ms (Normal)", "+250 ms", "+500 ms", "+1000 ms")
        val syncValues = longArrayOf(-1000L, -500L, -250L, 0L, 250L, 500L, 1000L)
        val tvSyncSubtitle = findViewById<TextView>(R.id.tvSyncSubtitle)
        tvSyncSubtitle?.text = "Current delay: ${sharedPref.getLong("audio_delay_ms", 0L)} ms"

        findViewById<RelativeLayout>(R.id.panelSync).setOnClickListener {
            val latestDelay = sharedPref.getLong("audio_delay_ms", 0L)
            val currentIndex = syncValues.indexOfFirst { it == latestDelay }.let { if (it >= 0) it else 3 }
            AlertDialog.Builder(this)
                .setTitle("Audio Delay / Sync")
                .setSingleChoiceItems(syncOptions, currentIndex) { dialog, which ->
                    val selectedDelay = syncValues[which]
                    editor.putLong("audio_delay_ms", selectedDelay).apply()
                    tvSyncSubtitle?.text = "Current delay: $selectedDelay ms"
                    Toast.makeText(this, "Audio sync set to $selectedDelay ms", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                }.show()
        }

        // 9. Swipe Gestures Toggle
        val swipeEnabled = sharedPref.getBoolean("swipe_gestures", true)
        val tvSwipeSubtitle = findViewById<TextView>(R.id.tvSwipeSubtitle)
        tvSwipeSubtitle?.text = if (swipeEnabled) "Swipe for brightness, volume & seek enabled" else "Swipe gestures disabled"

        findViewById<RelativeLayout>(R.id.panelSwipe).setOnClickListener {
            val newState = !sharedPref.getBoolean("swipe_gestures", true)
            editor.putBoolean("swipe_gestures", newState).apply()
            tvSwipeSubtitle?.text = if (newState) "Swipe for brightness, volume & seek enabled" else "Swipe gestures disabled"
            Toast.makeText(this, if (newState) "Swipe gestures enabled" else "Swipe gestures disabled", Toast.LENGTH_SHORT).show()
        }

        // 10. Private Vault
        updateVaultSubtitle()
        findViewById<RelativeLayout>(R.id.panelVault).setOnClickListener {
            startActivity(Intent(this, VaultActivity::class.java))
        }

        // 11. Directory Exclusion Scan (Full Folder Picker)
        updateExcludeSubtitle()
        findViewById<RelativeLayout>(R.id.panelExclude).setOnClickListener {
            showExcludeFoldersPicker()
        }

        // 12. Wipe Playback Cache
        findViewById<RelativeLayout>(R.id.panelWipe).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Wipe Playback Cache?")
                .setMessage("This will delete all watched video history and unfinished resume highlights. This cannot be undone.")
                .setPositiveButton("Wipe") { _, _ ->
                    PlaybackProgressStore.clearAll(this)
                    Toast.makeText(this, "All playback history and resume cache cleared", Toast.LENGTH_LONG).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        // 13. Privacy Policy
        findViewById<RelativeLayout>(R.id.panelPrivacyPolicy).setOnClickListener {
            showPrivacyPolicyDialog()
        }

        // 14. Switches
        val switchBgAudio = findViewById<SwitchCompat>(R.id.switchBgAudio)
        val switchFastSeek = findViewById<SwitchCompat>(R.id.switchFastSeek)
        val switchBoost = findViewById<SwitchCompat>(R.id.switchBoost)
        val switchQuickPanel = findViewById<SwitchCompat>(R.id.switchQuickPanel)

        switchBgAudio.isChecked = sharedPref.getBoolean("bg_audio", false)
        switchFastSeek?.isChecked = sharedPref.getBoolean("fast_seek", true)
        switchBoost.isChecked = sharedPref.getBoolean("audio_boost", false)
        switchQuickPanel?.isChecked = sharedPref.getBoolean("quick_panel_enabled", true)

        switchBgAudio.setOnCheckedChangeListener { _, isChecked ->
            editor.putBoolean("bg_audio", isChecked).apply()
            Toast.makeText(
                this,
                if (isChecked) "Videos will open in Background Audio mode" else "Background Audio auto-start disabled",
                Toast.LENGTH_SHORT
            ).show()
        }

        switchFastSeek?.setOnCheckedChangeListener { _, isChecked ->
            editor.putBoolean("fast_seek", isChecked).apply()
            Toast.makeText(
                this,
                if (isChecked) "Fast keyframe seeking enabled" else "Exact seeking enabled",
                Toast.LENGTH_SHORT
            ).show()
        }

        switchBoost.setOnCheckedChangeListener { _, isChecked ->
            editor.putBoolean("audio_boost", isChecked).apply()
            Toast.makeText(
                this,
                if (isChecked) "Software audio boost (200%) enabled" else "Audio boost disabled",
                Toast.LENGTH_SHORT
            ).show()
        }

        switchQuickPanel?.setOnCheckedChangeListener { _, isChecked ->
            editor.putBoolean("quick_panel_enabled", isChecked).apply()
            Toast.makeText(
                this,
                if (isChecked) "Quick Control Panel enabled" else "Player gear opens full Settings",
                Toast.LENGTH_SHORT
            ).show()
        }

        applyThemeToSettingsScreen()
    }

    override fun onResume() {
        super.onResume()
        updateVaultSubtitle()
        updateExcludeSubtitle()
        applyThemeToSettingsScreen()
    }

    private fun updateVaultSubtitle() {
        val tvVaultSubtitle = findViewById<TextView>(R.id.tvVaultSubtitle)
        val isVaultReady = VaultSecurityManager.isVaultSetup(this)
        tvVaultSubtitle?.text = if (isVaultReady) "AES-256 PIN Protected" else "Tap to set up secure vault"
    }

    private fun updateExcludeSubtitle() {
        val prefs = getSharedPreferences("XPlayerSettings", Context.MODE_PRIVATE)
        val excludedSet = prefs.getStringSet("excluded_folders", emptySet()) ?: emptySet()
        findViewById<TextView>(R.id.tvExcludeSubtitle)?.text = if (excludedSet.isEmpty()) {
            "No folders excluded • Tap to hide folders"
        } else {
            "${excludedSet.size} folder(s) hidden • Tap to manage"
        }
    }

    private fun showExcludeFoldersPicker() {
        CoroutineScope(Dispatchers.IO).launch {
            val prefs = getSharedPreferences("XPlayerSettings", Context.MODE_PRIVATE)
            val excludedSet = HashSet(prefs.getStringSet("excluded_folders", emptySet()) ?: emptySet())
            val discoveredFolders = LinkedHashSet<String>()
            discoveredFolders.addAll(excludedSet)

            val projection = arrayOf(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
            contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                MediaStore.Video.Media.BUCKET_DISPLAY_NAME + " ASC"
            )?.use { c ->
                val col = c.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                if (col != -1) {
                    while (c.moveToNext()) {
                        c.getString(col)?.takeIf { it.isNotBlank() }?.let { discoveredFolders.add(it) }
                    }
                }
            }

            withContext(Dispatchers.Main) {
                if (discoveredFolders.isEmpty()) {
                    Toast.makeText(this@SettingsActivity, "No video folders found on device", Toast.LENGTH_SHORT).show()
                    return@withContext
                }
                val folderArray = discoveredFolders.sorted().toTypedArray()
                val checked = BooleanArray(folderArray.size) { excludedSet.contains(folderArray[it]) }

                AlertDialog.Builder(this@SettingsActivity)
                    .setTitle("Exclude Folders from Gallery")
                    .setMultiChoiceItems(folderArray, checked) { _, which, isChecked ->
                        checked[which] = isChecked
                    }
                    .setPositiveButton("Save") { _, _ ->
                        val updated = HashSet<String>()
                        for (i in folderArray.indices) {
                            if (checked[i]) updated.add(folderArray[i])
                        }
                        prefs.edit().putStringSet("excluded_folders", updated).apply()
                        updateExcludeSubtitle()
                        Toast.makeText(
                            this@SettingsActivity,
                            "${updated.size} folder(s) excluded",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
    }

    private fun showPrivacyPolicyDialog() {
        val downloaderSection = if (BuildConfig.HAS_DOWNLOADER) {
            """
            3. Online Stream & Downloader
            When you paste a URL in the Stream & Downloader screen, extraction and media downloading run directly on your device using yt-dlp and FFmpeg. X Player does not send your links, history, or personal data to any developer server.
            """.trimIndent()
        } else {
            """
            3. Offline Media Playback
            X Player (Player-Only Edition) operates completely offline for local video and audio playback without any downloader add-on.
            """.trimIndent()
        }

        val policyText = """
            X Player Privacy Policy (v${BuildConfig.VERSION_NAME})

            1. Local Media Access
            X Player scans local video and audio files stored on your device solely to display folders, play media, and save your local resume positions. All playback history is stored locally on your device.

            2. Private Vault Security
            Videos moved to the Private Vault are encrypted locally using AES-256-GCM backed by Android KeyStore. Your PIN, recovery answer hash, and encrypted files never leave your device.

            $downloaderSection

            4. Notifications & Background Playback
            Notification permission is used only to show media controls when playing music or background audio/podcasts.

            5. Zero Tracking & Data Control
            X Player has no ads, no analytics SDKs, and no user tracking. You can wipe playback history anytime via Settings -> Wipe Playback Cache.
        """.trimIndent()

        AlertDialog.Builder(this)
            .setTitle("Privacy Policy")
            .setMessage(policyText)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun applyThemeToSettingsScreen() {
        val palette = ThemeManager.getPalette(this)
        ThemeManager.applySystemBars(this)
        settingsRoot.setBackgroundColor(palette.backgroundInt)

        fun styleViewTree(view: View) {
            when (view) {
                is ImageButton -> view.setColorFilter(palette.textPrimaryInt)
                is ImageView -> {
                    if (view.id != R.id.iconWipe) {
                        view.setColorFilter(palette.textSecondaryInt)
                    }
                }
                is TextView -> {
                    val currentText = view.text?.toString() ?: ""
                    when {
                        currentText == "Wipe Playback Cache" -> view.setTextColor(Color.parseColor("#FF4C4C"))
                        view.textSize >= 20f * resources.displayMetrics.scaledDensity -> view.setTextColor(palette.textPrimaryInt)
                        currentText in setOf(
                            "Playback Engine",
                            "Interface and Visual",
                            "Audio and Subtitle",
                            "Gestures and Shortcuts",
                            "Storage and Privacy Vault"
                        ) -> view.setTextColor(palette.accentInt)
                        view.textSize >= 15.5f * resources.displayMetrics.scaledDensity -> view.setTextColor(palette.textPrimaryInt)
                        else -> view.setTextColor(palette.textSecondaryInt)
                    }
                }
                is ViewGroup -> {
                    for (i in 0 until view.childCount) {
                        styleViewTree(view.getChildAt(i))
                    }
                }
            }
        }

        styleViewTree(settingsRoot)
    }
}
