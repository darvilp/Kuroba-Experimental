package com.github.k1rakishou.chan.features.view.media

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.text.SpannableString
import android.webkit.MimeTypeMap
import androidx.lifecycle.SavedStateHandle
import com.github.k1rakishou.chan.core.manager.ChanThreadManager
import com.github.k1rakishou.chan.core.manager.ReplyManager
import com.github.k1rakishou.chan.core.repository.CurrentlyDisplayedCatalogPostsRepository
import com.github.k1rakishou.chan.core.usecase.FilterOutHiddenImagesUseCase
import com.github.k1rakishou.chan.features.view.media.element.MediaView
import com.github.k1rakishou.chan.ui.helper.FileHelper
import com.github.k1rakishou.chan.ui.helper.FileMimeType
import com.github.k1rakishou.common.ModularResult
import com.github.k1rakishou.v2.KurobaSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowMimeTypeMap

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = Application::class, sdk = [28])
class MixedMediaTest {
  private val fileHelper = Mockito.mock(FileHelper::class.java)

  @Test
  fun `shared URL uses the extension of the path and keeps the full playback URL`() = runBlocking {
    val mimeTypes = Shadow.extract<ShadowMimeTypeMap>(MimeTypeMap.getSingleton())
    mimeTypes.addExtensionMimeTypeMapping("webm", "video/webm")
    val url = "https://example.org/movie.webm?token=12345#section"
    val location = requireNotNull(sharedLocation("  $url\n"))
    assertEquals(MediaLocation.Remote(url), location)
    val media = showMedia(location)
    assertTrue(media is ViewableMedia.Video)
    assertEquals("webm", media.viewableMediaMeta.extension)
    assertEquals(location, media.mediaLocation)
  }

  @Test
  fun `formatted document share keeps the provider URI for the GIF decoder`() = runBlocking {
    val uri = Uri.parse("content://media/external/images/media/82")
    val location = sharedLocation(SpannableString("  $uri\n")) as MediaLocation.Local
    Mockito.`when`(fileHelper.getFileMimeType(uri))
      .thenReturn(ModularResult.Value(FileMimeType("image/gif")))
    assertTrue(showMedia(location) is ViewableMedia.Gif)
    assertEquals(MediaView.FilePath.UriPath(uri), MediaView.FilePath.fromLocal(location))
  }

  @Test
  fun `file shares are decoded once and raw file paths stay literal`() {
    val file = sharedLocation("file:///sdcard/test%20file.gif") as MediaLocation.Local
    assertEquals(MediaView.FilePath.JavaPath("/sdcard/test file.gif"), MediaView.FilePath.fromLocal(file))
    val raw = MediaLocation.Local("/sdcard/photo%20.gif", isUri = false)
    assertEquals(MediaView.FilePath.JavaPath(raw.path), MediaView.FilePath.fromLocal(raw))
  }

  @Test
  fun `shared document without a file extension uses its provider type`() = runBlocking {
    val location = MediaLocation.Local("content://media/external/video/media/42", isUri = true)
    Mockito.`when`(fileHelper.getFileMimeType(Uri.parse(location.path)))
      .thenReturn(ModularResult.Value(FileMimeType("video/webm")))
    val media = showMedia(location)
    assertTrue(media is ViewableMedia.Video)
    assertEquals(location, media.mediaLocation)
  }

  @Test
  fun `inaccessible document with no extension stays unsupported`() = runBlocking {
    val location = MediaLocation.Local("content://media/external/video/media/42", isUri = true)
    Mockito.`when`(fileHelper.getFileMimeType(Uri.parse(location.path)))
      .thenReturn(ModularResult.Error(SecurityException()))
    assertTrue(showMedia(location) is ViewableMedia.Unsupported)
  }

  @Test
  fun `only a recreated viewer restores a surviving selection after the list changes`() = runBlocking {
    val viewModel = createViewModel()
    val first = MediaLocation.Remote("https://example.org/one.webm")
    val second = MediaLocation.Remote("https://example.org/two.webm")
    val third = MediaLocation.Remote("https://example.org/three.webm")

    suspend fun open(fresh: Boolean, vararg items: MediaLocation): Int {
      val holder = ViewableMediaParcelableHolder.MixedMediaParcelableHolder(items.toList())
      assertTrue(viewModel.showMedia(isNotActivityRecreation = fresh, viewableMediaParcelableHolder = holder))
      return requireNotNull(viewModel.mediaViewerState.value).initialPagerIndex
    }

    assertEquals(0, open(true, first, second, third))
    viewModel.updateLastViewedIndex(2)
    assertEquals(1, open(false, second, third))
    assertEquals(0, open(false, second))
    viewModel.updateLastViewedIndex(0)
    assertEquals(0, open(true, first, second))
  }

  private fun sharedLocation(text: CharSequence): MediaLocation? {
    return Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, text).sharedMediaLocation()
  }

  private suspend fun showMedia(location: MediaLocation): ViewableMedia {
    val viewModel = createViewModel()
    val holder = ViewableMediaParcelableHolder.MixedMediaParcelableHolder(listOf(location))
    assertTrue(viewModel.showMedia(isNotActivityRecreation = true, viewableMediaParcelableHolder = holder))
    return requireNotNull(viewModel.mediaViewerState.value).loadedMedia.single()
  }

  private suspend fun createViewModel(): MediaViewerControllerViewModel {
    val settings = Mockito.mock(KurobaSettings::class.java, Mockito.RETURNS_DEEP_STUBS)
    Mockito.`when`(settings.application.mediaViewerOffscreenPagesCount()).thenReturn(1)
    Mockito.`when`(settings.application.videoDefaultMuted.read()).thenReturn(false)
    Mockito.`when`(settings.application.mediaViewerSoundPostsEnabled.read()).thenReturn(false)
    return MediaViewerControllerViewModel(
      savedStateHandle = SavedStateHandle(),
      kurobaSettings = settings,
      chanThreadManager = Mockito.mock(ChanThreadManager::class.java),
      filterOutHiddenImagesUseCase = Mockito.mock(FilterOutHiddenImagesUseCase::class.java),
      replyManager = Mockito.mock(ReplyManager::class.java),
      fileHelper = fileHelper,
      currentlyDisplayedCatalogPostsRepository = Mockito.mock(CurrentlyDisplayedCatalogPostsRepository::class.java)
    )
  }
}
