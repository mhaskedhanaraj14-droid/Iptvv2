package com.iptv.lite

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.iptv.lite.data.Channel
import com.iptv.lite.data.M3uParser
import com.iptv.lite.data.PlaylistRepository
import com.iptv.lite.player.AspectRatioSurfaceLayout
import com.iptv.lite.ui.ChannelAdapter
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

class MainActivity : Activity() {

    private lateinit var repository: PlaylistRepository
    private lateinit var audioManager: AudioManager
    private lateinit var adapter: ChannelAdapter
    private lateinit var layoutManager: LinearLayoutManager

    private lateinit var rootContainer: View
    private lateinit var videoContainer: AspectRatioSurfaceLayout
    private lateinit var videoSurface: SurfaceView
    private lateinit var loadingContainer: View
    private lateinit var loadingSpinner: ProgressBar
    private lateinit var playerStatusText: TextView

    private lateinit var volumeHud: View
    private lateinit var volumePercentText: TextView
    private lateinit var volumeProgressBar: ProgressBar
    private lateinit var nowPlayingBanner: TextView

    private lateinit var overlayPanel: LinearLayout
    private lateinit var btnPlaylistUrl: Button
    private lateinit var btnVolDown: Button
    private lateinit var btnVolUp: Button
    private lateinit var btnMute: Button
    private lateinit var btnSearchToggle: TextView
    private lateinit var searchInput: EditText
    private lateinit var btnClearSearch: Button
    private lateinit var btnCategoryPrev: TextView
    private lateinit var categoryTitleText: TextView
    private lateinit var btnCategoryNext: TextView
    private lateinit var channelRecyclerView: RecyclerView
    private lateinit var emptyListText: TextView

    private var player: ExoPlayer? = null
    private var playlistDialog: Dialog? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val bgExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val playlistTaskSeq = AtomicInteger(0)

    private var allChannels: List<Channel> = emptyList()
    private var categories: List<String> = listOf(M3uParser.CATEGORY_ALL)
    private var filteredChannels: List<Channel> = emptyList()
    private var selectedCategoryIndex = 0
    private var searchQuery = ""

    private var currentChannel: Channel? = null
    private var currentStreamUrl: String = ""
    private var forceHlsFallback = false
    private var retryCount = 0
    private var isPlaybackFailed = false
    private var isPlaylistLoading = false

    private var isMuted = false
    private var useSoftwareVolumeFallback = false
    private var softwareVolumePercent = 100
    private var isActivityStarted = false

    private val retryRunnable = Runnable {
        val channel = currentChannel ?: return@Runnable
        prepareAndPlayStream(channel)
    }

    private val hideVolumeHudRunnable = Runnable {
        volumeHud.visibility = View.GONE
    }

