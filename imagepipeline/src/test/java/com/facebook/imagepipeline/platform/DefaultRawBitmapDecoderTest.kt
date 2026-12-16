/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.util.Pools
import com.facebook.common.memory.MemoryTrimType
import com.facebook.imagepipeline.memory.BitmapPool
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mockStatic
import org.mockito.kotlin.any
import org.mockito.kotlin.isNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.P])
@RequiresApi(Build.VERSION_CODES.P)
class DefaultRawBitmapDecoderTest {

  @Test
  fun decodeByteArray_preferred_decodesRequestedSliceWithSampling() {
    val encoded = encodePng(width = 6, height = 4)
    val prefix = byteArrayOf(1, 2, 3)
    val input = prefix + encoded + byteArrayOf(4, 5)
    val decoder = createDecoder(PlatformDecoderOptions(preferByteArrayDecode = true))

    val result =
        decoder.decode(
            input,
            prefix.size,
            encoded.size,
            Bitmap.Config.ARGB_8888,
            2,
            null,
        )

    assertThat(result).isNotNull()
    assertThat(result!!.width).isEqualTo(3)
    assertThat(result.height).isEqualTo(2)
  }

  @Test
  fun decodeByteArray_preferred_appliesDecodeOptionsAndReleasesBuffer() {
    val buffer = ByteBuffer.allocate(128)
    val bufferPool = RecordingBufferPool(buffer)
    val expected = Bitmap.createBitmap(2, 2, Bitmap.Config.RGB_565)
    val displayP3 = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
    var observedOptions: BitmapFactory.Options? = null
    val decoder = createDecoder(
        PlatformDecoderOptions(
            decodeImmutableBitmaps = true,
            enableDither = false,
            forceSrgbColorSpace = false,
            preferByteArrayDecode = true,
        ),
        bufferPool,
    )

    mockStatic(BitmapFactory::class.java).use {
      whenever(
          BitmapFactory.decodeByteArray(
              any<ByteArray>(),
              any<Int>(),
              any<Int>(),
              any<BitmapFactory.Options>(),
          ),
      )
          .thenAnswer { invocation ->
            observedOptions = invocation.getArgument(3)
            expected
          }

      val result = decoder.decode(byteArrayOf(1, 2), 0, 2, Bitmap.Config.RGB_565, 3, displayP3)

      assertThat(result).isSameAs(expected)
    }
    assertThat(observedOptions!!.inSampleSize).isEqualTo(3)
    assertThat(observedOptions!!.inPreferredConfig).isEqualTo(Bitmap.Config.RGB_565)
    assertThat(observedOptions!!.inPreferredColorSpace).isEqualTo(displayP3)
    assertThat(observedOptions!!.inDither).isFalse()
    assertThat(observedOptions!!.inMutable).isFalse()
    assertThat(observedOptions!!.inTempStorage).isSameAs(buffer.array())
    assertThat(bufferPool.released).containsExactly(buffer)
  }

  @Test
  fun decodeByteArray_invalidDimensions_reportsEachRejectedBoundary() {
    val dimensions = ArrayDeque(listOf(0 to 1, 1 to 0, 32769 to 1, 1 to 32769))
    val reporter = RecordingErrorReporter()
    val decoder = createDecoder(
        PlatformDecoderOptions(
            enableDecodeDimensionValidation = true,
            errorReporter = reporter,
            preferByteArrayDecode = true,
        ),
    )

    mockStatic(BitmapFactory::class.java).use {
      whenever(
          BitmapFactory.decodeByteArray(
              any<ByteArray>(),
              any<Int>(),
              any<Int>(),
              any<BitmapFactory.Options>(),
          ),
      )
          .thenAnswer { invocation ->
            val (width, height) = dimensions.removeFirst()
            invocation.getArgument<BitmapFactory.Options>(3).also { options ->
              options.outWidth = width
              options.outHeight = height
            }
            null
          }

      repeat(4) {
        assertThat(decoder.decode(byteArrayOf(1), 0, 1, Bitmap.Config.ARGB_8888, 1, null)).isNull()
      }
    }
    assertThat(reporter.reports.map { it.category })
        .containsExactly(
            "DECODE_DIMENSION_VALIDATION",
            "DECODE_DIMENSION_VALIDATION",
            "DECODE_DIMENSION_VALIDATION",
            "DECODE_DIMENSION_VALIDATION",
        )
    assertThat(reporter.reports.map { it.message })
        .containsExactly(
            "Rejecting decode with invalid dimensions: 0x1",
            "Rejecting decode with invalid dimensions: 1x0",
            "Rejecting decode with invalid dimensions: 32769x1",
            "Rejecting decode with invalid dimensions: 1x32769",
        )
  }

  @Test
  fun decodeByteArray_maximumDimension_isAccepted() {
    val expected = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    var decodeCount = 0
    val decoder = createDecoder(
        PlatformDecoderOptions(
            enableDecodeDimensionValidation = true,
            preferByteArrayDecode = true,
        ),
    )

    mockStatic(BitmapFactory::class.java).use {
      whenever(
          BitmapFactory.decodeByteArray(
              any<ByteArray>(),
              any<Int>(),
              any<Int>(),
              any<BitmapFactory.Options>(),
          ),
      )
          .thenAnswer { invocation ->
            decodeCount++
            val options = invocation.getArgument<BitmapFactory.Options>(3)
            if (options.inJustDecodeBounds) {
              options.outWidth = 32768
              options.outHeight = 32768
              null
            } else {
              expected
            }
          }

      val result = decoder.decode(byteArrayOf(1), 0, 1, Bitmap.Config.ARGB_8888, 1, null)

      assertThat(result).isSameAs(expected)
    }
    assertThat(decodeCount).isEqualTo(2)
  }

  @Test
  fun decodeByteArray_rejectedOptions_retriesWithSafeSampledDefaultsAndReleasesBuffer() {
    val rejection = IllegalArgumentException("invalid options")
    val fallback = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    val buffer = ByteBuffer.allocate(128)
    val bufferPool = RecordingBufferPool(buffer)
    val decoder = createDecoder(
        PlatformDecoderOptions(preferByteArrayDecode = true, enableSampledDecodeRetry = true),
        bufferPool,
    )

    mockStatic(BitmapFactory::class.java).use {
      whenever(
          BitmapFactory.decodeByteArray(
              any<ByteArray>(),
              any<Int>(),
              any<Int>(),
              any<BitmapFactory.Options>(),
          ),
      )
          .thenThrow(rejection)
          .thenAnswer { invocation ->
            val options = invocation.getArgument<BitmapFactory.Options>(3)
            assertThat(options.inSampleSize).isEqualTo(4)
            assertThat(options.inPreferredConfig).isEqualTo(Bitmap.Config.ARGB_8888)
            assertThat(options.inPreferredColorSpace).isNull()
            assertThat(options.inMutable).isFalse()
            assertThat(options.inBitmap).isNull()
            assertThat(options.inTempStorage).isNull()
            fallback
          }

      val result = decoder.decode(byteArrayOf(1), 0, 1, Bitmap.Config.RGB_565, 4, null)

      assertThat(result).isSameAs(fallback)
    }
    assertThat(bufferPool.released).containsExactly(buffer)
  }

