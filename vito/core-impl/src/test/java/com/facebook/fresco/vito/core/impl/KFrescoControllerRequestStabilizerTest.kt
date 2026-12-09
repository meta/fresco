/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.fresco.vito.core.impl

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import com.facebook.common.callercontext.ContextChain
import com.facebook.common.references.CloseableReference
import com.facebook.common.references.ResourceReleaser
import com.facebook.datasource.DataSource
import com.facebook.datasource.SimpleDataSource
import com.facebook.fresco.ui.common.ControllerListener2
import com.facebook.fresco.urimod.Dimensions
import com.facebook.fresco.urimod.FetchStrategy
import com.facebook.fresco.vito.core.BaseVitoImageRequestListener
import com.facebook.fresco.vito.core.DefaultFrescoVitoConfig
import com.facebook.fresco.vito.core.VitoImagePipeline
import com.facebook.fresco.vito.core.VitoImageRequest
import com.facebook.fresco.vito.core.VitoImageRequestStabilizer
import com.facebook.fresco.vito.listener.ImageListener
import com.facebook.fresco.vito.options.ImageOptions
import com.facebook.fresco.vito.source.ImageSource
import com.facebook.fresco.vito.source.ImageSourceProvider
import com.facebook.imagepipeline.image.CloseableImage
import com.facebook.imagepipeline.image.CloseableStaticBitmap
import com.facebook.imagepipeline.image.ImmutableQualityInfo
import com.facebook.imagepipeline.listener.RequestListener
import java.util.concurrent.Executor
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * [com.facebook.fresco.vito.core.FrescoVitoConfig.imageRequestStabilizer] in [KFrescoController].
 */
@RunWith(RobolectricTestRunner::class)
class KFrescoControllerRequestStabilizerTest {

  private val dataSources = mutableListOf<SimpleDataSource<CloseableReference<CloseableImage>>>()
  private val submitted = mutableListOf<VitoImageRequest>()
  private val stabilizerCalls = mutableListOf<Pair<VitoImageRequest, VitoImageRequest>>()
  private var keepCurrent = true
  private val requestA = request(URI_A)
  private val requestRefreshed = request(URI_A_REFRESHED)

  @Test
  fun testLoadingRequest_whenStabilizerKeeps_thenNoResubmit() {
    for (useSmartPropertyDiffing in listOf(false, true)) {
      dataSources.clear()
      submitted.clear()
      stabilizerCalls.clear()
      val controller = createController(useSmartPropertyDiffing = useSmartPropertyDiffing)
      val drawable: KFrescoVitoDrawable = controller.createDrawable()

      fetch(controller, drawable, requestA)
      fetch(controller, drawable, requestRefreshed)

      val arm = "useSmartPropertyDiffing=$useSmartPropertyDiffing"
      assertThat(submitted).describedAs(arm).containsExactly(requestA)
      assertThat(dataSources).describedAs(arm).hasSize(1)
      assertThat(dataSources[0].isClosed).describedAs(arm).isFalse()
      assertThat(drawable.imageRequest).describedAs(arm).isSameAs(requestA)
      assertThat(stabilizerCalls).describedAs(arm).containsExactly(requestA to requestRefreshed)
    }
  }

  @Test
  fun testFailedRequest_thenStabilizerIsNotAskedAndNewRequestLoads() {
    val controller = createController()
    val drawable: KFrescoVitoDrawable = controller.createDrawable()
    fetch(controller, drawable, requestA)
    dataSources[0].setFailure(RuntimeException("test failure"))

    fetch(controller, drawable, requestRefreshed)

    assertThat(stabilizerCalls).isEmpty()
    assertThat(submitted).containsExactly(requestA, requestRefreshed)
  }

  @Test
  fun testKeptLoadFailsLater_thenRetriesOnceWithTheNewestKeptRequest() {
    val requestRefreshedAgain = request(URI_A_REFRESHED_AGAIN)
    val controller = createController()
    val drawable: KFrescoVitoDrawable = controller.createDrawable()
    fetch(controller, drawable, requestA)
    fetch(controller, drawable, requestRefreshed)
    fetch(controller, drawable, requestRefreshedAgain)
    assertThat(submitted).containsExactly(requestA)

    dataSources[0].setFailure(RuntimeException("test failure"))

    assertThat(submitted).containsExactly(requestA, requestRefreshedAgain)
    assertThat(drawable.imageRequest).isSameAs(requestRefreshedAgain)

    // Once: a failure of the retry itself doesn't fetch again.
    dataSources[1].setFailure(RuntimeException("test failure"))
    assertThat(submitted).hasSize(2)
  }

  @Test
  fun testLoadFailsWithNothingKept_thenNoRetry() {
    for (withStabilizer in listOf(true, false)) {
      submitted.clear()
      val controller = createController(withStabilizer = withStabilizer)
      val drawable: KFrescoVitoDrawable = controller.createDrawable()
      fetch(controller, drawable, requestA)
      dataSources.last().setFailure(RuntimeException("test failure"))

      assertThat(submitted).describedAs("withStabilizer=$withStabilizer").containsExactly(requestA)
    }
  }

