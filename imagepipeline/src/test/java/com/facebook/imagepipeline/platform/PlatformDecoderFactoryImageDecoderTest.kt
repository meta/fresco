/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import androidx.test.filters.SdkSuppress
import com.facebook.common.memory.PooledByteBuffer
import com.facebook.common.references.CloseableReference
import com.facebook.imagepipeline.image.EncodedImage
import com.facebook.imagepipeline.memory.BitmapPoolType
import com.facebook.imagepipeline.memory.PoolConfig
import com.facebook.imagepipeline.memory.PoolFactory
import com.facebook.imagepipeline.testing.TrivialPooledByteBuffer
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import org.assertj.core.api.Assertions.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mockStatic
import org.mockito.kotlin.any
import org.mockito.kotlin.isNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.P])
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.P)
class PlatformDecoderFactoryImageDecoderTest {

  @Test
  fun pooledPlatformDecoder_decodesPngWithImageDecoderAndReleasesToPool() {
    for (poolType in listOf(BitmapPoolType.DUMMY, BitmapPoolType.EXPERIMENTAL)) {
      val poolFactory = createPoolFactory(poolType)
      val decoded =
          Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).copy(Bitmap.Config.ARGB_8888, false)

      mockStatic(ImageDecoder::class.java).use {
        whenever(ImageDecoder.createSource(any<ByteBuffer>())).thenReturn(mock())
        whenever(
            ImageDecoder.decodeBitmap(
                any<ImageDecoder.Source>(),
                any<ImageDecoder.OnHeaderDecodedListener>(),
            ),
        )
            .thenReturn(decoded)

        val ref = decode(poolFactory, Bitmap.CompressFormat.PNG)
        assertThat(ref?.get()).describedAs(poolType).isSameAs(decoded)
        ref?.close()
      }

      if (poolType == BitmapPoolType.DUMMY) {
        assertThat(decoded.isRecycled).isTrue()
      } else {
        assertThat(poolFactory.bitmapPool.get(decoded.allocationByteCount)).isNotSameAs(decoded)
      }
    }
  }

  @Test
  fun pooledPlatformDecoder_keepsBitmapFactoryForJpeg() {
    mockStatic(BitmapFactory::class.java).use {
      whenever(
          BitmapFactory.decodeStream(
              any<InputStream>(),
              isNull(),
              any<BitmapFactory.Options>(),
          ),
      )
          .thenAnswer { invocation ->
            val options = invocation.getArgument<BitmapFactory.Options>(2)
            options.outWidth = 4
            options.outHeight = 4
            if (options.inJustDecodeBounds) null else options.inBitmap
          }
      mockStatic(ImageDecoder::class.java).use { imageDecoder ->
        val ref = decode(createPoolFactory(BitmapPoolType.DUMMY), Bitmap.CompressFormat.JPEG)
        assertThat(ref).isNotNull()
        ref?.close()
        imageDecoder.verifyNoInteractions()
      }
    }
  }

  private fun createPoolFactory(poolType: String): PoolFactory = PoolFactory(
      PoolConfig.newBuilder()
          .setBitmapPoolType(poolType)
          .setBitmapPoolMaxPoolSize(1 shl 20)
          .setBitmapPoolMaxBitmapSize(1 shl 20)
          .build(),
  )

  private fun decode(
      poolFactory: PoolFactory,
      format: Bitmap.CompressFormat,
  ): CloseableReference<Bitmap>? {
    val source = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
    val output = ByteArrayOutputStream()
    check(source.compress(format, 100, output))
    val encodedImage = EncodedImage(
        CloseableReference.of<PooledByteBuffer>(TrivialPooledByteBuffer(output.toByteArray())),
    )
    return PlatformDecoderFactory.buildPlatformDecoder(
            poolFactory,
            false,
            PlatformDecoderOptions(useImageDecoderForStaticDecode = true),
        )
        .decodeFromEncodedImageWithColorSpace(encodedImage, Bitmap.Config.ARGB_8888, null, null)
  }
}
