/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.fresco.vito.core.impl

import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.facebook.common.references.CloseableReference
import com.facebook.datasource.AbstractDataSource
import com.facebook.fresco.vito.core.DefaultFrescoVitoConfig
import com.facebook.fresco.vito.core.VitoImagePipeline
import com.facebook.fresco.vito.core.VitoImageRequest
import com.facebook.fresco.vito.core.VitoImageRequestStabilizer
import com.facebook.fresco.vito.listener.BaseImageListener
import com.facebook.fresco.vito.options.ImageOptions
import com.facebook.fresco.vito.source.ImageSourceProvider
import com.facebook.imagepipeline.image.CloseableImage
import com.facebook.imagepipeline.image.ImageInfo
import java.util.concurrent.Executor
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper

/**
 * [FrescoVitoConfig.imageRequestStabilizer] in [FrescoController2Impl]: an unequal request the
 * stabilizer keeps counts as the image the drawable already loads.
 */
@RunWith(RobolectricTestRunner::class)
class FrescoController2ImplRequestStabilizerTest {

  private val events = mutableListOf<String>()
  private val dataSources = mutableListOf<TestImageDataSource>()
  private val images = mutableListOf<CloseableReference<CloseableImage>>()
  private val stabilizerCalls = mutableListOf<Pair<VitoImageRequest, VitoImageRequest>>()
  private var keepCurrent = true
  private lateinit var mainLooper: ShadowLooper
  private lateinit var drawable: FrescoDrawable2Impl
  private val requestA = request(URI_A)
  private val requestRefreshed = request(URI_A_REFRESHED)

  private val stabilizer = VitoImageRequestStabilizer { current, next ->
    stabilizerCalls.add(current to next)
    keepCurrent
  }

  @Before
  fun setup() {
    mainLooper = shadowOf(Looper.getMainLooper())
    mainLooper.pause()
  }

  @After
  fun tearDown() {
    if (::drawable.isInitialized) {
      drawable.close()
    }
    dataSources.forEach { it.close() }
    images.forEach { it.close() }
    mainLooper.runToEndOfTasks()
  }

  @Test
  fun testFetch_whenLoadingAndStabilizerKeeps_thenLoadContinues() {
    for (useSmartPropertyDiffing in listOf(false, true)) {
      reset()
      val controller = createController(useSmartPropertyDiffing = useSmartPropertyDiffing)
      fetch(controller, requestA, "A")
      fetch(controller, requestRefreshed, "A2")
      mainLooper.runToEndOfTasks()

      val arm = "useSmartPropertyDiffing=$useSmartPropertyDiffing"
      // Like an equal request: no new submit, and the current listener keeps the load.
      assertThat(events).describedAs(arm).containsExactly("A:submit")
      assertThat(dataSources).describedAs(arm).hasSize(1)
      assertThat(dataSources[0].isClosed).describedAs(arm).isFalse()
      assertThat(drawable.imageRequest).describedAs(arm).isSameAs(requestA)
      assertThat(stabilizerCalls).describedAs(arm).containsExactly(requestA to requestRefreshed)
    }
  }

  @Test
  fun testFetch_whenPendingDelayedReleaseAndStabilizerKeeps_thenReleaseIsCancelled() {
    val controller = createController()
    fetch(controller, requestA, "A")
    controller.releaseDelayed(drawable)
    fetch(controller, requestRefreshed, "A2")
    mainLooper.runToEndOfTasks()

    assertThat(dataSources).hasSize(1)
    assertThat(dataSources[0].isClosed).isFalse()
    assertThat(dataSources[0].complete(newImage())).isTrue()
    mainLooper.runToEndOfTasks()
    assertThat(drawable.hasImage()).isTrue()
  }

  @Test
  fun testFetch_whenCompletedAndStabilizerKeeps_thenNoReload() {
    val controller = createController()
    fetch(controller, requestA, "A")
    assertThat(dataSources[0].complete(newImage())).isTrue()
    mainLooper.runToEndOfTasks()

    fetch(controller, requestRefreshed, "A2")
    mainLooper.runToEndOfTasks()

    assertThat(dataSources).hasSize(1)
    assertThat(drawable.hasImage()).isTrue()
    assertThat(drawable.imageRequest).isSameAs(requestA)
  }

