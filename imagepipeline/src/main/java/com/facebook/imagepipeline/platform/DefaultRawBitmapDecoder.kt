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
import android.graphics.Rect
import android.os.Build
import androidx.core.util.Pools
import com.facebook.common.internal.Preconditions
import com.facebook.common.logging.FLog
import com.facebook.common.memory.DecodeBufferHelper
import com.facebook.common.streams.LimitedInputStream
import com.facebook.common.streams.TailAppendingInputStream
import com.facebook.imageformat.DefaultImageFormats
import com.facebook.imageformat.ImageFormat
import com.facebook.imageformat.ImageFormatChecker
import com.facebook.imagepipeline.memory.BitmapPool
import com.facebook.imagepipeline.systrace.FrescoSystrace
import com.facebook.imageutils.JfifUtil
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.Locale
import javax.annotation.concurrent.ThreadSafe

/**
 * Pool-free bitmap decoder using [BitmapFactory.decodeStream]. Produces mutable bitmaps. Implements
 * the [RawBitmapDecoder] interface.
 */
@ThreadSafe
class DefaultRawBitmapDecoder(
    private val decodeBuffers: Pools.Pool<ByteBuffer>,
    private val platformDecoderOptions: PlatformDecoderOptions,
    private val bitmapPool: BitmapPool? = null,
    private val bitmapSizeCalculator: ((Int, Int, BitmapFactory.Options) -> Int)? = null,
) : RawBitmapDecoder {

  private val preverificationHelper: PreverificationHelper? =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) PreverificationHelper() else null

  override fun decode(
      data: ByteArray,
      offset: Int,
      length: Int,
      bitmapConfig: Bitmap.Config,
      sampleSize: Int,
      colorSpace: ColorSpace?,
  ): Bitmap? {
    // Fast path for callers that already hold the bytes and use no BitmapPool: decode directly
    // from the array, avoiding the ByteArrayInputStream + BitmapFactory.decodeStream indirection.
    // Gated so the stream-based pooled path is unaffected.
    FrescoSystrace.traceSection("DefaultRawBitmapDecoder#decodeBytes") {
      if (platformDecoderOptions.preferByteArrayDecode && bitmapPool == null) {
        return decodeByteArray(data, offset, length, bitmapConfig, sampleSize, colorSpace)
      }
      return decode(
          ByteArrayInputStream(data, offset, length),
          bitmapConfig,
          sampleSize,
          colorSpace,
      )
    }
  }

  /** Pool-free byte-array decode via [BitmapFactory.decodeByteArray]. */
  private fun decodeByteArray(
      data: ByteArray,
      offset: Int,
      length: Int,
      bitmapConfig: Bitmap.Config,
      sampleSize: Int,
      colorSpace: ColorSpace?,
  ): Bitmap? {
    val options = buildDecodeOptions(sampleSize, null, bitmapConfig)
    if (
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            (platformDecoderOptions.forceSrgbColorSpace || colorSpace != null)
    ) {
      options.inPreferredColorSpace = colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB)
    }
    // Reject images with invalid or excessively large dimensions before passing to the native
    // decoder. Some vendor JPEG libraries (libjpeg-alpha.so) crash on malformed or oversized data.
    if (platformDecoderOptions.enableDecodeDimensionValidation) {
      val boundsOptions = BitmapFactory.Options()
      boundsOptions.inJustDecodeBounds = true
      FrescoSystrace.traceSection("BitmapFactory#decodeByteArrayBounds") {
        BitmapFactory.decodeByteArray(data, offset, length, boundsOptions)
      }
      val w = boundsOptions.outWidth
      val h = boundsOptions.outHeight
      if (w <= 0 || h <= 0 || w > MAX_DECODE_DIMENSION || h > MAX_DECODE_DIMENSION) {
        val message =
            String.format(
                Locale.ROOT,
                "Rejecting decode with invalid dimensions: %dx%d",
                w,
                h,
            )
        FLog.e(TAG, message)
        platformDecoderOptions.errorReporter?.reportError(
            "DECODE_DIMENSION_VALIDATION",
            message,
            null,
        )
        return null
      }
    }
    var byteBuffer = decodeBuffers.acquire()
    if (byteBuffer == null) {
      byteBuffer = ByteBuffer.allocate(DecodeBufferHelper.getRecommendedDecodeBufferSize())
    }
    return try {
      options.inTempStorage = byteBuffer.array()
      FrescoSystrace.traceSection("BitmapFactory#decodeByteArray") {
        BitmapFactory.decodeByteArray(data, offset, length, options)
      }
    } catch (e: IllegalArgumentException) {
      if (!platformDecoderOptions.enableSampledDecodeRetry) {
        val decodedBitmap =
            FrescoSystrace.traceSection("BitmapFactory#decodeByteArrayFallback") {
              BitmapFactory.decodeByteArray(data, offset, length)
            }
        decodedBitmap
            ?: if (platformDecoderOptions.catchNativeDecoderErrors) {
              FLog.e(TAG, "Native decoder error", e)
              platformDecoderOptions.errorReporter?.reportError(
                  "NATIVE_DECODER_ERROR",
                  "Native decoder error",
                  e,
              )
              null
            } else {
              throw e
            }
      } else {
        retryDecode(options.inSampleSize, e) { retryOptions ->
          if (retryOptions == null) {
            BitmapFactory.decodeByteArray(data, offset, length)
          } else {
            BitmapFactory.decodeByteArray(data, offset, length, retryOptions)
          }
        }
      }
    } catch (re: RuntimeException) {
      if (platformDecoderOptions.catchNativeDecoderErrors) {
        FLog.e(TAG, "Native decoder error", re)
        platformDecoderOptions.errorReporter?.reportError(
            "NATIVE_DECODER_ERROR",
            "Native decoder error",
            re,
        )
        null
      } else {
        throw re
      }
    } catch (error: Error) {
      if (platformDecoderOptions.catchNativeDecoderErrors) {
        FLog.e(TAG, "Native decoder error", error)
        platformDecoderOptions.errorReporter?.reportError(
            "NATIVE_DECODER_ERROR",
            "Native decoder error",
            error,
        )
        null
      } else {
        throw error
      }
    } finally {
      decodeBuffers.release(byteBuffer)
    }
  }

  override fun decode(
      stream: InputStream,
      bitmapConfig: Bitmap.Config,
      sampleSize: Int,
      colorSpace: ColorSpace?,
  ): Bitmap? {
    val options = buildDecodeOptions(sampleSize, null, bitmapConfig)

    return try {
      decode(stream, options, null, colorSpace)
    } catch (error: Error) {
      if (platformDecoderOptions.catchNativeDecoderErrors) {
        FLog.e(TAG, "Native decoder error", error)
        platformDecoderOptions.errorReporter?.reportError(
            "NATIVE_DECODER_ERROR",
            "Native decoder error",
            error,
        )
        null
      } else {
        throw error
      }
    }
  }

  /**
   * Full decode-from-stream with bitmap pool management, region decoding, hardware bitmap support,
   * and error handling. Ported from DefaultDecoder.decodeFromStream().
   *
   * @return the decoded bitmap, or null if decoding was rejected/failed
   */
  override fun decode(
      decodeStream: InputStream,
      prePassStream: InputStream?,
      sampleSize: Int,
      bitmapConfig: Bitmap.Config,
      regionToDecode: Rect?,
      colorSpace: ColorSpace?,
  ): Bitmap? {
    val options = buildDecodeOptions(sampleSize, prePassStream, bitmapConfig)
    if (
        platformDecoderOptions.useImageDecoderForStaticDecode &&
            regionToDecode == null &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
    ) {
      if (rejectInvalidDimensions(options.outWidth, options.outHeight)) {
        return null
      }
      var data: ByteArray? = null
      val header =
          if (decodeStream.markSupported()) {
            readReportingErrors { readHeader(decodeStream) } ?: return null
          } else {
            (readReportingErrors { decodeStream.readBytes() } ?: return null).also { data = it }
          }
      val format = ImageFormatChecker.getImageFormat_WrapIOException(ByteArrayInputStream(header))
      if (
          format == DefaultImageFormats.JPEG ||
              format == DefaultImageFormats.HEIF ||
              format == DefaultImageFormats.AVIF ||
              format == DefaultImageFormats.DNG ||
              hasWebpExifChunk(format, header)
      ) {
        val stream = data?.let { ByteArrayInputStream(it) } ?: decodeStream
        return decode(stream, options, null, colorSpace)
      }
      val bytes = data ?: readReportingErrors { decodeStream.readBytes() } ?: return null
      return ImageDecoderHelper.decode(
          bytes,
          options,
          if (platformDecoderOptions.forceSrgbColorSpace || colorSpace != null) {
            colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB)
          } else {
            null
          },
          platformDecoderOptions.errorReporter,
          platformDecoderOptions.catchNativeDecoderErrors,
      )
    }
    return decode(decodeStream, options, regionToDecode, colorSpace)
  }

  /**
   * Full decode-from-stream with pre-built options. Handles bitmap pool management, region
   * decoding, hardware bitmap support, and error handling.
   */
  override fun decode(
      inputStream: InputStream,
      options: BitmapFactory.Options,
      regionToDecode: Rect?,
      colorSpace: ColorSpace?,
  ): Bitmap? {
    FrescoSystrace.traceSection("DefaultRawBitmapDecoder#decodeStream") {
      return decodeStreamWithOptions(inputStream, options, regionToDecode, colorSpace)
    }
  }

  private fun decodeStreamWithOptions(
      inputStream: InputStream,
      options: BitmapFactory.Options,
      regionToDecode: Rect?,
      colorSpace: ColorSpace?,
  ): Bitmap? {
    var targetWidth = options.outWidth
    var targetHeight = options.outHeight

    // Reject images with invalid or excessively large dimensions before passing to the native
    // decoder. Some vendor JPEG libraries (libjpeg-alpha.so) crash on malformed or oversized data.
    if (rejectInvalidDimensions(targetWidth, targetHeight)) {
      return null
    }

    if (regionToDecode != null) {
      targetWidth = regionToDecode.width() / options.inSampleSize
      targetHeight = regionToDecode.height() / options.inSampleSize
    }

    var bitmapToReuse: Bitmap? = null
    var shouldUseHardwareBitmapConfig = false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      shouldUseHardwareBitmapConfig =
          preverificationHelper?.shouldUseHardwareBitmapConfig(options.inPreferredConfig) == true
    }

    if (regionToDecode == null && shouldUseHardwareBitmapConfig) {
      // Cannot reuse bitmaps with Bitmap.Config.HARDWARE
      options.inMutable = false
    } else {
      if (regionToDecode != null && shouldUseHardwareBitmapConfig) {
        // If region decoding was requested we need to fallback to default config
        options.inPreferredConfig = Bitmap.Config.ARGB_8888
      }
      if (
          !platformDecoderOptions.avoidPoolGet && bitmapPool != null && bitmapSizeCalculator != null
      ) {
        val sizeInBytes = bitmapSizeCalculator.invoke(targetWidth, targetHeight, options)
        val pooledBitmap =
            FrescoSystrace.traceSection("BitmapPool#get") {
              bitmapPool.get(sizeInBytes)
            }
        bitmapToReuse = Preconditions.checkNotNull(pooledBitmap, "BitmapPool.get returned null")
      }
    }

    // inBitmap can be nullable
    options.inBitmap = bitmapToReuse

    // Performs transformation at load time to target color space. Skipped when
    // forceSrgbColorSpace is false and no explicit colorSpace was requested, to avoid the
    // sRGB conversion cost for sources that don't need it.
    if (
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            (platformDecoderOptions.forceSrgbColorSpace || colorSpace != null)
    ) {
      options.inPreferredColorSpace = colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB)
    }

    var decodedBitmap: Bitmap? = null
    try {
      if (regionToDecode != null && bitmapToReuse != null && options.inPreferredConfig != null) {
        var byteBuffer = decodeBuffers.acquire()
        if (byteBuffer == null) {
          byteBuffer = ByteBuffer.allocate(DecodeBufferHelper.getRecommendedDecodeBufferSize())
        }
        try {
          options.inTempStorage = byteBuffer.array()
          var bitmapRegionDecoder: BitmapRegionDecoder? = null
          try {
            bitmapToReuse.reconfigure(targetWidth, targetHeight, options.inPreferredConfig)
            FrescoSystrace.traceSection("BitmapRegionDecoder#newInstance") {
              bitmapRegionDecoder = BitmapRegionDecoder.newInstance(inputStream, true)
            }
            if (bitmapRegionDecoder != null) {
              FrescoSystrace.traceSection("BitmapRegionDecoder#decodeRegion") {
                decodedBitmap = bitmapRegionDecoder.decodeRegion(regionToDecode, options)
              }
            }
          } catch (e: IOException) {
            FLog.e(TAG, "Could not decode region %s, decoding full bitmap instead.", regionToDecode)
          } finally {
            bitmapRegionDecoder?.recycle()
          }
        } finally {
          decodeBuffers.release(byteBuffer)
        }
      }
      if (decodedBitmap == null) {
        var byteBuffer = decodeBuffers.acquire()
        if (byteBuffer == null) {
          byteBuffer = ByteBuffer.allocate(DecodeBufferHelper.getRecommendedDecodeBufferSize())
        }
        try {
          options.inTempStorage = byteBuffer.array()
          FrescoSystrace.traceSection("BitmapFactory#decodeStream") {
            decodedBitmap = BitmapFactory.decodeStream(inputStream, null, options)
          }
        } finally {
          decodeBuffers.release(byteBuffer)
        }
      }
    } catch (e: IllegalArgumentException) {
      if (bitmapToReuse != null) {
        bitmapPool?.release(bitmapToReuse)
      }
      try {
        if (!platformDecoderOptions.enableSampledDecodeRetry) {
          inputStream.reset()
          val fallbackBitmap =
              FrescoSystrace.traceSection("BitmapFactory#decodeStreamFallback") {
                BitmapFactory.decodeStream(inputStream)
              }
          return fallbackBitmap ?: throw e
        }
        return retryDecode(options.inSampleSize, e, throwOnExhaustion = true) { retryOptions ->
          inputStream.reset()
          if (retryOptions == null) {
            BitmapFactory.decodeStream(inputStream)
          } else {
            BitmapFactory.decodeStream(inputStream, null, retryOptions)
          }
        }
      } catch (re: IOException) {
        // We throw the original exception instead since it's the one causing this workaround in
        // the first place.
        throw e
      }
    } catch (re: RuntimeException) {
      if (bitmapToReuse != null) {
        bitmapPool?.release(bitmapToReuse)
      }
      throw re
    } catch (error: Error) {
      // Catch native decoder errors (e.g. from buggy vendor JPEG libraries like libjpeg-alpha.so)
      // that surface as UnsatisfiedLinkError or other Errors. Release the pooled bitmap and
      // return null so the caller treats this as a failed decode instead of crashing.
      if (bitmapToReuse != null) {
        bitmapPool?.release(bitmapToReuse)
      }
      if (platformDecoderOptions.catchNativeDecoderErrors) {
        FLog.e(TAG, "Native decoder error", error)
        platformDecoderOptions.errorReporter?.reportError(
            "NATIVE_DECODER_ERROR",
            "Native decoder error",
            error,
        )
        return null
      }
      throw error
    }

    // If bitmap with Bitmap.Config.HARDWARE was used, `bitmapToReuse` will be null and it's
    // expected
    if (bitmapToReuse != null && bitmapToReuse !== decodedBitmap) {
      bitmapPool?.release(bitmapToReuse)
      decodedBitmap?.recycle()
      throw IllegalStateException()
    }

    return decodedBitmap
  }

  /** Reads the first [SNIFF_HEADER_SIZE] bytes and rewinds the stream. */
  private fun readHeader(stream: InputStream): ByteArray {
    stream.mark(SNIFF_HEADER_SIZE)
    try {
      val header = ByteArray(SNIFF_HEADER_SIZE)
      var length = 0
      while (length < header.size) {
        val read = stream.read(header, length, header.size - length)
        if (read < 0) break
        length += read
      }
      return header.copyOf(length)
    } finally {
      stream.reset()
    }
  }

  private inline fun readReportingErrors(read: () -> ByteArray): ByteArray? =
      try {
        read()
      } catch (e: IOException) {
        FLog.e(TAG, "ImageDecoder read error", e)
        platformDecoderOptions.errorReporter?.reportError(
            "IMAGE_DECODER_ERROR",
            "ImageDecoder read error",
            e,
        )
        null
      } catch (error: Error) {
        if (!platformDecoderOptions.catchNativeDecoderErrors) throw error
        FLog.e(TAG, "Native decoder error", error)
        platformDecoderOptions.errorReporter?.reportError(
            "NATIVE_DECODER_ERROR",
            "Native decoder error",
            error,
        )
        null
      }

  private fun hasWebpExifChunk(format: ImageFormat, header: ByteArray): Boolean =
      (format == DefaultImageFormats.WEBP_EXTENDED ||
          format == DefaultImageFormats.WEBP_EXTENDED_WITH_ALPHA ||
          format == DefaultImageFormats.WEBP_ANIMATED) &&
          header.size > VP8X_FLAGS_OFFSET &&
          (header[VP8X_FLAGS_OFFSET].toInt() and VP8X_EXIF_FLAG) != 0

  private fun rejectInvalidDimensions(width: Int, height: Int): Boolean {
    if (
        !platformDecoderOptions.enableDecodeDimensionValidation ||
            (width > 0 &&
                height > 0 &&
                width <= MAX_DECODE_DIMENSION &&
                height <= MAX_DECODE_DIMENSION)
    ) {
      return false
    }
    val message =
        String.format(Locale.ROOT, "Rejecting decode with invalid dimensions: %dx%d", width, height)
    FLog.e(TAG, message)
    platformDecoderOptions.errorReporter?.reportError("DECODE_DIMENSION_VALIDATION", message, null)
    return true
  }

  private fun retryDecode(
      sampleSize: Int,
      originalException: IllegalArgumentException,
      throwOnExhaustion: Boolean = false,
      decode: (BitmapFactory.Options?) -> Bitmap?,
  ): Bitmap? {
    val decodedBitmap =
        try {
          val sampledBitmap =
              if (sampleSize > 1) {
                FrescoSystrace.traceSection("DefaultRawBitmapDecoder#retryDecodeSampled") {
                  try {
                    decode(BitmapFactory.Options().apply { inSampleSize = sampleSize })
                  } catch (e: IllegalArgumentException) {
                    null
                  }
                }
              } else {
                null
              }
          sampledBitmap
              ?: FrescoSystrace.traceSection("DefaultRawBitmapDecoder#retryDecodeFull") {
                decode(null)
              }
        } catch (e: RuntimeException) {
          if (!platformDecoderOptions.catchNativeDecoderErrors) throw e
          FLog.e(TAG, "Native decoder error", e)
          platformDecoderOptions.errorReporter?.reportError(
              "NATIVE_DECODER_ERROR",
              "Native decoder error",
              e,
          )
          return null
        } catch (error: LinkageError) {
          if (!platformDecoderOptions.catchNativeDecoderErrors) throw error
          FLog.e(TAG, "Native decoder error", error)
          platformDecoderOptions.errorReporter?.reportError(
              "NATIVE_DECODER_ERROR",
              "Native decoder error",
              error,
          )
          return null
        }
    if (decodedBitmap != null) return decodedBitmap
    if (throwOnExhaustion || !platformDecoderOptions.catchNativeDecoderErrors) {
      throw originalException
    }
    FLog.e(TAG, "Native decoder error", originalException)
    platformDecoderOptions.errorReporter?.reportError(
        "NATIVE_DECODER_ERROR",
        "Native decoder error",
        originalException,
    )
    return null
  }

  override fun handlesJpegEoiAppendNatively(): Boolean = true

  override fun decodeJpeg(
      jpegStream: InputStream,
      prePassStream: InputStream?,
      sampleSize: Int,
      bitmapConfig: Bitmap.Config,
      regionToDecode: Rect?,
      colorSpace: ColorSpace?,
      encodedImageSize: Int,
      length: Int,
      isJpegComplete: Boolean,
  ): Bitmap? {
    FrescoSystrace.traceSection("DefaultRawBitmapDecoder#decodeJpeg") {
      val options = buildDecodeOptions(sampleSize, prePassStream, bitmapConfig)
      var stream = jpegStream
      if (encodedImageSize > length) {
        stream = LimitedInputStream(stream, length)
      }
      if (!isJpegComplete) {
        stream = TailAppendingInputStream(stream, EOI_TAIL)
      }
      return try {
        decode(stream, options, regionToDecode, colorSpace)
      } finally {
        try {
          stream.close()
        } catch (e: IOException) {
          e.printStackTrace()
        }
      }
    }
  }

  private fun buildDecodeOptions(
      sampleSize: Int,
      prePassStream: InputStream?,
      bitmapConfig: Bitmap.Config,
  ): BitmapFactory.Options {
    val options = BitmapFactory.Options()
    options.inSampleSize = sampleSize
    options.inJustDecodeBounds = true
    options.inDither = platformDecoderOptions.enableDither
    val isHardwareBitmap =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmapConfig == Bitmap.Config.HARDWARE
    if (!isHardwareBitmap) {
      options.inPreferredConfig = bitmapConfig
    }
    // Mutable bitmaps are only needed for inBitmap reuse (a non-null BitmapPool). When immutable
    // bitmaps are requested, skip inMutable so the bitmap is cheaper and hardware configs are
    // possible. Defaults to mutable to preserve existing pooled behavior.
    options.inMutable = !platformDecoderOptions.decodeImmutableBitmaps || bitmapPool != null
    if (isHardwareBitmap) {
      // HARDWARE bitmaps cannot be mutable
      options.inMutable = false
    }
    if (prePassStream != null) {
      FrescoSystrace.traceSection("BitmapFactory#decodeStreamBounds") {
        BitmapFactory.decodeStream(prePassStream, null, options)
      }
      if (options.outWidth == -1 || options.outHeight == -1) {
        throw IllegalArgumentException()
      }
    }
    if (isHardwareBitmap) {
      options.inPreferredConfig = bitmapConfig
    }
    options.inJustDecodeBounds = false
    return options
  }

  companion object {
    private const val TAG = "DefaultRawBitmapDecoder"
    private const val MAX_DECODE_DIMENSION = 32768
    private const val SNIFF_HEADER_SIZE = 64
    private const val VP8X_FLAGS_OFFSET = 20
    private const val VP8X_EXIF_FLAG = 0x08
    private val EOI_TAIL =
        byteArrayOf(JfifUtil.MARKER_FIRST_BYTE.toByte(), JfifUtil.MARKER_EOI.toByte())
  }
}
