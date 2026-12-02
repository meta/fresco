/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.core

import android.net.Uri
import com.facebook.cache.common.CacheKey
import com.facebook.common.internal.Supplier
import com.facebook.common.memory.PooledByteBuffer
import com.facebook.common.references.CloseableReference
import com.facebook.datasource.DataSource
import com.facebook.imagepipeline.cache.CacheKeyFactory
import com.facebook.imagepipeline.cache.MemoryCache
import com.facebook.imagepipeline.common.Priority
import com.facebook.imagepipeline.image.CloseableImage
import com.facebook.imagepipeline.listener.RequestListener
import com.facebook.imagepipeline.producers.Producer
import com.facebook.imagepipeline.producers.SettableProducerContext
import com.facebook.imagepipeline.request.ImageRequest
import com.facebook.imagepipeline.request.ImageRequest.CacheChoice
import com.facebook.imagepipeline.request.ImageRequest.RequestLevel

/**
 * Entry point for image requests. Each backend explicitly implements every member. If an operation
 * is unsupported, signal that explicitly: throw [UnsupportedOperationException] for synchronous
 * operations or return a failed [DataSource] for asynchronous operations. Do not report a
 * successful eviction or a cache miss for an operation that was not performed.
 *
 * Callers own the [DataSource] returned by any [fetchDecodedImage] overload and the
 * [CloseableReference]s obtained from its results. Close both when no longer needed.
 */
interface ImagePipeline {
  val producerSequenceFactory: ProducerSequenceFactoryInterface

  val bitmapMemoryCache: MemoryCache<CacheKey, CloseableImage>

  val cacheKeyFactory: CacheKeyFactory

  val config: ImagePipelineConfigInterface

  val isLazyDataSource: Supplier<Boolean>

  val usedDiskCacheSize: Long

  val isPaused: Boolean

  fun generateUniqueFutureId(): String

  fun getDataSourceSupplier(
      imageRequest: ImageRequest,
      callerContext: Any?,
      requestLevel: RequestLevel?,
  ): Supplier<DataSource<CloseableReference<CloseableImage>>>

  fun getDataSourceSupplier(
      imageRequest: ImageRequest,
      callerContext: Any?,
      requestLevel: RequestLevel?,
      requestListener: RequestListener?,
  ): Supplier<DataSource<CloseableReference<CloseableImage>>>

  fun getDataSourceSupplier(
      imageRequest: ImageRequest,
      callerContext: Any?,
      requestLevel: RequestLevel?,
      requestListener: RequestListener?,
      uiComponentId: String?,
  ): Supplier<DataSource<CloseableReference<CloseableImage>>>

  fun getEncodedImageDataSourceSupplier(
      imageRequest: ImageRequest,
      callerContext: Any?,
  ): Supplier<DataSource<CloseableReference<PooledByteBuffer>>>

  fun fetchImageFromBitmapCache(
      imageRequest: ImageRequest,
      callerContext: Any?,
  ): DataSource<CloseableReference<CloseableImage>>

  fun fetchDecodedImage(
      imageRequest: ImageRequest?,
      callerContext: Any?,
      lowestPermittedRequestLevelOnSubmit: RequestLevel? = null,
      requestListener: RequestListener? = null,
      uiComponentId: String? = null,
  ): DataSource<CloseableReference<CloseableImage>>

  fun fetchDecodedImage(
      imageRequest: ImageRequest?,
      callerContext: Any?,
  ): DataSource<CloseableReference<CloseableImage>>

  fun fetchDecodedImage(
      imageRequest: ImageRequest?,
      callerContext: Any?,
      requestListener: RequestListener,
  ): DataSource<CloseableReference<CloseableImage>>

  fun fetchDecodedImage(
      imageRequest: ImageRequest?,
      callerContext: Any?,
      lowestPermittedRequestLevelOnSubmit: RequestLevel,
  ): DataSource<CloseableReference<CloseableImage>>

  /**
   * Starts a decoded fetch. The caller must close the returned [DataSource] when it is no longer
   * needed and close each [CloseableReference] obtained from its results.
   */
  fun fetchDecodedImage(
      imageRequest: ImageRequest?,
      callerContext: Any?,
      lowestPermittedRequestLevelOnSubmit: RequestLevel,
      requestListener: RequestListener?,
      uiComponentId: String?,
      extras: Map<String, *>?,
  ): DataSource<CloseableReference<CloseableImage>>

  fun fetchEncodedImage(
      imageRequest: ImageRequest,
      callerContext: Any?,
  ): DataSource<CloseableReference<PooledByteBuffer>>

  fun fetchEncodedImage(
      imageRequest: ImageRequest,
      callerContext: Any?,
      requestListener: RequestListener?,
  ): DataSource<CloseableReference<PooledByteBuffer>>

  fun prefetchToBitmapCache(
      imageRequest: ImageRequest?,
      callerContext: Any?,
      priority: Priority,
  ): DataSource<Void?>

  fun prefetchToBitmapCache(
      imageRequest: ImageRequest?,
      callerContext: Any?,
  ): DataSource<Void?>

  fun prefetchToBitmapCache(
      imageRequest: ImageRequest?,
      callerContext: Any?,
      extras: Map<String, *>,
  ): DataSource<Void?>

  fun prefetchToBitmapCache(
      imageRequest: ImageRequest?,
      callerContext: Any?,
      requestListener: RequestListener?,
  ): DataSource<Void?>

