/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.producers;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.facebook.cache.common.CacheKey;
import com.facebook.cache.common.MultiCacheKey;
import com.facebook.cache.common.SimpleCacheKey;
import com.facebook.common.internal.ImmutableMap;
import com.facebook.common.memory.PooledByteBuffer;
import com.facebook.common.references.CloseableReference;
import com.facebook.fresco.middleware.HasExtraData;
import com.facebook.imageformat.ImageFormat;
import com.facebook.imagepipeline.cache.BoundedLinkedHashMap;
import com.facebook.imagepipeline.cache.CacheKeyFactory;
import com.facebook.imagepipeline.cache.MemoryCache;
import com.facebook.imagepipeline.common.BytesRange;
import com.facebook.imagepipeline.core.ImagePipelineConfig;
import com.facebook.imagepipeline.core.ImagePipelineExperiments;
import com.facebook.imagepipeline.image.EncodedImage;
import com.facebook.imagepipeline.request.ImageRequest;
import com.facebook.infer.annotation.Nullsafe;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.stubbing.Answer;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * Checks basic properties of encoded memory cache producer operation, that is: - it delegates to
 * the {@link MemoryCache#get(Object)} - if {@link MemoryCache#get(Object)} is unsuccessful, then it
 * passes the request to the next producer in the sequence. - if the next producer returns the
 * value, then it is put into the disk cache. - responses from the next producer are passed back
 * down to the consumer.
 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE)
@Nullsafe(Nullsafe.Mode.LOCAL)
public class EncodedMemoryCacheProducerTest {
  private static final String PRODUCER_NAME = EncodedMemoryCacheProducer.PRODUCER_NAME;
  @Mock public MemoryCache<CacheKey, PooledByteBuffer> mMemoryCache;
  @Mock public CacheKeyFactory mCacheKeyFactory;
  @Mock public Producer mInputProducer;
  @Mock public Consumer mConsumer;
  @Mock public ProducerContext mProducerContext;
  @Mock public ImageRequest mImageRequest;
  @Mock public Object mCallerContext;
  @Mock public ProducerListener2 mProducerListener;
  @Mock public Exception mException;
  private MultiCacheKey mCacheKey;
  private PooledByteBuffer mPooledByteBuffer1;
  private PooledByteBuffer mPooledByteBuffer2;
  private CloseableReference<PooledByteBuffer> mFinalImageReference;
  private CloseableReference<PooledByteBuffer> mIntermediateImageReference;
  private CloseableReference<PooledByteBuffer> mFinalImageReferenceClone;
  private EncodedImage mFinalEncodedImage;
  private EncodedImage mFinalEncodedImageFormatUnknown;
  private EncodedImage mIntermediateEncodedImage;
  private EncodedImage mFinalEncodedImageClone;
  private EncodedMemoryCacheProducer mEncodedMemoryCacheProducer;
  private ImagePipelineConfig mImagePipelineConfig;
  private ImagePipelineExperiments mImagePipelineExperiments;

