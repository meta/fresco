/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.fresco.vito.core

import android.graphics.Rect
import android.graphics.drawable.Drawable
import com.facebook.common.references.CloseableReference
import com.facebook.drawee.backends.pipeline.info.ImageOrigin
import com.facebook.fresco.ui.common.ControllerListener2
import com.facebook.fresco.ui.common.ImagePerfNotifier
import com.facebook.fresco.vito.listener.ImageListener
import com.facebook.imagepipeline.image.CloseableImage
import com.facebook.imagepipeline.image.ImageInfo

interface CombinedImageListener : VitoImageRequestListener {
  fun setVitoImageRequestListener(vitoImageRequestListener: VitoImageRequestListener?)

  fun setLocalVitoImageRequestListener(vitoImageRequestListener: VitoImageRequestListener?)

  /** Moves reattach observation to the new binding without replaying image/perf callbacks. */
  fun onRebindLocalVitoImageRequestListener(
      listener: VitoImageRequestListener?,
      id: Long,
      retainedRequest: VitoImageRequest?,
      hasImage: Boolean,
  )

  fun bindLocalVitoImageRequestListener(
      listener: VitoImageBindingListener,
      id: Long,
      retainedRequest: VitoImageRequest?,
      hasImage: Boolean,
  )

  /** Replays the legacy notification without treating the replay as a newly loaded final image. */
  fun replayFinalImageSet(
      id: Long,
      imageRequest: VitoImageRequest,
      @ImageOrigin imageOrigin: Int,
      imageInfo: ImageInfo?,
      extras: ControllerListener2.Extras?,
      drawable: Drawable?,
  )

  fun setControllerListener2(controllerListener2: ControllerListener2<ImageInfo>?)

  var imageListener: ImageListener?

  fun setImagePerfLoggingListener(imagePerfLoggingListener: ImagePerfLoggingListener?)

  fun getImagePerfLoggingListener(): ImagePerfLoggingListener?

  fun setLocalImagePerfStateListener(imagePerfNotifier: ImagePerfNotifier?)

  fun onReset(
      resetVitoImageRequestListener: Boolean,
      resetLocalVitoImageRequestListener: Boolean,
      resetLocalImagePerfStateListener: Boolean,
      resetControllerListener2: Boolean,
  )

  fun onImageSet(image: CloseableReference<CloseableImage>, viewportDimensions: Rect?)
}
