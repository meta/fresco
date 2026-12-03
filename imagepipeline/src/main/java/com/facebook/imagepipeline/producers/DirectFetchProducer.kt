/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.producers

import com.facebook.common.references.CloseableReference
import com.facebook.datasource.DataSource
import com.facebook.imagepipeline.core.ImagePipelineConfigInterface
import com.facebook.imagepipeline.image.CloseableImage
import com.facebook.imagepipeline.request.ImageRequest

/**
 * A decoded-image producer sequence that can serve a fetch itself: it builds the fetch's
 * [DataSource] without the [SettableProducerContext] and DataSource adapter the pipeline would
 * build around [Producer.produceResults]. The pipeline asks it only with
 * `ImagePipeline.setDirectFetch` and when no request listener would observe the fetch.
 */
fun interface DirectFetchProducer {
  /**
   * Starts [imageRequest]'s fetch and returns its DataSource, with the producer context values the
   * pipeline would have given it; or returns null, having started nothing, to have the pipeline
   * fetch through [Producer.produceResults].
   */
  fun fetchDirectly(
      imageRequest: ImageRequest,
      id: String,
      callerContext: Any?,
      lowestPermittedRequestLevel: ImageRequest.RequestLevel,
      isIntermediateResultExpected: Boolean,
      uiComponentId: String?,
      extras: Map<String, *>?,
      imagePipelineConfig: ImagePipelineConfigInterface?,
  ): DataSource<CloseableReference<CloseableImage>>?
}