  @Before
  public void setUp() {
    MockitoAnnotations.initMocks(this);
    mEncodedMemoryCacheProducer =
        new EncodedMemoryCacheProducer(mMemoryCache, mCacheKeyFactory, mInputProducer);
    mPooledByteBuffer1 = mock(PooledByteBuffer.class);
    mPooledByteBuffer2 = mock(PooledByteBuffer.class);
    mFinalImageReference = CloseableReference.of(mPooledByteBuffer1);
    mIntermediateImageReference = CloseableReference.of(mPooledByteBuffer2);
    mFinalImageReferenceClone = mFinalImageReference.clone();
    mFinalEncodedImage = new EncodedImage(mFinalImageReference);
    mFinalEncodedImage.setImageFormat(new ImageFormat("jpeg", null));
    mFinalEncodedImage.setWidth(100);
    mFinalEncodedImage.setHeight(100);
    mImagePipelineConfig = mock(ImagePipelineConfig.class);
    mImagePipelineExperiments = mock(ImagePipelineExperiments.class);

    mFinalEncodedImageFormatUnknown = new EncodedImage(mFinalImageReference);
    mIntermediateEncodedImage = new EncodedImage(mIntermediateImageReference);
    mFinalEncodedImageClone = new EncodedImage(mFinalImageReferenceClone);
    List<CacheKey> list = new ArrayList<>();
    list.add(new SimpleCacheKey("http://dummy.uri"));
    mCacheKey = new MultiCacheKey(list);
    when(mCacheKeyFactory.getEncodedCacheKey(mImageRequest, mCallerContext)).thenReturn(mCacheKey);

    when(mMemoryCache.cache(mCacheKey, mFinalImageReference)).thenReturn(mFinalImageReferenceClone);
    when(mProducerContext.getId()).thenReturn("id");
    when(mProducerContext.getImageRequest()).thenReturn(mImageRequest);
    when(mProducerContext.getCallerContext()).thenReturn(mCallerContext);
    when(mProducerContext.getProducerListener()).thenReturn(mProducerListener);
    when(mProducerListener.requiresExtraMap(mProducerContext, PRODUCER_NAME)).thenReturn(true);
    when(mProducerContext.getLowestPermittedRequestLevel())
        .thenReturn(ImageRequest.RequestLevel.FULL_FETCH);
    when(mProducerContext.getImagePipelineConfig()).thenReturn(mImagePipelineConfig);
    when(mImagePipelineConfig.getExperiments()).thenReturn(mImagePipelineExperiments);
    when(mImagePipelineExperiments.isEncodedCacheEnabled()).thenReturn(true);

    setUpCacheEnabled(true);
  }

  private void setUpCacheEnabled(boolean enabled) {
    when(mImageRequest.isCacheEnabled(ImageRequest.CachesLocationsMasks.ENCODED_READ))
        .thenReturn(enabled);
    when(mImageRequest.isCacheEnabled(ImageRequest.CachesLocationsMasks.ENCODED_WRITE))
        .thenReturn(enabled);
  }

  @Test
  public void testDisableMemoryCache() {
    setupEncodedMemoryCacheGetNotFound();
    setupInputProducerStreamingSuccess();
    setUpCacheEnabled(false);
    mEncodedMemoryCacheProducer.produceResults(mConsumer, mProducerContext);
    verify(mMemoryCache, never()).cache(any(CacheKey.class), any(CloseableReference.class));
  }

  @Test
  public void testEncodedMemoryCacheGetSuccessful() {
    setupEncodedMemoryCacheGetSuccess();
    when(mProducerContext.getLowestPermittedRequestLevel())
        .thenReturn(ImageRequest.RequestLevel.ENCODED_MEMORY_CACHE);
    mEncodedMemoryCacheProducer.produceResults(mConsumer, mProducerContext);
    ArgumentCaptor<EncodedImage> argumentCaptor = ArgumentCaptor.forClass(EncodedImage.class);
    verify(mConsumer).onNewResult(argumentCaptor.capture(), eq(Consumer.IS_LAST));
    EncodedImage encodedImage = argumentCaptor.getValue();
    Assert.assertSame(
        mFinalEncodedImage.getUnderlyingReferenceTestOnly(),
        encodedImage.getUnderlyingReferenceTestOnly());
    verify(mProducerListener).onProducerStart(mProducerContext, PRODUCER_NAME);
    Map<String, String> extraMap =
        ImmutableMap.of(EncodedMemoryCacheProducer.EXTRA_CACHED_VALUE_FOUND, "true");
    verify(mProducerListener)
        .onProducerFinishWithSuccess(mProducerContext, PRODUCER_NAME, extraMap);
    verify(mProducerListener).onUltimateProducerReached(mProducerContext, PRODUCER_NAME, true);
    Assert.assertFalse(mFinalImageReference.isValid());
  }

