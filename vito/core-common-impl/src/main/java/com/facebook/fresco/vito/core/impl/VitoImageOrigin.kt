/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.fresco.vito.core.impl

import com.facebook.drawee.backends.pipeline.info.ImageOrigin
import com.facebook.fresco.middleware.HasExtraData

fun imageOriginFromExtras(extras: Map<String, Any>?): Int =
    imageOriginFromString(extras?.get(HasExtraData.KEY_ORIGIN) as? String)

fun imageOriginFromString(origin: String?): Int =
    when (origin) {
      "network" -> ImageOrigin.NETWORK
      "disk" -> ImageOrigin.DISK
      "memory_encoded" -> ImageOrigin.MEMORY_ENCODED
      "memory_bitmap" -> ImageOrigin.MEMORY_BITMAP
      "memory_bitmap_shortcut" -> ImageOrigin.MEMORY_BITMAP_SHORTCUT
      "local" -> ImageOrigin.LOCAL
      else -> ImageOrigin.UNKNOWN
    }