  @Test
  fun testFetch_whenTheLoadFailed_thenStabilizerIsNotAskedAndTheNewRequestLoads() {
    val controller = createController()
    fetch(controller, requestA, "A")
    assertThat(dataSources[0].fail()).isTrue()
    mainLooper.runToEndOfTasks()

    fetch(controller, requestRefreshed, "A2")
    mainLooper.runToEndOfTasks()

    assertThat(stabilizerCalls).isEmpty()
    assertThat(dataSources).hasSize(2)
    assertThat(drawable.imageRequest).isSameAs(requestRefreshed)
  }

  @Test
  fun testFetch_whenAKeptLoadFailsLater_thenRetriesOnceWithTheNewestKeptRequest() {
    val requestRefreshedAgain = request(URI_A_REFRESHED_AGAIN)
    val controller = createController()
    fetch(controller, requestA, "A")
    fetch(controller, requestRefreshed, "A2")
    fetch(controller, requestRefreshedAgain, "A3")
    mainLooper.runToEndOfTasks()
    assertThat(dataSources).hasSize(1)

    assertThat(dataSources[0].fail()).isTrue()
    mainLooper.runToEndOfTasks()

    assertThat(events).containsExactly("A:submit", "A:failure", "A3:submit")
    assertThat(dataSources).hasSize(2)
    assertThat(drawable.imageRequest).isSameAs(requestRefreshedAgain)

    // Once: a failure of the retry itself doesn't fetch again.
    assertThat(dataSources[1].fail()).isTrue()
    mainLooper.runToEndOfTasks()
    assertThat(dataSources).hasSize(2)
  }

  @Test
  fun testFetch_whenTheLoadFailsWithNothingKept_thenNoRetry() {
    for (withStabilizer in listOf(true, false)) {
      reset()
      val controller = createController(withStabilizer = withStabilizer)
      fetch(controller, requestA, "A")
      assertThat(dataSources[0].fail()).isTrue()
      mainLooper.runToEndOfTasks()

      assertThat(dataSources).describedAs("withStabilizer=$withStabilizer").hasSize(1)
    }
  }

  @Test
  fun testFetch_whenReleasedAfterAKeep_thenNoRetry() {
    val controller = createController()
    fetch(controller, requestA, "A")
    fetch(controller, requestRefreshed, "A2")
    drawable.close()
    dataSources[0].fail()
    mainLooper.runToEndOfTasks()

    assertThat(dataSources).hasSize(1)
  }

  @Test
  fun testFetch_whenAReleaseIsPendingAfterAKeep_thenAFailureDoesNotRetry() {
    for (release in listOf("delayed", "nextFrame")) {
      reset()
      val controller = createController()
      fetch(controller, requestA, "A")
      fetch(controller, requestRefreshed, "A2")
      if (release == "delayed") controller.releaseDelayed(drawable)
      else controller.releaseNextFrame(drawable)

      dataSources[0].fail()
      mainLooper.runToEndOfTasks()

      assertThat(dataSources).describedAs(release).hasSize(1)
      assertThat(drawable.retryWithKeptRequest == null).describedAs(release).isTrue()
    }
  }

  @Test
  fun testFetch_whenAKeptLoadSucceeds_thenNoRetry() {
    val controller = createController()
    fetch(controller, requestA, "A")
    fetch(controller, requestRefreshed, "A2")
    assertThat(dataSources[0].complete(newImage())).isTrue()
    mainLooper.runToEndOfTasks()

    assertThat(dataSources).hasSize(1)
    assertThat(drawable.retryWithKeptRequest != null).isTrue()
    drawable.close()
    assertThat(drawable.retryWithKeptRequest == null).isTrue()
  }

  @Test
  fun testFetch_whenTheLoadFinishedWithoutAnImage_thenTheNewRequestLoads() {
    val controller = createController()
    fetch(controller, requestA, "A")
    assertThat(dataSources[0].finishWithoutResult()).isTrue()
    mainLooper.runToEndOfTasks()

    fetch(controller, requestRefreshed, "A2")
    mainLooper.runToEndOfTasks()

    assertThat(stabilizerCalls).isEmpty()
    assertThat(dataSources).hasSize(2)
  }

  @Test
  fun testFetch_whenStabilizerRejects_thenReloads() {
    keepCurrent = false
    val controller = createController()
    fetch(controller, requestA, "A")
    fetch(controller, requestRefreshed, "A2")
    mainLooper.runToEndOfTasks()

    assertThat(dataSources).hasSize(2)
    assertThat(dataSources[0].isClosed).isTrue()
    assertThat(drawable.imageRequest).isSameAs(requestRefreshed)
  }

