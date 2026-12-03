/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.decoder

import com.facebook.common.internal.Closeables
import com.facebook.imageformat.ImageFormat
import com.facebook.imageformat.ImageFormatChecker
import com.facebook.imagepipeline.common.ImageDecodeOptions
import com.facebook.imagepipeline.image.EncodedImage

/**
 * Chooses the [ImageDecoder] for an [EncodedImage]. Used by [DefaultImageDecoder], and by apps that
 * decode outside it but want the same per-format decoder selection.
 */
object ImageDecoderSelection {

  /**
   * Returns the per-request decoder from [options] if set, otherwise the decoder registered in
   * [customDecoders] for the image's format, otherwise null.
   *
   * If the image's format is not known yet, it is detected from the header bytes and stored on
   * [encodedImage]. The stream opened for that is closed afterwards; like [EncodedImage]'s own
   * metadata read, an `IOException` from closing it is ignored. Other metadata (dimensions,
   * rotation, color space) is not parsed, and a format already stored on [encodedImage] is used as
   * is; callers that want [DefaultImageDecoder]'s behavior (the format from a metadata parse) call
   * [EncodedImage.getImageFormat] first.
   *
   * The returned decoder is used as is: callers that only handle static bitmaps must be ready for a
   * decoder registered for an animated format (for example GIF) to return a non-static image.
   */
  @JvmStatic
  fun getRegisteredImageDecoder(
      encodedImage: EncodedImage,
      options: ImageDecodeOptions?,
      customDecoders: Map<ImageFormat, ImageDecoder>?,
  ): ImageDecoder? {
    options?.customImageDecoder?.let {
      return it
    }

    var imageFormat: ImageFormat? = encodedImage.storedImageFormat
    if (imageFormat == null || imageFormat === ImageFormat.UNKNOWN) {
      val inputStream = encodedImage.inputStream
      if (inputStream != null) {
        try {
          imageFormat = ImageFormatChecker.getImageFormat_WrapIOException(inputStream)
          encodedImage.imageFormat = imageFormat
        } finally {
          Closeables.closeQuietly(inputStream)
        }
      }
    }

    return imageFormat?.let { customDecoders?.get(it) }
  }

  /**
   * Same as [getRegisteredImageDecoder], falling back to [defaultDecoder] when no decoder is
   * registered for the image's format.
   */
  @JvmStatic
  fun getImageDecoder(
      encodedImage: EncodedImage,
      options: ImageDecodeOptions?,
      customDecoders: Map<ImageFormat, ImageDecoder>?,
      defaultDecoder: ImageDecoder,
  ): ImageDecoder =
      getRegisteredImageDecoder(encodedImage, options, customDecoders) ?: defaultDecoder
}
