/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.util.Pools
import com.facebook.common.memory.NoOpMemoryTrimmableRegistry
import com.facebook.common.references.CloseableReference
import com.facebook.imageformat.DefaultImageFormats
import com.facebook.imagepipeline.image.EncodedImage
import com.facebook.imagepipeline.memory.BucketsBitmapPool
import com.facebook.imagepipeline.memory.DefaultBitmapPoolParams
import com.facebook.imagepipeline.memory.NoOpPoolStatsTracker
import com.facebook.imagepipeline.testing.MockBitmapFactory
import com.facebook.imagepipeline.testing.TrivialPooledByteBuffer
import com.facebook.imageutils.BitmapUtil
import java.io.InputStream
import java.nio.ByteBuffer
import org.assertj.core.api.Assertions.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mockStatic
import org.mockito.kotlin.any
import org.mockito.kotlin.isNull
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * Tests how [OreoDecoder] releases decoded bitmaps when it decodes through a [BucketsBitmapPool].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.P])
@RequiresApi(Build.VERSION_CODES.O)
class OreoDecoderTest {
  private lateinit var bitmapPool: BucketsBitmapPool
  private lateinit var decoder: OreoDecoder
  private lateinit var encodedImage: EncodedImage

  @Before
  fun setUp() {
    bitmapPool =
        BucketsBitmapPool(
            NoOpMemoryTrimmableRegistry.getInstance(),
            DefaultBitmapPoolParams.get(),
            NoOpPoolStatsTracker.getInstance(),
        )
    val decodeBuffers = Pools.SynchronizedPool<ByteBuffer>(1)
    decodeBuffers.release(ByteBuffer.allocate(16 * 1024))
    val options = PlatformDecoderOptions()
    val rawBitmapDecoder =
        DefaultRawBitmapDecoder(decodeBuffers, options, bitmapPool) { width, height, opts ->
          BitmapUtil.getSizeInByteForBitmap(
              width,
              height,
              opts.outConfig ?: Bitmap.Config.ARGB_8888,
          )
        }
    decoder = OreoDecoder(bitmapPool, decodeBuffers, options, rawBitmapDecoder)
    encodedImage = EncodedImage(CloseableReference.of(TrivialPooledByteBuffer(ByteArray(128))))
    encodedImage.imageFormat = DefaultImageFormats.JPEG
  }

  @Test
  fun closingHardwareBitmap_recyclesItWithoutReleasingToPool() {
    val hardwareBitmap = MockBitmapFactory.create(config = Bitmap.Config.HARDWARE)
    whenever(hardwareBitmap.isMutable).thenReturn(false)

    mockStatic(BitmapFactory::class.java).use {
      mockDecodeStream { hardwareBitmap }
      val reference = decoder.decodeFromEncodedImage(encodedImage, Bitmap.Config.HARDWARE, null)
      assertThat(reference?.get()).isSameAs(hardwareBitmap)
      reference?.close()
    }

    verify(hardwareBitmap).recycle()
    assertThat(unrecognizedReleaseLogs()).isEmpty()
  }

  @Test
  fun closingSoftwareBitmap_releasesItToPool() {
    mockStatic(BitmapFactory::class.java).use {
      mockDecodeStream { options -> options.inBitmap }
      val reference = decoder.decodeFromEncodedImage(encodedImage, Bitmap.Config.ARGB_8888, null)
      assertThat(bitmapPool.inUseValues).containsExactly(reference?.get())
      reference?.close()
    }

    assertThat(bitmapPool.inUseValues).isEmpty()
    assertThat(unrecognizedReleaseLogs()).isEmpty()
  }

  private fun mockDecodeStream(decoded: (BitmapFactory.Options) -> Bitmap?) {
    whenever(BitmapFactory.decodeStream(any<InputStream>(), isNull(), any<BitmapFactory.Options>()))
        .thenAnswer { invocation ->
          val options = invocation.getArgument<BitmapFactory.Options>(2)
          options.outWidth = MockBitmapFactory.DEFAULT_BITMAP_WIDTH
          options.outHeight = MockBitmapFactory.DEFAULT_BITMAP_HEIGHT
          if (options.inJustDecodeBounds) null else decoded(options)
        }
  }

  private fun unrecognizedReleaseLogs(): List<ShadowLog.LogItem> =
      ShadowLog.getLogs().filter { it.msg.contains("value unrecognized") }
}