  @Test
  public void testEncodedMemoryCacheGetSuccessful__SkipEncodePartialImagesInCacheEnabled() {
    setupEncodedMemoryCacheGetSuccess();
    setEncodedMemoryCacheEnoughBytes(1000);
    when(mImageRequest.getSkipEncodedPartialImagesInCachesNotInRequestRange()).thenReturn(true);
    when(mProducerContext.getLowestPermittedRequestLevel())
        .thenReturn(ImageRequest.RequestLevel.ENCODED_MEMORY_CACHE);
    mEncodedMemoryCacheProducer.produceResults(mConsumer, mProducerContext);
    ArgumentCaptor<EncodedImage> argumentCaptor = ArgumentCaptor.forClass(EncodedImage.class);
    verify(mConsumer).onNewResult(argumentCaptor.capture(), eq(Consumer.IS_LAST));
    EncodedImage encodedImage = argumentCaptor.getValue();
    Assert.assertSame(
        mFinalEncodedImage.getUnderlyingReferenceTestOnly(),
        encodedImage.getUnderlyingReferenceTestOnly());
    verify(mProducerListener).onProducerStart(mProducerContext, PRODUCER_NAME);
    Map<String, String> extraMap =
        ImmutableMap.of(EncodedMemoryCacheProducer.EXTRA_CACHED_VALUE_FOUND, "true");
    verify(mProducerListener)
        .onProducerFinishWithSuccess(mProducerContext, PRODUCER_NAME, extraMap);
    verify(mProducerListener).onUltimateProducerReached(mProducerContext, PRODUCER_NAME, true);
    Assert.assertFalse(mFinalImageReference.isValid());
  }

  @Test
  public void testEncodedMemoryCacheGetNotFoundInputProducerSuccess() {
    setupEncodedMemoryCacheGetNotFound();
    setupInputProducerStreamingSuccess();
    mEncodedMemoryCacheProducer.produceResults(mConsumer, mProducerContext);
    verify(mMemoryCache, never()).cache(mCacheKey, mIntermediateImageReference);
    ArgumentCaptor<CloseableReference> argumentCaptor =
        ArgumentCaptor.forClass(CloseableReference.class);
    verify(mMemoryCache).cache(eq(mCacheKey), argumentCaptor.capture());
    CloseableReference<PooledByteBuffer> capturedRef =
        (CloseableReference<PooledByteBuffer>) argumentCaptor.getValue();
    Assert.assertSame(
        mFinalImageReference.getUnderlyingReferenceTestOnly(),
        capturedRef.getUnderlyingReferenceTestOnly());
    verify(mConsumer).onNewResult(mIntermediateEncodedImage, Consumer.NO_FLAGS);
    verify(mConsumer).onNewResult(mFinalEncodedImage, Consumer.IS_LAST);
    Assert.assertTrue(EncodedImage.isValid(mFinalEncodedImageClone));
    verify(mProducerListener).onProducerStart(mProducerContext, PRODUCER_NAME);
    Map<String, String> extraMap =
        ImmutableMap.of(EncodedMemoryCacheProducer.EXTRA_CACHED_VALUE_FOUND, "false");
    verify(mProducerListener)
        .onProducerFinishWithSuccess(mProducerContext, PRODUCER_NAME, extraMap);
    verify(mProducerListener, never())
        .onUltimateProducerReached(eq(mProducerContext), anyString(), anyBoolean());
  }

  @Test
  public void
      testEncodedMemoryCacheGetNotFoundInputProducerSuccess__SkipEncodePartialImagesInCacheEnabled_OnlyPartialImageFound() {
    setupEncodedMemoryCacheGetSuccess();
    setEncodedMemoryCacheNotEnoughBytes(1000);
    setupInputProducerStreamingSuccess();
    when(mImageRequest.getSkipEncodedPartialImagesInCachesNotInRequestRange()).thenReturn(true);
    mEncodedMemoryCacheProducer.produceResults(mConsumer, mProducerContext);
    verify(mMemoryCache, never()).cache(mCacheKey, mIntermediateImageReference);
    ArgumentCaptor<CloseableReference> argumentCaptor =
        ArgumentCaptor.forClass(CloseableReference.class);
    verify(mMemoryCache).cache(eq(mCacheKey), argumentCaptor.capture());
    CloseableReference<PooledByteBuffer> capturedRef =
        (CloseableReference<PooledByteBuffer>) argumentCaptor.getValue();
    Assert.assertSame(
        mFinalImageReference.getUnderlyingReferenceTestOnly(),
        capturedRef.getUnderlyingReferenceTestOnly());
    verify(mConsumer).onNewResult(mIntermediateEncodedImage, Consumer.NO_FLAGS);
    verify(mConsumer).onNewResult(mFinalEncodedImage, Consumer.IS_LAST);
    Assert.assertTrue(EncodedImage.isValid(mFinalEncodedImageClone));
    verify(mProducerListener).onProducerStart(mProducerContext, PRODUCER_NAME);
    Map<String, String> extraMap =
        ImmutableMap.of(EncodedMemoryCacheProducer.EXTRA_CACHED_VALUE_FOUND, "false");
    verify(mProducerListener)
        .onProducerFinishWithSuccess(mProducerContext, PRODUCER_NAME, extraMap);
    verify(mProducerListener, never())
        .onUltimateProducerReached(eq(mProducerContext), anyString(), anyBoolean());
  }

