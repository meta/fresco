/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.debug

import com.facebook.cache.common.CacheKey
import com.facebook.cache.common.CacheKeyUtil
import com.facebook.cache.common.SimpleCacheKey
import com.facebook.fresco.ui.common.ImageLoadStatus
import com.facebook.fresco.ui.common.ImagePerfData
import com.facebook.fresco.ui.common.ImagePerfDataListener
import com.facebook.fresco.ui.common.ImagePerfState
import com.facebook.fresco.ui.common.VisibilityState
import com.facebook.imagepipeline.cache.BitmapMemoryCacheKey
import com.facebook.imagepipeline.common.ImageDecodeOptions
import com.facebook.imagepipeline.request.ImageRequest
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicLong

private const val MAX_IMAGES_TO_TRACK = 1_000
private val nextImageId = AtomicLong()

/** Fresco image tracker for Sonar */
class FlipperImageTracker : DebugImageTracker, ImagePerfDataListener {

  // The same logical request or cache key can be represented by different objects at each callback.
  // Keep its hash stable, but never equate two collected keys (even when their hashes collide).
  internal class TrackedKey<T : Any>(value: T) : WeakReference<T>(value) {
    private val hash = value.hashCode()
    private var aliases: MutableList<WeakReference<T>>? = null

    // Disk keys are created by the inspector itself. Only keep keys made of plain values alive;
    // custom decode options and postprocessor keys can hold arbitrary application objects.
    private val retained = value.takeIf {
      it.javaClass == SimpleCacheKey::class.java ||
          (it is BitmapMemoryCacheKey &&
              it.imageDecodeOptions === ImageDecodeOptions.defaults() &&
              (it.postprocessorCacheKey == null ||
                  it.postprocessorCacheKey?.javaClass == SimpleCacheKey::class.java))
    }

    @Synchronized fun live(): T? = retained ?: get() ?: aliases?.firstNotNullOfOrNull { it.get() }

    @Synchronized
    fun remember(value: T) {
      if (retained != null || get() === value) return
      val others = aliases ?: ArrayList<WeakReference<T>>().also { aliases = it }
      val iterator = others.iterator()
      while (iterator.hasNext()) {
        val alias = iterator.next().get()
        if (alias === value) return
        if (alias == null) iterator.remove()
      }
      if (others.size == MAX_IMAGES_TO_TRACK) others.removeAt(0)
      others.add(WeakReference(value))
    }

    override fun hashCode(): Int = hash

    override fun equals(other: Any?): Boolean {
      if (this === other) return true
      if (other !is TrackedKey<*>) return false
      val value = live() ?: return false
      val otherValue = other.live() ?: return false
      return value === otherValue || value == otherValue
    }
  }

  private class CacheEntry(val key: TrackedKey<CacheKey>, val data: ImageDebugData)

  private val imageRequestDebugDataMap =
      LruMap<TrackedKey<ImageRequest>?, ImageDebugData>(MAX_IMAGES_TO_TRACK)
  private val imageDebugDataMap = LruMap<TrackedKey<CacheKey>, CacheEntry>(MAX_IMAGES_TO_TRACK)

  private fun dataFor(request: ImageRequest?): ImageDebugData {
    val data = imageRequestDebugDataMap[request?.let(::TrackedKey)]
    if (data != null) {
      if (request != null) data.requestKey?.remember(request)
      return data
    }
    return ImageDebugData(request).also { imageRequestDebugDataMap[it.requestKey] = it }
  }

  private fun index(key: CacheKey, data: ImageDebugData): TrackedKey<CacheKey> {
    val lookup = TrackedKey(key)
    val previous = imageDebugDataMap[lookup]
    val tracked = previous?.key ?: lookup
    tracked.remember(key)
    val image = data.forCacheEntry(previous?.data)
    if (image !== previous?.data) imageDebugDataMap[tracked] = CacheEntry(tracked, image)
    return tracked
  }

  @Synchronized
  override fun trackImage(imageRequest: ImageRequest?, cacheKey: CacheKey) {
    val data = dataFor(imageRequest)
    data.addCacheKeyRef(index(cacheKey, data))
    data.addResourceId(CacheKeyUtil.getFirstResourceId(cacheKey))
  }

  @Synchronized
  override fun trackImageRequest(imageRequest: ImageRequest?, requestId: String?) {
    val data = dataFor(imageRequest)
    // A delayed status can arrive between clear() and the first ID of the next request.
    if (data.requestIds == null && requestId != null) {
      val pending = data.imagePerfData?.requestId
      if (pending != null && pending != requestId) data.imagePerfData = null
    }
    data.addRequestId(requestId)
  }

  @Synchronized
  fun trackImage(localPath: String?, key: CacheKey): ImageDebugData {
    val data = ImageDebugData(localPath)
    index(key, data)
    return data
  }

  @Synchronized
  fun trackImage(key: CacheKey): ImageDebugData {
    val data = ImageDebugData()
    index(key, data)
    return data
  }

  @Synchronized
  fun getUriString(key: CacheKey): String =
      getImageDebugData(key)?.sourceUriString ?: checkNotNull(key.uriString)

  @Synchronized
  fun getLocalPath(key: CacheKey): String? {
    val imageDebugData = getImageDebugData(key)
    return imageDebugData?.localPath
  }