  @Test
  fun testReleaseScheduledAfterAKeep_thenAFailureDoesNotRetry() {
    for (release in listOf("delayed", "nextFrame")) {
      submitted.clear()
      val controller = createController()
      val drawable: KFrescoVitoDrawable = controller.createDrawable()
      fetch(controller, drawable, requestA)
      fetch(controller, drawable, requestRefreshed)
      if (release == "delayed") controller.releaseDelayed(drawable)
      else controller.releaseNextFrame(drawable)

      dataSources.last().setFailure(RuntimeException("test failure"))

      assertThat(submitted).describedAs(release).containsExactly(requestA)
    }
  }

  @Test
  fun testResetAfterAKeep_thenNoRetry() {
    val controller = createController()
    val drawable: KFrescoVitoDrawable = controller.createDrawable()
    fetch(controller, drawable, requestA)
    fetch(controller, drawable, requestRefreshed)
    assertThat(drawable.retryWithKeptRequest != null).isTrue()

    drawable.reset()

    assertThat(drawable.retryWithKeptRequest == null).isTrue()
  }

  @Test
  fun testClosedUnfinishedDataSource_thenStabilizerIsNotAskedAndNewRequestLoads() {
    val controller = createController()
    val drawable: KFrescoVitoDrawable = controller.createDrawable()
    fetch(controller, drawable, requestA)
    dataSources[0].close()

    fetch(controller, drawable, requestRefreshed)

    assertThat(stabilizerCalls).isEmpty()
    assertThat(submitted).containsExactly(requestA, requestRefreshed)
  }

  @Test
  fun testStabilizerRejects_thenNewRequestLoads() {
    keepCurrent = false
    val controller = createController()
    val drawable: KFrescoVitoDrawable = controller.createDrawable()

    fetch(controller, drawable, requestA)
    fetch(controller, drawable, requestRefreshed)

    assertThat(submitted).containsExactly(requestA, requestRefreshed)
    assertThat(dataSources[0].isClosed).isTrue()
    assertThat(drawable.imageRequest).isSameAs(requestRefreshed)
  }

  @Test
  fun testNoStabilizer_thenNewRequestLoads() {
    val controller = createController(withStabilizer = false)
    val drawable: KFrescoVitoDrawable = controller.createDrawable()

    fetch(controller, drawable, requestA)
    fetch(controller, drawable, requestRefreshed)

    assertThat(submitted).containsExactly(requestA, requestRefreshed)
  }

  @Test
  fun testEqualRequestOrFreshDrawable_thenStabilizerIsNotAsked() {
    val controller = createController()
    val drawable: KFrescoVitoDrawable = controller.createDrawable()

    fetch(controller, drawable, requestA)
    fetch(controller, drawable, request(URI_A))

    assertThat(stabilizerCalls).isEmpty()
    assertThat(submitted).containsExactly(requestA)
  }

  @Test
  fun testForceReload_thenStabilizerIsNotAsked() {
    val controller = createController()
    val drawable: KFrescoVitoDrawable = controller.createDrawable()
    fetch(controller, drawable, requestA)
    drawable.forceReloadIfImageAlreadySet = true

    fetch(controller, drawable, requestRefreshed)

    assertThat(stabilizerCalls).isEmpty()
    assertThat(submitted).containsExactly(requestA, requestRefreshed)
  }

  @Test
  fun testReleasedDrawable_thenStabilizerIsNotAsked() {
    val controller = createController()
    val drawable: KFrescoVitoDrawable = controller.createDrawable()
    fetch(controller, drawable, requestA)
    controller.releaseImmediately(drawable)

    fetch(controller, drawable, requestRefreshed)

    assertThat(stabilizerCalls).isEmpty()
    assertThat(submitted).containsExactly(requestA, requestRefreshed)
  }

