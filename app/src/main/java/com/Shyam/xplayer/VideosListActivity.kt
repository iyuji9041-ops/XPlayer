package com.Shyam.xplayer

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.LruCache
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.Shyam.xplayer.util.DeleteTarget
import com.Shyam.xplayer.util.MediaDeleteHelper
import com.Shyam.xplayer.util.PlaybackProgressStore
import com.Shyam.xplayer.util.ThemeManager
import com.Shyam.xplayer.util.XPlayerPalette
import com.Shyam.xplayer.vault.VaultActivity
import com.Shyam.xplayer.vault.VaultSecurityManager
import com.bumptech.glide.Glide
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import wseemann.media.FFmpegMediaMetadataRetriever
import java.io.File

data class VideoFile(
    val id: Long,
    val name: String,
    val path: String,
    var durationMs: Long = 0L,
    var isSelected: Boolean = false
)

class VideosListActivity : AppCompatActivity() {

    private val allVideosList = ArrayList<VideoFile>()
    private val filteredVideosList = ArrayList<VideoFile>()
    private val selectedItems = HashSet<VideoFile>()

    private lateinit var rvVideos: RecyclerView
    private lateinit var videoAdapter: VideoAdapter
    private lateinit var tvVideoCount: TextView
    private lateinit var tvFolderTitle: TextView
    private lateinit var layoutSelectionBar: LinearLayout
    private lateinit var tvSelectionCount: TextView
    private lateinit var topHeaderVideos: LinearLayout
    private lateinit var layoutSearchBar: LinearLayout
    private lateinit var etSearchQuery: EditText
    private lateinit var tvEmptySearch: TextView
    private lateinit var rootLayout: View

    private var isSelectionMode = false
    private var skipNextResumeLoad = false
    private var folderId: String? = null
    private var folderName: String = "Videos"

    private var pendingDeleteVideos: List<VideoFile> = emptyList()
    private var currentPalette: XPlayerPalette? = null