  @Test
  fun testFetch_whenNoStabilizer_thenReloads() {
    val controller = createController(withStabilizer = false)
    fetch(controller, requestA, "A")
    fetch(controller, requestRefreshed, "A2")
    mainLooper.runToEndOfTasks()

    assertThat(dataSources).hasSize(2)
    assertThat(drawable.imageRequest).isSameAs(requestRefreshed)
  }

  @Test
  fun testFetch_whenEqualRequest_thenStabilizerIsNotAsked() {
    val controller = createController()
    fetch(controller, requestA, "A")
    fetch(controller, request(URI_A), "A2")
    mainLooper.runToEndOfTasks()

    assertThat(dataSources).hasSize(1)
    assertThat(stabilizerCalls).isEmpty()
  }

  @Test
  fun testFetch_whenForceReload_thenStabilizerIsNotAsked() {
    val controller = createController()
    fetch(controller, requestA, "A")
    drawable.forceReloadIfImageAlreadySet = true
    fetch(controller, requestRefreshed, "A2")
    mainLooper.runToEndOfTasks()

    assertThat(dataSources).hasSize(2)
    assertThat(stabilizerCalls).isEmpty()
  }

  @Test
  fun testFetch_whenNothingSubmitted_thenStabilizerIsNotAsked() {
    val controller = createController()
    fetch(controller, requestA, "A")
    controller.releaseImmediately(drawable)
    fetch(controller, requestRefreshed, "A2")
    mainLooper.runToEndOfTasks()

    assertThat(dataSources).hasSize(2)
    assertThat(stabilizerCalls).isEmpty()
  }

  /**
   * `VitoView` skips its release exactly when [FrescoController2Impl.keepsCurrentRequest] is true
   * (see `VitoViewImpl2RequestStabilizerTest`). This checks, over a matrix of drawable states, that
   * it is true exactly when [FrescoController2Impl.fetch] then keeps the current request.
   */
  @Test
  fun testKeepsCurrentRequest_matchesWhatFetchDoes_forEveryState() {
    val emptyNext = VitoImageRequest(
        resources = Resources.getSystem(),
        imageSource = ImageSourceProvider.emptySource(),
        imageOptions = ImageOptions.defaults(),
        finalImageRequest = null,
        finalImageCacheKey = null,
    )
    val states = listOf<Triple<String, Boolean, (FrescoController2Impl) -> VitoImageRequest>>(
        Triple("loading", true, { requestRefreshed }),
        Triple(
            "completed",
            true,
            {
              dataSources[0].complete(newImage())
              mainLooper.runToEndOfTasks()
              requestRefreshed
            },
        ),
        Triple(
            "failed",
            true,
            {
              dataSources[0].fail()
              mainLooper.runToEndOfTasks()
              requestRefreshed
            },
        ),
        Triple(
            "finished empty",
            true,
            {
              dataSources[0].finishWithoutResult()
              mainLooper.runToEndOfTasks()
              requestRefreshed
            },
        ),
        Triple(
            "closed in flight",
            true,
            {
              dataSources[0].close()
              requestRefreshed
            },
        ),
        Triple(
            "released",
            true,
            { controller ->
              controller.releaseImmediately(drawable)
              requestRefreshed
            },
        ),
        Triple(
            "force reload",
            true,
            {
              drawable.forceReloadIfImageAlreadySet = true
              requestRefreshed
            },
        ),
        Triple("empty next request", true, { emptyNext }),
        Triple("stabilizer rejects", false, { requestRefreshed }),
    )
    for (withStabilizer in listOf(true, false)) {
      for ((name, stabilizerKeeps, setUp) in states) {
        reset()
        keepCurrent = stabilizerKeeps
        val controller = createController(withStabilizer = withStabilizer)
        fetch(controller, requestA, "A")
        val next = setUp(controller)
        val current = drawable.imageRequest
        val sourcesBefore = dataSources.size

        val vitoViewSkipsRelease = controller.keepsCurrentRequest(drawable, next)
        fetch(controller, next, "A2")
        mainLooper.runToEndOfTasks()
        val kept =
            current != null &&
                drawable.imageRequest === current &&
                dataSources.size == sourcesBefore

        assertThat(vitoViewSkipsRelease)
            .describedAs("$name, stabilizer=$withStabilizer")
            .isEqualTo(kept)
        if (withStabilizer && (name == "loading" || name == "completed")) {
          assertThat(kept).describedAs("$name keeps").isTrue()
        }
        keepCurrent = true
      }
    }
  }

