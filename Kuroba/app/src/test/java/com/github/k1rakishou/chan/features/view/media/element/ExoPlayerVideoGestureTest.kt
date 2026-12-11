package com.github.k1rakishou.chan.features.view.media.element

import android.app.Application
import android.view.MotionEvent
import android.view.View
import androidx.media3.common.Player
import com.github.k1rakishou.chan.features.view.media.helper.ExoPlayerCustomPlayerView
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [28])
class ExoPlayerVideoGestureTest {
  private val player = Mockito.mock(Player::class.java)
  private val videoView = Mockito.mock(ExoPlayerCustomPlayerView::class.java)
  private val listener = ExoPlayerVideoMediaView.GestureDetectorListener(
    thumbnailMediaView = Mockito.mock(ThumbnailMediaView::class.java),
    actualVideoView = videoView,
    mediaViewContract = Mockito.mock(MediaViewContract::class.java),
    tryPreloadingFunc = { false },
    onMediaLongClick = {}
  )

  @Before
  fun setUp() {
    Mockito.`when`(videoView.visibility).thenReturn(View.VISIBLE)
    Mockito.`when`(videoView.player).thenReturn(player)
    Mockito.`when`(player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)).thenReturn(true)
    Mockito.`when`(player.isCommandAvailable(Player.COMMAND_SEEK_TO_DEFAULT_POSITION)).thenReturn(true)
  }

  @Test
  fun `double tap replays a finished video even when play was still requested`() {
    Mockito.`when`(player.playbackState).thenReturn(Player.STATE_ENDED)
    Mockito.`when`(player.playWhenReady).thenReturn(true)

    doubleTap()

    val order = Mockito.inOrder(player)
    order.verify(player).seekToDefaultPosition()
    order.verify(player).play()
  }

  @Test
  fun `double tap pauses buffering video and resumes without seeking`() {
    Mockito.`when`(player.playbackState).thenReturn(Player.STATE_BUFFERING)
    Mockito.`when`(player.playWhenReady).thenReturn(true)
    doubleTap()
    Mockito.verify(player).pause()

    Mockito.`when`(player.playWhenReady).thenReturn(false)
    doubleTap()
    Mockito.verify(player).play()
    Mockito.verify(player, Mockito.never()).seekToDefaultPosition()
  }

  private fun doubleTap() {
    val event = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 0f, 0f, 0)
    try {
      assertTrue(listener.onDoubleTap(event))
    } finally {
      event.recycle()
    }
  }
}
