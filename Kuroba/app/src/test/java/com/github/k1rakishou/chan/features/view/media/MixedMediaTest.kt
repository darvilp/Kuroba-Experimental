package com.github.k1rakishou.chan.features.view.media

import android.app.Application
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.lifecycle.SavedStateHandle
import com.github.k1rakishou.chan.core.manager.ChanThreadManager
import com.github.k1rakishou.chan.core.manager.ReplyManager
import com.github.k1rakishou.chan.core.repository.CurrentlyDisplayedCatalogPostsRepository
import com.github.k1rakishou.chan.core.usecase.FilterOutHiddenImagesUseCase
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
    val location = MediaLocation.Remote("https://example.org/movie.webm?token=12345#section")
    val media = showMedia(location)
    assertTrue(media is ViewableMedia.Video)
    assertEquals("webm", media.viewableMediaMeta.extension)
    assertEquals(location, media.mediaLocation)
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

  private suspend fun showMedia(location: MediaLocation): ViewableMedia {
    val settings = Mockito.mock(KurobaSettings::class.java, Mockito.RETURNS_DEEP_STUBS)
    Mockito.`when`(settings.application.mediaViewerOffscreenPagesCount()).thenReturn(1)
    Mockito.`when`(settings.application.videoDefaultMuted.read()).thenReturn(false)
    Mockito.`when`(settings.application.mediaViewerSoundPostsEnabled.read()).thenReturn(false)
    val viewModel = MediaViewerControllerViewModel(
      savedStateHandle = SavedStateHandle(),
      kurobaSettings = settings,
      chanThreadManager = Mockito.mock(ChanThreadManager::class.java),
      filterOutHiddenImagesUseCase = Mockito.mock(FilterOutHiddenImagesUseCase::class.java),
      replyManager = Mockito.mock(ReplyManager::class.java),
      fileHelper = fileHelper,
      currentlyDisplayedCatalogPostsRepository = Mockito.mock(CurrentlyDisplayedCatalogPostsRepository::class.java)
    )
    val holder = ViewableMediaParcelableHolder.MixedMediaParcelableHolder(listOf(location))
    assertTrue(viewModel.showMedia(isNotActivityRecreation = true, viewableMediaParcelableHolder = holder))
    return requireNotNull(viewModel.mediaViewerState.value).loadedMedia.single()
  }
}
