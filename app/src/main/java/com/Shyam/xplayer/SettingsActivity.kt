package com.Shyam.xplayer

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.Shyam.xplayer.util.AppThemeMode
import com.Shyam.xplayer.util.NovaIcons
import com.Shyam.xplayer.util.PlaybackProgressStore
import com.Shyam.xplayer.util.ThemeManager
import com.Shyam.xplayer.util.XPlayerPalette
import com.Shyam.xplayer.vault.VaultActivity
import com.Shyam.xplayer.vault.VaultSecurityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : ComponentActivity() {

    private var resumeRefreshTrigger by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ThemeManager.applySystemBars(this)

        setContent {
            var palette by remember { mutableStateOf(ThemeManager.getPalette(this)) }
            MaterialTheme(colorScheme = palette.colorScheme) {
                SettingsScreen(
                    palette = palette,
                    resumeRefreshTrigger = resumeRefreshTrigger,
                    onBack = { finish() },
                    onThemeChanged = { newMode ->
                        ThemeManager.setThemeMode(this, newMode)
                        palette = ThemeManager.getPalette(this)
                        ThemeManager.applySystemBars(this)
                    },
                    onOpenVault = {
                        startActivity(Intent(this, VaultActivity::class.java))
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeRefreshTrigger++
        ThemeManager.applySystemBars(this)
    }
}

private data class SingleChoiceDialogSpec(
    val title: String,
    val options: List<String>,
    val selectedIndex: Int,
    val onSelect: (Int) -> Unit
)

@Composable
private fun SettingsScreen(
    palette: XPlayerPalette,
    resumeRefreshTrigger: Int,
    onBack: () -> Unit,
    onThemeChanged: (AppThemeMode) -> Unit,
    onOpenVault: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("XPlayerSettings", Context.MODE_PRIVATE) }

    val speedOptions = remember { listOf("0.5x", "0.75x", "1.0x", "1.25x", "1.5x", "2.0x") }
    val resumeOptions = remember {
        listOf("Always resume from last position", "Ask before resuming", "Start from beginning")
    }
    val resumePills = remember { listOf("Always", "Ask", "Off") }
    val hwOptions = remember { listOf("Hardware Acceleration (HW)", "Software Decoding (SW)") }
    val hwPills = remember { listOf("HW", "SW") }
    val timeoutOptions = remember {
        listOf("Auto-hide after 3 seconds", "Auto-hide after 5 seconds", "Never hide (Always visible)")
    }
    val timeoutPills = remember { listOf("3s", "5s", "Always") }
    val tapOptions = remember { listOf("5 seconds", "10 seconds", "15 seconds") }
    val tapPills = remember { listOf("5s", "10s", "15s") }
    val themeOptions = remember { listOf("Deep AMOLED Dark", "Material Dark", "Light Mode") }
    val themePills = remember { listOf("AMOLED", "DARK", "LIGHT") }
    val subSizes = remember { listOf("Small (75%)", "Medium (100%)", "Large (135%)", "Extra Large (175%)") }
    val subPills = remember { listOf("75%", "100%", "135%", "175%") }
    val syncOptions = remember {
        listOf("-1000 ms", "-500 ms", "-250 ms", "0 ms (Normal)", "+250 ms", "+500 ms", "+1000 ms")
    }
    val syncValues = remember { longArrayOf(-1000L, -500L, -250L, 0L, 250L, 500L, 1000L) }

    var speedIdx by remember { mutableIntStateOf(prefs.getInt("default_speed_index", 2).coerceIn(0, speedOptions.lastIndex)) }
    var resumeIdx by remember { mutableIntStateOf(prefs.getInt("auto_resume_mode", 0).coerceIn(0, resumeOptions.lastIndex)) }
    var hwIdx by remember { mutableIntStateOf(prefs.getInt("hw_decoder_mode", 0).coerceIn(0, hwOptions.lastIndex)) }
    var bgAudio by remember { mutableStateOf(prefs.getBoolean("bg_audio", false)) }
    var fastSeek by remember { mutableStateOf(prefs.getBoolean("fast_seek", true)) }

    var quickPanel by remember { mutableStateOf(prefs.getBoolean("quick_panel_enabled", true)) }
    var themeIdx by remember { mutableIntStateOf(prefs.getInt("app_theme_mode", 0).coerceIn(0, themeOptions.lastIndex)) }
    var timeoutIdx by remember { mutableIntStateOf(prefs.getInt("ui_timeout_mode", 1).coerceIn(0, timeoutOptions.lastIndex)) }

    var subSizeIdx by remember { mutableIntStateOf(prefs.getInt("subtitle_size", 1).coerceIn(0, subSizes.lastIndex)) }
    var delayMs by remember { mutableLongStateOf(prefs.getLong("audio_delay_ms", 0L)) }
    var audioBoost by remember { mutableStateOf(prefs.getBoolean("audio_boost", false)) }

    var swipeGestures by remember { mutableStateOf(prefs.getBoolean("swipe_gestures", true)) }
    var doubleTapIdx by remember { mutableIntStateOf(prefs.getInt("double_tap_time", 1).coerceIn(0, tapOptions.lastIndex)) }

    var vaultReady by remember(resumeRefreshTrigger) { mutableStateOf(VaultSecurityManager.isVaultSetup(context)) }
    var excludedFolders by remember(resumeRefreshTrigger) {
        mutableStateOf(prefs.getStringSet("excluded_folders", emptySet())?.toSet() ?: emptySet())
    }

    var activeSingleChoice by remember { mutableStateOf<SingleChoiceDialogSpec?>(null) }
    var showWipeConfirm by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var excludePickerFolders by remember { mutableStateOf<List<String>?>(null) }

    fun openExcludePicker() {
        scope.launch(Dispatchers.IO) {
            val discovered = LinkedHashSet<String>()
            discovered.addAll(excludedFolders)
            val projection = arrayOf(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                MediaStore.Video.Media.BUCKET_DISPLAY_NAME + " ASC"
            )?.use { c ->
                val col = c.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                if (col != -1) {
                    while (c.moveToNext()) {
                        c.getString(col)?.takeIf { it.isNotBlank() }?.let { discovered.add(it) }
                    }
                }
            }
            withContext(Dispatchers.Main) {
                if (discovered.isEmpty()) {
                    Toast.makeText(context, "No video folders found on device", Toast.LENGTH_SHORT).show()
                } else {
                    excludePickerFolders = discovered.sorted()
                }
            }
        }
    }

    Scaffold(
        containerColor = palette.background,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Top App Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = palette.surfaceContainerHigh,
                        border = BorderStroke(1.dp, palette.outlineVariant),
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable { onBack() }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = NovaIcons.ArrowBack,
                                contentDescription = "Back",
                                tint = palette.textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Text(
                        text = "Settings",
                        color = palette.textPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = palette.surfaceContainerHigh,
                    border = BorderStroke(1.dp, palette.outlineVariant),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { showResetConfirm = true }
                ) {
                    Text(
                        text = "Reset",
                        color = palette.accent,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }

            HorizontalDivider(color = palette.outlineVariant.copy(alpha = 0.6f), thickness = 1.dp)

            // Grouped Material 3 Tonal Section Cards
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // SECTION 1: PLAYBACK ENGINE
                item {
                    SettingsSectionCard(
                        palette = palette,
                        title = "PLAYBACK ENGINE",
                        trailingHint = "Core Decoder"
                    ) {
                        SettingsValuePillRow(
                            palette = palette,
                            iconRes = R.drawable.ic_play_arrow,
                            iconTint = palette.accent,
                            title = "Auto-Resume Control",
                            subtitle = resumeOptions[resumeIdx],
                            valuePill = resumePills[resumeIdx],
                            onClick = {
                                activeSingleChoice = SingleChoiceDialogSpec(
                                    title = "Auto-Resume Control",
                                    options = resumeOptions,
                                    selectedIndex = resumeIdx
                                ) { which ->
                                    resumeIdx = which
                                    prefs.edit().putInt("auto_resume_mode", which).apply()
                                }
                            }
                        )

                        SettingsValuePillRow(
                            palette = palette,
                            iconVector = NovaIcons.Speed,
                            iconTint = palette.accent,
                            title = "Default Playback Speed",
                            subtitle = "Currently set to ${speedOptions[speedIdx]}",
                            valuePill = speedOptions[speedIdx],
                            onClick = {
                                activeSingleChoice = SingleChoiceDialogSpec(
                                    title = "Default Playback Speed",
                                    options = speedOptions,
                                    selectedIndex = speedIdx
                                ) { which ->
                                    speedIdx = which
                                    prefs.edit().putInt("default_speed_index", which).apply()
                                }
                            }
                        )

                        SettingsValuePillRow(
                            palette = palette,
                            iconRes = R.drawable.ic_aspect_ratio,
                            iconTint = palette.sage,
                            title = "Hardware Decoder",
                            subtitle = hwOptions[hwIdx],
                            valuePill = hwPills[hwIdx],
                            pillBg = if (hwIdx == 0 && !palette.isLight) Color(0xFF1B2B22) else palette.activePill,
                            pillBorder = if (hwIdx == 0 && !palette.isLight) Color(0xFF2E4A3A) else palette.borderStrong,
                            pillTextColor = if (hwIdx == 0) palette.sage else palette.accent,
                            onClick = {
                                activeSingleChoice = SingleChoiceDialogSpec(
                                    title = "Hardware Decoder",
                                    options = hwOptions,
                                    selectedIndex = hwIdx
                                ) { which ->
                                    hwIdx = which
                                    prefs.edit().putInt("hw_decoder_mode", which).apply()
                                }
                            }
                        )

                        SettingsSwitchPillRow(
                            palette = palette,
                            iconRes = R.drawable.ic_earbud,
                            iconTint = if (bgAudio) palette.accent else palette.textSecondary,
                            title = "Background Audio",
                            subtitle = "Play sound when app is minimized",
                            checked = bgAudio,
                            useSageAccent = false,
                            onToggle = { next ->
                                bgAudio = next
                                prefs.edit().putBoolean("bg_audio", next).apply()
                                Toast.makeText(
                                    context,
                                    if (next) "Videos will open in Background Audio mode" else "Background Audio auto-start disabled",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        )

                        SettingsSwitchPillRow(
                            palette = palette,
                            iconVector = NovaIcons.FastForward,
                            iconTint = palette.sage,
                            title = "Fast Seek (Keyframe)",
                            subtitle = "Instant seeking on high quality videos",
                            checked = fastSeek,
                            useSageAccent = true,
                            onToggle = { next ->
                                fastSeek = next
                                prefs.edit().putBoolean("fast_seek", next).apply()
                                Toast.makeText(
                                    context,
                                    if (next) "Fast keyframe seeking enabled" else "Exact seeking enabled",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        )
                    }
                }

                // SECTION 2: INTERFACE AND VISUAL
                item {
                    SettingsSectionCard(
                        palette = palette,
                        title = "INTERFACE AND VISUAL"
                    ) {
                        SettingsSwitchPillRow(
                            palette = palette,
                            iconVector = NovaIcons.Tune,
                            iconTint = palette.sage,
                            title = "Quick Control Panel",
                            subtitle = "YouTube style menu for speed, CC, audio, timer",
                            checked = quickPanel,
                            useSageAccent = true,
                            onToggle = { next ->
                                quickPanel = next
                                prefs.edit().putBoolean("quick_panel_enabled", next).apply()
                                Toast.makeText(
                                    context,
                                    if (next) "Quick Control Panel enabled" else "Player gear opens full Settings",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        )

                        SettingsValuePillRow(
                            palette = palette,
                            iconVector = NovaIcons.Palette,
                            iconTint = palette.accent,
                            title = "App Theme Mode",
                            subtitle = themeOptions[themeIdx],
                            valuePill = themePills[themeIdx],
                            onClick = {
                                activeSingleChoice = SingleChoiceDialogSpec(
                                    title = "App Theme Mode",
                                    options = themeOptions,
                                    selectedIndex = themeIdx
                                ) { which ->
                                    themeIdx = which
                                    onThemeChanged(AppThemeMode.fromId(which))
                                    Toast.makeText(context, "Theme applied: ${themeOptions[which]}", Toast.LENGTH_SHORT).show()
                                }
                            }
                        )

                        SettingsValuePillRow(
                            palette = palette,
                            iconRes = R.drawable.ic_timer,
                            iconTint = palette.accent,
                            title = "UI Timeout Duration",
                            subtitle = timeoutOptions[timeoutIdx],
                            valuePill = timeoutPills[timeoutIdx],
                            onClick = {
                                activeSingleChoice = SingleChoiceDialogSpec(
                                    title = "UI Timeout Duration",
                                    options = timeoutOptions,
                                    selectedIndex = timeoutIdx
                                ) { which ->
                                    timeoutIdx = which
                                    prefs.edit().putInt("ui_timeout_mode", which).apply()
                                }
                            }
                        )
                    }
                }

                // SECTION 3: AUDIO AND SUBTITLE
                item {
                    SettingsSectionCard(
                        palette = palette,
                        title = "AUDIO AND SUBTITLE"
                    ) {
                        SettingsValuePillRow(
                            palette = palette,
                            iconRes = R.drawable.ic_subtitle,
                            iconTint = palette.accent,
                            title = "Subtitle Text Geometry",
                            subtitle = "Font scale: ${subSizes[subSizeIdx]}",
                            valuePill = subPills[subSizeIdx],
                            onClick = {
                                activeSingleChoice = SingleChoiceDialogSpec(
                                    title = "Subtitle Text Size",
                                    options = subSizes,
                                    selectedIndex = subSizeIdx
                                ) { which ->
                                    subSizeIdx = which
                                    prefs.edit().putInt("subtitle_size", which).apply()
                                }
                            }
                        )

                        SettingsValuePillRow(
                            palette = palette,
                            iconVector = NovaIcons.NetworkCheck,
                            iconTint = palette.accent,
                            title = "Audio Delay Synchronizer",
                            subtitle = "Current delay: $delayMs ms",
                            valuePill = "$delayMs ms",
                            onClick = {
                                val curIdx = syncValues.indexOfFirst { it == delayMs }.let { if (it >= 0) it else 3 }
                                activeSingleChoice = SingleChoiceDialogSpec(
                                    title = "Audio Delay / Sync",
                                    options = syncOptions,
                                    selectedIndex = curIdx
                                ) { which ->
                                    val chosen = syncValues[which]
                                    delayMs = chosen
                                    prefs.edit().putLong("audio_delay_ms", chosen).apply()
                                }
                            }
                        )

                        SettingsSwitchPillRow(
                            palette = palette,
                            iconRes = R.drawable.ic_eq,
                            iconTint = if (audioBoost) palette.accent else palette.textSecondary,
                            title = "Software Audio Boost",
                            subtitle = "Amplify sound up to 200%",
                            checked = audioBoost,
                            useSageAccent = false,
                            onToggle = { next ->
                                audioBoost = next
                                prefs.edit().putBoolean("audio_boost", next).apply()
                                Toast.makeText(
                                    context,
                                    if (next) "Software audio boost (200%) enabled" else "Audio boost disabled",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        )
                    }
                }

                // SECTION 4: GESTURES AND SHORTCUTS
                item {
                    SettingsSectionCard(
                        palette = palette,
                        title = "GESTURES AND SHORTCUTS"
                    ) {
                        SettingsSwitchPillRow(
                            palette = palette,
                            iconVector = NovaIcons.Tune,
                            iconTint = palette.accent,
                            title = "Swipe Interactive Gestures",
                            subtitle = if (swipeGestures) "Swipe for brightness, volume & seek enabled" else "Swipe gestures disabled",
                            checked = swipeGestures,
                            useSageAccent = false,
                            onToggle = { next ->
                                swipeGestures = next
                                prefs.edit().putBoolean("swipe_gestures", next).apply()
                            }
                        )

                        SettingsValuePillRow(
                            palette = palette,
                            iconVector = NovaIcons.FastForward,
                            iconTint = palette.accent,
                            title = "Double Tap Seek Timing",
                            subtitle = tapOptions[doubleTapIdx],
                            valuePill = tapPills[doubleTapIdx],
                            onClick = {
                                activeSingleChoice = SingleChoiceDialogSpec(
                                    title = "Double Tap Seek Timing",
                                    options = tapOptions,
                                    selectedIndex = doubleTapIdx
                                ) { which ->
                                    doubleTapIdx = which
                                    prefs.edit().putInt("double_tap_time", which).apply()
                                }
                            }
                        )
                    }
                }

                // SECTION 5: STORAGE AND PRIVACY VAULT
                item {
                    SettingsSectionCard(
                        palette = palette,
                        title = "STORAGE AND PRIVACY VAULT"
                    ) {
                        SettingsValuePillRow(
                            palette = palette,
                            iconVector = NovaIcons.Security,
                            iconTint = palette.accent,
                            title = "Secure Private Folder",
                            subtitle = if (vaultReady) "AES-256 PIN Protected" else "Tap to set up secure vault",
                            valuePill = if (vaultReady) "Open" else "Set PIN",
                            onClick = onOpenVault
                        )

                        SettingsValuePillRow(
                            palette = palette,
                            iconVector = NovaIcons.Folder,
                            iconTint = palette.textSecondary,
                            title = "Directory Exclusion Scan",
                            subtitle = if (excludedFolders.isEmpty()) {
                                "No folders excluded • Tap to hide folders"
                            } else {
                                "${excludedFolders.size} folder(s) hidden • Tap to manage"
                            },
                            valuePill = "${excludedFolders.size} Hidden",
                            pillTextColor = if (excludedFolders.isEmpty()) palette.textSecondary else palette.accent,
                            onClick = { openExcludePicker() }
                        )

                        // Coral Tinted Danger Pill: Wipe Playback Cache
                        val dangerCardBg = if (palette.isLight) Color(0xFFFEF2F2) else Color(0xFF241619)
                        val dangerBorder = if (palette.isLight) Color(0xFFFECACA) else Color(0xFF47292F)
                        val dangerIconBg = if (palette.isLight) Color(0xFFFEE2E2) else Color(0xFF361F24)
                        val dangerPillBg = if (palette.isLight) Color(0xFFFECACA) else Color(0xFF3B2025)
                        val dangerPillBorder = if (palette.isLight) Color(0xFFFCA5A5) else Color(0xFF593037)
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = dangerCardBg,
                            border = BorderStroke(1.dp, dangerBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(50))
                                .clickable { showWipeConfirm = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 10.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(dangerIconBg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = NovaIcons.CleaningServices,
                                        contentDescription = null,
                                        tint = palette.coral,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Wipe Playback Cache",
                                        color = palette.coral,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Delete history, cache and search logs",
                                        color = palette.coral.copy(alpha = 0.75f),
                                        fontSize = 10.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = dangerPillBg,
                                    border = BorderStroke(1.dp, dangerPillBorder)
                                ) {
                                    Text(
                                        text = "Wipe",
                                        color = palette.coral,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }

                        // Privacy Policy Pill Row
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = palette.pillSurface,
                            border = BorderStroke(1.dp, palette.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(50))
                                .clickable { showPrivacyDialog = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 10.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(palette.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = NovaIcons.Code,
                                        contentDescription = null,
                                        tint = palette.textSecondary,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Privacy Policy",
                                        color = palette.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "How X Player handles local media, vault & downloads",
                                        color = palette.textSecondary,
                                        fontSize = 10.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(palette.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_chevron_right),
                                        contentDescription = null,
                                        tint = palette.textSecondary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }

    // Prototype Single-Choice Pill Picker Dialog
    activeSingleChoice?.let { spec ->
        Dialog(onDismissRequest = { activeSingleChoice = null }) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.borderStrong),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = spec.title,
                        color = palette.textPrimary,
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Column(
                        modifier = Modifier
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        spec.options.forEachIndexed { idx, label ->
                            val selected = idx == spec.selectedIndex
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (selected) palette.activePill else palette.surfaceContainerHigh,
                                border = BorderStroke(
                                    if (selected) 1.5.dp else 1.dp,
                                    if (selected) palette.accent else palette.borderStrong.copy(alpha = 0.7f)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(50))
                                    .clickable {
                                        activeSingleChoice = null
                                        spec.onSelect(idx)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .background(if (selected) palette.accent else Color.Transparent)
                                            .border(
                                                if (selected) 3.dp else 1.5.dp,
                                                if (selected) palette.onAccent else palette.textSecondary,
                                                CircleShape
                                            )
                                    )
                                    Text(
                                        text = label,
                                        color = if (selected) palette.accent else palette.textPrimary,
                                        fontSize = 13.5.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Prototype Directory Exclusion Multi-Select Dialog
    excludePickerFolders?.let { foldersList ->
        val selectedState = remember(foldersList) {
            mutableStateMapOf<String, Boolean>().apply {
                foldersList.forEach { put(it, excludedFolders.contains(it)) }
            }
        }
        Dialog(onDismissRequest = { excludePickerFolders = null }) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.borderStrong),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Exclude Folders from Gallery",
                        color = palette.textPrimary,
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Column(
                        modifier = Modifier
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        foldersList.forEach { folderName ->
                            val isChecked = selectedState[folderName] == true
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (isChecked) palette.activePill else palette.surfaceContainerHigh,
                                border = BorderStroke(
                                    1.dp,
                                    if (isChecked) palette.accent else palette.outlineVariant
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(50))
                                    .clickable { selectedState[folderName] = !isChecked }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = folderName,
                                        color = palette.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Checkbox(
                                        checked = isChecked,
                                        onCheckedChange = { selectedState[folderName] = it }
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = palette.surfaceContainerHigh,
                            modifier = Modifier.clickable { excludePickerFolders = null }
                        ) {
                            Text(
                                "Cancel",
                                color = palette.textSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = palette.accent,
                            modifier = Modifier.clickable {
                                val updated = selectedState.filterValues { it }.keys.toSet()
                                prefs.edit().putStringSet("excluded_folders", updated).apply()
                                excludedFolders = updated
                                excludePickerFolders = null
                                Toast.makeText(context, "${updated.size} folder(s) excluded", Toast.LENGTH_SHORT).show()
                            }
                        ) {
                            Text(
                                "Save",
                                color = palette.onAccent,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showWipeConfirm) {
        AlertDialog(
            onDismissRequest = { showWipeConfirm = false },
            containerColor = palette.surface,
            shape = RoundedCornerShape(28.dp),
            title = { Text("Wipe Playback Cache?", color = palette.textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "This will delete all watched video history and unfinished resume highlights. This cannot be undone.",
                    color = palette.textSecondary
                )
            },
            confirmButton = {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = palette.coral,
                    modifier = Modifier.clickable {
                        PlaybackProgressStore.clearAll(context)
                        showWipeConfirm = false
                        Toast.makeText(context, "All playback history and resume cache cleared", Toast.LENGTH_LONG).show()
                    }
                ) {
                    Text(
                        "Wipe",
                        color = Color(0xFF1A0B0D),
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                    )
                }
            },
            dismissButton = {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = palette.surfaceContainerHigh,
                    modifier = Modifier.clickable { showWipeConfirm = false }
                ) {
                    Text(
                        "Cancel",
                        color = palette.textSecondary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                    )
                }
            }
        )
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            containerColor = palette.surface,
            shape = RoundedCornerShape(28.dp),
            title = { Text("Reset Settings?", color = palette.textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Restore playback engine, visual, subtitle, and gesture settings to their recommended defaults?",
                    color = palette.textSecondary
                )
            },
            confirmButton = {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = palette.accent,
                    modifier = Modifier.clickable {
                        prefs.edit()
                            .putInt("default_speed_index", 2)
                            .putInt("auto_resume_mode", 0)
                            .putInt("hw_decoder_mode", 0)
                            .putBoolean("bg_audio", false)
                            .putBoolean("fast_seek", true)
                            .putBoolean("quick_panel_enabled", true)
                            .putInt("ui_timeout_mode", 1)
                            .putInt("subtitle_size", 1)
                            .putLong("audio_delay_ms", 0L)
                            .putBoolean("audio_boost", false)
                            .putBoolean("swipe_gestures", true)
                            .putInt("double_tap_time", 1)
                            .apply()
                        speedIdx = 2
                        resumeIdx = 0
                        hwIdx = 0
                        bgAudio = false
                        fastSeek = true
                        quickPanel = true
                        timeoutIdx = 1
                        subSizeIdx = 1
                        delayMs = 0L
                        audioBoost = false
                        swipeGestures = true
                        doubleTapIdx = 1
                        showResetConfirm = false
                        Toast.makeText(context, "Settings reset to defaults", Toast.LENGTH_SHORT).show()
                    }
                ) {
                    Text(
                        "Reset",
                        color = palette.onAccent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                    )
                }
            },
            dismissButton = {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = palette.surfaceContainerHigh,
                    modifier = Modifier.clickable { showResetConfirm = false }
                ) {
                    Text(
                        "Cancel",
                        color = palette.textSecondary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                    )
                }
            }
        )
    }

    if (showPrivacyDialog) {
        val downloaderSection = if (BuildConfig.HAS_DOWNLOADER) {
            "3. Online Stream & Downloader\nWhen you paste a URL in the Stream & Downloader screen, extraction and media downloading run directly on your device using yt-dlp and FFmpeg. X Player does not send your links, history, or personal data to any developer server."
        } else {
            "3. Offline Media Playback\nX Player (Player-Only Edition) operates completely offline for local video and audio playback without any downloader add-on."
        }
        val policyText = """
            X Player Privacy Policy (v${BuildConfig.VERSION_NAME})

            1. Local Media Access
            X Player scans local video and audio files stored on your device solely to display folders, play media, and save your local resume positions. All playback history is stored locally on your device.

            2. Private Vault Security
            Videos moved to the Private Vault are encrypted locally using AES-256-GCM backed by Android KeyStore. Your PIN, recovery answer hash, and encrypted files never leave your device.

            $downloaderSection

            4. Notifications & Background Playback
            Notification permission is used only to show media playback and background download progress controls.

            5. Zero Tracking & Data Control
            X Player has no ads, no analytics SDKs, and no user tracking. You can wipe playback history anytime via Settings -> Wipe Playback Cache.
        """.trimIndent()

        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            containerColor = palette.surface,
            shape = RoundedCornerShape(28.dp),
            title = { Text("Privacy Policy", color = palette.textPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = policyText,
                    color = palette.textSecondary,
                    fontSize = 12.5.sp,
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = palette.accent,
                    modifier = Modifier.clickable { showPrivacyDialog = false }
                ) {
                    Text(
                        "OK",
                        color = palette.onAccent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 9.dp)
                    )
                }
            }
        )
    }
}

@Composable
private fun SettingsSectionCard(
    palette: XPlayerPalette,
    title: String,
    trailingHint: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    color = palette.accent,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                if (!trailingHint.isNullOrBlank()) {
                    Text(
                        text = trailingHint,
                        color = palette.textSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            content()
        }
    }
}

@Composable
private fun SettingsValuePillRow(
    palette: XPlayerPalette,
    iconVector: ImageVector? = null,
    iconRes: Int? = null,
    iconTint: Color,
    title: String,
    subtitle: String,
    valuePill: String,
    pillBg: Color = palette.activePill,
    pillBorder: Color = palette.borderStrong,
    pillTextColor: Color = palette.accent,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = palette.pillSurface,
        border = BorderStroke(1.dp, palette.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(palette.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                when {
                    iconVector != null -> Icon(
                        imageVector = iconVector,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(17.dp)
                    )
                    iconRes != null -> Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = palette.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    color = palette.textSecondary,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Surface(
                shape = RoundedCornerShape(50),
                color = pillBg,
                border = BorderStroke(1.dp, pillBorder)
            ) {
                Text(
                    text = valuePill,
                    color = pillTextColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                )
            }
        }
    }
}

@Composable
private fun SettingsSwitchPillRow(
    palette: XPlayerPalette,
    iconVector: ImageVector? = null,
    iconRes: Int? = null,
    iconTint: Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    useSageAccent: Boolean,
    onToggle: (Boolean) -> Unit
) {
    val activeTrack = if (useSageAccent) palette.sage else palette.accent
    val activeThumb = if (useSageAccent) Color(0xFF102618) else palette.onAccent

    Surface(
        shape = RoundedCornerShape(50),
        color = palette.pillSurface,
        border = BorderStroke(1.dp, palette.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .clickable { onToggle(!checked) }
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(palette.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                when {
                    iconVector != null -> Icon(
                        imageVector = iconVector,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(17.dp)
                    )
                    iconRes != null -> Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = palette.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    color = palette.textSecondary,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Material 3 Pill Switch matching prototype
            Box(
                modifier = Modifier
                    .width(46.dp)
                    .height(26.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (checked) activeTrack else palette.activePill)
                    .border(
                        width = if (checked) 0.dp else 1.dp,
                        color = if (checked) Color.Transparent else palette.borderStrong,
                        shape = RoundedCornerShape(50)
                    )
                    .padding(3.dp),
                contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
            ) {
                Box(
                    modifier = Modifier
                        .size(if (checked) 20.dp else 18.dp)
                        .clip(CircleShape)
                        .background(if (checked) activeThumb else palette.textSecondary)
                )
            }
        }
    }
}