  @Test
  public void testEncodedMemoryCacheGetNotFoundInputProducerSuccessButResultNotCacheable() {
    testInputProducerSuccessButResultNotCacheableDueToStatusFlags(Consumer.DO_NOT_CACHE_ENCODED);
  }

  @Test
  public void testEncodedMemoryCacheGetNotFoundInputProducerSuccessButResultIsPartial() {
    testInputProducerSuccessButResultNotCacheableDueToStatusFlags(Consumer.IS_PARTIAL_RESULT);
  }

  @Test
  public void testEncodedMemoryCacheGetNotFoundInputProducerSuccessButResultIsUnknownFormat() {
    setupEncodedMemoryCacheGetNotFound();
    setupInputProducerStreamingSuccessFormatUnknown();
    mEncodedMemoryCacheProducer.produceResults(mConsumer, mProducerContext);
    verify(mMemoryCache, never()).cache(any(CacheKey.class), any(CloseableReference.class));
    verify(mConsumer).onNewResult(mIntermediateEncodedImage, Consumer.NO_FLAGS);
    verify(mConsumer).onNewResult(mFinalEncodedImageFormatUnknown, Consumer.IS_LAST);
    Assert.assertTrue(EncodedImage.isValid(mFinalEncodedImageClone));
    verify(mProducerListener).onProducerStart(mProducerContext, PRODUCER_NAME);
    Map<String, String> extraMap =
        ImmutableMap.of(EncodedMemoryCacheProducer.EXTRA_CACHED_VALUE_FOUND, "false");
    verify(mProducerListener)
        .onProducerFinishWithSuccess(mProducerContext, PRODUCER_NAME, extraMap);
    verify(mProducerListener, never())
        .onUltimateProducerReached(eq(mProducerContext), anyString(), anyBoolean());
  }

  private void testInputProducerSuccessButResultNotCacheableDueToStatusFlags(
      final @Consumer.Status int statusFlags) {
    setupInputProducerStreamingSuccessWithStatusFlags(statusFlags, mFinalEncodedImageFormatUnknown);
    mEncodedMemoryCacheProducer.produceResults(mConsumer, mProducerContext);

    verify(mMemoryCache, never()).cache(any(CacheKey.class), any(CloseableReference.class));
    verify(mConsumer).onNewResult(mIntermediateEncodedImage, statusFlags);
    verify(mConsumer).onNewResult(mFinalEncodedImageFormatUnknown, Consumer.IS_LAST | statusFlags);
    Assert.assertTrue(EncodedImage.isValid(mFinalEncodedImageClone));
    verify(mProducerListener).onProducerStart(mProducerContext, PRODUCER_NAME);
    Map<String, String> extraMap =
        ImmutableMap.of(EncodedMemoryCacheProducer.EXTRA_CACHED_VALUE_FOUND, "false");
    verify(mProducerListener)
        .onProducerFinishWithSuccess(mProducerContext, PRODUCER_NAME, extraMap);
    verify(mProducerListener, never())
        .onUltimateProducerReached(eq(mProducerContext), anyString(), anyBoolean());
  }

  @Test
  public void testEncodedMemoryCacheGetNotFoundInputProducerNotFound() {
    setupEncodedMemoryCacheGetNotFound();
    setupInputProducerNotFound();
    mEncodedMemoryCacheProducer.produceResults(mConsumer, mProducerContext);
    verify(mConsumer).onNewResult(null, Consumer.IS_LAST);
    verify(mProducerListener).onProducerStart(mProducerContext, PRODUCER_NAME);
    Map<String, String> extraMap =
        ImmutableMap.of(EncodedMemoryCacheProducer.EXTRA_CACHED_VALUE_FOUND, "false");
    verify(mProducerListener)
        .onProducerFinishWithSuccess(mProducerContext, PRODUCER_NAME, extraMap);
    verify(mProducerListener, never())
        .onUltimateProducerReached(eq(mProducerContext), anyString(), anyBoolean());
  }

