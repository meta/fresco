/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.fresco.vito.core

import com.facebook.fresco.vito.source.EmptyImageSource

/**
 * Lets an app treat a new request as the image a drawable already loads, although the two requests
 * are not equal: for example when the server re-signed the image URL.
 *
 * The controllers ask it in their "already loading this image" check, only after the requests
 * compared unequal. When it returns true, the drawable keeps its current request and its image (or
 * the load in flight), exactly as for an equal request. If that load then fails, the controller
 * fetches once more with the newest request it kept the current one over, with that call's listener
 * and context; a later failure doesn't retry again.
 *
 * Set it with [FrescoVitoConfig.imageRequestStabilizer]. Without one, every unequal request
 * replaces the current one.
 */
fun interface VitoImageRequestStabilizer {

  /**
   * Whether a drawable loading [current] can keep it instead of loading [next]. Called on the main
   * thread for unequal requests, so it must be cheap.
   */
  fun keepCurrent(current: VitoImageRequest, next: VitoImageRequest): Boolean
}

/**
 * The preconditions both controllers share for keeping [drawable]'s current request instead of
 * loading [next]: an app stabilizer is set, the drawable isn't set to force-reload, its fetch was
 * submitted and hasn't failed or finished empty (a re-signed URL is what lets a failed load
 * recover), [next] isn't an empty source (the controllers' empty fast path), and the stabilizer
 * keeps it. Controllers add their own checks in [FrescoController2.keepsCurrentRequest].
 */
fun FrescoVitoConfig.keepsCurrentRequest(
    drawable: FrescoDrawableInterface,
    next: VitoImageRequest,
): Boolean {
  val stabilizer = imageRequestStabilizer() ?: return false
  val current = drawable.imageRequest ?: return false
  return !drawable.forceReloadIfImageAlreadySet &&
      drawable.isFetchSubmitted &&
      !drawable.hasFailedFetch &&
      next.imageSource !is EmptyImageSource &&
      stabilizer.keepCurrent(current, next)
}
