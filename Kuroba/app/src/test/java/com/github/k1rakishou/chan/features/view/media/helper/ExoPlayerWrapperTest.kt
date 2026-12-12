package com.github.k1rakishou.chan.features.view.media.helper

import android.app.Application
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultAllocator
import com.github.k1rakishou.chan.core.manager.ThreadDownloadManager
import com.github.k1rakishou.chan.features.view.media.MediaLocation
import com.github.k1rakishou.chan.features.view.media.ViewableMedia
import com.github.k1rakishou.chan.features.view.media.element.MediaViewContract
import com.github.k1rakishou.v2.KurobaSettings
import com.github.k1rakishou.v2.parameters.VideoEndBehavior
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [28])
class ExoPlayerWrapperTest {
  private val listeners = mutableListOf<Player.Listener>()
  private val completions = mutableListOf<VideoEndBehavior>()
  private val player = Mockito.mock(ExoPlayer::class.java)
  private val fileFactory = Mockito.mock(DataSource.Factory::class.java)
  private val contentFactory = Mockito.mock(DataSource.Factory::class.java)
  private val settings = Mockito.mock(KurobaSettings::class.java, Mockito.RETURNS_DEEP_STUBS)
  private lateinit var wrapper: ExoPlayerWrapper
  private var playRequested = false

  @Before
  fun setUp() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
    Mockito.`when`(settings.application.videoEndBehavior.readBlocking()).thenReturn(VideoEndBehavior.AutoAdvance)
    Mockito.doAnswer { invocation ->
      val listener = invocation.getArgument<Player.Listener>(0)
      listeners.add(listener)
      null
    }.`when`(player).addListener(any(Player.Listener::class.java))
    Mockito.doAnswer { invocation ->
      listeners.remove(invocation.getArgument<Player.Listener>(0))
      null
    }.`when`(player).removeListener(any(Player.Listener::class.java))
    Mockito.doAnswer { playRequested = true; null }.`when`(player).play()
    Mockito.doAnswer { playRequested = false; null }.`when`(player).pause()
    Mockito.doAnswer { invocation ->
      playRequested = invocation.getArgument(0)
      null
    }.`when`(player).setPlayWhenReady(Mockito.anyBoolean())

    Mockito.`when`(fileFactory.createDataSource()).thenReturn(Mockito.mock(DataSource::class.java))
    Mockito.`when`(contentFactory.createDataSource()).thenReturn(Mockito.mock(DataSource::class.java))
    wrapper = ExoPlayerWrapper(
      context = RuntimeEnvironment.getApplication(),
      kurobaSettings = settings,
      threadDownloadManager = Mockito.mock(ThreadDownloadManager::class.java),
      cachedHttpDataSourceFactory = Mockito.mock(DataSource.Factory::class.java),
      fileDataSourceFactory = fileFactory,
      contentDataSourceFactory = contentFactory,
      mediaViewContract = Mockito.mock(MediaViewContract::class.java),
      onAudioDetected = {},
      onPlaybackEnded = { behavior -> completions.add(behavior) }
    )

