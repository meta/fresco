/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.debug

import android.app.Activity
import android.graphics.Bitmap
import android.net.Uri
import com.facebook.cache.common.CacheKey
import com.facebook.cache.common.CacheKeyUtil
import com.facebook.cache.common.DebuggingCacheKey
import com.facebook.cache.common.SimpleCacheKey
import com.facebook.fresco.ui.common.ImageLoadStatus
import com.facebook.fresco.ui.common.ImagePerfState
import com.facebook.fresco.ui.common.ImageRenderingInfra
import com.facebook.imagepipeline.cache.DefaultCacheKeyFactory
import com.facebook.imagepipeline.common.ImageDecodeOptions
import com.facebook.imagepipeline.request.BasePostprocessor
import com.facebook.imagepipeline.request.ImageRequest
import com.facebook.imagepipeline.request.ImageRequestBuilder
import com.facebook.imagepipeline.transformation.BitmapTransformation
import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FlipperImageTrackerTest {
  private val tracker = FlipperImageTracker()
  private val key = SimpleCacheKey("normalized")
  private val source = Uri.parse("https://example.org/image?original")
  private val collected = ReferenceQueue<Any>()

  @Test
  fun `tracking without a completion releases the postprocessor owner but keeps the original URI and IDs`() {
    val owner = trackWithPostprocessor()
    val data = requireNotNull(tracker.getImageDebugData(key))

    assertCollected(owner)

    assertNull(data.imageRequest)
    assertEquals(source.toString(), tracker.getUriString(key))
    assertSame(data, tracker.getDebugDataForRequestId("first"))
    assertSame(data, tracker.getDebugDataForResourceId(CacheKeyUtil.getFirstResourceId(key)))
    assertEquals(key, tracker.getCacheKey(data.uniqueId))

    val next = request()
    tracker.trackImage(next, key)
    tracker.trackImageRequest(next, "next")
    assertNotSame(data, tracker.getImageDebugData(key))
    assertSame(next, tracker.getDebugDataForRequestId("next")?.imageRequest)
    assertSame(data, tracker.getDebugDataForRequestId("first"))
  }

  @Test
  fun `completion releases both request and caller context while keeping timings`() {
    val references = completeRequest()
    val data = requireNotNull(tracker.getImageDebugData(key))

    assertCollected(*references)

    assertNull(data.imageRequest)
    val perf = requireNotNull(data.imagePerfData)
    assertNull(perf.imageRequest)
    assertNull(perf.callerContext)
    assertEquals("done", perf.requestId)
    assertEquals(15L, perf.finalImageLoadTimeMs)
    assertEquals(42L, perf.controllerFinalImageSetTimeMs)
    assertSame(data, tracker.getDebugDataForRequestId("done"))
  }

  @Test
  fun `equal live requests share data and the last status wins`() {
    val first = request()
    val second = request()
    tracker.trackImageRequest(first, "start")
    tracker.trackImage(second, key)
    val state = ImagePerfState(ImageRenderingInfra.DRAWEE).apply { setImageRequest(second) }
    tracker.onImageLoadStatusUpdated(state.snapshot(), ImageLoadStatus.REQUESTED)
    val completion = state.snapshot()
    tracker.onImageLoadStatusUpdated(completion, ImageLoadStatus.ERROR)

    val data = requireNotNull(tracker.getDebugDataForRequestId("start"))
    assertSame(first, data.imageRequest)
    assertEquals(setOf(key), data.cacheKeys)
    assertSame(completion, data.imagePerfData)
  }

  @Test
  fun `a status arriving before its request ID stays isolated from a colliding request`() {
    val first = request("Aa")
    val second = request("BB")
    assertEquals(first.hashCode(), second.hashCode())
    val perf =
        ImagePerfState(ImageRenderingInfra.DRAWEE).apply { setImageRequest(first) }.snapshot()
    tracker.onImageLoadStatusUpdated(perf, ImageLoadStatus.SUCCESS)
    tracker.trackImageRequest(second, "other")
    tracker.trackImageRequest(first, "completed")

    val other = requireNotNull(tracker.getDebugDataForRequestId("other"))
    assertSame(second, other.imageRequest)
    assertNull(other.imagePerfData)
    assertSame(perf, tracker.getDebugDataForRequestId("completed")?.imagePerfData)
  }

  @Test
  fun `request and cache indexes evict by access order even with all requests live`() {
    val requests = List(1001) { request(it.toString()) }
    repeat(1000) { i ->
      tracker.trackImage(requests[i], SimpleCacheKey("key$i"))
      tracker.trackImageRequest(requests[i], "id$i")
    }
    tracker.trackImageRequest(requests[0], "refreshed")
    val first = requireNotNull(tracker.getImageDebugData(SimpleCacheKey("key0")))
    tracker.trackImage(requests.last(), key)

    assertNull(tracker.getDebugDataForRequestId("id1"))
    assertNull(tracker.getImageDebugData(SimpleCacheKey("key1")))
    assertSame(first, tracker.getDebugDataForRequestId("id0"))
    assertSame(first, tracker.getImageDebugData(SimpleCacheKey("key0")))
    assertSame(requests.last(), tracker.getImageDebugData(key)?.imageRequest)
  }

  @Test
  fun `clear and restart with the same request do not inherit old IDs or performance data`() {
    val request = request()
    tracker.trackImage(request, key)
    tracker.trackImageRequest(request, "old")
    val perf =
        ImagePerfState(ImageRenderingInfra.DRAWEE).apply { setImageRequest(request) }.snapshot()
    tracker.onImageLoadStatusUpdated(perf, ImageLoadStatus.SUCCESS)
    val old = requireNotNull(tracker.getImageDebugData(key))
    tracker.clear()
    assertNull(tracker.getImageDebugData(key))
    assertNull(tracker.getCacheKey(old.uniqueId))
    assertNull(tracker.getDebugDataForRequestId("old"))

    tracker.trackImage(request, key)
    tracker.trackImageRequest(request, "new")
    val restarted = requireNotNull(tracker.getDebugDataForRequestId("new"))
    assertNotSame(old, restarted)
    assertSame(restarted, tracker.getImageDebugData(key))
    assertEquals(setOf("new"), restarted.requestIds)
    assertNull(restarted.imagePerfData)
  }

  @Test
  fun `equal live request keeps its completion and cache associations after the original is collected`() {
    val survivor = request()
    val first = registerEqualRequests(survivor)
    val original = requireNotNull(tracker.getDebugDataForRequestId("a"))
    assertSame(original, tracker.getDebugDataForRequestId("b"))
    assertCollected(first)

    val completion = status(survivor, "b")
    tracker.onImageLoadStatusUpdated(completion, ImageLoadStatus.SUCCESS)

    assertSame(completion, tracker.getDebugDataForRequestId("b")?.imagePerfData)
    assertSame(survivor, original.imageRequest)
    assertSame(original, tracker.getImageDebugData(key))
    assertEquals(setOf("a", "b"), original.requestIds)
    assertEquals(setOf(key), original.cacheKeys)
  }

  @Test
  fun `ID before a reused bitmap key replaces collected diagnostics`() {
    val factory = FlipperCacheKeyFactory(tracker)
    val next = request()
    val bitmapKey = DefaultCacheKeyFactory.getInstance().getBitmapCacheKey(next, null)
    val old = trackBitmap(factory)
    val previous = requireNotNull(tracker.getImageDebugData(bitmapKey))
    assertCollected(old)

    tracker.trackImageRequest(next, "next")
    val currentKey = factory.getBitmapCacheKey(next, null)
    val current = requireNotNull(tracker.getDebugDataForRequestId("next"))
    assertNotSame(previous, current)
    assertSame(current, tracker.getImageDebugData(bitmapKey))
    assertEquals(currentKey, tracker.getCacheKey(current.uniqueId))
    assertSame(previous, tracker.getDebugDataForRequestId("old"))
    assertSame(next, current.imageRequest)
  }

  @Test
  fun `collected colliding requests and bitmap keys cannot absorb a new completion`() {
    val live = request("BB")
    val factory = FlipperCacheKeyFactory(tracker)
    val liveKey = factory.getBitmapCacheKey(live, null)
    tracker.trackImageRequest(live, "live")
    val old = registerCollision(live, factory, liveKey.hashCode())
    val oldData = requireNotNull(tracker.getDebugDataForRequestId("old"))
    assertCollected(*old)
    assertNull(tracker.getCacheKey(oldData.uniqueId))
    val next = request("Aa")
    val nextKey = factory.getBitmapCacheKey(next, null)
    tracker.trackImageRequest(next, "next")
    val perf = status(next, "next")
    tracker.onImageLoadStatusUpdated(perf, ImageLoadStatus.SUCCESS)

    assertSame(perf, tracker.getImageDebugData(nextKey)?.imagePerfData)
    assertSame(live, tracker.getImageDebugData(liveKey)?.imageRequest)
    assertNull(tracker.getDebugDataForRequestId("live")?.imagePerfData)
    assertNull(oldData.imageRequest)
    assertEquals(setOf("next"), tracker.getImageDebugData(nextKey)?.requestIds)
  }

  @Test
  fun `late completion before and after restart cannot overwrite a new request ID`() {
    val request = request()
    tracker.trackImageRequest(request, "old")
    val late = status(request, "old")
    tracker.clear()
    tracker.onImageLoadStatusUpdated(late, ImageLoadStatus.SUCCESS)
    tracker.trackImageRequest(request, "new")
    tracker.trackImage(request, key)
    val restarted = requireNotNull(tracker.getDebugDataForRequestId("new"))
    assertNull(restarted.imagePerfData)
    val fresh = status(request, "new")
    tracker.onImageLoadStatusUpdated(fresh, ImageLoadStatus.SUCCESS)
    tracker.onImageLoadStatusUpdated(late, ImageLoadStatus.ERROR)
    assertSame(fresh, restarted.imagePerfData)
    assertSame(restarted, tracker.getImageDebugData(key))
    assertNull(tracker.getDebugDataForRequestId("old"))
  }

  @Test
  fun `original and processed IDs round trip after request GC and independent eviction`() {
    val (request, bitmap, processed) = trackSiblings()
    val originalData = requireNotNull(tracker.getImageDebugData(bitmap))
    val processedData = requireNotNull(tracker.getImageDebugData(processed))
    assertDistinctImages(bitmap, processed)
    assertCollected(request)
    assertNull(originalData.imageRequest)
    assertNull(processedData.imageRequest)
    assertEquals(setOf("siblings"), processedData.requestIds)
    assertEquals("siblings", processedData.imagePerfData?.requestId)
    assertEquals(bitmap, tracker.getCacheKey(originalData.uniqueId))
    assertEquals(processed, tracker.getCacheKey(processedData.uniqueId))

    repeat(998) { tracker.trackImage(SimpleCacheKey("filler$it")) }
    assertSame(processedData, tracker.getImageDebugData(processed))
    tracker.trackImage(SimpleCacheKey("overflow"))
    assertNull(tracker.getCacheKey(originalData.uniqueId))
    assertEquals(processed, tracker.getCacheKey(processedData.uniqueId))
    tracker.clear()
    assertNull(tracker.getCacheKey(processedData.uniqueId))
  }

  private fun trackSiblings(): Triple<WeakReference<Any>, CacheKey, CacheKey> {
    val postprocessor =
        object : BasePostprocessor() {
          override fun getPostprocessorCacheKey() = SimpleCacheKey("effect")
        }
    val request =
        ImageRequestBuilder.newBuilderWithSource(source).setPostprocessor(postprocessor).build()
    val factory = FlipperCacheKeyFactory(tracker)
    val bitmap = factory.getBitmapCacheKey(request, null)
    val processed = factory.getPostprocessedBitmapCacheKey(request, null)
    tracker.trackImage(request, processed)
    val processedData = requireNotNull(tracker.getImageDebugData(processed))
    tracker.trackImageRequest(request, "siblings")
    val perf = status(request, "siblings")
    tracker.onImageLoadStatusUpdated(perf, ImageLoadStatus.SUCCESS)
    tracker.trackImage(request, factory.getPostprocessedBitmapCacheKey(request, null))
    assertSame(processedData, tracker.getImageDebugData(processed))
    assertSame(perf, processedData.imagePerfData)
    assertSame(perf, tracker.getImageDebugData(bitmap)?.imagePerfData)
    return Triple(WeakReference(request, collected), bitmap, processed)
  }

  private fun assertDistinctImages(bitmap: CacheKey, processed: CacheKey): Pair<String, String> {
    val originalId = requireNotNull(tracker.getImageDebugData(bitmap)).uniqueId
    val processedId = requireNotNull(tracker.getImageDebugData(processed)).uniqueId
    assertNotEquals(originalId, processedId)
    assertEquals(bitmap, tracker.getCacheKey(originalId))
    assertEquals(processed, tracker.getCacheKey(processedId))
    // Make the original most recently used, reversing the two entries' iteration order.
    assertEquals(originalId, tracker.getImageDebugData(bitmap)?.uniqueId)
    assertEquals(processed, tracker.getCacheKey(processedId))
    assertEquals(bitmap, tracker.getCacheKey(originalId))
    return originalId to processedId
  }

  @Test
  fun `bitmap transformations and postprocessor cache keys do not pin a destroyed activity`() {
    val (references, ids) = trackActivity()
    val data = requireNotNull(tracker.getDebugDataForRequestId("activity"))
    assertCollected(*references)
    assertNull(data.imageRequest)
    assertNull(data.imagePerfData?.callerContext)
    assertEquals(42L, data.imagePerfData?.controllerFinalImageSetTimeMs)
    assertNull(tracker.getCacheKey(ids.first))
    assertNull(tracker.getCacheKey(ids.second))
  }

  private fun registerEqualRequests(survivor: ImageRequest): WeakReference<Any> {
    val first = request()
    assertNotSame(first, survivor)
    tracker.trackImage(first, key)
    tracker.trackImageRequest(first, "a")
    tracker.trackImageRequest(survivor, "b")
    return WeakReference(first, collected)
  }

  private fun trackBitmap(factory: FlipperCacheKeyFactory): WeakReference<Any> {
    val old = request()
    factory.getBitmapCacheKey(old, null)
    tracker.trackImageRequest(old, "old")
    return WeakReference(old, collected)
  }

  private fun registerCollision(
      live: ImageRequest,
      factory: FlipperCacheKeyFactory,
      liveKeyHash: Int,
  ): Array<WeakReference<Any>> {
    val old =
        ImageRequestBuilder.newBuilderWithSource(Uri.parse("${source}Aa"))
            .setImageDecodeOptions(ImageDecodeOptions.newBuilder().build())
            .build()
    val oldKey = factory.getBitmapCacheKey(old, null)
    assertEquals(old.hashCode(), live.hashCode())
    assertEquals(liveKeyHash, oldKey.hashCode())
    tracker.trackImageRequest(old, "old")
    return arrayOf(WeakReference(old, collected), WeakReference(oldKey, collected))
  }

  private fun status(request: ImageRequest, id: String) =
      ImagePerfState(ImageRenderingInfra.DRAWEE)
          .apply {
            setImageRequest(request)
            setRequestId(id)
          }
          .snapshot()

  private fun trackActivity(): Pair<Array<WeakReference<Any>>, Pair<String, String>> {
    val controller = Robolectric.buildActivity(Activity::class.java).create()
    val activity = controller.get()
    val transformation =
        object : BitmapTransformation {
          override fun transform(bitmap: Bitmap) = Unit

          override fun modifiesTransparency(): Boolean = activity.isFinishing
        }
    val postprocessor =
        object : BasePostprocessor() {
          override fun getPostprocessorCacheKey() = DebuggingCacheKey("effect", activity, source)
        }
    val options = ImageDecodeOptions.newBuilder().setBitmapTransformation(transformation).build()
    val request =
        ImageRequestBuilder.newBuilderWithSource(source)
            .setImageDecodeOptions(options)
            .setPostprocessor(postprocessor)
            .build()
    val factory = FlipperCacheKeyFactory(tracker)
    tracker.trackImageRequest(request, "activity")
    val bitmap = factory.getBitmapCacheKey(request, activity)
    val processed = factory.getPostprocessedBitmapCacheKey(request, activity)
    tracker.trackImage(request, processed)
    val perf =
        ImagePerfState(ImageRenderingInfra.DRAWEE)
            .apply {
              setImageRequest(request)
              setRequestId("activity")
              callerContext = activity
              setControllerFinalImageSetTimeMs(42)
            }
            .snapshot()
    tracker.onImageLoadStatusUpdated(perf, ImageLoadStatus.SUCCESS)
    assertEquals(setOf(bitmap, processed), tracker.getDebugDataForRequestId("activity")?.cacheKeys)
    val ids = assertDistinctImages(bitmap, processed)
    controller.destroy()
    return arrayOf<WeakReference<Any>>(
        WeakReference(activity, collected),
        WeakReference(request, collected),
        WeakReference(bitmap, collected),
        WeakReference(processed, collected),
    ) to ids
  }

  private fun request(id: String = ""): ImageRequest =
      ImageRequestBuilder.newBuilderWithSource(Uri.parse("$source$id")).build()

  private fun trackWithPostprocessor(): WeakReference<Any> {
    val owner = Any()
    val postprocessor =
        object : BasePostprocessor() {
          override fun getName(): String = owner.toString()
        }
    val request =
        ImageRequestBuilder.newBuilderWithSource(source).setPostprocessor(postprocessor).build()
    tracker.trackImage(request, key)
    tracker.trackImageRequest(request, "first")
    return WeakReference(owner, collected)
  }

  private fun completeRequest(): Array<WeakReference<Any>> {
    val request = request()
    val caller = Any()
    tracker.trackImage(request, key)
    tracker.trackImageRequest(request, "done")
    val perf =
        ImagePerfState(ImageRenderingInfra.DRAWEE)
            .apply {
              setRequestId("done")
              setImageRequest(request)
              callerContext = caller
              setImageRequestStartTimeMs(10)
              setImageRequestEndTimeMs(25)
              setControllerFinalImageSetTimeMs(42)
            }
            .snapshot()
    tracker.onImageLoadStatusUpdated(perf, ImageLoadStatus.SUCCESS)
    assertSame(perf, tracker.getImageDebugData(key)?.imagePerfData)
    return arrayOf(WeakReference(request, collected), WeakReference(caller, collected))
  }

  private fun assertCollected(vararg references: WeakReference<Any>) {
    repeat(10) {
      System.gc()
      collected.remove(100)
      if (references.all { it.get() == null }) return
    }
    references.forEach { assertNull(it.get()) }
  }
}