  @Synchronized
  fun getImageDebugData(key: CacheKey): ImageDebugData? {
    val entry = imageDebugDataMap[TrackedKey(key)] ?: return null
    entry.key.remember(key)
    return entry.data
  }

  @Synchronized
  fun getDebugDataForRequestId(requestId: String?): ImageDebugData? {
    for (debugData in imageRequestDebugDataMap.values) {
      val requestIds = debugData.requestIds
      if (requestIds != null && requestIds.contains(requestId)) {
        return debugData
      }
    }
    return null
  }

  @Synchronized
  fun getDebugDataForResourceId(resourceId: String): ImageDebugData? {
    for (debugData in imageRequestDebugDataMap.values) {
      val ids = debugData.resourceIds
      if (ids != null && ids.contains(resourceId)) {
        return debugData
      }
    }
    return null
  }

  @Synchronized
  fun getCacheKey(imageId: String): CacheKey? {
    for (entry in imageDebugDataMap.values) {
      if (entry.data.uniqueId == imageId) {
        entry.key.live()?.let {
          return it
        }
      }
    }
    return null
  }

  @Synchronized
  override fun onImageLoadStatusUpdated(
      imagePerfData: ImagePerfData,
      imageLoadStatus: ImageLoadStatus,
  ) {
    val request = imagePerfData.imageRequest as? ImageRequest ?: return
    val data = dataFor(request)
    val id = imagePerfData.requestId
    if (id != null && data.requestIds?.contains(id) == false) return
    data.imagePerfData = imagePerfData
  }

  @Synchronized
  override fun onImageVisibilityUpdated(
      imagePerfData: ImagePerfData,
      visibilityState: VisibilityState,
  ) {
    // ignore
  }

  @Synchronized
  override fun clear() {
    imageRequestDebugDataMap.clear()
    imageDebugDataMap.clear()
  }

  // Only the scalar fields used by Flipper survive collection of the full snapshot. In particular,
  // the snapshot's request, caller context, image info and extras can all lead back to a view.
  private class PerfDataRef(data: ImagePerfData) : WeakReference<ImagePerfData>(data) {
    val timings =
        ImagePerfState(data.infra)
            .apply {
              setControllerId(data.controllerId)
              setRequestId(data.requestId)
              setControllerSubmitTimeMs(data.controllerSubmitTimeMs)
              setControllerFinalImageSetTimeMs(data.controllerFinalImageSetTimeMs)
              setImageRequestStartTimeMs(data.imageRequestStartTimeMs)
              setImageRequestEndTimeMs(data.imageRequestEndTimeMs)
              setPrefetch(data.isPrefetch)
            }
            .snapshot()
  }

  private class RequestData(request: ImageRequest?, val localPath: String?) {
    val sourceUriString = request?.sourceUri?.toString()
    val requestKey = request?.let(::TrackedKey)
    @Volatile var perfDataRef: PerfDataRef? = null
    val keyRefs = mutableListOf<TrackedKey<CacheKey>>()
    var requestIds: MutableSet<String?>? = null
    var resourceIds: MutableSet<String>? = null
    var indexed = false
  }

  class ImageDebugData private constructor(private val state: RequestData) {
    @JvmOverloads
    constructor(
        imageRequest: ImageRequest? = null,
        localPath: String? = null,
    ) : this(RequestData(imageRequest, localPath))

    constructor(localPath: String?) : this(null, localPath)

    val uniqueId: String = nextImageId.incrementAndGet().toString()

    // The first cache entry uses the request's original ID. Siblings share only its diagnostics.
    // Called under the tracker lock, including when a cache key is rebound to a different request.
    internal fun forCacheEntry(previous: ImageDebugData?): ImageDebugData {
      if (previous?.state === state) return previous
      if (state.indexed) return ImageDebugData(state)
      state.indexed = true
      return this
    }

    internal val sourceUriString: String?
      get() = state.sourceUriString

    internal val requestKey: TrackedKey<ImageRequest>?
      get() = state.requestKey

    val localPath: String?
      get() = state.localPath

    val imageRequest: ImageRequest?
      get() = requestKey?.live()

    var imagePerfData: ImagePerfData?
      get() = state.perfDataRef?.let { it.get() ?: it.timings }
      set(value) {
        state.perfDataRef = value?.let(::PerfDataRef)
      }

    val cacheKeys: Set<CacheKey>?
      get() =
          synchronized(state) {
            state.keyRefs.mapNotNullTo(HashSet()) { it.live() }.takeIf { it.isNotEmpty() }
          }

    fun addCacheKey(cacheKey: CacheKey) = addCacheKeyRef(TrackedKey(cacheKey))

    internal fun addCacheKeyRef(key: TrackedKey<CacheKey>) {
      synchronized(state) {
        state.keyRefs.removeAll { it.live() == null || it == key }
        state.keyRefs.add(key)
      }
    }

    val requestIds: Set<String?>?
      get() = state.requestIds

    fun addRequestId(requestId: String?) {
      if (state.requestIds == null) state.requestIds = HashSet()
      state.requestIds?.add(requestId)
    }

    fun addResourceId(resourceId: String?) {
      if (resourceId == null) return
      if (state.resourceIds == null) state.resourceIds = HashSet()
      state.resourceIds?.add(resourceId)
    }

    val resourceIds: Set<String>?
      get() = state.resourceIds
  }
}