  fun prefetchToBitmapCache(
      imageRequest: ImageRequest?,
      callerContext: Any?,
      requestListener: RequestListener?,
      extras: Map<String, *>? = null,
      priority: Priority = Priority.MEDIUM,
  ): DataSource<Void?>

  fun prefetchToDiskCache(
      imageRequest: ImageRequest?,
      callerContext: Any?,
      requestListener: RequestListener?,
  ): DataSource<Void?>

  fun prefetchToDiskCache(
      imageRequest: ImageRequest?,
      callerContext: Any?,
  ): DataSource<Void?>

  fun prefetchToDiskCache(
      imageRequest: ImageRequest?,
      callerContext: Any?,
      extras: Map<String, *>,
  ): DataSource<Void?>

  fun prefetchToDiskCache(
      imageRequest: ImageRequest?,
      callerContext: Any?,
      priority: Priority,
  ): DataSource<Void?>

  fun prefetchToDiskCache(
      imageRequest: ImageRequest?,
      callerContext: Any?,
      priority: Priority,
      requestListener: RequestListener?,
  ): DataSource<Void?>

  fun prefetchToDiskCache(
      imageRequest: ImageRequest?,
      callerContext: Any?,
      priority: Priority,
      requestListener: RequestListener?,
      extras: Map<String, *>?,
  ): DataSource<Void?>

  fun prefetchToEncodedCache(
      imageRequest: ImageRequest?,
      callerContext: Any?,
  ): DataSource<Void?>

  fun prefetchToEncodedCache(
      imageRequest: ImageRequest?,
      callerContext: Any?,
      extras: Map<String, *>? = null,
  ): DataSource<Void?>

  fun prefetchToEncodedCache(
      imageRequest: ImageRequest?,
      callerContext: Any?,
      priority: Priority = Priority.MEDIUM,
  ): DataSource<Void?>

  fun prefetchToEncodedCache(
      imageRequest: ImageRequest?,
      callerContext: Any?,
      priority: Priority = Priority.MEDIUM,
      requestListener: RequestListener?,
  ): DataSource<Void?>

  fun prefetchToEncodedCache(
      imageRequest: ImageRequest?,
      callerContext: Any?,
      priority: Priority = Priority.MEDIUM,
      requestListener: RequestListener? = null,
      extras: Map<String, *>? = null,
  ): DataSource<Void?>

  fun evictFromMemoryCache(uri: Uri)

  fun evictFromMemoryCache(imageRequest: ImageRequest?, callerContext: Any? = null)

  fun evictFromMemoryCache(imageRequest: ImageRequest?)

  fun evictFromDiskCache(uri: Uri?)

  fun evictFromDiskCache(imageRequest: ImageRequest?, callerContext: Any? = null)

  /** Evicts a request from the disk cache without a caller context. */
  fun evictFromDiskCache(imageRequest: ImageRequest?)

  fun evictFromCache(uri: Uri)

  fun evictFromCache(imageRequest: ImageRequest?, callerContext: Any? = null)

  fun evictFromCache(imageRequest: ImageRequest?)

  fun clearMemoryCaches()

  fun clearSpecificDiskCache(cacheChoice: CacheChoice, diskCacheId: String?)

  fun clearDiskCaches()

  fun clearCaches()

  fun isInBitmapMemoryCache(uri: Uri?): Boolean

  fun isInBitmapMemoryCache(imageRequest: ImageRequest?): Boolean

  fun isInEncodedMemoryCache(uri: Uri?): Boolean

  fun isInEncodedMemoryCache(imageRequest: ImageRequest?): Boolean

  /** Checks disk synchronously. See the [ImageRequest] overload for blocking and miss semantics. */
  fun isInDiskCacheSync(uri: Uri?): Boolean

  /** Checks disk synchronously. See the [ImageRequest] overload for blocking and miss semantics. */
  fun isInDiskCacheSync(uri: Uri?, cacheChoice: CacheChoice?): Boolean

  /**
   * Returns `true` for a disk cache hit or `false` for a miss. This call may block on disk I/O.
   * Throws [UnsupportedOperationException] if the backend cannot check the disk cache.
   */
  fun isInDiskCacheSync(imageRequest: ImageRequest): Boolean

  fun isInDiskCache(uri: Uri?): DataSource<Boolean>

  fun isInDiskCache(imageRequest: ImageRequest?): DataSource<Boolean>

  /** Returns the bitmap cache key, or `null` if the request is null or has no usable cache key. */
  fun getCacheKey(imageRequest: ImageRequest?, callerContext: Any?): CacheKey?

  /**
   * Returns a cached image reference, or `null` for a null key or a cache miss. The caller must
   * close any reference returned.
   */
  fun getCachedImage(cacheKey: CacheKey?): CloseableReference<CloseableImage>?

  /** Returns `false` for a null key or a cache miss. */
  fun hasCachedImage(cacheKey: CacheKey?): Boolean

  fun <T> submitFetchRequest(
      producerSequence: Producer<CloseableReference<T>?>,
      settableProducerContext: SettableProducerContext,
      requestListener: RequestListener?,
  ): DataSource<CloseableReference<T>>

  fun getRequestListenerForRequest(
      imageRequest: ImageRequest?,
      requestListener: RequestListener?,
  ): RequestListener

  fun getCombinedRequestListener(listener: RequestListener?): RequestListener

  fun pause()

  fun resume()

  fun init()
}
