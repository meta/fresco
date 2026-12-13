/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.os.Build
import androidx.annotation.RequiresApi
import com.facebook.common.logging.FLog
import java.io.IOException
import java.nio.ByteBuffer

/** Decodes a static image with [ImageDecoder], applying the matching [BitmapFactory.Options]. */
@RequiresApi(Build.VERSION_CODES.P)
internal object ImageDecoderHelper {

  private const val TAG = "ImageDecoderHelper"

  /** Returns null when the data cannot be decoded. */
  @JvmStatic
  fun decode(
      data: ByteArray,
      options: BitmapFactory.Options,
      colorSpace: ColorSpace?,
      errorReporter: PlatformDecoderOptions.DecoderErrorReporter?,
      catchNativeDecoderErrors: Boolean,
  ): Bitmap? =
      try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(data))) { decoder, _, _
          ->
          val isHardware = options.inPreferredConfig == Bitmap.Config.HARDWARE
          decoder.allocator =
              if (isHardware) ImageDecoder.ALLOCATOR_DEFAULT else ImageDecoder.ALLOCATOR_SOFTWARE
          decoder.isMutableRequired = options.inMutable && !isHardware
          if (options.inSampleSize > 1) {
            decoder.setTargetSampleSize(options.inSampleSize)
          }
          if (colorSpace != null) {
            decoder.setTargetColorSpace(colorSpace)
          }
          if (options.inPreferredConfig == Bitmap.Config.RGB_565) {
            decoder.memorySizePolicy = ImageDecoder.MEMORY_POLICY_LOW_RAM
          }
          decoder.setOnPartialImageListener { true }
        }
      } catch (e: IOException) {
        FLog.e(TAG, "ImageDecoder decode error", e)
        errorReporter?.reportError("IMAGE_DECODER_ERROR", "ImageDecoder decode error", e)
        null
      } catch (re: RuntimeException) {
        if (!catchNativeDecoderErrors) throw re
        FLog.e(TAG, "Native decoder error", re)
        errorReporter?.reportError("NATIVE_DECODER_ERROR", "Native decoder error", re)
        null
      } catch (error: Error) {
        if (!catchNativeDecoderErrors) throw error
        FLog.e(TAG, "Native decoder error", error)
        errorReporter?.reportError("NATIVE_DECODER_ERROR", "Native decoder error", error)
        null
      }
}