  @Test
  public void testEncodedMemoryCacheGetNotFoundInputProducerFailure() {
    setupEncodedMemoryCacheGetNotFound();
    setupInputProducerFailure();
    mEncodedMemoryCacheProducer.produceResults(mConsumer, mProducerContext);
    verify(mConsumer).onFailure(mException);
    verify(mProducerListener).onProducerStart(mProducerContext, PRODUCER_NAME);
    Map<String, String> extraMap =
        ImmutableMap.of(EncodedMemoryCacheProducer.EXTRA_CACHED_VALUE_FOUND, "false");
    verify(mProducerListener)
        .onProducerFinishWithSuccess(mProducerContext, PRODUCER_NAME, extraMap);
    verify(mProducerListener, never())
        .onUltimateProducerReached(eq(mProducerContext), anyString(), anyBoolean());
  }

  @Test
  public void testEncodedMemoryCacheGetNotFoundLowestLevelReached() {
    setupEncodedMemoryCacheGetNotFound();
    when(mProducerContext.getLowestPermittedRequestLevel())
        .thenReturn(ImageRequest.RequestLevel.ENCODED_MEMORY_CACHE);
    mEncodedMemoryCacheProducer.produceResults(mConsumer, mProducerContext);
    verify(mConsumer).onNewResult(null, Consumer.IS_LAST);
    verify(mProducerListener).onProducerStart(mProducerContext, PRODUCER_NAME);
    Map<String, String> extraMap =
        ImmutableMap.of(EncodedMemoryCacheProducer.EXTRA_CACHED_VALUE_FOUND, "false");
    verify(mProducerListener)
        .onProducerFinishWithSuccess(mProducerContext, PRODUCER_NAME, extraMap);
    verify(mProducerListener).onUltimateProducerReached(mProducerContext, PRODUCER_NAME, false);
    verifyNoMoreInteractions(mInputProducer);
  }

  @Test
  public void testSmartQueryIsSavedOnWriteAndRestoredOnHit() {
    BoundedLinkedHashMap<CacheKey, String> metadataCache = new BoundedLinkedHashMap<>(10);
    EncodedMemoryCacheProducer producer =
        new EncodedMemoryCacheProducer(
            mMemoryCache, mCacheKeyFactory, mInputProducer, metadataCache);
    mFinalEncodedImage.putExtra(HasExtraData.KEY_SF_QUERY, "stp=dst-jpg_s100x100&q=65");
    setupEncodedMemoryCacheGetNotFound();
    setupInputProducerStreamingSuccess();
    producer.produceResults(mConsumer, mProducerContext);

    Assert.assertEquals("stp=dst-jpg_s100x100&q=65", metadataCache.get(mCacheKey));

    setupEncodedMemoryCacheGetSuccess();
    producer.produceResults(mConsumer, mProducerContext);
    verify(mProducerContext).putExtra(HasExtraData.KEY_SF_QUERY, "stp=dst-jpg_s100x100&q=65");
  }

  @Test
  public void testSmartQueryIsNotSetOnHitWhenNoMetadataWasStored() {
    EncodedMemoryCacheProducer producer =
        new EncodedMemoryCacheProducer(
            mMemoryCache, mCacheKeyFactory, mInputProducer, new BoundedLinkedHashMap<>(10));
    setupEncodedMemoryCacheGetSuccess();
    when(mProducerContext.getLowestPermittedRequestLevel())
        .thenReturn(ImageRequest.RequestLevel.ENCODED_MEMORY_CACHE);
    producer.produceResults(mConsumer, mProducerContext);
    verify(mProducerContext, never()).putExtra(eq(HasExtraData.KEY_SF_QUERY), any());
  }

  @Test
  public void testStaleSmartQueryIsClearedWhenNewImageHasNone() {
    BoundedLinkedHashMap<CacheKey, String> metadataCache = new BoundedLinkedHashMap<>(10);
    metadataCache.put(mCacheKey, "stp=dst-jpg_s100x100&q=65");
    EncodedMemoryCacheProducer producer =
        new EncodedMemoryCacheProducer(
            mMemoryCache, mCacheKeyFactory, mInputProducer, metadataCache);
    setupEncodedMemoryCacheGetNotFound();
    setupInputProducerStreamingSuccess();
    producer.produceResults(mConsumer, mProducerContext);
    Assert.assertNull(metadataCache.get(mCacheKey));
  }