  @Test
  fun decodeByteArray_failedRetry_reportsNativeDecoderError() {
    val rejection = IllegalArgumentException("invalid options")
    val reporter = RecordingErrorReporter()
    val decoder = createDecoder(
        PlatformDecoderOptions(
            catchNativeDecoderErrors = true,
            errorReporter = reporter,
            preferByteArrayDecode = true,
            enableSampledDecodeRetry = true,
        ),
    )

    mockStatic(BitmapFactory::class.java).use {
      whenever(
          BitmapFactory.decodeByteArray(
              any<ByteArray>(),
              any<Int>(),
              any<Int>(),
              any<BitmapFactory.Options>(),
          ),
      )
          .thenThrow(rejection)
          .thenReturn(null)

      val result = decoder.decode(byteArrayOf(1), 0, 1, Bitmap.Config.ARGB_8888, 4, null)

      assertThat(result).isNull()
    }
    assertThat(reporter.reports)
        .containsExactly(
            ErrorReport("NATIVE_DECODER_ERROR", "Native decoder error", rejection),
        )
  }

  @Test
  fun decodeByteArray_repeatedRejection_throwsAndReleasesBuffer() {
    val rejection = IllegalArgumentException("invalid options")
    val buffer = ByteBuffer.allocate(128)
    val bufferPool = RecordingBufferPool(buffer)
    val decoder = createDecoder(
        PlatformDecoderOptions(preferByteArrayDecode = true, enableSampledDecodeRetry = true),
        bufferPool,
    )

    mockStatic(BitmapFactory::class.java).use {
      whenever(
          BitmapFactory.decodeByteArray(
              any<ByteArray>(),
              any<Int>(),
              any<Int>(),
              any<BitmapFactory.Options>(),
          ),
      )
          .thenThrow(rejection)

      assertThatThrownBy {
            decoder.decode(byteArrayOf(1), 0, 1, Bitmap.Config.ARGB_8888, 4, null)
          }
          .isSameAs(rejection)
    }
    assertThat(bufferPool.released).containsExactly(buffer)
  }

  @Test
  fun decodeStream_rejectedReuse_retriesWithSafeSampledDefaults() {
    val pooledBitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.RGB_565)
    val bitmapPool = RecordingBitmapPool(pooledBitmap)
    val buffer = ByteBuffer.allocate(128)
    val bufferPool = RecordingBufferPool(buffer)
    val fallback = Bitmap.createBitmap(1, 1, Bitmap.Config.RGB_565)
    val displayP3 = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
    val options =
        decodeOptions(width = 4000, height = 3000).apply {
          inSampleSize = 4
          inPreferredConfig = Bitmap.Config.RGB_565
        }
    val decoder = createDecoder(
        PlatformDecoderOptions(forceSrgbColorSpace = false, enableSampledDecodeRetry = true),
        bufferPool,
        bitmapPool,
        { _, _, _ -> 2 },
    )
    val input = ByteArrayInputStream(byteArrayOf(1, 2))
    var attempts = 0

