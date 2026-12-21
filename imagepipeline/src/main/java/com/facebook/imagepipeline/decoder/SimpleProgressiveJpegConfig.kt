/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.decoder

import com.facebook.imagepipeline.image.ImmutableQualityInfo
import com.facebook.imagepipeline.image.QualityInfo
import com.facebook.imagepipeline.request.ImageRequest

/**
 * Simple [ProgressiveJpegConfig] with predefined scans to decode and good-enough scan number.
 *
 * If no specific scans to decode are provided, every scan is allowed to be decoded.
 */
open class SimpleProgressiveJpegConfig
@JvmOverloads
constructor(private val dynamicValueConfig: DynamicValueConfig = DefaultDynamicValueConfig()) :
    ProgressiveJpegConfig {

  interface DynamicValueConfig {
    fun getScansToDecode(imageRequest: ImageRequest): List<Int?>?

    fun getGoodEnoughScanNumber(imageRequest: ImageRequest): Int
  }

  private class DefaultDynamicValueConfig : DynamicValueConfig {
    override fun getScansToDecode(imageRequest: ImageRequest): List<Int> = emptyList()

    override fun getGoodEnoughScanNumber(imageRequest: ImageRequest): Int = 0
  }

  override fun decodeProgressively(imageRequest: ImageRequest): Boolean = true

  override fun getNextScanNumberToDecode(imageRequest: ImageRequest, scanNumber: Int): Int {
    val scansToDecode = dynamicValueConfig.getScansToDecode(imageRequest)
    if (scansToDecode == null || scansToDecode.isEmpty()) {
      return scanNumber + 1
    }

    for (i in scansToDecode.indices) {
      val scan = scansToDecode[i] ?: throw NullPointerException("Null scan number at index $i")
      if (scan > scanNumber) {
        return scan
      }
    }
    return Int.MAX_VALUE
  }

  override fun getQualityInfo(imageRequest: ImageRequest, scanNumber: Int): QualityInfo =
      ImmutableQualityInfo.of(
          scanNumber, /* isOfGoodEnoughQuality */
          scanNumber >=
              dynamicValueConfig.getGoodEnoughScanNumber(imageRequest), /* isOfFullQuality */
          false,
      )
}