  @Test
  public void testSmartQueryIsNotTrackedWithoutMetadataCache() {
    mFinalEncodedImage.putExtra(HasExtraData.KEY_SF_QUERY, "stp=dst-jpg_s100x100&q=65");
    setupEncodedMemoryCacheGetNotFound();
    setupInputProducerStreamingSuccess();
    mEncodedMemoryCacheProducer.produceResults(mConsumer, mProducerContext);

    setupEncodedMemoryCacheGetSuccess();
    mEncodedMemoryCacheProducer.produceResults(mConsumer, mProducerContext);
    verify(mProducerContext, never()).putExtra(eq(HasExtraData.KEY_SF_QUERY), any());
  }

  private void setupEncodedMemoryCacheGetSuccess() {
    when(mMemoryCache.get(eq(mCacheKey))).thenReturn(mFinalImageReference);
  }

  private void setupEncodedMemoryCacheGetNotFound() {
    when(mMemoryCache.get(eq(mCacheKey))).thenReturn(null);
  }

  private void setupInputProducerStreamingSuccessFormatUnknown() {
    setupInputProducerStreamingSuccessWithStatusFlags(0, mFinalEncodedImageFormatUnknown);
  }

  private void setupInputProducerStreamingSuccess() {
    setupInputProducerStreamingSuccessWithStatusFlags(0, mFinalEncodedImage);
  }

  private void setupInputProducerStreamingSuccessWithStatusFlags(
      @Consumer.Status int statusFlags, EncodedImage finalEncodedImage) {
    doAnswer(
            new ProduceResultsNewResultAnswer(
                Arrays.asList(mIntermediateEncodedImage, finalEncodedImage), statusFlags))
        .when(mInputProducer)
        .produceResults(any(Consumer.class), eq(mProducerContext));
  }

  private void setupInputProducerNotFound() {
    final List<EncodedImage> nullArray = new ArrayList<EncodedImage>(1);
    nullArray.add(null);
    doAnswer(new ProduceResultsNewResultAnswer(nullArray, 0))
        .when(mInputProducer)
        .produceResults(any(Consumer.class), eq(mProducerContext));
  }

  private void setupInputProducerFailure() {
    doAnswer(new ProduceResultsFailureAnswer())
        .when(mInputProducer)
        .produceResults(any(Consumer.class), eq(mProducerContext));
  }

  private void setEncodedMemoryCacheNotEnoughBytes(int availableBytes) {
    when(mImageRequest.getBytesRange()).thenReturn(BytesRange.toMax(availableBytes + 1000));
    when(mPooledByteBuffer1.size()).thenReturn(availableBytes);
  }

  private void setEncodedMemoryCacheEnoughBytes(int availableBytes) {
    when(mImageRequest.getBytesRange()).thenReturn(BytesRange.toMax(availableBytes - 1));
    when(mPooledByteBuffer1.size()).thenReturn(availableBytes);
  }

  private static class ProduceResultsNewResultAnswer implements Answer<Void> {
    private final List<EncodedImage> mResults;
    private final @Consumer.Status int mExtraStatusFlags;

    private ProduceResultsNewResultAnswer(List<EncodedImage> results, int extraStatusFlags) {
      mResults = results;
      mExtraStatusFlags = extraStatusFlags;
    }

    @Nullable
    @Override
    public Void answer(InvocationOnMock invocation) throws Throwable {
      Consumer consumer = (Consumer) invocation.getArguments()[0];
      Iterator<EncodedImage> iterator = mResults.iterator();
      while (iterator.hasNext()) {
        EncodedImage result = iterator.next();
        consumer.onNewResult(
            result, BaseConsumer.simpleStatusForIsLast(!iterator.hasNext()) | mExtraStatusFlags);
      }
      return null;
    }
  }

  private class ProduceResultsFailureAnswer implements Answer<Void> {
    @Nullable
    @Override
    public Void answer(InvocationOnMock invocation) throws Throwable {
      Consumer consumer = (Consumer) invocation.getArguments()[0];
      consumer.onFailure(mException);
      return null;
    }
  }
}