  /**
   * `VitoView` skips its release exactly when [KFrescoController.keepsCurrentRequest] is true (see
   * `VitoViewImpl2RequestStabilizerTest`). This checks, over a matrix of drawable states, that it
   * is true exactly when [KFrescoController.fetch] then keeps the current request.
   */
  @Test
  fun testKeepsCurrentRequest_matchesWhatFetchDoes_forEveryState() {
    val emptyNext = VitoImageRequest(
        RuntimeEnvironment.getApplication().resources,
        ImageSourceProvider.emptySource(),
        ImageOptions.defaults(),
        finalImageRequest = null,
        finalImageCacheKey = null,
    )
    val states = listOf<
        Triple<String, Boolean, (KFrescoController, KFrescoVitoDrawable) -> VitoImageRequest>,
    >(
        Triple("loading", true, { _, _ -> requestRefreshed }),
        Triple(
            "completed",
            true,
            { _, _ ->
              dataSources[0].setResult(staticBitmap())
              requestRefreshed
            },
        ),
        Triple(
            "failed",
            true,
            { _, _ ->
              dataSources[0].setFailure(RuntimeException("test failure"))
              requestRefreshed
            },
        ),
        Triple(
            "released",
            true,
            { controller, drawable ->
              controller.releaseImmediately(drawable)
              requestRefreshed
            },
        ),
        Triple(
            "force reload",
            true,
            { _, drawable ->
              drawable.forceReloadIfImageAlreadySet = true
              requestRefreshed
            },
        ),
        Triple("empty next request", true, { _, _ -> emptyNext }),
        Triple("stabilizer rejects", false, { _, _ -> requestRefreshed }),
    )
    for (withStabilizer in listOf(true, false)) {
      for ((name, stabilizerKeeps, setUp) in states) {
        dataSources.clear()
        submitted.clear()
        keepCurrent = stabilizerKeeps
        val controller = createController(withStabilizer = withStabilizer)
        val drawable: KFrescoVitoDrawable = controller.createDrawable()
        fetch(controller, drawable, requestA)
        val next = setUp(controller, drawable)
        val current = drawable.imageRequest
        val submittedBefore = submitted.size

        val vitoViewSkipsRelease = controller.keepsCurrentRequest(drawable, next)
        fetch(controller, drawable, next)
        val kept =
            current != null &&
                drawable.imageRequest === current &&
                submitted.size == submittedBefore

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

  private fun staticBitmap(): CloseableReference<CloseableImage> =
      CloseableReference.of(
          CloseableStaticBitmap.of(
              Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888),
              ResourceReleaser<Bitmap> {},
              ImmutableQualityInfo.FULL_QUALITY,
              0,
          ),
      )

  private fun fetch(
      controller: KFrescoController,
      drawable: KFrescoVitoDrawable,
      request: VitoImageRequest,
      listener: ImageListener? = null,
  ) {
    controller.fetch(
        drawable,
        request,
        callerContext = "test",
        contextChain = null,
        listener = listener,
        onFadeListener = null,
        viewportDimensions = null,
        vitoImageRequestListener = null,
    )
  }

  private fun createController(
      withStabilizer: Boolean = true,
      useSmartPropertyDiffing: Boolean = false,
  ): KFrescoController {
    val stabilizer = VitoImageRequestStabilizer { current, next ->
      stabilizerCalls.add(current to next)
      keepCurrent
    }
    val pipeline =
        object : VitoImagePipeline {
          override fun createImageRequest(
              resources: Resources,
              imageSource: ImageSource,
              options: ImageOptions?,
              logWithHighSamplingRate: Boolean,
              viewport: Rect?,
              callerContext: Any?,
              contextChain: ContextChain?,
              fetchStrategy: FetchStrategy?,
          ): VitoImageRequest = throw UnsupportedOperationException()

          override fun getCachedImage(
              imageRequest: VitoImageRequest,
          ): CloseableReference<CloseableImage>? = null

          override fun fetchDecodedImage(
              imageRequest: VitoImageRequest,
              callerContext: Any?,
              requestListener: RequestListener?,
              uiComponentId: Long,
              viewport: Dimensions?,
          ): DataSource<CloseableReference<CloseableImage>> =
              SimpleDataSource.create<CloseableReference<CloseableImage>>().also {
                dataSources.add(it)
              }

          override fun isInDiskCacheSync(imageRequest: VitoImageRequest): Boolean = false
        }
    val controller = KFrescoController(
        object : DefaultFrescoVitoConfig() {
          override fun useSmartPropertyDiffing(): Boolean = useSmartPropertyDiffing

          override fun imageRequestStabilizer(): VitoImageRequestStabilizer? =
              if (withStabilizer) stabilizer else null
        },
        pipeline,
        Executor { it.run() },
        Executor { it.run() },
    )
    controller.globalImageRequestListener =
        object : BaseVitoImageRequestListener() {
          override fun onSubmit(
              id: Long,
              imageRequest: VitoImageRequest,
              callerContext: Any?,
              extras: ControllerListener2.Extras?,
          ) {
            submitted.add(imageRequest)
          }
        }
    return controller
  }

  private fun request(uri: String): VitoImageRequest = VitoImageRequest(
      RuntimeEnvironment.getApplication().resources,
      ImageSourceProvider.forUri(Uri.parse(uri)),
      ImageOptions.defaults(),
      finalImageRequest = null,
      finalImageCacheKey = null,
  )

  private companion object {
    const val URI_A = "https://example.com/a.jpg?sig=1"
    const val URI_A_REFRESHED = "https://example.com/a.jpg?sig=2"
    const val URI_A_REFRESHED_AGAIN = "https://example.com/a.jpg?sig=3"
  }
}