  private fun reset() {
    if (::drawable.isInitialized) {
      drawable.close()
    }
    dataSources.forEach { it.close() }
    dataSources.clear()
    mainLooper.runToEndOfTasks()
    events.clear()
    stabilizerCalls.clear()
  }

  private fun createController(
      withStabilizer: Boolean = true,
      useSmartPropertyDiffing: Boolean = false,
  ): FrescoController2Impl {
    val pipeline = mock<VitoImagePipeline>()
    whenever(pipeline.getCachedImage(any())).thenReturn(null)
    whenever(pipeline.fetchDecodedImage(any(), anyOrNull(), anyOrNull(), any(), anyOrNull()))
        .thenAnswer { TestImageDataSource().also { dataSources.add(it) } }
    val hierarcher = mock<Hierarcher>()
    whenever(hierarcher.buildErrorDrawable(any(), any())).thenReturn(null)
    val controller = FrescoController2Impl(
        config =
            object : DefaultFrescoVitoConfig() {
              override fun useSmartPropertyDiffing(): Boolean = useSmartPropertyDiffing

              override fun imageRequestStabilizer(): VitoImageRequestStabilizer? =
                  if (withStabilizer) stabilizer else null
            },
        hierarcher = hierarcher,
        lightweightBackgroundThreadExecutor = Executor { it.run() },
        uiThreadExecutor = Executor { Handler(Looper.getMainLooper()).post(it) },
        imagePipeline = pipeline,
        globalImageListener = null,
        debugOverlayFactory = mock(),
        imagePerfListenerSupplier = null,
        vitoImagePerfListener = BaseVitoImagePerfListener(),
    )
    drawable = controller.createDrawable("unit-test")
    return controller
  }

  private fun fetch(controller: FrescoController2Impl, request: VitoImageRequest, tag: String) {
    controller.fetch(
        drawable = drawable,
        imageRequest = request,
        callerContext = "FrescoController2ImplRequestStabilizerTest",
        contextChain = null,
        listener = RecordingImageListener(tag),
        perfDataListener = null,
        onFadeListener = null,
        viewportDimensions = null,
        vitoImageRequestListener = null,
    )
  }

  private fun newImage(): CloseableReference<CloseableImage> =
      CloseableReference.of<CloseableImage>(FrescoDrawable2ImplTest.DummyCloseableImage()).also {
        images.add(it)
      }

  private inner class RecordingImageListener(private val tag: String) : BaseImageListener() {
    override fun onSubmit(id: Long, callerContext: Any?) {
      events.add("$tag:submit")
    }

    override fun onFinalImageSet(
        id: Long,
        imageOrigin: Int,
        imageInfo: ImageInfo?,
        drawable: Drawable?,
    ) {
      events.add("$tag:final")
    }

    override fun onFailure(id: Long, error: Drawable?, throwable: Throwable?) {
      events.add("$tag:failure")
    }

    override fun onRelease(id: Long) {
      events.add("$tag:release")
    }
  }

  private class TestImageDataSource : AbstractDataSource<CloseableReference<CloseableImage>>() {
    fun complete(ref: CloseableReference<CloseableImage>): Boolean =
        setResult(ref.clone(), true, null)

    fun fail(): Boolean = setFailure(RuntimeException("test failure"))

    fun finishWithoutResult(): Boolean = setResult(null, true, null)

    override fun getResult(): CloseableReference<CloseableImage>? =
        CloseableReference.cloneOrNull(super.getResult())

    override fun closeResult(result: CloseableReference<CloseableImage>?) {
      CloseableReference.closeSafely(result)
    }
  }

  private fun request(uri: String): VitoImageRequest = VitoImageRequest(
      resources = Resources.getSystem(),
      imageSource = ImageSourceProvider.forUri(Uri.parse(uri)),
      imageOptions = ImageOptions.defaults(),
      finalImageRequest = null,
      finalImageCacheKey = null,
  )

  private companion object {
    const val URI_A = "https://example.com/a.jpg?sig=1"
    const val URI_A_REFRESHED = "https://example.com/a.jpg?sig=2"
    const val URI_A_REFRESHED_AGAIN = "https://example.com/a.jpg?sig=3"
  }
}