    private val deleteConfirmLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val pending = pendingDeleteVideos
        pendingDeleteVideos = emptyList()
        if (MediaDeleteHelper.isResultApproved(result.resultCode)) {
            for (v in pending) {
                PlaybackProgressStore.clearProgress(this, v.path)
                allVideosList.remove(v)
                filteredVideosList.remove(v)
            }
            if (isSelectionMode) exitSelectionMode()
            videoAdapter.notifyDataSetChanged()
            tvVideoCount.text = "${allVideosList.size} videos"
            Toast.makeText(this, "Deleted ${pending.size} video(s)", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Delete cancelled", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_videos_list)

        folderId = intent.getStringExtra("folder_id")
        folderName = intent.getStringExtra("folder_name") ?: "Videos"

        tvFolderTitle = findViewById(R.id.tvFolderTitle)
        tvVideoCount = findViewById(R.id.tvVideoCount)
        val btnBackVideos = findViewById<ImageButton>(R.id.btnBackVideos)
        topHeaderVideos = findViewById(R.id.top_header_videos)
        layoutSelectionBar = findViewById(R.id.layoutSelectionBar)
        tvSelectionCount = findViewById(R.id.tvSelectionCount)
        layoutSearchBar = findViewById(R.id.layoutSearchBar)
        etSearchQuery = findViewById(R.id.etSearchQuery)
        tvEmptySearch = findViewById(R.id.tvEmptySearch)
        rvVideos = findViewById(R.id.rvVideos)
        rootLayout = findViewById(R.id.videosListRoot)

        tvFolderTitle.text = folderName
        btnBackVideos.setOnClickListener { finish() }

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { _, insets ->
            val statusBar = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            val navBar = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            val density = resources.displayMetrics.density
            topHeaderVideos.setPadding((16 * density).toInt(), statusBar.top + (8 * density).toInt(), (16 * density).toInt(), (8 * density).toInt())
            layoutSelectionBar.setPadding((16 * density).toInt(), statusBar.top + (8 * density).toInt(), (16 * density).toInt(), (8 * density).toInt())
            rvVideos.setPadding((10 * density).toInt(), (4 * density).toInt(), (10 * density).toInt(), navBar.bottom + (16 * density).toInt())
            insets
        }

        rvVideos.layoutManager = LinearLayoutManager(this)

        currentPalette = ThemeManager.getPalette(this)
        videoAdapter = VideoAdapter(
            videos = filteredVideosList,
            paletteProvider = { currentPalette ?: ThemeManager.getPalette(this) },
            isSelectionMode = { isSelectionMode },
            onItemClick = { video ->
                if (isSelectionMode) {
                    toggleSelection(video)
                } else {
                    val intent = Intent(this, PlayerActivity::class.java).apply {
                        putExtra("video_uri", video.path)
                        putExtra("video_title", video.name)
                    }
                    startActivity(intent)
                }
            },
            onItemLongClick = { video ->
                if (!isSelectionMode) {
                    enterSelectionMode()
                    toggleSelection(video)
                }
            },
            onOptionsClick = { view, video ->
                showVideoPopupMenu(view, video)
            }
        )
        rvVideos.adapter = videoAdapter

        applyThemePalette()
        setupSearch()
        setupSelectionActions()

        if (folderId != null) {
            skipNextResumeLoad = true
            loadVideos(folderId!!)
        }
    }

    override fun onPause() {
        super.onPause()
        VideoAdapter.cancelPendingThumbnails()
    }

    override fun onResume() {
        super.onResume()
        applyThemePalette()
        if (folderId != null) {
            if (skipNextResumeLoad) {
                skipNextResumeLoad = false
            } else {
                loadVideos(folderId!!)
            }
        } else {
            videoAdapter.notifyDataSetChanged()
        }
    }

    private fun applyThemePalette() {
        val palette = ThemeManager.getPalette(this)
        currentPalette = palette
        ThemeManager.applySystemBars(this)
        rootLayout.setBackgroundColor(palette.backgroundInt)
        tvFolderTitle.setTextColor(palette.textPrimaryInt)
        tvVideoCount.setTextColor(palette.textSecondaryInt)
        etSearchQuery.setTextColor(palette.textPrimaryInt)
        etSearchQuery.setHintTextColor(palette.textSecondaryInt)
        tvEmptySearch.setTextColor(palette.textSecondaryInt)
        findViewById<ImageButton>(R.id.btnBackVideos).setColorFilter(palette.textPrimaryInt)
        findViewById<ImageButton>(R.id.btnSearchVideo).setColorFilter(palette.textPrimaryInt)
    }

    private fun setupSearch() {
        findViewById<ImageButton>(R.id.btnSearchVideo).setOnClickListener {
            layoutSearchBar.visibility = if (layoutSearchBar.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            if (layoutSearchBar.visibility == View.VISIBLE) {
                etSearchQuery.requestFocus()
            } else {
                etSearchQuery.setText("")
            }
        }

        findViewById<ImageButton>(R.id.btnCloseSearch).setOnClickListener {
            layoutSearchBar.visibility = View.GONE
            etSearchQuery.setText("")
        }

        etSearchQuery.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filterVideos(s?.toString() ?: "")
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun filterVideos(query: String) {
        val q = query.trim().lowercase()
        filteredVideosList.clear()
        if (q.isEmpty()) {
            filteredVideosList.addAll(allVideosList)
        } else {
            for (v in allVideosList) {
                if (v.name.lowercase().contains(q)) {
                    filteredVideosList.add(v)
                }
            }
        }
        tvEmptySearch.visibility = if (filteredVideosList.isEmpty() && q.isNotEmpty()) View.VISIBLE else View.GONE
        videoAdapter.notifyDataSetChanged()
    }

    private fun setupSelectionActions() {
        findViewById<ImageButton>(R.id.btnCloseSelection).setOnClickListener {
            exitSelectionMode()
        }

        findViewById<Button>(R.id.btnSelectAll).setOnClickListener {
            val allSelected = filteredVideosList.isNotEmpty() && filteredVideosList.all { it.isSelected }
            selectedItems.clear()
            for (v in filteredVideosList) {
                v.isSelected = !allSelected
                if (!allSelected) selectedItems.add(v)
            }
            if (selectedItems.isEmpty()) {
                exitSelectionMode()
            } else {
                updateSelectionBar()
                videoAdapter.notifyDataSetChanged()
            }
        }

        findViewById<ImageButton>(R.id.btnDeleteSelected).setOnClickListener {
            if (selectedItems.isNotEmpty()) {
                confirmDeleteSelectedVideos()
            }
        }
    }

    private fun enterSelectionMode() {
        isSelectionMode = true
        selectedItems.clear()
        topHeaderVideos.visibility = View.GONE
        layoutSelectionBar.visibility = View.VISIBLE
        updateSelectionBar()
        videoAdapter.notifyDataSetChanged()
    }

    private fun exitSelectionMode() {
        isSelectionMode = false
        for (v in allVideosList) v.isSelected = false
        selectedItems.clear()
        layoutSelectionBar.visibility = View.GONE
        topHeaderVideos.visibility = View.VISIBLE
        videoAdapter.notifyDataSetChanged()
    }

    private fun toggleSelection(video: VideoFile) {
        video.isSelected = !video.isSelected
        if (video.isSelected) selectedItems.add(video) else selectedItems.remove(video)
        if (selectedItems.isEmpty()) {
            exitSelectionMode()
        } else {
            updateSelectionBar()
            videoAdapter.notifyDataSetChanged()
        }
    }

    private fun updateSelectionBar() {
        tvSelectionCount.text = "${selectedItems.size} Selected"
    }

    private fun confirmDeleteSelectedVideos() {
        AlertDialog.Builder(this)
            .setTitle("Delete ${selectedItems.size} Videos?")
            .setMessage("These videos will be permanently deleted from your device storage.")
            .setPositiveButton("Delete") { _, _ ->
                requestDeleteVideos(ArrayList(selectedItems))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun requestDeleteVideos(toDelete: List<VideoFile>) {
        if (toDelete.isEmpty()) return
        lifecycleScope.launch(Dispatchers.IO) {
            val targets = toDelete.map { DeleteTarget(mediaStoreId = it.id, filePath = it.path, isAudio = false) }
            val outcome = MediaDeleteHelper.deleteTargets(this@VideosListActivity, targets)

            withContext(Dispatchers.Main) {
                val deletedPathSet = outcome.deletedPaths.toHashSet()
                if (deletedPathSet.isNotEmpty()) {
                    for (p in deletedPathSet) {
                        PlaybackProgressStore.clearProgress(this@VideosListActivity, p)
                    }
                    allVideosList.removeAll { deletedPathSet.contains(it.path) }
                    filteredVideosList.removeAll { deletedPathSet.contains(it.path) }
                    selectedItems.removeAll { deletedPathSet.contains(it.path) }
                }

                if (outcome.pendingIntentSender != null) {
                    if (deletedPathSet.isNotEmpty()) {
                        tvVideoCount.text = if (allVideosList.size == 1) "1 video" else "${allVideosList.size} videos"
                        videoAdapter.notifyDataSetChanged()
                    }
                    pendingDeleteVideos = toDelete.filter { !deletedPathSet.contains(it.path) }
                    MediaDeleteHelper.launchDeletePrompt(deleteConfirmLauncher, outcome.pendingIntentSender)
                } else if (outcome.deletedImmediately) {
                    if (isSelectionMode) exitSelectionMode()
                    tvVideoCount.text = if (allVideosList.size == 1) "1 video" else "${allVideosList.size} videos"
                    videoAdapter.notifyDataSetChanged()
                    Toast.makeText(
                        this@VideosListActivity,
                        "Deleted ${deletedPathSet.size} video(s)",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    Toast.makeText(this@VideosListActivity, "Could not delete video(s)", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showVideoPopupMenu(view: View, video: VideoFile) {
        val popup = PopupMenu(this, view)
        popup.menu.add(0, 1, 0, "Play Video")
        popup.menu.add(0, 2, 1, "Play Audio in Background")
        popup.menu.add(0, 3, 2, "Move to Private Vault")
        popup.menu.add(0, 4, 3, "Delete Video")

        popup.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                1 -> {
                    val intent = Intent(this, PlayerActivity::class.java).apply {
                        putExtra("video_uri", video.path)
                        putExtra("video_title", video.name)
                    }
                    startActivity(intent)
                }
                2 -> {
                    val intent = Intent(this, PlayerActivity::class.java).apply {
                        putExtra("video_uri", video.path)
                        putExtra("video_title", video.name)
                        putExtra("audio_only_start", true)
                    }
                    startActivity(intent)
                }
                3 -> moveVideoToVault(video)
                4 -> {
                    AlertDialog.Builder(this)
                        .setTitle("Delete Video?")
                        .setMessage("Are you sure you want to delete '${video.name}'?")
                        .setPositiveButton("Delete") { _, _ ->
                            requestDeleteVideos(listOf(video))
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }
            true
        }
        popup.show()
    }

    private fun moveVideoToVault(video: VideoFile) {
        if (!VaultSecurityManager.isVaultSetup(this)) {
            Toast.makeText(this, "Please set up Vault PIN first", Toast.LENGTH_SHORT).show()
            startActivity(Intent(this, VaultActivity::class.java))
            return
        }

        lifecycleScope.launch(Dispatchers.IO) {
            val srcFile = File(video.path)
            if (!srcFile.exists()) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@VideosListActivity, "File not accessible directly", Toast.LENGTH_SHORT).show()
                }
                return@launch
            }

            val destFile = VaultSecurityManager.createUniqueVaultFile(this@VideosListActivity, video.name)
            try {
                VaultSecurityManager.encryptFile(srcFile, destFile)
                val outcome = MediaDeleteHelper.deleteTargets(
                    this@VideosListActivity,
                    listOf(DeleteTarget(mediaStoreId = video.id, filePath = video.path, isAudio = false))
                )
                withContext(Dispatchers.Main) {
                    if (outcome.pendingIntentSender != null) {
                        pendingDeleteVideos = listOf(video)
                        Toast.makeText(
                            this@VideosListActivity,
                            "Encrypted to Vault. Confirm delete to remove original.",
                            Toast.LENGTH_LONG
                        ).show()
                        MediaDeleteHelper.launchDeletePrompt(deleteConfirmLauncher, outcome.pendingIntentSender)
                    } else if (outcome.deletedImmediately) {
                        PlaybackProgressStore.clearProgress(this@VideosListActivity, video.path)
                        allVideosList.remove(video)
                        filteredVideosList.remove(video)
                        videoAdapter.notifyDataSetChanged()
                        tvVideoCount.text = if (allVideosList.size == 1) "1 video" else "${allVideosList.size} videos"
                        Toast.makeText(this@VideosListActivity, "Video secured inside Private Vault", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(
                            this@VideosListActivity,
                            "Copied to Vault, but could not remove original file.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            } catch (e: Exception) {
                runCatching { if (destFile.exists()) destFile.delete() }
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@VideosListActivity, "Failed encrypting: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun loadVideos(folderId: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            val loaded = ArrayList<VideoFile>()
            val projection = arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DATA,
                MediaStore.Video.Media.DURATION
            )
            val selection = "${MediaStore.Video.Media.BUCKET_ID} = ?"
            val selectionArgs = arrayOf(folderId)
            val uri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI

            contentResolver.query(uri, projection, selection, selectionArgs, MediaStore.Video.Media.DATE_ADDED + " DESC")?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATA)
                val durationCol = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "Video"
                    val path = cursor.getString(dataCol) ?: ""
                    val dur = if (durationCol != -1) cursor.getLong(durationCol) else 0L
                    if (path.isNotEmpty() && File(path).exists()) {
                        loaded.add(VideoFile(id, name, path, dur))
                    }
                }
            }

            val lastPath = PlaybackProgressStore.getLastUnfinishedPath(this@VideosListActivity)
            loaded.sortWith(
                compareByDescending<VideoFile> { it.path == lastPath }
                    .thenByDescending { PlaybackProgressStore.getUnfinishedInfo(this@VideosListActivity, it.path, it.durationMs) != null }
            )

            withContext(Dispatchers.Main) {
                allVideosList.clear()
                allVideosList.addAll(loaded)
                filteredVideosList.clear()
                val currentQuery = etSearchQuery.text?.toString()?.trim()?.lowercase().orEmpty()
                if (currentQuery.isEmpty()) {
                    filteredVideosList.addAll(allVideosList)
                } else {
                    filteredVideosList.addAll(allVideosList.filter { it.name.lowercase().contains(currentQuery) })
                }
                tvVideoCount.text = if (allVideosList.size == 1) "1 video" else "${allVideosList.size} videos"
                videoAdapter.notifyDataSetChanged()
            }
        }
    }
}

class VideoAdapter(
    private val videos: List<VideoFile>,
    private val paletteProvider: () -> XPlayerPalette,
    private val isSelectionMode: () -> Boolean,
    private val onItemClick: (VideoFile) -> Unit,
    private val onItemLongClick: (VideoFile) -> Unit,
    private val onOptionsClick: (View, VideoFile) -> Unit
) : RecyclerView.Adapter<VideoAdapter.VideoViewHolder>() {

    companion object {
        private val maxThumbCacheBytes = minOf(
            24 * 1024 * 1024,
            (Runtime.getRuntime().maxMemory() / 8L).toInt().coerceAtLeast(4 * 1024 * 1024)
        )
        private val thumbCache = object : LruCache<String, Bitmap>(maxThumbCacheBytes) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
        }
        private val thumbDispatcher = Dispatchers.IO.limitedParallelism(2)
        private var thumbScope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + thumbDispatcher)

        fun cancelPendingThumbnails() {
            thumbScope.coroutineContext[kotlinx.coroutines.Job]?.let { job ->
                job.cancel()
            }
            thumbScope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + thumbDispatcher)
        }
    }

    class VideoViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val root: View = view.findViewById(R.id.videoItemRoot)
        val cbSelect: CheckBox = view.findViewById(R.id.cbSelectVideo)
        val tvVideoName: TextView = view.findViewById(R.id.tvVideoName)
        val tvVideoFormat: TextView = view.findViewById(R.id.tvVideoFormat)
        val imgThumbnail: ImageView = view.findViewById(R.id.imgThumbnail)
        val tvDuration: TextView = view.findViewById(R.id.tvThumbnailDuration)
        val progressWatched: ProgressBar = view.findViewById(R.id.progressVideoWatched)
        val tvResumeBadge: TextView = view.findViewById(R.id.tvResumeBadge)
        val btnOptions: ImageButton = view.findViewById(R.id.btnVideoOptions)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VideoViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_video_view, parent, false)
        return VideoViewHolder(view)
    }

    override fun onBindViewHolder(holder: VideoViewHolder, position: Int) {
        val context = holder.itemView.context
        val palette = paletteProvider()
        val video = videos[position]
        holder.tvVideoName.text = video.name
        holder.tvVideoName.setTextColor(palette.textPrimaryInt)

        val selectionActive = isSelectionMode()
        holder.cbSelect.visibility = if (selectionActive) View.VISIBLE else View.GONE
        holder.cbSelect.isChecked = video.isSelected
        holder.btnOptions.visibility = if (selectionActive) View.GONE else View.VISIBLE
        holder.btnOptions.setColorFilter(palette.textSecondaryInt)

        val fileExt = video.name.substringAfterLast('.', "").uppercase()
        holder.tvVideoFormat.text = fileExt

        val unfinished = PlaybackProgressStore.getUnfinishedInfo(context, video.path, video.durationMs)
        if (unfinished != null) {
            val effectiveTotal = unfinished.durationMs.coerceAtLeast(video.durationMs)
            val progressPercent = if (effectiveTotal > 0L) {
                ((unfinished.positionMs.toFloat() / effectiveTotal.toFloat()) * 100).toInt().coerceIn(2, 99)
            } else {
                25
            }
            holder.progressWatched.visibility = View.VISIBLE
            holder.progressWatched.progress = progressPercent
            holder.tvResumeBadge.visibility = View.VISIBLE
            val timeStr = PlaybackProgressStore.formatDuration(unfinished.positionMs)
            holder.tvResumeBadge.text = if (unfinished.isMostRecent) {
                "Continue Watching • $timeStr"
            } else {
                "Unfinished • Resume $timeStr"
            }
            holder.tvResumeBadge.setTextColor(if (palette.isLight) palette.textPrimaryInt else Color.WHITE)

            // Highlight the entire unfinished video card clearly in prototype pill style
            val density = context.resources.displayMetrics.density
            val cardBg = GradientDrawable().apply {
                setColor(palette.cardHighlightInt)
                cornerRadius = 22f * density
                setStroke(
                    ((if (unfinished.isMostRecent) 1.6f else 1.2f) * density).toInt(),
                    palette.borderHighlightInt
                )
            }
            holder.root.background = cardBg
        } else {
            holder.progressWatched.visibility = View.GONE
            holder.tvResumeBadge.visibility = View.GONE
            val density = context.resources.displayMetrics.density
            val cardBg = GradientDrawable().apply {
                setColor(palette.cardInt)
                cornerRadius = 22f * density
                setStroke(
                    (1f * density).toInt(),
                    Color.parseColor(if (palette.isLight) "#D4DCE8" else "#262636")
                )
            }
            holder.root.background = cardBg
        }

        if (video.durationMs > 0L) {
            holder.tvDuration.text = PlaybackProgressStore.formatDuration(video.durationMs)
            holder.tvDuration.visibility = View.VISIBLE
        } else {
            holder.tvDuration.visibility = View.GONE
        }

        holder.imgThumbnail.tag = video.path
        holder.imgThumbnail.setImageResource(android.R.color.darker_gray)

        if (fileExt == "MKV" || fileExt == "HEVC") {
            val cachedBitmap = thumbCache.get(video.path)
            if (cachedBitmap != null) {
                holder.imgThumbnail.setImageBitmap(cachedBitmap)
            } else {
                thumbScope.launch {
                    var bitmap: Bitmap? = null
                    var durMs = video.durationMs
                    var mmr: FFmpegMediaMetadataRetriever? = null
                    try {
                        mmr = FFmpegMediaMetadataRetriever()
                        mmr.setDataSource(video.path)
                        val durStr = mmr.extractMetadata(FFmpegMediaMetadataRetriever.METADATA_KEY_DURATION)
                        val extracted = durStr?.toLongOrNull() ?: 0L
                        if (extracted > 0L) durMs = extracted
                        val rawBitmap = mmr.getFrameAtTime(2_000_000, FFmpegMediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        if (rawBitmap != null) {
                            val maxWidth = 320
                            bitmap = if (rawBitmap.width > maxWidth && rawBitmap.height > 0) {
                                val targetH = ((rawBitmap.height.toFloat() / rawBitmap.width.toFloat()) * maxWidth).toInt().coerceAtLeast(1)
                                val scaled = Bitmap.createScaledBitmap(rawBitmap, maxWidth, targetH, true)
                                if (scaled !== rawBitmap) rawBitmap.recycle()
                                scaled
                            } else {
                                rawBitmap
                            }
                        }
                    } catch (_: Exception) {
                    } finally {
                        runCatching { mmr?.release() }
                    }
                    if (bitmap != null) {
                        thumbCache.put(video.path, bitmap)
                    }
                    withContext(Dispatchers.Main) {
                        if (holder.imgThumbnail.tag != video.path) return@withContext
                        video.durationMs = durMs
                        if (durMs > 0L) {
                            holder.tvDuration.text = PlaybackProgressStore.formatDuration(durMs)
                            holder.tvDuration.visibility = View.VISIBLE
                        }
                        if (bitmap != null) {
                            holder.imgThumbnail.setImageBitmap(bitmap)
                        } else {
                            holder.imgThumbnail.setImageResource(android.R.drawable.ic_media_play)
                        }
                    }
                }
            }
        } else {
            Glide.with(context.applicationContext)
                .asBitmap()
                .load(video.path)
                .override(320, 180)
                .error(android.R.drawable.ic_media_play)
                .into(holder.imgThumbnail)
        }

        holder.root.setOnClickListener { onItemClick(video) }
        holder.root.setOnLongClickListener {
            onItemLongClick(video)
            true
        }
        holder.btnOptions.setOnClickListener { onOptionsClick(it, video) }
    }

    override fun getItemCount() = videos.size
}