    private val hideBannerRunnable = Runnable {
        nowPlayingBanner.visibility = View.GONE
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        repository = PlaylistRepository(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        bindViews()
        setupRecyclerView()
        setupClickListeners()
        applyImmersiveFullscreen()
        loadInitialPlaylist()
    }

    override fun onStart() {
        super.onStart()
        isActivityStarted = true
        initPlayer()
        val channel = currentChannel
        if (channel != null && player?.mediaItemCount == 0) {
            playChannel(channel, resetRetry = true, hideOverlayAfterSelect = !isOverlayVisible())
        }
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveFullscreen()
    }

    override fun onStop() {
        super.onStop()
        isActivityStarted = false
        mainHandler.removeCallbacks(retryRunnable)
        releasePlayer()
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        playlistDialog?.dismiss()
        playlistDialog = null
        releasePlayer()
        bgExecutor.shutdownNow()
    }

    private fun bindViews() {
        rootContainer = findViewById(R.id.rootContainer)
        videoContainer = findViewById(R.id.videoContainer)
        videoSurface = findViewById(R.id.videoSurface)
        loadingContainer = findViewById(R.id.loadingContainer)
        loadingSpinner = findViewById(R.id.loadingSpinner)
        playerStatusText = findViewById(R.id.playerStatusText)

        volumeHud = findViewById(R.id.volumeHud)
        volumePercentText = findViewById(R.id.volumePercentText)
        volumeProgressBar = findViewById(R.id.volumeProgressBar)
        nowPlayingBanner = findViewById(R.id.nowPlayingBanner)

        overlayPanel = findViewById(R.id.overlayPanel)
        btnPlaylistUrl = findViewById(R.id.btnPlaylistUrl)
        btnVolDown = findViewById(R.id.btnVolDown)
        btnVolUp = findViewById(R.id.btnVolUp)
        btnMute = findViewById(R.id.btnMute)
        btnSearchToggle = findViewById(R.id.btnSearchToggle)
        searchInput = findViewById(R.id.searchInput)
        btnClearSearch = findViewById(R.id.btnClearSearch)
        btnCategoryPrev = findViewById(R.id.btnCategoryPrev)
        categoryTitleText = findViewById(R.id.categoryTitleText)
        btnCategoryNext = findViewById(R.id.btnCategoryNext)
        channelRecyclerView = findViewById(R.id.channelRecyclerView)
        emptyListText = findViewById(R.id.emptyListText)
    }

    private fun setupRecyclerView() {
        layoutManager = LinearLayoutManager(this)
        adapter = ChannelAdapter { channel, _ ->
            onChannelActivated(channel)
        }
        channelRecyclerView.layoutManager = layoutManager
        channelRecyclerView.adapter = adapter
        channelRecyclerView.setHasFixedSize(true)
        channelRecyclerView.itemAnimator = null
    }

    private fun setupClickListeners() {
        videoContainer.setOnClickListener {
            if (isOverlayVisible()) {
                hideOverlay()
            } else {
                showOverlay()
            }
        }

        btnPlaylistUrl.setOnClickListener { showPlaylistUrlDialog() }
        btnVolDown.setOnClickListener { changeVolume(-1) }
        btnVolUp.setOnClickListener { changeVolume(+1) }
        btnMute.setOnClickListener { toggleMute() }

        btnSearchToggle.setOnClickListener { activateSearchInput() }
        btnClearSearch.setOnClickListener {
            searchQuery = ""
            searchInput.setText("")
            updateSearchToggleText()
            applyFilterAndRefreshList(focusTarget = FocusTarget.LIST)
        }

        btnCategoryPrev.setOnClickListener { switchCategory(-1) }
        btnCategoryNext.setOnClickListener { switchCategory(+1) }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val updated = s?.toString().orEmpty()
                if (updated != searchQuery) {
                    searchQuery = updated
                    updateSearchToggleText()
                    applyFilterAndRefreshList(focusTarget = FocusTarget.NONE)
                }
            }
        })

        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                deactivateSearchInput(focusList = true)
                true
            } else {
                false
            }
        }
    }

    private fun loadInitialPlaylist() {
        val lastUrl = repository.lastChannelUrl
        val lastName = repository.lastChannelName

        if (repository.hasCachedPlaylist()) {
            isPlaylistLoading = true
            updateEmptyState()
            val taskId = playlistTaskSeq.incrementAndGet()
            bgExecutor.execute {
                val parsed = try {
                    repository.loadCachedPlaylist()
                } catch (_: Exception) {
                    null
                }
                mainHandler.post {
                    if (taskId != playlistTaskSeq.get() || isFinishing || isDestroyed) return@post
                    isPlaylistLoading = false
                    if (parsed != null && parsed.channels.isNotEmpty()) {
                        onPlaylistLoaded(parsed, autoPlaySaved = true)
                    } else if (repository.playlistUrl.isNotEmpty()) {
                        fetchSavedPlaylistOnBoot()
                    } else {
                        updateEmptyState()
                        showOverlay()
                    }
                }
            }
        } else if (repository.playlistUrl.isNotEmpty()) {
            if (lastUrl.isNotEmpty()) {
                val saved = Channel(
                    name = lastName.ifEmpty { "Last Channel" },
                    url = lastUrl,
                    group = M3uParser.CATEGORY_DEFAULT,
                    forceHls = repository.isDirectStreamPlaylist || M3uParser.isDirectM3u8Url(lastUrl)
                )
                currentChannel = saved
                playChannel(saved, resetRetry = true, hideOverlayAfterSelect = true)
            }
            fetchSavedPlaylistOnBoot()
        } else {
            updateEmptyState()
            showOverlay()
        }
    }

    private fun fetchSavedPlaylistOnBoot() {
        val savedUrl = repository.playlistUrl
        if (savedUrl.isEmpty()) return
        isPlaylistLoading = true
        updateEmptyState()
        val taskId = playlistTaskSeq.incrementAndGet()
        bgExecutor.execute {
            val result = runCatching { repository.fetchAndSavePlaylist(savedUrl) }
            mainHandler.post {
                if (taskId != playlistTaskSeq.get() || isFinishing || isDestroyed) return@post
                isPlaylistLoading = false
                result.onSuccess { parsed ->
                    onPlaylistLoaded(parsed, autoPlaySaved = currentChannel == null)
                }.onFailure {
                    updateEmptyState()
                    if (currentChannel == null) {
                        showOverlay()
                    }
                }
            }
        }
    }

    private fun onPlaylistLoaded(parsed: M3uParser.ParseResult, autoPlaySaved: Boolean) {
        allChannels = parsed.channels
        categories = parsed.categories
        selectedCategoryIndex = 0
        applyFilterAndRefreshList(focusTarget = FocusTarget.NONE)

        if (autoPlaySaved) {
            val lastUrl = repository.lastChannelUrl
            val matched = if (lastUrl.isNotEmpty()) {
                allChannels.firstOrNull { it.url == lastUrl }
            } else {
                null
            }
            if (matched != null) {
                playChannel(matched, resetRetry = true, hideOverlayAfterSelect = true)
                return
            } else if (lastUrl.isNotEmpty()) {
                val fallback = Channel(
                    name = repository.lastChannelName.ifEmpty { "Last Channel" },
                    url = lastUrl,
                    group = M3uParser.CATEGORY_DEFAULT,
                    forceHls = repository.isDirectStreamPlaylist || M3uParser.isDirectM3u8Url(lastUrl)
                )
                playChannel(fallback, resetRetry = true, hideOverlayAfterSelect = true)
                return
            }
        }

        if (isOverlayVisible()) {
            focusPreferredOverlayControl()
        }
    }

    @OptIn(UnstableApi::class)
    private fun initPlayer() {
        if (player != null) return

        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
            .setUserAgent("Mozilla/5.0 (Linux; Android TV) AppleWebKit/537.36")

        // Low-RAM LoadControl tuned for 400MB-700MB Android TV devices
        val loadControl = DefaultLoadControl.Builder()
            .setAllocator(DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE))
            .setBufferDurationsMs(
                4_000,   // minBufferMs
                12_000,  // maxBufferMs (kept compact vs 50s default)
                1_500,   // bufferForPlaybackMs
                3_000    // bufferForPlaybackAfterRebufferMs
            )
            .setTargetBufferBytes(8 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .setLoadControl(loadControl)
            .build()

        exoPlayer.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            true
        )
        exoPlayer.setVideoSurfaceView(videoSurface)
        exoPlayer.playWhenReady = true
        applyMuteStateToPlayer(exoPlayer)

        exoPlayer.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val ratio = (videoSize.width * videoSize.pixelWidthHeightRatio) / videoSize.height
                    videoContainer.setAspectRatio(ratio)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        if (!isPlaybackFailed) {
                            showLoadingIndicator(getString(R.string.status_buffering), showSpinner = true)
                        }
                        rootContainer.keepScreenOn = true
                    }

                    Player.STATE_READY -> {
                        retryCount = 0
                        isPlaybackFailed = false
                        mainHandler.removeCallbacks(retryRunnable)
                        hideLoadingIndicator()
                        rootContainer.keepScreenOn = true
                    }

                    Player.STATE_ENDED -> {
                        // Live IPTV stream unexpectedly ended: auto-retry
                        scheduleAutoRetry()
                    }

                    Player.STATE_IDLE -> {
                        if (!isPlaybackFailed) {
                            rootContainer.keepScreenOn = false
                        }
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    exoPlayer.seekToDefaultPosition()
                    exoPlayer.prepare()
                    return
                }

                // If extensionless stream wasn't recognized, try explicit HLS MIME once before backoff
                if (!forceHlsFallback &&
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
                ) {
                    val ch = currentChannel
                    if (ch != null && !ch.forceHls && !M3uParser.isDirectM3u8Url(ch.url) && !ch.url.contains(".m3u8", ignoreCase = true)) {
                        forceHlsFallback = true
                        prepareAndPlayStream(ch)
                        return
                    }
                }

                scheduleAutoRetry()
            }
        })

        player = exoPlayer
    }

    private fun releasePlayer() {
        rootContainer.keepScreenOn = false
        player?.let {
            it.clearVideoSurfaceView(videoSurface)
            it.release()
        }
        player = null
    }

    private fun onChannelActivated(channel: Channel) {
        if (currentChannel?.url == channel.url && !isPlaybackFailed && player?.playbackState != Player.STATE_IDLE) {
            hideOverlay()
            return
        }
        playChannel(channel, resetRetry = true, hideOverlayAfterSelect = true)
    }

    private fun playChannel(
        channel: Channel,
        resetRetry: Boolean,
        hideOverlayAfterSelect: Boolean
    ) {
        currentChannel = channel
        currentStreamUrl = channel.url
        repository.saveLastChannel(channel)
        adapter.setPlayingUrl(channel.url)

        if (resetRetry) {
            retryCount = 0
            forceHlsFallback = false
        }
        isPlaybackFailed = false
        mainHandler.removeCallbacks(retryRunnable)

        if (hideOverlayAfterSelect) {
            hideOverlay()
        }

        if (!isActivityStarted) {
            return
        }

        initPlayer()
        prepareAndPlayStream(channel)
        showNowPlayingBanner("${channel.name}  [${channel.group}]")
    }

    private fun prepareAndPlayStream(channel: Channel) {
        val exoPlayer = player ?: return
        showLoadingIndicator(getString(R.string.status_buffering), showSpinner = true)

        val mediaItemBuilder = MediaItem.Builder().setUri(channel.url)
        val lower = channel.url.lowercase()
        when {
            forceHlsFallback ||
                channel.forceHls ||
                M3uParser.isDirectM3u8Url(channel.url) ||
                lower.contains(".m3u8") -> {
                mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
            }
            lower.contains(".mpd") -> {
                mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
            }
        }

        exoPlayer.stop()
        exoPlayer.setMediaItem(mediaItemBuilder.build())
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    private fun scheduleAutoRetry() {
        mainHandler.removeCallbacks(retryRunnable)
        if (retryCount >= MAX_AUTO_RETRIES) {
            isPlaybackFailed = true
            rootContainer.keepScreenOn = false
            showLoadingIndicator(getString(R.string.status_failed), showSpinner = false)
            return
        }

        retryCount++
        val delayMs = RETRY_DELAYS_MS[(retryCount - 1).coerceIn(0, RETRY_DELAYS_MS.lastIndex)]
        showLoadingIndicator(
            getString(R.string.status_retrying, retryCount, MAX_AUTO_RETRIES),
            showSpinner = true
        )
        mainHandler.postDelayed(retryRunnable, delayMs)
    }

    private fun showLoadingIndicator(message: String, showSpinner: Boolean) {
        playerStatusText.text = message
        loadingSpinner.visibility = if (showSpinner) View.VISIBLE else View.GONE
        loadingContainer.visibility = View.VISIBLE
    }

    private fun hideLoadingIndicator() {
        loadingContainer.visibility = View.GONE
    }

    private fun showNowPlayingBanner(text: String) {
        nowPlayingBanner.text = text
        nowPlayingBanner.visibility = View.VISIBLE
        mainHandler.removeCallbacks(hideBannerRunnable)
        mainHandler.postDelayed(hideBannerRunnable, BANNER_HIDE_DELAY_MS)
    }

    // --- Volume & Mute Control ---

    private fun changeVolume(deltaSteps: Int) {
        if (deltaSteps > 0 && isMuted) {
            isMuted = false
        }

        val isFixed = audioManager.isVolumeFixed
        if (isFixed || useSoftwareVolumeFallback) {
            softwareVolumePercent = (softwareVolumePercent + deltaSteps * 5).coerceIn(0, 100)
            isMuted = softwareVolumePercent == 0
        } else {
            val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val target = (current + deltaSteps).coerceIn(0, max)
            try {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            } catch (_: SecurityException) {
                useSoftwareVolumeFallback = true
            }
            val actual = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (deltaSteps != 0 && target != current && actual == current) {
                useSoftwareVolumeFallback = true
                softwareVolumePercent = (softwareVolumePercent + deltaSteps * 5).coerceIn(0, 100)
                isMuted = softwareVolumePercent == 0
            } else if (!useSoftwareVolumeFallback && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && deltaSteps > 0) {
                if (audioManager.isStreamMute(AudioManager.STREAM_MUSIC)) {
                    try {
                        audioManager.adjustStreamVolume(
                            AudioManager.STREAM_MUSIC,
                            AudioManager.ADJUST_UNMUTE,
                            0
                        )
                    } catch (_: SecurityException) {
                        // Fall back cleanly if OS restricts stream unmute
                    }
                }
            }
        }

        applyMuteStateToPlayer()
        updateMuteButtonLabel()
        showVolumeHud()
    }

    private fun toggleMute() {
        isMuted = !isMuted
        if (!isMuted && (useSoftwareVolumeFallback || audioManager.isVolumeFixed) && softwareVolumePercent == 0) {
            softwareVolumePercent = 50
        }
        applyMuteStateToPlayer()
        updateMuteButtonLabel()
        showVolumeHud()
    }

    private fun applyMuteStateToPlayer(targetPlayer: ExoPlayer? = player) {
        val exo = targetPlayer ?: return
        exo.volume = when {
            isMuted -> 0f
            audioManager.isVolumeFixed || useSoftwareVolumeFallback -> softwareVolumePercent / 100f
            else -> 1f
        }
    }

    private fun getDisplayVolumePercent(): Int {
        if (isMuted) return 0
        if (audioManager.isVolumeFixed || useSoftwareVolumeFallback) {
            return softwareVolumePercent.coerceIn(0, 100)
        }
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max <= 0) return 100
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        return ((cur * 100f) / max).roundToInt().coerceIn(0, 100)
    }

    private fun updateMuteButtonLabel() {
        btnMute.text = getString(if (isMuted) R.string.btn_unmute else R.string.btn_mute)
    }

    private fun showVolumeHud() {
        val pct = getDisplayVolumePercent()
        volumePercentText.text = if (isMuted) "MUTED 0%" else "VOL $pct%"
        volumeProgressBar.progress = pct
        volumeHud.visibility = View.VISIBLE
        mainHandler.removeCallbacks(hideVolumeHudRunnable)
        mainHandler.postDelayed(hideVolumeHudRunnable, VOLUME_HUD_HIDE_DELAY_MS)
    }

    // --- Category, Search & Overlay Visibility ---

    private fun switchCategory(delta: Int) {
        if (categories.size <= 1) return
        selectedCategoryIndex = (selectedCategoryIndex + delta + categories.size) % categories.size
        val targetFocus = if (isOverlayVisible()) FocusTarget.LIST else FocusTarget.NONE
        applyFilterAndRefreshList(focusTarget = targetFocus)
        if (!isOverlayVisible()) {
            val catName = categories[selectedCategoryIndex]
            showNowPlayingBanner("Category: $catName (${filteredChannels.size})")
        }
    }

    private fun applyFilterAndRefreshList(focusTarget: FocusTarget) {
        val selectedCategory = categories.getOrElse(selectedCategoryIndex) { M3uParser.CATEGORY_ALL }
        val query = searchQuery.trim()

        val result = ArrayList<Channel>(allChannels.size)
        for (channel in allChannels) {
            val matchesCategory = selectedCategory == M3uParser.CATEGORY_ALL || channel.group == selectedCategory
            if (!matchesCategory) continue
            if (query.isEmpty() || channel.name.contains(query, ignoreCase = true)) {
                result.add(channel)
            }
        }
        filteredChannels = result
        categoryTitleText.text = "$selectedCategory (${filteredChannels.size})"
        adapter.submitChannels(filteredChannels, currentStreamUrl)
        updateEmptyState()

        if (focusTarget == FocusTarget.LIST) {
            focusChannelListItem()
        }
    }

    private fun updateEmptyState() {
        when {
            isPlaylistLoading && allChannels.isEmpty() -> {
                emptyListText.text = getString(R.string.loading_playlist)
                emptyListText.visibility = View.VISIBLE
                channelRecyclerView.visibility = View.INVISIBLE
            }
            allChannels.isEmpty() -> {
                emptyListText.text = getString(R.string.empty_no_playlist)
                emptyListText.visibility = View.VISIBLE
                channelRecyclerView.visibility = View.INVISIBLE
            }
            filteredChannels.isEmpty() -> {
                emptyListText.text = getString(R.string.empty_no_matches)
                emptyListText.visibility = View.VISIBLE
                channelRecyclerView.visibility = View.INVISIBLE
            }
            else -> {
                emptyListText.visibility = View.GONE
                channelRecyclerView.visibility = View.VISIBLE
            }
        }
    }

    private fun isOverlayVisible(): Boolean = overlayPanel.visibility == View.VISIBLE

    private fun showOverlay() {
        overlayPanel.visibility = View.VISIBLE
        focusPreferredOverlayControl()
    }

    private fun hideOverlay() {
        if (isSearchInputActive()) {
            deactivateSearchInput(focusList = false)
        }
        overlayPanel.visibility = View.GONE
        rootContainer.clearFocus()
    }

    private fun focusPreferredOverlayControl() {
        if (filteredChannels.isNotEmpty()) {
            focusChannelListItem()
        } else if (searchQuery.isNotBlank() && btnClearSearch.visibility == View.VISIBLE) {
            btnClearSearch.requestFocus()
        } else {
            btnPlaylistUrl.requestFocus()
        }
    }

    private fun focusChannelListItem() {
        if (filteredChannels.isEmpty()) {
            if (btnClearSearch.visibility == View.VISIBLE) {
                btnClearSearch.requestFocus()
            } else {
                btnPlaylistUrl.requestFocus()
            }
            return
        }

        val playingIdx = adapter.indexOfUrl(currentStreamUrl)
        val targetPos = if (playingIdx >= 0) playingIdx else 0
        layoutManager.scrollToPositionWithOffset(targetPos, (channelRecyclerView.height / 3).coerceAtLeast(0))
        channelRecyclerView.post {
            if (!isOverlayVisible()) return@post
            val vh = channelRecyclerView.findViewHolderForAdapterPosition(targetPos)
            if (vh != null) {
                vh.itemView.requestFocus()
            } else {
                channelRecyclerView.requestFocus()
            }
        }
    }

    private fun isSearchInputActive(): Boolean =
        searchInput.visibility == View.VISIBLE && searchInput.hasFocus()

    private fun activateSearchInput() {
        btnSearchToggle.visibility = View.GONE
        searchInput.visibility = View.VISIBLE
        searchInput.requestFocus()
        searchInput.setSelection(searchInput.text?.length ?: 0)
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun deactivateSearchInput(focusList: Boolean) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
        searchInput.clearFocus()
        searchInput.visibility = View.GONE
        btnSearchToggle.visibility = View.VISIBLE
        updateSearchToggleText()
        if (focusList) {
            focusPreferredOverlayControl()
        }
    }

    private fun updateSearchToggleText() {
        val trimmed = searchQuery.trim()
        if (trimmed.isEmpty()) {
            btnSearchToggle.text = getString(R.string.search_placeholder)
            btnSearchToggle.setTextColor(getColorCompat(R.color.text_secondary))
            btnClearSearch.visibility = View.GONE
            btnSearchToggle.nextFocusRightId = View.NO_ID
        } else {
            btnSearchToggle.text = "Filter: $trimmed"
            btnSearchToggle.setTextColor(getColorCompat(R.color.text_accent))
            btnClearSearch.visibility = View.VISIBLE
            btnSearchToggle.nextFocusRightId = R.id.btnClearSearch
        }
    }

    // --- Playlist URL Dialog ---

    private fun showPlaylistUrlDialog() {
        playlistDialog?.dismiss()
        val dialog = Dialog(this, R.style.Theme_IptvLite_Dialog)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(R.layout.dialog_playlist_url)

        val widthPx = (resources.displayMetrics.widthPixels * 0.65f).toInt()
            .coerceIn(dpToPx(320), dpToPx(560))
        dialog.window?.setLayout(widthPx, WindowManager.LayoutParams.WRAP_CONTENT)

        val urlInput: EditText = dialog.findViewById(R.id.playlistUrlInput)
        val statusText: TextView = dialog.findViewById(R.id.dialogStatusText)
        val btnCancel: Button = dialog.findViewById(R.id.btnDialogCancel)
        val btnLoad: Button = dialog.findViewById(R.id.btnDialogLoad)

        urlInput.setText(repository.playlistUrl)
        urlInput.setSelection(urlInput.text?.length ?: 0)

        fun triggerLoad() {
            val entered = urlInput.text?.toString()?.trim().orEmpty()
            if (entered.isEmpty()) {
                statusText.setTextColor(getColorCompat(R.color.text_error))
                statusText.text = "Please enter an M3U playlist URL."
                statusText.visibility = View.VISIBLE
                return
            }

            btnLoad.isEnabled = false
            btnCancel.isEnabled = false
            urlInput.isEnabled = false
            statusText.setTextColor(getColorCompat(R.color.text_accent))
            statusText.text = getString(R.string.loading_playlist)
            statusText.visibility = View.VISIBLE

            val taskId = playlistTaskSeq.incrementAndGet()
            bgExecutor.execute {
                val result = runCatching { repository.fetchAndSavePlaylist(entered) }
                mainHandler.post {
                    if (taskId != playlistTaskSeq.get() || isFinishing || isDestroyed) return@post
                    if (!dialog.isShowing) return@post

                    result.onSuccess { parsed ->
                        dialog.dismiss()
                        playlistDialog = null
                        searchQuery = ""
                        searchInput.setText("")
                        updateSearchToggleText()
                        onPlaylistLoaded(parsed, autoPlaySaved = false)
                        if (parsed.isDirectStream && allChannels.isNotEmpty()) {
                            playChannel(allChannels[0], resetRetry = true, hideOverlayAfterSelect = true)
                        } else {
                            if (allChannels.isNotEmpty() && currentChannel == null) {
                                playChannel(allChannels[0], resetRetry = true, hideOverlayAfterSelect = false)
                            }
                            focusPreferredOverlayControl()
                            showNowPlayingBanner("Loaded ${parsed.channels.size} channels")
                        }
                    }.onFailure { err ->
                        btnLoad.isEnabled = true
                        btnCancel.isEnabled = true
                        urlInput.isEnabled = true
                        statusText.setTextColor(getColorCompat(R.color.text_error))
                        statusText.text = err.message ?: "Failed to load playlist."
                        statusText.visibility = View.VISIBLE
                        urlInput.requestFocus()
                    }
                }
            }
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
            playlistDialog = null
        }
        btnLoad.setOnClickListener { triggerLoad() }

        urlInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                triggerLoad()
                true
            } else {
                false
            }
        }

        dialog.setOnDismissListener {
            playlistDialog = null
            applyImmersiveFullscreen()
            if (isOverlayVisible()) {
                focusPreferredOverlayControl()
            }
        }

        playlistDialog = dialog
        dialog.show()
        urlInput.requestFocus()
    }

    // --- Keyboard & D-Pad Navigation Logic ---

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (playlistDialog?.isShowing == true) {
            return super.dispatchKeyEvent(event)
        }

        val keyCode = event.keyCode
        val isDown = event.action == KeyEvent.ACTION_DOWN
        val isUp = event.action == KeyEvent.ACTION_UP

        // 1. Hardware volume/mute keys always control audio even while typing search
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                if (isDown) changeVolume(+1)
                return true
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (isDown) changeVolume(-1)
                return true
            }
            KeyEvent.KEYCODE_VOLUME_MUTE -> {
                if (isDown && event.repeatCount == 0) toggleMute()
                return true
            }
        }

        // 2. While actively typing inside Search EditText, let standard text keys pass through
        if (isSearchInputActive()) {
            when (keyCode) {
                KeyEvent.KEYCODE_ESCAPE,
                KeyEvent.KEYCODE_BACK -> {
                    if (isDown && event.repeatCount == 0) {
                        deactivateSearchInput(focusList = true)
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (isDown && event.repeatCount == 0) {
                        deactivateSearchInput(focusList = true)
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (isDown && event.repeatCount == 0) {
                        deactivateSearchInput(focusList = false)
                        btnPlaylistUrl.requestFocus()
                    }
                    return true
                }
            }
            return super.dispatchKeyEvent(event)
        }

        // 3. Custom physical keyboard audio shortcuts (keeps Left/Right free for navigation)
        when (keyCode) {
            KeyEvent.KEYCODE_PLUS,
            KeyEvent.KEYCODE_EQUALS,
            KeyEvent.KEYCODE_NUMPAD_ADD -> {
                if (isDown) changeVolume(+1)
                return true
            }
            KeyEvent.KEYCODE_MINUS,
            KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> {
                if (isDown) changeVolume(-1)
                return true
            }
            KeyEvent.KEYCODE_M -> {
                if (isDown && event.repeatCount == 0) toggleMute()
                return true
            }
        }

        // 4. Escape / Backspace / Back: open list if hidden, exit app if list already open
        if (keyCode == KeyEvent.KEYCODE_ESCAPE ||
            keyCode == KeyEvent.KEYCODE_DEL ||
            keyCode == KeyEvent.KEYCODE_BACK
        ) {
            if (isDown && event.repeatCount == 0) {
                handleBackOrEscape()
            }
            return true
        }

        // 5. Enter / Space / DPAD_CENTER: toggle overlay (or play selected channel / click button)
        if (keyCode == KeyEvent.KEYCODE_ENTER ||
            keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
            keyCode == KeyEvent.KEYCODE_SPACE ||
            keyCode == KeyEvent.KEYCODE_DPAD_CENTER
        ) {
            if (isDown && event.repeatCount == 0) {
                handleCenterOrEnter()
            }
            return true
        }

        // 6. Search shortcut key
        if (keyCode == KeyEvent.KEYCODE_SEARCH) {
            if (isDown && event.repeatCount == 0) {
                if (!isOverlayVisible()) showOverlay()
                activateSearchInput()
            }
            return true
        }

        // 7. Left / Right arrows: switch categories in channel list, or seek/switch when hidden
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            val delta = if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -1 else +1
            if (!isOverlayVisible()) {
                if (isDown) handleHorizontalWhenHidden(delta)
                return true
            }
            val focused = currentFocus
            if (!isTopOverlayControl(focused)) {
                if (isDown && event.repeatCount == 0) {
                    switchCategory(delta)
                }
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        // 8. Up / Down arrows (and remote Channel Up/Down)
        if (keyCode == KeyEvent.KEYCODE_CHANNEL_UP || keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN) {
            if (isDown && event.repeatCount == 0) {
                zapChannel(if (keyCode == KeyEvent.KEYCODE_CHANNEL_UP) -1 else +1)
            }
            return true
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (!isOverlayVisible()) {
                if (isDown && event.repeatCount == 0) {
                    zapChannel(if (keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else +1)
                }
                return true
            }
            val focused = currentFocus
            val vh = if (focused != null) channelRecyclerView.findContainingViewHolder(focused) else null
            if (vh != null) {
                val pos = vh.bindingAdapterPosition
                val count = adapter.itemCount
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN && pos >= count - 1) {
                    return true
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP && pos > 0) {
                    if (isDown) {
                        val targetPos = pos - 1
                        val prevVh = channelRecyclerView.findViewHolderForAdapterPosition(targetPos)
                        if (prevVh != null) {
                            prevVh.itemView.requestFocus()
                        } else {
                            layoutManager.scrollToPosition(targetPos)
                            channelRecyclerView.post {
                                channelRecyclerView.findViewHolderForAdapterPosition(targetPos)
                                    ?.itemView?.requestFocus()
                            }
                        }
                    }
                    return true
                }
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP && pos == 0 && event.repeatCount > 0) {
                    return true
                }
            }
        }

        if (isUp && isOverlayVisible()) {
            return super.dispatchKeyEvent(event)
        }
        return super.dispatchKeyEvent(event)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        handleBackOrEscape()
    }

    private fun handleBackOrEscape() {
        if (isSearchInputActive()) {
            deactivateSearchInput(focusList = true)
            return
        }
        if (!isOverlayVisible()) {
            showOverlay()
        } else {
            finish()
        }
    }

    private fun handleCenterOrEnter() {
        if (!isOverlayVisible()) {
            showOverlay()
            return
        }

        val focused = currentFocus
        if (isTopOverlayControl(focused) && focused != null) {
            focused.performClick()
            return
        }

        if (focused != null) {
            val vh = channelRecyclerView.findContainingViewHolder(focused)
            if (vh != null) {
                val pos = vh.bindingAdapterPosition
                val channel = adapter.getChannelAt(pos)
                if (channel != null) {
                    onChannelActivated(channel)
                    return
                }
            }
        }

        if (allChannels.isEmpty()) {
            showPlaylistUrlDialog()
        } else {
            hideOverlay()
        }
    }

    private fun handleHorizontalWhenHidden(delta: Int) {
        val exo = player
        if (exo != null && exo.isCurrentMediaItemSeekable && !exo.isCurrentMediaItemLive) {
            val duration = exo.duration
            val newPos = (exo.currentPosition + delta * SEEK_STEP_MS).let { pos ->
                if (duration > 0) pos.coerceIn(0L, duration) else pos.coerceAtLeast(0L)
            }
            exo.seekTo(newPos)
            val label = if (delta < 0) "-10s" else "+10s"
            showNowPlayingBanner("Seek $label (${formatDuration(newPos)})")
        } else {
            switchCategory(delta)
        }
    }

    private fun zapChannel(delta: Int) {
        if (filteredChannels.isEmpty()) {
            if (!isOverlayVisible()) showOverlay()
            return
        }
        val currentIdx = adapter.indexOfUrl(currentStreamUrl)
        val nextIdx = if (currentIdx < 0) {
            0
        } else {
            (currentIdx + delta + filteredChannels.size) % filteredChannels.size
        }
        playChannel(
            filteredChannels[nextIdx],
            resetRetry = true,
            hideOverlayAfterSelect = false
        )
    }

    private fun isTopOverlayControl(view: View?): Boolean {
        return view == btnPlaylistUrl ||
            view == btnVolDown ||
            view == btnVolUp ||
            view == btnMute ||
            view == btnSearchToggle ||
            view == btnClearSearch
    }

    private fun applyImmersiveFullscreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            @Suppress("DEPRECATION")
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                )
        }
    }

    @Suppress("DEPRECATION")
    private fun getColorCompat(colorRes: Int): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            getColor(colorRes)
        } else {
            resources.getColor(colorRes)
        }
    }

    private fun dpToPx(dp: Int): Int =
        (dp * resources.displayMetrics.density).roundToInt()

    private fun formatDuration(ms: Long): String {
        val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    private enum class FocusTarget {
        NONE,
        LIST
    }

    companion object {
        private const val MAX_AUTO_RETRIES = 5
        private val RETRY_DELAYS_MS = longArrayOf(2_000L, 4_000L, 6_000L, 10_000L, 15_000L)
        private const val VOLUME_HUD_HIDE_DELAY_MS = 2_000L
        private const val BANNER_HIDE_DELAY_MS = 3_000L
        private const val SEEK_STEP_MS = 10_000L
    }
}