    // Replace only the decoder boundary. Exercise the real wrapper's preparation and lifecycle.
    ExoPlayerWrapper::class.java.getDeclaredField("actualExoPlayer\$delegate").apply {
      isAccessible = true
      set(wrapper, lazyOf(player))
    }
  }

  @After
  fun tearDown() {
    wrapper.release()
    Dispatchers.resetMain()
  }

  @Test
  fun `paused video still reports completion after revisit and direct play`() = runTest {
    prepareVideo()
    wrapper.start()
    wrapper.pause()
    wrapper.deactivate()

    // The view restores a paused page with preload and seek, without calling wrapper.start().
    prepareVideo()
    wrapper.seekTo(0, 1000L)
    assertFalse(playRequested)

    // The actual view controls and double-tap gesture play the underlying player directly.
    wrapper.actualExoPlayer.play()
    finishPlayback()

    assertEquals(listOf(VideoEndBehavior.AutoAdvance), completions)
  }

  @Test
  fun `end behavior changes apply to the current player without resuming a paused video`() = runTest {
    prepareVideo()
    wrapper.start()
    wrapper.onVideoEndBehaviorChanged(VideoEndBehavior.Loop)
    Mockito.verify(player).setRepeatMode(Player.REPEAT_MODE_ALL)
    wrapper.pause()
    Mockito.clearInvocations(player)

    wrapper.onVideoEndBehaviorChanged(VideoEndBehavior.Stop)
    Mockito.verify(player).setRepeatMode(Player.REPEAT_MODE_OFF)
    assertFalse(playRequested)
    player.play()
    finishPlayback()
    assertEquals(listOf(VideoEndBehavior.Stop), completions)

    wrapper.onVideoEndBehaviorChanged(VideoEndBehavior.AutoAdvance)
    dispatchPlaybackState(Player.STATE_READY)
    finishPlayback()
    assertEquals(listOf(VideoEndBehavior.Stop, VideoEndBehavior.AutoAdvance), completions)
  }

  @Test
  fun `inactive page leaves a reused player's repeat mode alone`() = runTest {
    prepareVideo()
    wrapper.deactivate()
    Mockito.clearInvocations(player)
    wrapper.onVideoEndBehaviorChanged(VideoEndBehavior.Loop)
    Mockito.verify(player, Mockito.never()).setRepeatMode(Mockito.anyInt())
  }

  @Test
  fun `released wrapper cannot handle completion from a reused player`() = runTest {
    prepareVideo()
    wrapper.start()
    wrapper.release()
    finishPlayback()

    assertEquals(emptyList<VideoEndBehavior>(), completions)
  }

  @Test
  fun `repeated preparation registers completion listener once`() = runTest {
    prepareVideo()
    prepareVideo()
    finishPlayback()

    assertEquals(listOf(VideoEndBehavior.AutoAdvance), completions)
  }

  @Test
  fun `content URI uses the content resolver without losing the provider or document id`() = runTest {
    val location = MediaLocation.Local("content://provider/document/folder%2Fclip.webm", isUri = true)
    prepareVideo(location)
    createMediaPeriod(location)
    Mockito.verify(contentFactory).createDataSource()
    Mockito.verifyNoInteractions(fileFactory)
  }

  @Test
  fun `local path still uses the file reader`() = runTest {
    val location = MediaLocation.Local("/test.webm", isUri = false)
    prepareVideo(location)
    createMediaPeriod(location)
    Mockito.verify(fileFactory).createDataSource()
    Mockito.verifyNoInteractions(contentFactory)
  }

  private fun createMediaPeriod(location: MediaLocation.Local) {
    val captor = ArgumentCaptor.forClass(MediaSource::class.java)
    Mockito.verify(player).setMediaSource(captor.capture())
    val source = captor.value
    assertEquals(location.path, source.mediaItem.localConfiguration?.uri.toString())
    val caller = MediaSource.MediaSourceCaller { _, _ -> }
    source.prepareSource(caller, null, PlayerId.UNSET)
    try {
      val period = source.createPeriod(MediaSource.MediaPeriodId(Any()), DefaultAllocator(true, 1024), 0L)
      source.releasePeriod(period)
    } finally {
      source.releaseSource(caller)
    }
  }

  @Test
  fun `reloading the same video waits for a fresh first frame`() = runTest {
    val location = MediaLocation.Local("/test.webm", isUri = false)
    Mockito.`when`(player.videoFormat).thenReturn(Format.Builder().build())
    prepareVideo(location)
    listeners.toList().forEach { it.onRenderedFirstFrame() }
    try {
      wrapper.startAndAwaitFirstFrame()
      prepareVideo(location)
      val playback = async(start = CoroutineStart.UNDISPATCHED) { wrapper.startAndAwaitFirstFrame() }
      assertFalse(playback.isCompleted)
      listeners.toList().forEach { it.onRenderedFirstFrame() }
      playback.await()
    } finally {
      wrapper.deactivate()
    }
  }

  private suspend fun prepareVideo(
    location: MediaLocation.Local = MediaLocation.Local("/test.webm", isUri = false)
  ) = coroutineScope {
    val preload = async(start = CoroutineStart.UNDISPATCHED) {
      wrapper.preload(
        viewableMedia = Mockito.mock(ViewableMedia.Video::class.java),
        mediaLocation = location,
        prevPosition = 1000L,
        prevWindowIndex = 0
      )
    }

    dispatchPlaybackState(Player.STATE_READY)
    preload.await()
  }

  private fun finishPlayback() {
    dispatchPlaybackState(Player.STATE_ENDED)
  }

  private fun dispatchPlaybackState(state: Int) {
    listeners.toList().forEach { listener -> listener.onPlaybackStateChanged(state) }
  }
}
