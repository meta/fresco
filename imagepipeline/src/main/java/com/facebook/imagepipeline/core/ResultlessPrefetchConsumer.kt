/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.core

import com.facebook.imagepipeline.listener.RequestListener2
import com.facebook.imagepipeline.producers.BaseConsumer
import com.facebook.imagepipeline.producers.ProducerContext

/**
 * The consumer of a prefetch nobody reads the result of
 * ([ImagePipelineImpl.prefetchToDiskCacheWithoutResult]): it tells [listener] how the request
 * ended, as the DataSource adapter does, and keeps nothing.
 */
internal class ResultlessPrefetchConsumer(
    private val context: ProducerContext,
    private val listener: RequestListener2,
) : BaseConsumer<Void?>() {

  override fun onNewResultImpl(newResult: Void?, status: Int) {
    if (isLast(status)) {
      listener.onRequestSuccess(context)
    }
  }

  override fun onFailureImpl(t: Throwable) {
    listener.onRequestFailure(context, t)
  }

  override fun onCancellationImpl() {
    listener.onRequestCancellation(context)
  }
}