    mockStatic(BitmapFactory::class.java).use {
      whenever(
          BitmapFactory.decodeStream(
              any<InputStream>(),
              isNull(),
              any<BitmapFactory.Options>(),
          ),
      )
          .thenAnswer { invocation ->
            attempts++
            val stream = invocation.getArgument<InputStream>(0)
            val decodeOptions = invocation.getArgument<BitmapFactory.Options>(2)
            assertThat(decodeOptions.inSampleSize).isEqualTo(4)
            assertThat(stream.read()).isEqualTo(1)
            if (attempts == 1) {
              assertThat(decodeOptions.inPreferredConfig).isEqualTo(Bitmap.Config.RGB_565)
              assertThat(decodeOptions.inPreferredColorSpace).isEqualTo(displayP3)
              assertThat(decodeOptions.inBitmap).isSameAs(pooledBitmap)
              throw IllegalArgumentException("incompatible reuse bitmap")
            }
            assertThat(decodeOptions).isNotSameAs(options)
            assertThat(decodeOptions.inPreferredConfig).isEqualTo(Bitmap.Config.ARGB_8888)
            assertThat(decodeOptions.inPreferredColorSpace).isNull()
            assertThat(decodeOptions.inBitmap).isNull()
            assertThat(decodeOptions.inTempStorage).isNull()
            fallback
          }

      assertThat(decoder.decode(input, options, null, displayP3)).isSameAs(fallback)
    }
    assertThat(attempts).isEqualTo(2)
    assertThat(bitmapPool.released).containsExactly(pooledBitmap)
    assertThat(bufferPool.released).containsExactly(buffer)
  }

  @Test
  fun decodeStream_repeatedRejection_honorsErrorGateAndReleasesResources() {
    for (catchErrors in listOf(false, true)) {
      val firstError = IllegalArgumentException("incompatible reuse bitmap")
      val retryError = IllegalArgumentException("fallback decode rejected")
      val reporter = RecordingErrorReporter()
      val pooledBitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
      val bitmapPool = RecordingBitmapPool(pooledBitmap)
      val buffer = ByteBuffer.allocate(128)
      val bufferPool = RecordingBufferPool(buffer)
      val decoder = createDecoder(
          PlatformDecoderOptions(
              catchNativeDecoderErrors = catchErrors,
              errorReporter = reporter,
              enableSampledDecodeRetry = true,
          ),
          bufferPool,
          bitmapPool,
          { _, _, _ -> 4 },
      )
      val input = ByteArrayInputStream(byteArrayOf(1))
      val options = decodeOptions(width = 4000, height = 3000).apply { inSampleSize = 4 }

      mockStatic(BitmapFactory::class.java).use {
        whenever(
            BitmapFactory.decodeStream(
                any<InputStream>(),
                isNull(),
                any<BitmapFactory.Options>(),
            ),
        )
            .thenThrow(firstError)
            .thenThrow(retryError)
        whenever(BitmapFactory.decodeStream(any<InputStream>())).thenThrow(retryError)

        if (catchErrors) {
          assertThat(decoder.decode(input, options, null, null)).isNull()
          assertThat(reporter.reports)
              .containsExactly(
                  ErrorReport("NATIVE_DECODER_ERROR", "Native decoder error", retryError),
              )
        } else {
          assertThatThrownBy { decoder.decode(input, options, null, null) }.isSameAs(retryError)
          assertThat(reporter.reports).isEmpty()
        }
      }
      assertThat(bitmapPool.released).containsExactly(pooledBitmap)
      assertThat(bufferPool.released).containsExactly(buffer)
    }
  }

  @Test
  fun decodeByteArray_retryErrors_preserveOomAndHonorNativeErrorGate() {
    for (error in
        listOf(
            IllegalStateException("decoder failure"),
            OutOfMemoryError("fallback allocation"),
            UnsatisfiedLinkError("decoder"),
            AssertionError("fatal decoder error"),
        )) {
      for (catchErrors in listOf(false, true)) {
        val reporter = RecordingErrorReporter()
        val buffer = ByteBuffer.allocate(128)
        val bufferPool = RecordingBufferPool(buffer)
        val decoder = createDecoder(
            PlatformDecoderOptions(
                catchNativeDecoderErrors = catchErrors,
                errorReporter = reporter,
                preferByteArrayDecode = true,
                enableSampledDecodeRetry = true,
            ),
            bufferPool,
        )

        mockStatic(BitmapFactory::class.java).use {
          whenever(
              BitmapFactory.decodeByteArray(
                  any<ByteArray>(),
                  any<Int>(),
                  any<Int>(),
                  any<BitmapFactory.Options>(),
              ),
          )
              .thenThrow(IllegalArgumentException("invalid options"))
              .thenThrow(error)
          whenever(BitmapFactory.decodeByteArray(any<ByteArray>(), any<Int>(), any<Int>()))
              .thenAnswer { throw AssertionError("Unexpected legacy retry") }

          if (catchErrors && (error is LinkageError || error is RuntimeException)) {
            assertThat(decoder.decode(byteArrayOf(1), 0, 1, Bitmap.Config.ARGB_8888, 4, null))
                .isNull()
            assertThat(reporter.reports)
                .containsExactly(ErrorReport("NATIVE_DECODER_ERROR", "Native decoder error", error))
          } else {
            assertThatThrownBy {
                  decoder.decode(byteArrayOf(1), 0, 1, Bitmap.Config.ARGB_8888, 4, null)
                }
                .isSameAs(error)
            assertThat(reporter.reports).isEmpty()
          }
        }
        assertThat(bufferPool.released).containsExactly(buffer)
      }
    }
  }

  @Test
  fun decodeStream_retryErrors_preserveOomAndHonorNativeErrorGate() {
    for (error in
        listOf(
            IllegalStateException("decoder failure"),
            OutOfMemoryError("fallback allocation"),
            UnsatisfiedLinkError("decoder"),
            AssertionError("fatal decoder error"),
        )) {
      for (catchErrors in listOf(false, true)) {
        val reporter = RecordingErrorReporter()
        val pooledBitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val bitmapPool = RecordingBitmapPool(pooledBitmap)
        val buffer = ByteBuffer.allocate(128)
        val bufferPool = RecordingBufferPool(buffer)
        val decoder = createDecoder(
            PlatformDecoderOptions(
                catchNativeDecoderErrors = catchErrors,
                errorReporter = reporter,
                enableSampledDecodeRetry = true,
            ),
            bufferPool,
            bitmapPool,
            { _, _, _ -> 4 },
        )
        val input = ByteArrayInputStream(byteArrayOf(1))
        val options = decodeOptions(width = 4000, height = 3000).apply { inSampleSize = 4 }

        mockStatic(BitmapFactory::class.java).use {
          whenever(
              BitmapFactory.decodeStream(
                  any<InputStream>(),
                  isNull(),
                  any<BitmapFactory.Options>(),
              ),
          )
              .thenThrow(IllegalArgumentException("incompatible reuse bitmap"))
              .thenThrow(error)
          whenever(BitmapFactory.decodeStream(any<InputStream>())).thenAnswer {
            throw AssertionError("Unexpected legacy retry")
          }

          if (catchErrors && (error is LinkageError || error is RuntimeException)) {
            assertThat(decoder.decode(input, options, null, null)).isNull()
            assertThat(reporter.reports)
                .containsExactly(ErrorReport("NATIVE_DECODER_ERROR", "Native decoder error", error))
          } else {
            assertThatThrownBy { decoder.decode(input, options, null, null) }.isSameAs(error)
            assertThat(reporter.reports).isEmpty()
          }
        }
        assertThat(bitmapPool.released).containsExactly(pooledBitmap)
        assertThat(bufferPool.released).containsExactly(buffer)
      }
    }
  }

  @Test
  fun decodeByteArray_sampledRejectionOrNull_attemptsOneFinalLegacyDecode() {
    for (rejectSample in listOf(false, true)) {
      val firstError = IllegalArgumentException("original options")
      val fallback = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
      val buffer = ByteBuffer.allocate(128)
      val bufferPool = RecordingBufferPool(buffer)
      val input = byteArrayOf(10, 20, 30)
      val decoder = createDecoder(
          PlatformDecoderOptions(preferByteArrayDecode = true, enableSampledDecodeRetry = true),
          bufferPool,
      )
      var attempts = 0

      mockStatic(BitmapFactory::class.java).use {
        whenever(
            BitmapFactory.decodeByteArray(
                any<ByteArray>(),
                any<Int>(),
                any<Int>(),
                any<BitmapFactory.Options>(),
            ),
        )
            .thenAnswer { invocation ->
              attempts++
              assertThat(invocation.getArgument<ByteArray>(0)).isSameAs(input)
              assertThat(invocation.getArgument<Int>(1)).isEqualTo(1)
              assertThat(invocation.getArgument<Int>(2)).isEqualTo(1)
              if (attempts == 1) throw firstError
              val options = invocation.getArgument<BitmapFactory.Options>(3)
              assertThat(options.inSampleSize).isEqualTo(4)
              assertThat(options.inBitmap).isNull()
              assertThat(options.inTempStorage).isNull()
              if (rejectSample) throw IllegalArgumentException("sample rejected")
              null
            }
        whenever(BitmapFactory.decodeByteArray(any<ByteArray>(), any<Int>(), any<Int>()))
            .thenAnswer { invocation ->
              attempts++
              assertThat(invocation.getArgument<ByteArray>(0)).isSameAs(input)
              assertThat(invocation.getArgument<Int>(1)).isEqualTo(1)
              assertThat(invocation.getArgument<Int>(2)).isEqualTo(1)
              fallback
            }

        assertThat(decoder.decode(input, 1, 1, Bitmap.Config.RGB_565, 4, null)).isSameAs(fallback)
      }
      assertThat(attempts).isEqualTo(3)
      assertThat(bufferPool.released).containsExactly(buffer)
    }
  }

  @Test
  fun decodeStream_sampledRejectionOrNull_rewindsBeforeBothRetries() {
    for (rejectSample in listOf(false, true)) {
      val firstError = IllegalArgumentException("incompatible reuse")
      val pooledBitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
      val bitmapPool = RecordingBitmapPool(pooledBitmap)
      val buffer = ByteBuffer.allocate(128)
      val bufferPool = RecordingBufferPool(buffer)
      val fallback = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
      val decoder = createDecoder(
          PlatformDecoderOptions(enableSampledDecodeRetry = true),
          bufferPool,
          bitmapPool,
          { _, _, _ -> 4 },
      )
      var resets = 0
      val input =
          object : ByteArrayInputStream(byteArrayOf(10, 20, 30)) {
            override fun reset() {
              resets++
              super.reset()
            }
          }
      val options = decodeOptions(4000, 3000).apply { inSampleSize = 4 }
      var attempts = 0

      mockStatic(BitmapFactory::class.java).use {
        whenever(
            BitmapFactory.decodeStream(
                any<InputStream>(),
                isNull(),
                any<BitmapFactory.Options>(),
            ),
        )
            .thenAnswer { invocation ->
              attempts++
              assertThat(invocation.getArgument<InputStream>(0).readBytes())
                  .containsExactly(10, 20, 30)
              if (attempts == 1) throw firstError
              assertThat(resets).isEqualTo(1)
              val sampledOptions = invocation.getArgument<BitmapFactory.Options>(2)
              assertThat(sampledOptions).isNotSameAs(options)
              assertThat(sampledOptions.inSampleSize).isEqualTo(4)
              assertThat(sampledOptions.inBitmap).isNull()
              assertThat(sampledOptions.inTempStorage).isNull()
              if (rejectSample) throw IllegalArgumentException("sample rejected")
              null
            }
        whenever(BitmapFactory.decodeStream(any<InputStream>())).thenAnswer { invocation ->
          attempts++
          assertThat(resets).isEqualTo(2)
          assertThat(invocation.getArgument<InputStream>(0).readBytes()).containsExactly(10, 20, 30)
          fallback
        }

        assertThat(decoder.decode(input, options, null, null)).isSameAs(fallback)
      }
      assertThat(attempts).isEqualTo(3)
      assertThat(resets).isEqualTo(2)
      assertThat(bitmapPool.released).containsExactly(pooledBitmap)
      assertThat(bufferPool.released).containsExactly(buffer)
    }
  }

  @Test
  fun decodeStream_retryResetFailure_preservesOriginalRejectionAndReleasesOnce() {
    for (failedReset in 1..2) {
      val firstError = IllegalArgumentException("incompatible reuse")
      val pooledBitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
      val bitmapPool = RecordingBitmapPool(pooledBitmap)
      val buffer = ByteBuffer.allocate(128)
      val bufferPool = RecordingBufferPool(buffer)
      val reporter = RecordingErrorReporter()
      val decoder = createDecoder(
          PlatformDecoderOptions(
              enableSampledDecodeRetry = true,
              catchNativeDecoderErrors = true,
              errorReporter = reporter,
          ),
          bufferPool,
          bitmapPool,
          { _, _, _ -> 4 },
      )
      var resets = 0
      val input =
          object : ByteArrayInputStream(byteArrayOf(1)) {
            override fun reset() {
              if (++resets == failedReset) throw java.io.IOException("not rewindable")
              super.reset()
            }
          }
      var attempts = 0
      mockStatic(BitmapFactory::class.java).use {
        whenever(
            BitmapFactory.decodeStream(
                any<InputStream>(),
                isNull(),
                any<BitmapFactory.Options>(),
            ),
        )
            .thenAnswer {
              attempts++
              if (attempts == 1) throw firstError
              null
            }
        whenever(BitmapFactory.decodeStream(any<InputStream>())).thenAnswer {
          error("Decode attempted after reset failure")
        }

        assertThatThrownBy {
              decoder.decode(
                  input,
                  decodeOptions(4000, 3000).apply { inSampleSize = 4 },
                  null,
                  null,
              )
            }
            .isSameAs(firstError)
      }
      assertThat(attempts).isEqualTo(failedReset)
      assertThat(resets).isEqualTo(failedReset)
      assertThat(reporter.reports).isEmpty()
      assertThat(bitmapPool.released).containsExactly(pooledBitmap)
      assertThat(bufferPool.released).containsExactly(buffer)
    }
  }

  @Test
  fun decodeByteArray_control_usesOnlyLegacyFallbackAndPreservesNullSemantics() {
    for (catchErrors in listOf(false, true)) {
      for (returnsNull in listOf(false, true)) {
        val firstError = IllegalArgumentException("original options")
        val fallback = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val reporter = RecordingErrorReporter()
        val buffer = ByteBuffer.allocate(128)
        val bufferPool = RecordingBufferPool(buffer)
        val decoder = createDecoder(
            PlatformDecoderOptions(
                preferByteArrayDecode = true,
                catchNativeDecoderErrors = catchErrors,
                errorReporter = reporter,
            ),
            bufferPool,
        )
        var optionsAttempts = 0
        var legacyAttempts = 0
        mockStatic(BitmapFactory::class.java).use {
          whenever(
              BitmapFactory.decodeByteArray(
                  any<ByteArray>(),
                  any<Int>(),
                  any<Int>(),
                  any<BitmapFactory.Options>(),
              ),
          )
              .thenAnswer {
                optionsAttempts++
                throw firstError
              }
          whenever(BitmapFactory.decodeByteArray(any<ByteArray>(), any<Int>(), any<Int>()))
              .thenAnswer {
                legacyAttempts++
                if (returnsNull) null else fallback
              }

          if (returnsNull && !catchErrors) {
            assertThatThrownBy {
                  decoder.decode(byteArrayOf(1), 0, 1, Bitmap.Config.ARGB_8888, 4, null)
                }
                .isSameAs(firstError)
          } else {
            assertThat(decoder.decode(byteArrayOf(1), 0, 1, Bitmap.Config.ARGB_8888, 4, null))
                .isSameAs(if (returnsNull) null else fallback)
          }
        }
        assertThat(optionsAttempts).isEqualTo(1)
        assertThat(legacyAttempts).isEqualTo(1)
        assertThat(bufferPool.released).containsExactly(buffer)
        if (returnsNull && catchErrors) {
          assertThat(reporter.reports)
              .containsExactly(
                  ErrorReport("NATIVE_DECODER_ERROR", "Native decoder error", firstError),
              )
        } else {
          assertThat(reporter.reports).isEmpty()
        }
      }
    }
  }

  @Test
  fun decodeStream_control_usesOnlyLegacyFallbackAndAlwaysThrowsForNull() {
    for (catchErrors in listOf(false, true)) {
      for (returnsNull in listOf(false, true)) {
        val firstError = IllegalArgumentException("incompatible reuse")
        val fallback = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val pooledBitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val bitmapPool = RecordingBitmapPool(pooledBitmap)
        val buffer = ByteBuffer.allocate(128)
        val bufferPool = RecordingBufferPool(buffer)
        val reporter = RecordingErrorReporter()
        val decoder = createDecoder(
            PlatformDecoderOptions(
                catchNativeDecoderErrors = catchErrors,
                errorReporter = reporter,
            ),
            bufferPool,
            bitmapPool,
            { _, _, _ -> 4 },
        )
        val input = ByteArrayInputStream(byteArrayOf(10, 20))
        var optionsAttempts = 0
        var legacyAttempts = 0
        mockStatic(BitmapFactory::class.java).use {
          whenever(
              BitmapFactory.decodeStream(
                  any<InputStream>(),
                  isNull(),
                  any<BitmapFactory.Options>(),
              ),
          )
              .thenAnswer { invocation ->
                optionsAttempts++
                assertThat(invocation.getArgument<InputStream>(0).readBytes())
                    .containsExactly(10, 20)
                throw firstError
              }
          whenever(BitmapFactory.decodeStream(any<InputStream>())).thenAnswer { invocation ->
            legacyAttempts++
            assertThat(invocation.getArgument<InputStream>(0).readBytes()).containsExactly(10, 20)
            if (returnsNull) null else fallback
          }

          if (returnsNull) {
            assertThatThrownBy { decoder.decode(input, decodeOptions(4000, 3000), null, null) }
                .isSameAs(firstError)
          } else {
            assertThat(decoder.decode(input, decodeOptions(4000, 3000), null, null))
                .isSameAs(fallback)
          }
        }
        assertThat(optionsAttempts).isEqualTo(1)
        assertThat(legacyAttempts).isEqualTo(1)
        assertThat(reporter.reports).isEmpty()
        assertThat(bitmapPool.released).containsExactly(pooledBitmap)
        assertThat(bufferPool.released).containsExactly(buffer)
      }
    }
  }

  @Test
  fun retryControl_legacyExceptionsEscapeWithoutAddedContainment() {
    for (byteArrayPath in listOf(false, true)) {
      for (catchErrors in listOf(false, true)) {
        for (failure in
            listOf(
                IllegalStateException("legacy failure"),
                UnsatisfiedLinkError("decoder"),
                OutOfMemoryError("allocation"),
                AssertionError("fatal"),
            )) {
          val reporter = RecordingErrorReporter()
          val buffer = ByteBuffer.allocate(128)
          val bufferPool = RecordingBufferPool(buffer)
          val pooledBitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
          val bitmapPool = RecordingBitmapPool(pooledBitmap)
          val decoder = createDecoder(
              PlatformDecoderOptions(
                  preferByteArrayDecode = byteArrayPath,
                  catchNativeDecoderErrors = catchErrors,
                  errorReporter = reporter,
              ),
              bufferPool,
              if (byteArrayPath) null else bitmapPool,
              if (byteArrayPath) null else { _, _, _ -> 4 },
          )
          var attempts = 0
          mockStatic(BitmapFactory::class.java).use {
            whenever(
                BitmapFactory.decodeByteArray(
                    any<ByteArray>(),
                    any<Int>(),
                    any<Int>(),
                    any<BitmapFactory.Options>(),
                ),
            )
                .thenAnswer {
                  attempts++
                  throw IllegalArgumentException("options")
                }
            whenever(
                BitmapFactory.decodeStream(
                    any<InputStream>(),
                    isNull(),
                    any<BitmapFactory.Options>(),
                ),
            )
                .thenAnswer {
                  attempts++
                  throw IllegalArgumentException("reuse")
                }
            whenever(BitmapFactory.decodeByteArray(any<ByteArray>(), any<Int>(), any<Int>()))
                .thenAnswer {
                  attempts++
                  throw failure
                }
            whenever(BitmapFactory.decodeStream(any<InputStream>())).thenAnswer {
              attempts++
              throw failure
            }

            assertThatThrownBy {
                  if (byteArrayPath) {
                    decoder.decode(byteArrayOf(1), 0, 1, Bitmap.Config.ARGB_8888, 4, null)
                  } else {
                    decoder.decode(
                        ByteArrayInputStream(byteArrayOf(1)),
                        decodeOptions(4000, 3000),
                        null,
                        null,
                    )
                  }
                }
                .isSameAs(failure)
          }
          assertThat(attempts).isEqualTo(2)
          assertThat(reporter.reports).isEmpty()
          assertThat(bufferPool.released).containsExactly(buffer)
          assertThat(bitmapPool.released)
              .isEqualTo(if (byteArrayPath) emptyList() else listOf(pooledBitmap))
        }
      }
    }
  }

  @Test
  fun sampledRetry_exhaustionHonorsErrorGateAndPreservesFailureIdentity() {
    for (byteArrayPath in listOf(false, true)) {
      for (catchErrors in listOf(false, true)) {
        for (finalThrows in listOf(false, true)) {
          val firstError = IllegalArgumentException("original options")
          val finalError = IllegalArgumentException("legacy rejected")
          val expectedError = if (finalThrows) finalError else firstError
          val reporter = RecordingErrorReporter()
          val buffer = ByteBuffer.allocate(128)
          val bufferPool = RecordingBufferPool(buffer)
          val pooledBitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
          val bitmapPool = RecordingBitmapPool(pooledBitmap)
          val decoder = createDecoder(
              PlatformDecoderOptions(
                  preferByteArrayDecode = byteArrayPath,
                  enableSampledDecodeRetry = true,
                  catchNativeDecoderErrors = catchErrors,
                  errorReporter = reporter,
              ),
              bufferPool,
              if (byteArrayPath) null else bitmapPool,
              if (byteArrayPath) null else { _, _, _ -> 4 },
          )
          var attempts = 0
          mockStatic(BitmapFactory::class.java).use {
            whenever(
                BitmapFactory.decodeByteArray(
                    any<ByteArray>(),
                    any<Int>(),
                    any<Int>(),
                    any<BitmapFactory.Options>(),
                ),
            )
                .thenAnswer {
                  if (++attempts == 1) throw firstError
                  null
                }
            whenever(
                BitmapFactory.decodeStream(
                    any<InputStream>(),
                    isNull(),
                    any<BitmapFactory.Options>(),
                ),
            )
                .thenAnswer {
                  if (++attempts == 1) throw firstError
                  null
                }
            whenever(BitmapFactory.decodeByteArray(any<ByteArray>(), any<Int>(), any<Int>()))
                .thenAnswer {
                  attempts++
                  if (finalThrows) throw finalError
                  null
                }
            whenever(BitmapFactory.decodeStream(any<InputStream>())).thenAnswer {
              attempts++
              if (finalThrows) throw finalError
              null
            }

            val decode = {
              if (byteArrayPath) {
                decoder.decode(byteArrayOf(1), 0, 1, Bitmap.Config.ARGB_8888, 4, null)
              } else {
                decoder.decode(
                    ByteArrayInputStream(byteArrayOf(1)),
                    decodeOptions(4000, 3000).apply { inSampleSize = 4 },
                    null,
                    null,
                )
              }
            }
            if (catchErrors && (byteArrayPath || finalThrows)) {
              assertThat(decode()).isNull()
              assertThat(reporter.reports)
                  .containsExactly(
                      ErrorReport("NATIVE_DECODER_ERROR", "Native decoder error", expectedError),
                  )
            } else {
              assertThatThrownBy { decode() }.isSameAs(expectedError)
              assertThat(reporter.reports).isEmpty()
            }
          }
          assertThat(attempts).isEqualTo(3)
          assertThat(bufferPool.released).containsExactly(buffer)
          assertThat(bitmapPool.released)
              .isEqualTo(if (byteArrayPath) emptyList() else listOf(pooledBitmap))
        }
      }
    }
  }

  @Test
  fun decodeByteArray_unsampledRetry_usesOnlyLegacyFallback() {
    for (sampleSize in listOf(1, 0, -1)) {
      for (catchErrors in listOf(false, true)) {
        for (outcome in 0..2) {
          val originalError = IllegalArgumentException("original options")
          val legacyError = IllegalArgumentException("legacy rejected")
          val fallback = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
          val reporter = RecordingErrorReporter()
          val buffer = ByteBuffer.allocate(128)
          val bufferPool = RecordingBufferPool(buffer)
          val decoder = createDecoder(
              PlatformDecoderOptions(
                  preferByteArrayDecode = true,
                  enableSampledDecodeRetry = true,
                  catchNativeDecoderErrors = catchErrors,
                  errorReporter = reporter,
              ),
              bufferPool,
          )
          var optionsAttempts = 0
          var legacyAttempts = 0
          mockStatic(BitmapFactory::class.java).use {
            whenever(
                BitmapFactory.decodeByteArray(
                    any<ByteArray>(),
                    any<Int>(),
                    any<Int>(),
                    any<BitmapFactory.Options>(),
                ),
            )
                .thenAnswer {
                  optionsAttempts++
                  throw originalError
                }
            whenever(BitmapFactory.decodeByteArray(any<ByteArray>(), any<Int>(), any<Int>()))
                .thenAnswer {
                  legacyAttempts++
                  when (outcome) {
                    0 -> fallback
                    1 -> null
                    else -> throw legacyError
                  }
                }
            val decode = {
              decoder.decode(byteArrayOf(1), 0, 1, Bitmap.Config.ARGB_8888, sampleSize, null)
            }
            if (outcome == 0) {
              assertThat(decode()).isSameAs(fallback)
              assertThat(reporter.reports).isEmpty()
            } else {
              val expectedError = if (outcome == 1) originalError else legacyError
              if (catchErrors) {
                assertThat(decode()).isNull()
                assertThat(reporter.reports)
                    .containsExactly(
                        ErrorReport("NATIVE_DECODER_ERROR", "Native decoder error", expectedError),
                    )
              } else {
                assertThatThrownBy { decode() }.isSameAs(expectedError)
                assertThat(reporter.reports).isEmpty()
              }
            }
          }
          assertThat(optionsAttempts).isEqualTo(1)
          assertThat(legacyAttempts).isEqualTo(1)
          assertThat(bufferPool.released).containsExactly(buffer)
        }
      }
    }
  }

  @Test
  fun decodeStream_unsampledRetry_rewindsOnlyForLegacyFallback() {
    for (sampleSize in listOf(1, 0, -1)) {
      for (catchErrors in listOf(false, true)) {
        for (outcome in 0..2) {
          val originalError = IllegalArgumentException("incompatible reuse")
          val legacyError = IllegalArgumentException("legacy rejected")
          val fallback = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
          val reporter = RecordingErrorReporter()
          val buffer = ByteBuffer.allocate(128)
          val bufferPool = RecordingBufferPool(buffer)
          val pooledBitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
          val bitmapPool = RecordingBitmapPool(pooledBitmap)
          val decoder = createDecoder(
              PlatformDecoderOptions(
                  enableSampledDecodeRetry = true,
                  catchNativeDecoderErrors = catchErrors,
                  errorReporter = reporter,
              ),
              bufferPool,
              bitmapPool,
              { _, _, _ -> 4 },
          )
          var resets = 0
          val input =
              object : ByteArrayInputStream(byteArrayOf(10, 20)) {
                override fun reset() {
                  resets++
                  super.reset()
                }
              }
          var optionsAttempts = 0
          var legacyAttempts = 0
          mockStatic(BitmapFactory::class.java).use {
            whenever(
                BitmapFactory.decodeStream(
                    any<InputStream>(),
                    isNull(),
                    any<BitmapFactory.Options>(),
                ),
            )
                .thenAnswer { invocation ->
                  optionsAttempts++
                  assertThat(invocation.getArgument<InputStream>(0).readBytes())
                      .containsExactly(10, 20)
                  throw originalError
                }
            whenever(BitmapFactory.decodeStream(any<InputStream>())).thenAnswer { invocation ->
              legacyAttempts++
              assertThat(invocation.getArgument<InputStream>(0).readBytes()).containsExactly(10, 20)
              when (outcome) {
                0 -> fallback
                1 -> null
                else -> throw legacyError
              }
            }
            val decode = {
              decoder.decode(
                  input,
                  decodeOptions(4000, 3000).apply { inSampleSize = sampleSize },
                  null,
                  null,
              )
            }
            if (outcome == 0) {
              assertThat(decode()).isSameAs(fallback)
              assertThat(reporter.reports).isEmpty()
            } else {
              val expectedError = if (outcome == 1) originalError else legacyError
              if (catchErrors && outcome == 2) {
                assertThat(decode()).isNull()
                assertThat(reporter.reports)
                    .containsExactly(
                        ErrorReport("NATIVE_DECODER_ERROR", "Native decoder error", expectedError),
                    )
              } else {
                assertThatThrownBy { decode() }.isSameAs(expectedError)
                assertThat(reporter.reports).isEmpty()
              }
            }
          }
          assertThat(optionsAttempts).isEqualTo(1)
          assertThat(legacyAttempts).isEqualTo(1)
          assertThat(resets).isEqualTo(1)
          assertThat(bufferPool.released).containsExactly(buffer)
          assertThat(bitmapPool.released).containsExactly(pooledBitmap)
        }
      }
    }
  }

  @Test
  fun decodeStream_withRegion_usesSampledRegionSizeForPooledBitmap() {
    val pooledBitmap = Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888)
    val bitmapPool = RecordingBitmapPool(pooledBitmap)
    val regionDecoder = mock<BitmapRegionDecoder>()
    val options =
        BitmapFactory.Options().apply {
          outWidth = 20
          outHeight = 10
          inSampleSize = 2
          inPreferredConfig = Bitmap.Config.ARGB_8888
        }
    val decoder = createDecoder(
        PlatformDecoderOptions(),
        bitmapPool = bitmapPool,
        bitmapSizeCalculator = { width, height, _ -> width * height * 4 },
    )

    mockStatic(BitmapRegionDecoder::class.java).use {
      whenever(BitmapRegionDecoder.newInstance(any<InputStream>(), any<Boolean>()))
          .thenReturn(regionDecoder)
      whenever(regionDecoder.decodeRegion(any<Rect>(), any<BitmapFactory.Options>()))
          .thenReturn(pooledBitmap)

      val result =
          decoder.decode(
              ByteArrayInputStream(byteArrayOf(1)),
              options,
              Rect(0, 0, 8, 6),
              null,
          )

      assertThat(result).isSameAs(pooledBitmap)
    }
    assertThat(bitmapPool.requestedSizes).containsExactly(48)
    assertThat(bitmapPool.released).isEmpty()
  }

  @Test
  fun decodeStream_whenDecoderReturnsDifferentBitmap_releasesBothAndThrows() {
    val pooledBitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
    val decodedBitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
    val bitmapPool = RecordingBitmapPool(pooledBitmap)
    val options = decodeOptions(width = 2, height = 2)
    val decoder = createDecoder(
        PlatformDecoderOptions(),
        bitmapPool = bitmapPool,
        bitmapSizeCalculator = { width, height, _ -> width * height * 4 },
    )

    mockStatic(BitmapFactory::class.java).use {
      whenever(
          BitmapFactory.decodeStream(
              any<InputStream>(),
              isNull(),
              any<BitmapFactory.Options>(),
          ),
      )
          .thenReturn(decodedBitmap)

      assertThatThrownBy {
            decoder.decode(ByteArrayInputStream(byteArrayOf(1)), options, null, null)
          }
          .isInstanceOf(IllegalStateException::class.java)
    }
    assertThat(bitmapPool.released).containsExactly(pooledBitmap)
    assertThat(decodedBitmap.isRecycled).isTrue()
  }

  @Test
  fun decodeStream_nativeErrorCaught_reportsAndReleasesResources() {
    val error = UnsatisfiedLinkError("native decoder failed")
    val reporter = RecordingErrorReporter()
    val pooledBitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
    val bitmapPool = RecordingBitmapPool(pooledBitmap)
    val buffer = ByteBuffer.allocate(128)
    val bufferPool = RecordingBufferPool(buffer)
    val decoder = createDecoder(
        PlatformDecoderOptions(catchNativeDecoderErrors = true, errorReporter = reporter),
        bufferPool,
        bitmapPool,
        { width, height, _ -> width * height * 4 },
    )

    mockStatic(BitmapFactory::class.java).use {
      whenever(
          BitmapFactory.decodeStream(
              any<InputStream>(),
              isNull(),
              any<BitmapFactory.Options>(),
          ),
      )
          .thenThrow(error)

      val result =
          decoder.decode(
              ByteArrayInputStream(byteArrayOf(1)),
              decodeOptions(width = 2, height = 2),
              null,
              null,
          )

      assertThat(result).isNull()
    }
    assertThat(reporter.reports)
        .containsExactly(
            ErrorReport("NATIVE_DECODER_ERROR", "Native decoder error", error),
        )
    assertThat(bitmapPool.released).containsExactly(pooledBitmap)
    assertThat(bufferPool.released).containsExactly(buffer)
  }

  @Test
  fun decodeJpeg_partialIncompleteInput_limitsAppendsEoiAndClosesStream() {
    val original = byteArrayOf(10, 20, 30, 40, 50, 60)
    val input = CloseTrackingInputStream(original)
    val expected = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    var decodedBytes: ByteArray? = null
    val decoder = createDecoder(PlatformDecoderOptions())

    mockStatic(BitmapFactory::class.java).use {
      whenever(
          BitmapFactory.decodeStream(
              any<InputStream>(),
              isNull(),
              any<BitmapFactory.Options>(),
          ),
      )
          .thenAnswer { invocation ->
            decodedBytes = invocation.getArgument<InputStream>(0).readBytes()
            expected
          }

      val result =
          decoder.decodeJpeg(
              input,
              null,
              1,
              Bitmap.Config.ARGB_8888,
              null,
              null,
              original.size,
              4,
              false,
          )

      assertThat(result).isSameAs(expected)
    }
    assertThat(decodedBytes).containsExactly(10, 20, 30, 40, -1, -39)
    assertThat(input.closed).isTrue()
  }

  @Test
  fun decode_withInvalidPrePass_throwsBeforeMainDecode() {
    val decoder = createDecoder(PlatformDecoderOptions())

    mockStatic(BitmapFactory::class.java).use {
      whenever(
          BitmapFactory.decodeStream(
              any<InputStream>(),
              isNull(),
              any<BitmapFactory.Options>(),
          ),
      )
          .thenAnswer { invocation ->
            invocation.getArgument<BitmapFactory.Options>(2).also { options ->
              options.outWidth = -1
              options.outHeight = -1
            }
            null
          }

      assertThatThrownBy {
            decoder.decode(
                ByteArrayInputStream(byteArrayOf(1)),
                ByteArrayInputStream(byteArrayOf(2)),
                1,
                Bitmap.Config.ARGB_8888,
                null,
                null,
            )
          }
          .isInstanceOf(IllegalArgumentException::class.java)
    }
  }

  @Test
  fun decodeStream_maximumDimensionOrValidationOff_isAccepted() {
    val expected = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    val reporter = RecordingErrorReporter()
    val validating = createDecoder(
        PlatformDecoderOptions(enableDecodeDimensionValidation = true, errorReporter = reporter),
    )
    val notValidating = createDecoder(PlatformDecoderOptions(errorReporter = reporter))

    mockStatic(BitmapFactory::class.java).use {
      whenever(
          BitmapFactory.decodeStream(
              any<InputStream>(),
              isNull(),
              any<BitmapFactory.Options>(),
          ),
      )
          .thenReturn(expected)

      val stream = ByteArrayInputStream(byteArrayOf(1))
      assertThat(validating.decode(stream, decodeOptions(32768, 32768), null, null))
          .isSameAs(expected)
      assertThat(notValidating.decode(stream, decodeOptions(0, 1), null, null)).isSameAs(expected)
    }
    assertThat(reporter.reports).isEmpty()
  }

  @Test
  fun decodeStream_invalidDimensions_reportsEachRejectedBoundary() {
    val reporter = RecordingErrorReporter()
    val decoder = createDecoder(
        PlatformDecoderOptions(enableDecodeDimensionValidation = true, errorReporter = reporter),
    )

    for ((width, height) in listOf(0 to 1, 1 to 0, 32769 to 1, 1 to 32769)) {
      val result =
          decoder.decode(
              ByteArrayInputStream(byteArrayOf(1)),
              decodeOptions(width, height),
              null,
              null,
          )
      assertThat(result).isNull()
    }
    assertThat(
        decoder.decode(ByteArrayInputStream(encodePng(2, 2)), decodeOptions(2, 2), null, null),
    )
        .isNotNull()
    assertThat(reporter.reports.map { it.message })
        .containsExactly(
            "Rejecting decode with invalid dimensions: 0x1",
            "Rejecting decode with invalid dimensions: 1x0",
            "Rejecting decode with invalid dimensions: 32769x1",
            "Rejecting decode with invalid dimensions: 1x32769",
        )
  }

  @Test
  fun decodeStream_imageDecoderEnabled_decodesPngWithImageDecoder() {
    val expected = Bitmap.createBitmap(3, 2, Bitmap.Config.ARGB_8888)
    val imageDecoder = mock<ImageDecoder>()
    val boundsFlags = mutableListOf<Boolean>()
    val bitmapPool = RecordingBitmapPool(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
    val decoder = createDecoder(
        PlatformDecoderOptions(useImageDecoderForStaticDecode = true),
        bitmapPool = bitmapPool,
        bitmapSizeCalculator = { width, height, _ -> width * height * 4 },
    )
    val png = encodePng(width = 6, height = 4)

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
            boundsFlags.add(options.inJustDecodeBounds)
            options.outWidth = 6
            options.outHeight = 4
            null
          }
      mockStatic(ImageDecoder::class.java).use {
        whenever(ImageDecoder.createSource(any<ByteBuffer>())).thenReturn(mock())
        whenever(
            ImageDecoder.decodeBitmap(
                any<ImageDecoder.Source>(),
                any<ImageDecoder.OnHeaderDecodedListener>(),
            ),
        )
            .thenAnswer { invocation ->
              invocation
                  .getArgument<ImageDecoder.OnHeaderDecodedListener>(1)
                  .onHeaderDecoded(imageDecoder, mock(), mock())
              expected
            }

        val result =
            decoder.decode(
                ByteArrayInputStream(png),
                ByteArrayInputStream(png),
                2,
                Bitmap.Config.ARGB_8888,
                null,
                null,
            )

        assertThat(result).isSameAs(expected)
      }
    }
    assertThat(boundsFlags).containsExactly(true)
    assertThat(bitmapPool.requestedSizes).isEmpty()
    verify(imageDecoder).allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    verify(imageDecoder).isMutableRequired = false
    verify(imageDecoder).setTargetSampleSize(2)
    verify(imageDecoder).setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
    verify(imageDecoder).setOnPartialImageListener(any())
  }

  @Test
  fun decodeStream_markableStream_sniffsHeaderBeforeCopy() {
    val expected = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    val jpegStream = ByteArrayInputStream(encode(Bitmap.CompressFormat.JPEG, width = 4, height = 4))
    val png = encodePng(width = 4, height = 4)
    var sourceSize = -1
    val decoder = createDecoder(PlatformDecoderOptions(useImageDecoderForStaticDecode = true))

    mockStatic(BitmapFactory::class.java).use {
      whenever(
          BitmapFactory.decodeStream(any<InputStream>(), isNull(), any<BitmapFactory.Options>()),
      )
          .thenAnswer { invocation ->
            assertThat(invocation.getArgument<InputStream>(0)).isSameAs(jpegStream)
            expected
          }
      mockStatic(ImageDecoder::class.java).use {
        whenever(ImageDecoder.createSource(any<ByteBuffer>())).thenAnswer { invocation ->
          sourceSize = invocation.getArgument<ByteBuffer>(0).remaining()
          mock<ImageDecoder.Source>()
        }
        whenever(
            ImageDecoder.decodeBitmap(
                any<ImageDecoder.Source>(),
                any<ImageDecoder.OnHeaderDecodedListener>(),
            ),
        )
            .thenReturn(expected)

        assertThat(decoder.decode(jpegStream, null, 1, Bitmap.Config.ARGB_8888, null, null))
            .isSameAs(expected)
        assertThat(
            decoder.decode(ByteArrayInputStream(png), null, 1, Bitmap.Config.ARGB_8888, null, null),
        )
            .isSameAs(expected)
      }
    }
    assertThat(sourceSize).isEqualTo(png.size)
  }

  @Test
  fun decodeStream_imageDecoderReadError_honorsNativeErrorGate() {
    val failingStream =
        object : InputStream() {
          override fun read(): Int = throw OutOfMemoryError("read")
        }
    val reporter = RecordingErrorReporter()
    val catching = createDecoder(
        PlatformDecoderOptions(
            catchNativeDecoderErrors = true,
            useImageDecoderForStaticDecode = true,
            errorReporter = reporter,
        ),
    )
    val throwing = createDecoder(PlatformDecoderOptions(useImageDecoderForStaticDecode = true))

    assertThat(catching.decode(failingStream, null, 1, Bitmap.Config.ARGB_8888, null, null))
        .isNull()
    assertThat(reporter.reports.map { it.category }).containsExactly("NATIVE_DECODER_ERROR")
    assertThatThrownBy {
          throwing.decode(failingStream, null, 1, Bitmap.Config.ARGB_8888, null, null)
        }
        .isInstanceOf(OutOfMemoryError::class.java)
  }

  @Test
  fun decodeStream_imageDecoderReadIOException_returnsNullAndReports() {
    val failingStream =
        object : InputStream() {
          override fun read(): Int = throw IOException("read")
        }
    val reporter = RecordingErrorReporter()
    val decoder = createDecoder(
        PlatformDecoderOptions(useImageDecoderForStaticDecode = true, errorReporter = reporter),
    )

    assertThat(decoder.decode(failingStream, null, 1, Bitmap.Config.ARGB_8888, null, null)).isNull()
    assertThat(reporter.reports.map { it.category }).containsExactly("IMAGE_DECODER_ERROR")
  }

  @Test
  fun decodeStream_imageDecoderInvalidDimensions_rejectsBeforeRead() {
    val unreadableStream =
        object : InputStream() {
          override fun read(): Int = throw AssertionError("stream read")
        }
    val reporter = RecordingErrorReporter()
    val decoder = createDecoder(
        PlatformDecoderOptions(
            enableDecodeDimensionValidation = true,
            useImageDecoderForStaticDecode = true,
            errorReporter = reporter,
        ),
    )

    assertThat(decoder.decode(unreadableStream, null, 1, Bitmap.Config.ARGB_8888, null, null))
        .isNull()
    assertThat(reporter.reports.map { it.category }).containsExactly("DECODE_DIMENSION_VALIDATION")
  }

  @Test
  fun decodeStream_imageDecoderFails_returnsNullAndReports() {
    val cases = listOf(
        IOException("corrupt") to "IMAGE_DECODER_ERROR",
        OutOfMemoryError("failed to allocate hardware Bitmap!") to "NATIVE_DECODER_ERROR",
        IllegalArgumentException("non-RGB target color space") to "NATIVE_DECODER_ERROR",
        IllegalStateException("native decode failure") to "NATIVE_DECODER_ERROR",
    )
    for ((failure, category) in cases) {
      val reporter = RecordingErrorReporter()
      val decoder = createDecoder(
          PlatformDecoderOptions(
              catchNativeDecoderErrors = true,
              useImageDecoderForStaticDecode = true,
              errorReporter = reporter,
          ),
      )

      mockStatic(BitmapFactory::class.java).use { bitmapFactory ->
        mockStatic(ImageDecoder::class.java).use {
          whenever(ImageDecoder.createSource(any<ByteBuffer>())).thenReturn(mock())
          whenever(
              ImageDecoder.decodeBitmap(
                  any<ImageDecoder.Source>(),
                  any<ImageDecoder.OnHeaderDecodedListener>(),
              ),
          )
              .thenThrow(failure)

          val result =
              decoder.decode(
                  ByteArrayInputStream(encodePng(width = 2, height = 2)),
                  null,
                  1,
                  Bitmap.Config.ARGB_8888,
                  null,
                  null,
              )

          assertThat(result).isNull()
        }
        bitmapFactory.verifyNoInteractions()
      }
      assertThat(reporter.reports.map { it.category }).containsExactly(category)
    }
  }

  @Test
  fun decodeStream_jpegDisabledOrRegion_keepsBitmapFactory() {
    val png = encodePng(width = 4, height = 4)
    val cases = listOf(
        Triple(true, encode(Bitmap.CompressFormat.JPEG, width = 4, height = 4), null),
        Triple(false, png, null),
        Triple(true, png, Rect(0, 0, 2, 2)),
    )

    mockStatic(ImageDecoder::class.java).use { imageDecoder ->
      for ((enabled, data, region) in cases) {
        val decoder =
            createDecoder(PlatformDecoderOptions(useImageDecoderForStaticDecode = enabled))
        val result =
            decoder.decode(
                ByteArrayInputStream(data),
                null,
                1,
                Bitmap.Config.ARGB_8888,
                region,
                null,
            )
        assertThat(result).isNotNull()
      }
      imageDecoder.verifyNoInteractions()
    }
  }

  @Test
  fun decodeStream_orientedFormats_keepBitmapFactory() {
    val expected = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    val avif = byteArrayOf(0, 0, 0, 0x1C) + "ftypavif".toByteArray(Charsets.US_ASCII) + ByteArray(8)
    val dng = byteArrayOf(0x49, 0x49, 0x2A, 0) + ByteArray(16)
    val decoder = createDecoder(PlatformDecoderOptions(useImageDecoderForStaticDecode = true))

    mockStatic(BitmapFactory::class.java).use {
      whenever(
          BitmapFactory.decodeStream(
              any<InputStream>(),
              isNull(),
              any<BitmapFactory.Options>(),
          ),
      )
          .thenReturn(expected)
      mockStatic(ImageDecoder::class.java).use { imageDecoder ->
        for (data in
            listOf(avif, dng, extendedWebp(0x08), extendedWebp(0x18), extendedWebp(0x0A))) {
          val result =
              decoder.decode(
                  ByteArrayInputStream(data),
                  null,
                  1,
                  Bitmap.Config.ARGB_8888,
                  null,
                  null,
              )
          assertThat(result).isSameAs(expected)
        }
        imageDecoder.verifyNoInteractions()

        decoder.decode(
            ByteArrayInputStream(extendedWebp(0x10)),
            null,
            1,
            Bitmap.Config.ARGB_8888,
            null,
            null,
        )
        imageDecoder.verify { ImageDecoder.createSource(any<ByteBuffer>()) }
      }
    }
  }

  private fun createDecoder(
      options: PlatformDecoderOptions,
      bufferPool: Pools.Pool<ByteBuffer> = RecordingBufferPool(ByteBuffer.allocate(128)),
      bitmapPool: BitmapPool? = null,
      bitmapSizeCalculator: ((Int, Int, BitmapFactory.Options) -> Int)? = null,
  ): DefaultRawBitmapDecoder =
      DefaultRawBitmapDecoder(bufferPool, options, bitmapPool, bitmapSizeCalculator)

  private fun decodeOptions(width: Int, height: Int): BitmapFactory.Options =
      BitmapFactory.Options().apply {
        outWidth = width
        outHeight = height
        inSampleSize = 1
        inPreferredConfig = Bitmap.Config.ARGB_8888
      }

  private fun extendedWebp(flags: Int): ByteArray =
      "RIFF".toByteArray(Charsets.US_ASCII) +
          ByteArray(4) +
          "WEBPVP8X".toByteArray(Charsets.US_ASCII) +
          byteArrayOf(10, 0, 0, 0, flags.toByte()) +
          ByteArray(9)

  private fun encodePng(width: Int, height: Int): ByteArray =
      encode(Bitmap.CompressFormat.PNG, width, height)

  private fun encode(format: Bitmap.CompressFormat, width: Int, height: Int): ByteArray {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val output = ByteArrayOutputStream()
    check(bitmap.compress(format, 100, output))
    bitmap.recycle()
    return output.toByteArray()
  }

  private class RecordingBufferPool(private val buffer: ByteBuffer?) : Pools.Pool<ByteBuffer> {
    val released = mutableListOf<ByteBuffer>()

    override fun acquire(): ByteBuffer? = buffer

    override fun release(instance: ByteBuffer): Boolean {
      released.add(instance)
      return true
    }
  }

  private class RecordingBitmapPool(private val bitmap: Bitmap) : BitmapPool {
    val requestedSizes = mutableListOf<Int>()
    val released = mutableListOf<Bitmap>()

    override fun get(size: Int): Bitmap {
      requestedSizes.add(size)
      return bitmap
    }

    override fun release(value: Bitmap) {
      released.add(value)
    }

    override fun trim(trimType: MemoryTrimType) = Unit
  }

  private class RecordingErrorReporter : PlatformDecoderOptions.DecoderErrorReporter {
    val reports = mutableListOf<ErrorReport>()

    override fun reportError(category: String, message: String, cause: Throwable?) {
      reports.add(ErrorReport(category, message, cause))
    }
  }

  private data class ErrorReport(
      val category: String,
      val message: String,
      val cause: Throwable?,
  )

  private class CloseTrackingInputStream(data: ByteArray) : ByteArrayInputStream(data) {
    var closed = false

    override fun close() {
      closed = true
      super.close()
    }
  }
}
