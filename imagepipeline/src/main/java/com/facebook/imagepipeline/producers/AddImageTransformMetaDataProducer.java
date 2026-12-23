/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.producers;

import com.facebook.imagepipeline.image.EncodedImage;
import com.facebook.imagepipeline.systrace.FrescoSystrace;
import com.facebook.infer.annotation.Nullsafe;
import javax.annotation.Nullable;

/**
 * Add image transform meta data producer
 *
 * <p>Extracts meta data from the results passed down from the next producer, and adds it to the
 * result that it returns to the consumer.
 */
@Nullsafe(Nullsafe.Mode.LOCAL)
public class AddImageTransformMetaDataProducer implements Producer<EncodedImage> {
  private final Producer<EncodedImage> mInputProducer;

  public AddImageTransformMetaDataProducer(Producer<EncodedImage> inputProducer) {
    mInputProducer = inputProducer;
  }

  @Override
  public void produceResults(Consumer<EncodedImage> consumer, ProducerContext context) {
    mInputProducer.produceResults(
        new AddImageTransformMetaDataConsumer(consumer, context.getId()), context);
  }

  private static class AddImageTransformMetaDataConsumer
      extends DelegatingConsumer<EncodedImage, EncodedImage> {

    private final String mRequestId;

    private AddImageTransformMetaDataConsumer(Consumer<EncodedImage> consumer, String requestId) {
      super(consumer);
      mRequestId = requestId;
    }

    @Override
    protected void onNewResultImpl(@Nullable EncodedImage newResult, @Status int status) {
      if (newResult == null) {
        getConsumer().onNewResult(null, status);
        return;
      }
      if (!EncodedImage.isMetaDataAvailable(newResult)) {
        final boolean tracedParseMetaData =
            FrescoSystrace.beginSectionIfTracing(
                "AddImageTransformMetaDataProducer#parseMetaData|requestId=", mRequestId);
        try {
          newResult.parseMetaData();
        } finally {
          if (tracedParseMetaData) {
            FrescoSystrace.endSection();
          }
        }
      }
      getConsumer().onNewResult(newResult, status);
    }
  }
}
