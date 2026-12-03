/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import android.net.Uri;
import bolts.Task;
import com.facebook.cache.common.CacheKey;
import com.facebook.cache.common.DebuggingCacheKey;
import com.facebook.cache.common.MultiCacheKey;
import com.facebook.cache.common.SimpleCacheKey;
import com.facebook.common.internal.ImmutableMap;
import com.facebook.common.internal.Predicate;
import com.facebook.common.internal.Sets;
import com.facebook.common.internal.Supplier;
import com.facebook.common.memory.PooledByteBuffer;
import com.facebook.common.references.CloseableReference;
import com.facebook.datasource.DataSource;
import com.facebook.fresco.middleware.HasExtraData;
import com.facebook.imagepipeline.cache.BitmapMemoryCacheKey;
import com.facebook.imagepipeline.cache.BufferedDiskCache;
import com.facebook.imagepipeline.cache.CacheKeyFactory;
import com.facebook.imagepipeline.cache.MemoryCache;
import com.facebook.imagepipeline.common.Priority;
import com.facebook.imagepipeline.image.CloseableImage;
import com.facebook.imagepipeline.listener.RequestListener;
import com.facebook.imagepipeline.listener.RequestListener2;
import com.facebook.imagepipeline.producers.Consumer;
import com.facebook.imagepipeline.producers.Producer;
import com.facebook.imagepipeline.producers.ProducerContext;
import com.facebook.imagepipeline.producers.SettableProducerContext;
import com.facebook.imagepipeline.producers.ThreadHandoffProducerQueue;
import com.facebook.imagepipeline.request.ImageRequest;
import com.facebook.infer.annotation.Nullsafe;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.mockito.verification.VerificationMode;
import org.robolectric.RobolectricTestRunner;

/** Tests for ImagePipeline */
@RunWith(RobolectricTestRunner.class)
@Nullsafe(Nullsafe.Mode.LOCAL)
public class ImagePipelineTest {

  @Mock public ImageRequest mImageRequest;
  @Mock public ProducerSequenceFactory mProducerSequenceFactory;
  @Mock public CacheKeyFactory mCacheKeyFactory;
  @Mock public Object mCallerContext;
  @Mock public ImagePipelineConfigInterface mConfig;
  @Mock public ImagePipelineExperiments mImagePipelineExperiments;

  private Supplier<Boolean> mPrefetchEnabledSupplier;
  private Supplier<Boolean> mSuppressBitmapPrefetchingSupplier;
  private Supplier<Boolean> mLazyDataSourceSupplier;
  private ImagePipelineImpl mImagePipeline;
  private MemoryCache<CacheKey, CloseableImage> mBitmapMemoryCache;
  private MemoryCache<CacheKey, PooledByteBuffer> mEncodedMemoryCache;
  private Supplier<DiskCachesStore> mDiskCachesStoreSupplier;
  private BufferedDiskCache mMainDiskStorageCache;
  private BufferedDiskCache mSmallImageDiskStorageCache;
  private BufferedDiskCache mDynamicBufferedDiskCache;
  private BufferedDiskCache mDynamicBufferedDiskCache2;
  private BufferedDiskCache mDynamicBufferedDiskCache3;

  private Map<String, BufferedDiskCache> mDynamicBufferedDiskCaches;
  private RequestListener mRequestListener1;
  private RequestListener mRequestListener2;
  private RequestListener2 mRequestListenerV2;
  private ThreadHandoffProducerQueue mThreadHandoffProducerQueue;

  @Before
  public void setUp() throws Exception {
    MockitoAnnotations.initMocks(this);
    mPrefetchEnabledSupplier = mock(Supplier.class);
    mSuppressBitmapPrefetchingSupplier = mock(Supplier.class);
    mLazyDataSourceSupplier = mock(Supplier.class);
    when(mPrefetchEnabledSupplier.get()).thenReturn(true);
    when(mSuppressBitmapPrefetchingSupplier.get()).thenReturn(false);
    when(mLazyDataSourceSupplier.get()).thenReturn(false);
    mRequestListener1 = mock(RequestListener.class);
    mRequestListener2 = mock(RequestListener.class);
    mRequestListenerV2 = mock(RequestListener2.class);
    mBitmapMemoryCache = mock(MemoryCache.class);
    mEncodedMemoryCache = mock(MemoryCache.class);
    mMainDiskStorageCache = mock(BufferedDiskCache.class);
    mSmallImageDiskStorageCache = mock(BufferedDiskCache.class);
    mDynamicBufferedDiskCache = mock(BufferedDiskCache.class);
    mDynamicBufferedDiskCache2 = mock(BufferedDiskCache.class);
    mDynamicBufferedDiskCache3 = mock(BufferedDiskCache.class);

    mDynamicBufferedDiskCaches =
        ImmutableMap.of(
            "dynamicId1",
            mDynamicBufferedDiskCache,
            "dynamicId2",
            mDynamicBufferedDiskCache2,
            "dynamicId3",
            mDynamicBufferedDiskCache3);
    mDiskCachesStoreSupplier = mock(Supplier.class);
    DiskCachesStore diskCachesStore = mock(DiskCachesStore.class);
    when(mDiskCachesStoreSupplier.get()).thenReturn(diskCachesStore);
    when(diskCachesStore.getMainBufferedDiskCache()).thenReturn(mMainDiskStorageCache);
    when(diskCachesStore.getSmallImageBufferedDiskCache()).thenReturn(mSmallImageDiskStorageCache);
    when(diskCachesStore.getDynamicBufferedDiskCaches())
        .thenReturn(ImmutableMap.copyOf(mDynamicBufferedDiskCaches));
    mThreadHandoffProducerQueue = mock(ThreadHandoffProducerQueue.class);
    mImagePipeline =
        new ImagePipelineImpl(
            mProducerSequenceFactory,
            Sets.newHashSet(mRequestListener1, mRequestListener2),
            Sets.newHashSet(mRequestListenerV2),
            mPrefetchEnabledSupplier,
            mBitmapMemoryCache,
            mEncodedMemoryCache,
            mDiskCachesStoreSupplier,
            mCacheKeyFactory,
            mThreadHandoffProducerQueue,
            mSuppressBitmapPrefetchingSupplier,
            mLazyDataSourceSupplier,
            null,
            mConfig);

    when(mImageRequest.getProgressiveRenderingEnabled()).thenReturn(true);
    when(mImageRequest.getPriority()).thenReturn(Priority.HIGH);
    when(mImageRequest.getLowestPermittedRequestLevel())
        .thenReturn(ImageRequest.RequestLevel.FULL_FETCH);
    when(mImageRequest.shouldDecodePrefetches()).thenReturn(null);
    when(mImageRequest.getSourceUri()).thenReturn(Uri.parse("http://www.test.org/"));

    when(mConfig.getExperiments()).thenReturn(mImagePipelineExperiments);
    when(mImagePipelineExperiments.getPrefetchShortcutEnabled()).thenReturn(false);
  }

  @Test
  public void testPrefetchToDiskCacheWithPrefetchDisabled() {
    when(mPrefetchEnabledSupplier.get()).thenReturn(false);
    DataSource<Void> dataSource = mImagePipeline.prefetchToDiskCache(mImageRequest, mCallerContext);
    assertThat(dataSource.hasFailed()).isTrue();
    verifyNoMoreInteractions(mProducerSequenceFactory, mRequestListener1, mRequestListener2);
  }

  @Test
  public void testPrefetchToEncodedCacheWithPrefetchDisabled() {
    when(mPrefetchEnabledSupplier.get()).thenReturn(false);
    DataSource<Void> dataSource =
        mImagePipeline.prefetchToEncodedCache(mImageRequest, mCallerContext);
    assertThat(dataSource.hasFailed()).isTrue();
    verifyNoMoreInteractions(mProducerSequenceFactory, mRequestListener1, mRequestListener2);
  }

  @Test
  public void testPrefetchToBitmapCacheWithPrefetchDisabled() {
    when(mPrefetchEnabledSupplier.get()).thenReturn(false);
    DataSource<Void> dataSource =
        mImagePipeline.prefetchToBitmapCache(mImageRequest, mCallerContext);
    assertThat(dataSource.hasFailed()).isTrue();
    verifyNoMoreInteractions(mProducerSequenceFactory, mRequestListener1, mRequestListener2);
  }

  @Test
  public void testPrefetchToBitmapCacheWithBitmapPrefetcherSuppressed() {
    Producer<Void> prefetchProducerSequence = mock(Producer.class);
    when(mProducerSequenceFactory.getEncodedImagePrefetchProducerSequence(mImageRequest))
        .thenReturn(prefetchProducerSequence);
    when(mSuppressBitmapPrefetchingSupplier.get()).thenReturn(true);
    DataSource<Void> dataSource =
        mImagePipeline.prefetchToBitmapCache(mImageRequest, mCallerContext);
    verifyPrefetchToDiskCache(dataSource, prefetchProducerSequence, Priority.MEDIUM);
  }

  @Test
  public void testPrefetchToDiskCacheDefaultPriority() {
    Producer<Void> prefetchProducerSequence = mock(Producer.class);
    when(mProducerSequenceFactory.getEncodedImagePrefetchProducerSequence(mImageRequest))
        .thenReturn(prefetchProducerSequence);
    DataSource<Void> dataSource = mImagePipeline.prefetchToDiskCache(mImageRequest, mCallerContext);
    verifyPrefetchToDiskCache(dataSource, prefetchProducerSequence, Priority.MEDIUM);
  }

  @Test
  public void testPrefetchToDiskCacheCustomPriority() {
    Producer<Void> prefetchProducerSequence = mock(Producer.class);
    when(mProducerSequenceFactory.getEncodedImagePrefetchProducerSequence(mImageRequest))
        .thenReturn(prefetchProducerSequence);
    DataSource<Void> dataSource =
        mImagePipeline.prefetchToDiskCache(mImageRequest, mCallerContext, Priority.MEDIUM);
    verifyPrefetchToDiskCache(dataSource, prefetchProducerSequence, Priority.MEDIUM);
  }

  private ProducerContext prefetchWithoutResultContext(ImagePipelineImpl pipeline) {
    Producer<Void> prefetchProducerSequence = mock(Producer.class);
    when(mProducerSequenceFactory.getEncodedImagePrefetchProducerSequence(mImageRequest))
        .thenReturn(prefetchProducerSequence);
    pipeline.prefetchToDiskCacheWithoutResult(mImageRequest, mCallerContext);
    ArgumentCaptor<ProducerContext> context = ArgumentCaptor.forClass(ProducerContext.class);
    verify(prefetchProducerSequence).produceResults(any(Consumer.class), context.capture());
    return context.getValue();
  }

  @Test
  public void testPrefetchToDiskCacheWithoutResult_noListenerAnywhere_isMarkedUnobserved() {
    ImagePipelineImpl pipeline =
        newPipelineSkippingEmptyListeners(
            java.util.Collections.<RequestListener>emptySet(),
            java.util.Collections.<RequestListener2>emptySet());

    assertThat(
            prefetchWithoutResultContext(pipeline)
                .<Boolean>getExtra(HasExtraData.KEY_RESULT_UNOBSERVED))
        .isTrue();
  }

  @Test
  public void testPrefetchToDiskCacheWithoutResult_aRequestsOwnListener_observesIt() {
    ImagePipelineImpl pipeline =
        newPipelineSkippingEmptyListeners(
            java.util.Collections.<RequestListener>emptySet(),
            java.util.Collections.<RequestListener2>emptySet());
    when(mImageRequest.getRequestListener()).thenReturn(mock(RequestListener.class));

    assertThat(
            prefetchWithoutResultContext(pipeline)
                .<Boolean>getExtra(HasExtraData.KEY_RESULT_UNOBSERVED))
        .isNull();
  }

  @Test
  public void testPrefetchToDiskCacheWithoutResult_emptyListenersKeptWithoutTheSkip_observeIt() {
    // Without `setSkipEmptyRequestListeners` the pipeline keeps its forwarding listeners even when
    // they forward to nothing, so it is not marked: the skip is what tells the pipeline nothing
    // listens.
    ImagePipelineImpl pipeline =
        new ImagePipelineImpl(
            mProducerSequenceFactory,
            new java.util.HashSet<RequestListener>(),
            new java.util.HashSet<RequestListener2>(),
            mPrefetchEnabledSupplier,
            mBitmapMemoryCache,
            mEncodedMemoryCache,
            mDiskCachesStoreSupplier,
            mCacheKeyFactory,
            mThreadHandoffProducerQueue,
            mSuppressBitmapPrefetchingSupplier,
            mLazyDataSourceSupplier,
            null,
            mConfig);

    assertThat(
            prefetchWithoutResultContext(pipeline)
                .<Boolean>getExtra(HasExtraData.KEY_RESULT_UNOBSERVED))
        .isNull();
  }

  @Test
  public void testPrefetchToDiskCacheWithoutResult_runsThePrefetchAndTellsTheListeners() {
    Producer<Void> prefetchProducerSequence = mock(Producer.class);
    when(mProducerSequenceFactory.getEncodedImagePrefetchProducerSequence(mImageRequest))
        .thenReturn(prefetchProducerSequence);

    mImagePipeline.prefetchToDiskCacheWithoutResult(mImageRequest, mCallerContext);

    verify(mRequestListener1).onRequestStart(mImageRequest, mCallerContext, "0", true);
    verify(mRequestListener2).onRequestStart(mImageRequest, mCallerContext, "0", true);
    ArgumentCaptor<Consumer> consumer = ArgumentCaptor.forClass(Consumer.class);
    ArgumentCaptor<ProducerContext> context = ArgumentCaptor.forClass(ProducerContext.class);
    verify(prefetchProducerSequence).produceResults(consumer.capture(), context.capture());
    assertThat(context.getValue().isPrefetch()).isTrue();
    assertThat(context.getValue().isIntermediateResultExpected()).isFalse();
    assertThat(context.getValue().getPriority()).isEqualTo(Priority.MEDIUM);
    assertThat(context.getValue().getLowestPermittedRequestLevel())
        .isEqualTo(ImageRequest.RequestLevel.FULL_FETCH);
    assertThat(context.getValue().<String>getExtra(HasExtraData.KEY_PREFETCH_DESTINATION))
        .isEqualTo(HasExtraData.PREFETCH_DESTINATION_DISK);
    // The pipeline's request listener observes it, so it is not marked unobserved.
    assertThat(context.getValue().<Boolean>getExtra(HasExtraData.KEY_RESULT_UNOBSERVED)).isNull();

    consumer.getValue().onNewResult(null, Consumer.IS_LAST);
    verify(mRequestListener1).onRequestSuccess(mImageRequest, "0", true);
    verify(mRequestListener2).onRequestSuccess(mImageRequest, "0", true);
  }

  @Test
  public void testPrefetchToDiskCacheWithoutResult_reportsAFailure() {
    Producer<Void> prefetchProducerSequence = mock(Producer.class);
    when(mProducerSequenceFactory.getEncodedImagePrefetchProducerSequence(mImageRequest))
        .thenReturn(prefetchProducerSequence);
    mImagePipeline.prefetchToDiskCacheWithoutResult(mImageRequest, mCallerContext);
    ArgumentCaptor<Consumer> consumer = ArgumentCaptor.forClass(Consumer.class);
    verify(prefetchProducerSequence).produceResults(consumer.capture(), any(ProducerContext.class));

    Exception failure = new Exception("no");
    consumer.getValue().onFailure(failure);

    verify(mRequestListener1).onRequestFailure(mImageRequest, "0", failure, true);
    verify(mRequestListener2).onRequestFailure(mImageRequest, "0", failure, true);
  }

  @Test
  public void testPrefetchToDiskCacheWithoutResult_withPrefetchDisabledDoesNothing() {
    when(mPrefetchEnabledSupplier.get()).thenReturn(false);

    mImagePipeline.prefetchToDiskCacheWithoutResult(mImageRequest, mCallerContext);
    mImagePipeline.prefetchToDiskCacheWithoutResult(null, mCallerContext);

    verifyNoMoreInteractions(mProducerSequenceFactory, mRequestListener1, mRequestListener2);
  }

  private void verifyPrefetchToDiskCache(
      DataSource<Void> dataSource, Producer<Void> prefetchProducerSequence, Priority priority) {
    assertThat(dataSource.isFinished()).isFalse();
    verify(mRequestListener1).onRequestStart(mImageRequest, mCallerContext, "0", true);
    verify(mRequestListener2).onRequestStart(mImageRequest, mCallerContext, "0", true);
    ArgumentCaptor<ProducerContext> producerContextArgumentCaptor =
        ArgumentCaptor.forClass(ProducerContext.class);
    verify(prefetchProducerSequence)
        .produceResults(any(Consumer.class), producerContextArgumentCaptor.capture());
    assertThat(producerContextArgumentCaptor.getValue().isIntermediateResultExpected()).isFalse();
    assertThat(producerContextArgumentCaptor.getValue().getPriority()).isEqualTo(priority);
  }

  @Test
  public void testPrefetchToEncodedCacheDefaultPriority() {
    Producer<Void> prefetchProducerSequence = mock(Producer.class);
    when(mProducerSequenceFactory.getEncodedImagePrefetchProducerSequence(mImageRequest))
        .thenReturn(prefetchProducerSequence);
    DataSource<Void> dataSource =
        mImagePipeline.prefetchToEncodedCache(mImageRequest, mCallerContext);
    assertThat(dataSource.isFinished()).isFalse();
    verify(mRequestListener1).onRequestStart(mImageRequest, mCallerContext, "0", true);
    verify(mRequestListener2).onRequestStart(mImageRequest, mCallerContext, "0", true);
    ArgumentCaptor<ProducerContext> producerContextArgumentCaptor =
        ArgumentCaptor.forClass(ProducerContext.class);
    verify(prefetchProducerSequence)
        .produceResults(any(Consumer.class), producerContextArgumentCaptor.capture());
    assertThat(producerContextArgumentCaptor.getValue().isIntermediateResultExpected()).isFalse();
    assertThat(producerContextArgumentCaptor.getValue().getPriority()).isEqualTo(Priority.MEDIUM);
  }

  @Test
  public void testPrefetchToEncodedCacheCustomPriority() {
    Producer<Void> prefetchProducerSequence = mock(Producer.class);
    when(mProducerSequenceFactory.getEncodedImagePrefetchProducerSequence(mImageRequest))
        .thenReturn(prefetchProducerSequence);
    DataSource<Void> dataSource =
        mImagePipeline.prefetchToEncodedCache(mImageRequest, mCallerContext, Priority.MEDIUM);
    assertThat(dataSource.isFinished()).isFalse();
    verify(mRequestListener1).onRequestStart(mImageRequest, mCallerContext, "0", true);
    verify(mRequestListener2).onRequestStart(mImageRequest, mCallerContext, "0", true);
    ArgumentCaptor<ProducerContext> producerContextArgumentCaptor =
        ArgumentCaptor.forClass(ProducerContext.class);
    verify(prefetchProducerSequence)
        .produceResults(any(Consumer.class), producerContextArgumentCaptor.capture());
    assertThat(producerContextArgumentCaptor.getValue().isIntermediateResultExpected()).isFalse();
    assertThat(producerContextArgumentCaptor.getValue().getPriority()).isEqualTo(Priority.MEDIUM);
  }

  @Test
  public void testPrefetchToBitmapCache() {
    Producer<Void> prefetchProducerSequence = mock(Producer.class);
    when(mProducerSequenceFactory.getDecodedImagePrefetchProducerSequence(mImageRequest))
        .thenReturn(prefetchProducerSequence);
    DataSource<Void> dataSource =
        mImagePipeline.prefetchToBitmapCache(mImageRequest, mCallerContext);
    assertThat(dataSource.isFinished()).isFalse();
    verify(mRequestListener1).onRequestStart(mImageRequest, mCallerContext, "0", true);
    verify(mRequestListener2).onRequestStart(mImageRequest, mCallerContext, "0", true);
    ArgumentCaptor<ProducerContext> producerContextArgumentCaptor =
        ArgumentCaptor.forClass(ProducerContext.class);
    verify(prefetchProducerSequence)
        .produceResults(any(Consumer.class), producerContextArgumentCaptor.capture());
    assertThat(producerContextArgumentCaptor.getValue().isIntermediateResultExpected()).isFalse();
    assertThat(producerContextArgumentCaptor.getValue().getPriority()).isEqualTo(Priority.MEDIUM);
  }

  @Test
  public void testConfigFreeBitmapPrefetchCompletesOnMemoryCacheHit() {
    CacheKey key = new SimpleCacheKey("bitmap-key");
    when(mCacheKeyFactory.getBitmapCacheKey(mImageRequest, null)).thenReturn(key);
    try (CloseableReference<CloseableImage> cached =
        CloseableReference.of(mock(CloseableImage.class))) {
      when(mBitmapMemoryCache.get(key)).thenAnswer(invocation -> cached.clone());
      ImagePipelineImpl pipeline =
          new ImagePipelineImpl(
              mProducerSequenceFactory,
              mBitmapMemoryCache,
              mEncodedMemoryCache,
              mCacheKeyFactory,
              mThreadHandoffProducerQueue);
      DataSource<Void> dataSource = pipeline.prefetchToBitmapCache(mImageRequest, mCallerContext);
      try {
        assertThat(dataSource.isFinished()).isTrue();
        assertThat(dataSource.hasFailed()).isFalse();
        assertThat(cached.isValid()).isTrue();
        verifyNoMoreInteractions(mProducerSequenceFactory);
      } finally {
        dataSource.close();
      }
    }
  }

  @Test
  public void testConfigFreeEncodedPrefetchCompletesOnMemoryCacheHit() {
    CacheKey key = new SimpleCacheKey("encoded-key");
    when(mCacheKeyFactory.getEncodedCacheKey(mImageRequest, null)).thenReturn(key);
    try (CloseableReference<PooledByteBuffer> cached =
        CloseableReference.of(mock(PooledByteBuffer.class))) {
      when(mEncodedMemoryCache.get(key)).thenAnswer(invocation -> cached.clone());
      ImagePipelineImpl pipeline =
          new ImagePipelineImpl(
              mProducerSequenceFactory,
              mBitmapMemoryCache,
              mEncodedMemoryCache,
              mCacheKeyFactory,
              mThreadHandoffProducerQueue);
      DataSource<Void> dataSource = pipeline.prefetchToEncodedCache(mImageRequest, mCallerContext);
      try {
        assertThat(dataSource.isFinished()).isTrue();
        assertThat(dataSource.hasFailed()).isFalse();
        assertThat(cached.isValid()).isTrue();
        verifyNoMoreInteractions(mProducerSequenceFactory);
      } finally {
        dataSource.close();
      }
    }
  }

  @Test
  public void testConfiguredBitmapPrefetchCacheHitRespectsShortcutFlag() {
    CacheKey key = new SimpleCacheKey("bitmap-key");
    when(mCacheKeyFactory.getBitmapCacheKey(mImageRequest, null)).thenReturn(key);
    Producer<Void> producer = mock(Producer.class);
    when(mProducerSequenceFactory.getDecodedImagePrefetchProducerSequence(mImageRequest))
        .thenReturn(producer);
    try (CloseableReference<CloseableImage> cached =
        CloseableReference.of(mock(CloseableImage.class))) {
      when(mBitmapMemoryCache.get(key)).thenAnswer(invocation -> cached.clone());
      DataSource<Void> withoutShortcut =
          mImagePipeline.prefetchToBitmapCache(mImageRequest, mCallerContext);
      try {
        assertThat(withoutShortcut.isFinished()).isFalse();
        assertThat(withoutShortcut.hasFailed()).isFalse();
      } finally {
        withoutShortcut.close();
      }

      when(mImagePipelineExperiments.getPrefetchShortcutEnabled()).thenReturn(true);
      DataSource<Void> withShortcut =
          mImagePipeline.prefetchToBitmapCache(mImageRequest, mCallerContext);
      try {
        assertThat(withShortcut.isFinished()).isTrue();
        assertThat(withShortcut.hasFailed()).isFalse();
      } finally {
        withShortcut.close();
      }
      verify(mProducerSequenceFactory, times(1))
          .getDecodedImagePrefetchProducerSequence(mImageRequest);
      verify(producer, times(1)).produceResults(any(Consumer.class), any(ProducerContext.class));
      assertThat(cached.isValid()).isTrue();
    }
  }

  @Test
  public void testConfiguredEncodedPrefetchCacheHitRespectsShortcutFlag() {
    CacheKey key = new SimpleCacheKey("encoded-key");
    when(mCacheKeyFactory.getEncodedCacheKey(mImageRequest, null)).thenReturn(key);
    Producer<Void> producer = mock(Producer.class);
    when(mProducerSequenceFactory.getEncodedImagePrefetchProducerSequence(mImageRequest))
        .thenReturn(producer);
    try (CloseableReference<PooledByteBuffer> cached =
        CloseableReference.of(mock(PooledByteBuffer.class))) {
      when(mEncodedMemoryCache.get(key)).thenAnswer(invocation -> cached.clone());
      DataSource<Void> withoutShortcut =
          mImagePipeline.prefetchToEncodedCache(mImageRequest, mCallerContext);
      try {
        assertThat(withoutShortcut.isFinished()).isFalse();
        assertThat(withoutShortcut.hasFailed()).isFalse();
      } finally {
        withoutShortcut.close();
      }

      when(mImagePipelineExperiments.getPrefetchShortcutEnabled()).thenReturn(true);
      DataSource<Void> withShortcut =
          mImagePipeline.prefetchToEncodedCache(mImageRequest, mCallerContext);
      try {
        assertThat(withShortcut.isFinished()).isTrue();
        assertThat(withShortcut.hasFailed()).isFalse();
      } finally {
        withShortcut.close();
      }
      verify(mProducerSequenceFactory, times(1))
          .getEncodedImagePrefetchProducerSequence(mImageRequest);
      verify(producer, times(1)).produceResults(any(Consumer.class), any(ProducerContext.class));
      assertThat(cached.isValid()).isTrue();
    }
  }

  @Test
  public void testFetchLocalEncodedImage() {
    Producer<CloseableReference<PooledByteBuffer>> encodedSequence = mock(Producer.class);
    when(mProducerSequenceFactory.getEncodedImageProducerSequence(mImageRequest))
        .thenReturn(encodedSequence);
    when(mImageRequest.getSourceUri()).thenReturn(Uri.parse("file:///local/file"));
    DataSource<CloseableReference<PooledByteBuffer>> dataSource =
        mImagePipeline.fetchEncodedImage(mImageRequest, mCallerContext);
    assertThat(dataSource.isFinished()).isFalse();
    ArgumentCaptor<ImageRequest> argumentCaptor = ArgumentCaptor.forClass(ImageRequest.class);
    verify(mRequestListener1)
        .onRequestStart(argumentCaptor.capture(), eq(mCallerContext), eq("0"), eq(false));
    ImageRequest capturedImageRequest = argumentCaptor.getValue();
    assertThat(capturedImageRequest.getSourceUri()).isSameAs(mImageRequest.getSourceUri());
    verify(mRequestListener2)
        .onRequestStart(argumentCaptor.capture(), eq(mCallerContext), eq("0"), eq(false));
    capturedImageRequest = argumentCaptor.getValue();
    assertThat(capturedImageRequest.getSourceUri()).isSameAs(mImageRequest.getSourceUri());
    ArgumentCaptor<ProducerContext> producerContextArgumentCaptor =
        ArgumentCaptor.forClass(ProducerContext.class);
    verify(encodedSequence)
        .produceResults(any(Consumer.class), producerContextArgumentCaptor.capture());
    assertThat(producerContextArgumentCaptor.getValue().isIntermediateResultExpected()).isTrue();
    assertThat(producerContextArgumentCaptor.getValue().getPriority()).isEqualTo(Priority.HIGH);
  }

  @Test
  public void testFetchNetworkEncodedImage() {
    Producer<CloseableReference<PooledByteBuffer>> encodedSequence = mock(Producer.class);
    when(mProducerSequenceFactory.getEncodedImageProducerSequence(mImageRequest))
        .thenReturn(encodedSequence);
    when(mImageRequest.getSourceUri()).thenReturn(Uri.parse("http://test"));
    DataSource<CloseableReference<PooledByteBuffer>> dataSource =
        mImagePipeline.fetchEncodedImage(mImageRequest, mCallerContext);
    assertThat(dataSource.isFinished()).isFalse();
    ArgumentCaptor<ImageRequest> argumentCaptor = ArgumentCaptor.forClass(ImageRequest.class);
    verify(mRequestListener1)
        .onRequestStart(argumentCaptor.capture(), eq(mCallerContext), eq("0"), eq(false));
    ImageRequest capturedImageRequest = argumentCaptor.getValue();
    assertThat(capturedImageRequest.getSourceUri()).isSameAs(mImageRequest.getSourceUri());
    verify(mRequestListener2)
        .onRequestStart(argumentCaptor.capture(), eq(mCallerContext), eq("0"), eq(false));
    capturedImageRequest = argumentCaptor.getValue();
    assertThat(capturedImageRequest.getSourceUri()).isSameAs(mImageRequest.getSourceUri());
    ArgumentCaptor<ProducerContext> producerContextArgumentCaptor =
        ArgumentCaptor.forClass(ProducerContext.class);
    verify(encodedSequence)
        .produceResults(any(Consumer.class), producerContextArgumentCaptor.capture());
    assertThat(producerContextArgumentCaptor.getValue().isIntermediateResultExpected()).isTrue();
    assertThat(producerContextArgumentCaptor.getValue().getPriority()).isEqualTo(Priority.HIGH);
  }

  private ImagePipelineImpl newPipelineSkippingEmptyListeners(
      java.util.Set<RequestListener> requestListeners,
      java.util.Set<RequestListener2> requestListener2s) {
    return newPipelineSkippingEmptyListeners(requestListeners, requestListener2s, mConfig);
  }

  private ImagePipelineImpl newPipelineSkippingEmptyListeners(
      java.util.Set<RequestListener> requestListeners,
      java.util.Set<RequestListener2> requestListener2s,
      @javax.annotation.Nullable ImagePipelineConfigInterface config) {
    ImagePipelineImpl.setSkipEmptyRequestListeners(true);
    try {
      return new ImagePipelineImpl(
          mProducerSequenceFactory,
          new java.util.HashSet<RequestListener>(requestListeners),
          new java.util.HashSet<RequestListener2>(requestListener2s),
          mPrefetchEnabledSupplier,
          mBitmapMemoryCache,
          mEncodedMemoryCache,
          mDiskCachesStoreSupplier,
          mCacheKeyFactory,
          mThreadHandoffProducerQueue,
          mSuppressBitmapPrefetchingSupplier,
          mLazyDataSourceSupplier,
          null,
          config);
    } finally {
      ImagePipelineImpl.setSkipEmptyRequestListeners(false);
    }
  }

  private ProducerContext fetchDecodedImageContext(
      ImagePipeline pipeline, @javax.annotation.Nullable RequestListener requestListener) {
    Producer<CloseableReference<CloseableImage>> decodedSequence = mock(Producer.class);
    when(mProducerSequenceFactory.getDecodedImageProducerSequence(mImageRequest))
        .thenReturn(decodedSequence);
    pipeline.fetchDecodedImage(mImageRequest, mCallerContext, null, requestListener, null);
    ArgumentCaptor<ProducerContext> context = ArgumentCaptor.forClass(ProducerContext.class);
    verify(decodedSequence).produceResults(any(Consumer.class), context.capture());
    return context.getValue();
  }

  private Producer<CloseableReference<CloseableImage>> directFetchSequence(
      @javax.annotation.Nullable DataSource<CloseableReference<CloseableImage>> served) {
    Producer<CloseableReference<CloseableImage>> sequence =
        mock(
            Producer.class,
            org.mockito.Mockito.withSettings()
                .extraInterfaces(com.facebook.imagepipeline.producers.DirectFetchProducer.class));
    when(((com.facebook.imagepipeline.producers.DirectFetchProducer) sequence)
            .fetchDirectly(any(), any(), any(), any(), anyBoolean(), any(), any(), any()))
        .thenReturn(served);
    when(mProducerSequenceFactory.getDecodedImageProducerSequence(mImageRequest))
        .thenReturn(sequence);
    return sequence;
  }

  private DataSource<CloseableReference<CloseableImage>> fetchDirectly(
      ImagePipeline pipeline, @javax.annotation.Nullable RequestListener requestListener) {
    ImagePipelineImpl.setDirectFetch(true);
    try {
      return pipeline.fetchDecodedImage(
          mImageRequest,
          mCallerContext,
          ImageRequest.RequestLevel.DISK_CACHE,
          requestListener,
          "ui");
    } finally {
      ImagePipelineImpl.setDirectFetch(false);
    }
  }

  private ImagePipeline pipelineWithoutListeners() {
    return newPipelineSkippingEmptyListeners(
        java.util.Collections.<RequestListener>emptySet(),
        java.util.Collections.<RequestListener2>emptySet());
  }

  @Test
  public void testDirectFetch_returnsTheSequencesDataSourceWithTheSubmitsContextValues() {
    DataSource<CloseableReference<CloseableImage>> served = mock(DataSource.class);
    Producer<CloseableReference<CloseableImage>> sequence = directFetchSequence(served);
    when(mImageRequest.getLowestPermittedRequestLevel())
        .thenReturn(ImageRequest.RequestLevel.FULL_FETCH);
    when(mImageRequest.getProgressiveRenderingEnabled()).thenReturn(true);

    assertThat(fetchDirectly(pipelineWithoutListeners(), null)).isSameAs(served);

    verify((com.facebook.imagepipeline.producers.DirectFetchProducer) sequence)
        .fetchDirectly(
            eq(mImageRequest),
            any(),
            eq(mCallerContext),
            eq(ImageRequest.RequestLevel.DISK_CACHE),
            eq(true),
            eq("ui"),
            org.mockito.ArgumentMatchers.isNull(),
            eq(mConfig));
    verify(sequence, never()).produceResults(any(Consumer.class), any(ProducerContext.class));
  }

  @Test
  public void testDirectFetch_aPipelineWithoutAConfigPassesNone() {
    DataSource<CloseableReference<CloseableImage>> served = mock(DataSource.class);
    Producer<CloseableReference<CloseableImage>> sequence = directFetchSequence(served);
    ImagePipeline pipeline =
        newPipelineSkippingEmptyListeners(
            java.util.Collections.<RequestListener>emptySet(),
            java.util.Collections.<RequestListener2>emptySet(),
            null);

    assertThat(fetchDirectly(pipeline, null)).isSameAs(served);

    verify((com.facebook.imagepipeline.producers.DirectFetchProducer) sequence)
        .fetchDirectly(
            any(),
            any(),
            any(),
            any(),
            anyBoolean(),
            any(),
            any(),
            org.mockito.ArgumentMatchers.isNull());
  }

  @Test
  public void testDirectFetch_submitsAsUsualWhenTheSequenceDeclines() {
    Producer<CloseableReference<CloseableImage>> sequence = directFetchSequence(null);

    fetchDirectly(pipelineWithoutListeners(), null);

    verify(sequence).produceResults(any(Consumer.class), any(ProducerContext.class));
  }

  @Test
  public void testDirectFetch_notWhenSomethingListens() {
    Producer<CloseableReference<CloseableImage>> sequence =
        directFetchSequence(mock(DataSource.class));

    // A listener of the call's own, then mImagePipeline, which has request listeners.
    fetchDirectly(pipelineWithoutListeners(), mock(RequestListener.class));
    fetchDirectly(mImagePipeline, null);

    verify((com.facebook.imagepipeline.producers.DirectFetchProducer) sequence, never())
        .fetchDirectly(any(), any(), any(), any(), anyBoolean(), any(), any(), any());
    verify(sequence, times(2)).produceResults(any(Consumer.class), any(ProducerContext.class));
  }

  @Test
  public void testDirectFetch_offByDefault() {
    Producer<CloseableReference<CloseableImage>> sequence =
        directFetchSequence(mock(DataSource.class));

    pipelineWithoutListeners().fetchDecodedImage(mImageRequest, mCallerContext);

    verify((com.facebook.imagepipeline.producers.DirectFetchProducer) sequence, never())
        .fetchDirectly(any(), any(), any(), any(), anyBoolean(), any(), any(), any());
    verify(sequence).produceResults(any(Consumer.class), any(ProducerContext.class));
  }

  @Test
  public void testSkipEmptyRequestListeners_leavesOutListenersThePipelineDoesNotHave() {
    ImagePipelineImpl pipeline =
        newPipelineSkippingEmptyListeners(
            java.util.Collections.<RequestListener>emptySet(),
            java.util.Collections.<RequestListener2>emptySet());

    com.facebook.imagepipeline.producers.InternalProducerListener listener =
        (com.facebook.imagepipeline.producers.InternalProducerListener)
            fetchDecodedImageContext(pipeline, null).getProducerListener();

    assertThat(listener.getProducerListener()).isNull();
    assertThat(listener.getProducerListener2()).isNull();
  }

  @Test
  public void testSkipEmptyRequestListeners_configFreePipelineCallsNoListeners() {
    ImagePipelineImpl.setSkipEmptyRequestListeners(true);
    ImagePipelineImpl pipeline;
    try {
      pipeline =
          new ImagePipelineImpl(
              mProducerSequenceFactory,
              mBitmapMemoryCache,
              mEncodedMemoryCache,
              mCacheKeyFactory,
              mThreadHandoffProducerQueue);
    } finally {
      ImagePipelineImpl.setSkipEmptyRequestListeners(false);
    }

    com.facebook.imagepipeline.producers.InternalProducerListener listener =
        (com.facebook.imagepipeline.producers.InternalProducerListener)
            fetchDecodedImageContext(pipeline, null).getProducerListener();

    assertThat(listener.getProducerListener()).isNull();
    assertThat(listener.getProducerListener2()).isNull();
  }

  @Test
  public void testSkipEmptyRequestListeners_stillCallsConfiguredAndPerCallListeners() {
    RequestListener perCall = mock(RequestListener.class);
    ImagePipeline withListeners =
        newPipelineSkippingEmptyListeners(
            Sets.newHashSet(mRequestListener1), Sets.newHashSet(mRequestListenerV2));
    ProducerContext context = fetchDecodedImageContext(withListeners, null);
    verify(mRequestListener1).onRequestStart(mImageRequest, mCallerContext, "0", false);
    verify(mRequestListenerV2).onRequestStart(context);

    ImagePipeline withoutListeners =
        newPipelineSkippingEmptyListeners(
            java.util.Collections.<RequestListener>emptySet(),
            java.util.Collections.<RequestListener2>emptySet());
    ProducerContext perCallContext = fetchDecodedImageContext(withoutListeners, perCall);
    verify(perCall)
        .onRequestStart(
            eq(mImageRequest), eq(mCallerContext), eq(perCallContext.getId()), eq(false));
  }

  @Test
  public void testFetchDecodedImage() {
    Producer<CloseableReference<CloseableImage>> decodedSequence = mock(Producer.class);
    when(mProducerSequenceFactory.getDecodedImageProducerSequence(mImageRequest))
        .thenReturn(decodedSequence);
    DataSource<CloseableReference<CloseableImage>> dataSource =
        mImagePipeline.fetchDecodedImage(mImageRequest, mCallerContext);
    assertThat(dataSource.isFinished()).isFalse();
    verify(mRequestListener1).onRequestStart(mImageRequest, mCallerContext, "0", false);
    verify(mRequestListener2).onRequestStart(mImageRequest, mCallerContext, "0", false);
    ArgumentCaptor<ProducerContext> producerContextArgumentCaptor =
        ArgumentCaptor.forClass(ProducerContext.class);
    verify(decodedSequence)
        .produceResults(any(Consumer.class), producerContextArgumentCaptor.capture());
    assertThat(producerContextArgumentCaptor.getValue().isIntermediateResultExpected()).isTrue();
    assertThat(producerContextArgumentCaptor.getValue().getPriority()).isEqualTo(Priority.HIGH);
  }

  @Test
  public void testFetchDecodedImageWithRequestLevel() {
    Producer<CloseableReference<CloseableImage>> decodedSequence = mock(Producer.class);
    when(mProducerSequenceFactory.getDecodedImageProducerSequence(mImageRequest))
        .thenReturn(decodedSequence);
    DataSource<CloseableReference<CloseableImage>> dataSource =
        mImagePipeline.fetchDecodedImage(
            mImageRequest, mCallerContext, ImageRequest.RequestLevel.DISK_CACHE);
    assertThat(dataSource.isFinished()).isFalse();
    verify(mRequestListener1).onRequestStart(mImageRequest, mCallerContext, "0", false);
    verify(mRequestListener2).onRequestStart(mImageRequest, mCallerContext, "0", false);
    ArgumentCaptor<ProducerContext> producerContextArgumentCaptor =
        ArgumentCaptor.forClass(ProducerContext.class);
    verify(decodedSequence)
        .produceResults(any(Consumer.class), producerContextArgumentCaptor.capture());
    assertThat(producerContextArgumentCaptor.getValue().isIntermediateResultExpected()).isTrue();
    assertThat(producerContextArgumentCaptor.getValue().getPriority()).isEqualTo(Priority.HIGH);
    assertThat(producerContextArgumentCaptor.getValue().getLowestPermittedRequestLevel())
        .isEqualTo(ImageRequest.RequestLevel.DISK_CACHE);
  }

  @Test
  public void testFetchFromBitmapCacheDueToMethodCall() {
    Producer<CloseableReference<CloseableImage>> bitmapCacheSequence = mock(Producer.class);
    when(mProducerSequenceFactory.getDecodedImageProducerSequence(mImageRequest))
        .thenReturn(bitmapCacheSequence);
    mImagePipeline.fetchImageFromBitmapCache(mImageRequest, mCallerContext);
    verify(mRequestListener1).onRequestStart(mImageRequest, mCallerContext, "0", false);
    verify(mRequestListener2).onRequestStart(mImageRequest, mCallerContext, "0", false);
    ArgumentCaptor<ProducerContext> producerContextArgumentCaptor =
        ArgumentCaptor.forClass(ProducerContext.class);
    verify(bitmapCacheSequence)
        .produceResults(any(Consumer.class), producerContextArgumentCaptor.capture());
    assertThat(producerContextArgumentCaptor.getValue().isIntermediateResultExpected()).isTrue();
    assertThat(producerContextArgumentCaptor.getValue().getPriority()).isEqualTo(Priority.HIGH);
    assertThat(producerContextArgumentCaptor.getValue().getLowestPermittedRequestLevel())
        .isEqualTo(ImageRequest.RequestLevel.BITMAP_MEMORY_CACHE);
  }

  @Test
  public void testFetchFromBitmapCacheDueToImageRequest() {
    Producer<CloseableReference<CloseableImage>> bitmapCacheSequence = mock(Producer.class);
    when(mImageRequest.getLowestPermittedRequestLevel())
        .thenReturn(ImageRequest.RequestLevel.BITMAP_MEMORY_CACHE);
    when(mProducerSequenceFactory.getDecodedImageProducerSequence(mImageRequest))
        .thenReturn(bitmapCacheSequence);
    mImagePipeline.fetchDecodedImage(mImageRequest, mCallerContext);
    verify(mRequestListener1).onRequestStart(mImageRequest, mCallerContext, "0", false);
    verify(mRequestListener2).onRequestStart(mImageRequest, mCallerContext, "0", false);
    ArgumentCaptor<ProducerContext> producerContextArgumentCaptor =
        ArgumentCaptor.forClass(ProducerContext.class);
    verify(bitmapCacheSequence)
        .produceResults(any(Consumer.class), producerContextArgumentCaptor.capture());
    assertThat(producerContextArgumentCaptor.getValue().isIntermediateResultExpected()).isTrue();
    assertThat(producerContextArgumentCaptor.getValue().getPriority()).isEqualTo(Priority.HIGH);
    assertThat(producerContextArgumentCaptor.getValue().getLowestPermittedRequestLevel())
        .isEqualTo(ImageRequest.RequestLevel.BITMAP_MEMORY_CACHE);
  }

  @Test
  public void testGetBitmapCacheGetSupplier() {
    Supplier<DataSource<CloseableReference<CloseableImage>>> dataSourceSupplier =
        mImagePipeline.getDataSourceSupplier(
            mImageRequest, mCallerContext, ImageRequest.RequestLevel.BITMAP_MEMORY_CACHE);
    Producer<CloseableReference<CloseableImage>> bitmapCacheSequence = mock(Producer.class);
    when(mProducerSequenceFactory.getDecodedImageProducerSequence(mImageRequest))
        .thenReturn(bitmapCacheSequence);
    dataSourceSupplier.get();
    verify(mRequestListener1).onRequestStart(mImageRequest, mCallerContext, "0", false);
    verify(mRequestListener2).onRequestStart(mImageRequest, mCallerContext, "0", false);
    ArgumentCaptor<ProducerContext> producerContextArgumentCaptor =
        ArgumentCaptor.forClass(ProducerContext.class);
    verify(bitmapCacheSequence)
        .produceResults(any(Consumer.class), producerContextArgumentCaptor.capture());
    assertThat(producerContextArgumentCaptor.getValue().isIntermediateResultExpected()).isTrue();
    assertThat(producerContextArgumentCaptor.getValue().getPriority()).isEqualTo(Priority.HIGH);
  }

  @Test
  public void testGetFullFetchSupplier() {
    Supplier<DataSource<CloseableReference<CloseableImage>>> dataSourceSupplier =
        mImagePipeline.getDataSourceSupplier(
            mImageRequest, mCallerContext, ImageRequest.RequestLevel.FULL_FETCH);
    Producer<CloseableReference<CloseableImage>> decodedSequence = mock(Producer.class);
    when(mProducerSequenceFactory.getDecodedImageProducerSequence(mImageRequest))
        .thenReturn(decodedSequence);
    DataSource<CloseableReference<CloseableImage>> dataSource = dataSourceSupplier.get();
    assertThat(dataSource.isFinished()).isFalse();
    verify(mRequestListener1).onRequestStart(mImageRequest, mCallerContext, "0", false);
    verify(mRequestListener2).onRequestStart(mImageRequest, mCallerContext, "0", false);
    ArgumentCaptor<ProducerContext> producerContextArgumentCaptor =
        ArgumentCaptor.forClass(ProducerContext.class);
    verify(decodedSequence)
        .produceResults(any(Consumer.class), producerContextArgumentCaptor.capture());
    assertThat(producerContextArgumentCaptor.getValue().isIntermediateResultExpected()).isTrue();
    assertThat(producerContextArgumentCaptor.getValue().getPriority()).isEqualTo(Priority.HIGH);
  }

  @Test
  public void testIdIncrementsOnEachRequest() {
    Producer<CloseableReference<CloseableImage>> bitmapCacheSequence = mock(Producer.class);
    when(mProducerSequenceFactory.getDecodedImageProducerSequence(mImageRequest))
        .thenReturn(bitmapCacheSequence);
    mImagePipeline.fetchImageFromBitmapCache(mImageRequest, mCallerContext);
    verify(mRequestListener1).onRequestStart(mImageRequest, mCallerContext, "0", false);
    mImagePipeline.fetchImageFromBitmapCache(mImageRequest, mCallerContext);
    verify(mRequestListener1).onRequestStart(mImageRequest, mCallerContext, "1", false);
  }

  @Test
  public void testEvictFromMemoryCache() {
    String uriString = "http://dummy/string";
    Uri uri = Uri.parse(uriString);
    mImagePipeline.evictFromMemoryCache(uri);

    CacheKey dummyCacheKey = mock(CacheKey.class);

    ArgumentCaptor<Predicate> bitmapCachePredicateCaptor = ArgumentCaptor.forClass(Predicate.class);
    verify(mBitmapMemoryCache).removeAll(bitmapCachePredicateCaptor.capture());
    Predicate<CacheKey> bitmapMemoryCacheKeyPredicate = bitmapCachePredicateCaptor.getValue();
    BitmapMemoryCacheKey bitmapMemoryCacheKey1 = mock(BitmapMemoryCacheKey.class);
    BitmapMemoryCacheKey bitmapMemoryCacheKey2 = mock(BitmapMemoryCacheKey.class);
    when(bitmapMemoryCacheKey1.containsUri(uri)).thenReturn(true);
    when(bitmapMemoryCacheKey2.containsUri(uri)).thenReturn(false);
    assertThat(bitmapMemoryCacheKeyPredicate.apply(bitmapMemoryCacheKey1)).isTrue();
    assertThat(bitmapMemoryCacheKeyPredicate.apply(bitmapMemoryCacheKey2)).isFalse();
    assertThat(bitmapMemoryCacheKeyPredicate.apply(dummyCacheKey)).isFalse();

    ArgumentCaptor<Predicate> encodedMemoryCachePredicateCaptor =
        ArgumentCaptor.forClass(Predicate.class);
    verify(mEncodedMemoryCache).removeAll(encodedMemoryCachePredicateCaptor.capture());
    Predicate<CacheKey> encodedMemoryCacheKeyPredicate =
        encodedMemoryCachePredicateCaptor.getValue();
    SimpleCacheKey simpleCacheKey1 = new SimpleCacheKey(uriString);
    SimpleCacheKey simpleCacheKey2 = new SimpleCacheKey("rubbish");
    assertThat(encodedMemoryCacheKeyPredicate.apply(simpleCacheKey1)).isTrue();
    assertThat(encodedMemoryCacheKeyPredicate.apply(simpleCacheKey2)).isFalse();
    assertThat(encodedMemoryCacheKeyPredicate.apply(dummyCacheKey)).isFalse();
  }

  /**
   * The reason this overload exists: with a custom CacheKeyFactory or a custom cache key, the Uri
   * overload's URI-derived predicate matches nothing, so eviction silently does nothing.
   */
  @Test
  public void testEvictFromMemoryCacheByImageRequest() {
    SimpleCacheKey bitmapCacheKey = new SimpleCacheKey("bitmap-key");
    SimpleCacheKey postprocessedCacheKey = new SimpleCacheKey("postprocessed-key");
    SimpleCacheKey encodedCacheKey = new SimpleCacheKey("encoded-key");
    when(mCacheKeyFactory.getBitmapCacheKey(any(ImageRequest.class), any()))
        .thenReturn(bitmapCacheKey);
    when(mCacheKeyFactory.getPostprocessedBitmapCacheKey(any(ImageRequest.class), any()))
        .thenReturn(postprocessedCacheKey);
    when(mCacheKeyFactory.getEncodedCacheKey(any(ImageRequest.class), any()))
        .thenReturn(encodedCacheKey);

    mImagePipeline.evictFromMemoryCache(mImageRequest, mCallerContext);

    ArgumentCaptor<Predicate> bitmapCaptor = ArgumentCaptor.forClass(Predicate.class);
    verify(mBitmapMemoryCache).removeAll(bitmapCaptor.capture());
    Predicate<CacheKey> bitmapPredicate = bitmapCaptor.getValue();
    assertThat(bitmapPredicate.apply(bitmapCacheKey)).isTrue();
    // The postprocessed result is a sibling key in the same bitmap cache, so it must go too.
    assertThat(bitmapPredicate.apply(postprocessedCacheKey)).isTrue();
    assertThat(bitmapPredicate.apply(new SimpleCacheKey("someone-else"))).isFalse();

    ArgumentCaptor<Predicate> encodedCaptor = ArgumentCaptor.forClass(Predicate.class);
    verify(mEncodedMemoryCache).removeAll(encodedCaptor.capture());
    Predicate<CacheKey> encodedPredicate = encodedCaptor.getValue();
    assertThat(encodedPredicate.apply(encodedCacheKey)).isTrue();
    // The bitmap key must not evict the encoded entry: they are different key spaces.
    assertThat(encodedPredicate.apply(bitmapCacheKey)).isFalse();
  }

  /** The caller context can participate in the key, so it has to reach the factory. */
  @Test
  public void testEvictFromMemoryCacheByImageRequestForwardsCallerContext() {
    when(mCacheKeyFactory.getBitmapCacheKey(any(ImageRequest.class), any()))
        .thenReturn(new SimpleCacheKey("bitmap-key"));
    when(mCacheKeyFactory.getPostprocessedBitmapCacheKey(any(ImageRequest.class), any()))
        .thenReturn(new SimpleCacheKey("postprocessed-key"));
    when(mCacheKeyFactory.getEncodedCacheKey(any(ImageRequest.class), any()))
        .thenReturn(new SimpleCacheKey("encoded-key"));

    mImagePipeline.evictFromMemoryCache(mImageRequest, mCallerContext);

    verify(mCacheKeyFactory).getBitmapCacheKey(mImageRequest, mCallerContext);
    verify(mCacheKeyFactory).getPostprocessedBitmapCacheKey(mImageRequest, mCallerContext);
    verify(mCacheKeyFactory).getEncodedCacheKey(mImageRequest, mCallerContext);
  }

  @Test
  public void testEvictFromMemoryCacheByImageRequestIgnoresNull() {
    mImagePipeline.evictFromMemoryCache((ImageRequest) null);

    verify(mBitmapMemoryCache, never()).removeAll(any(Predicate.class));
    verify(mEncodedMemoryCache, never()).removeAll(any(Predicate.class));
  }

  @Test
  public void testEvictFromDiskCache() {
    String uriString = "http://dummy/string";
    Uri uri = Uri.parse(uriString);
    CacheKey dummyCacheKey = mock(CacheKey.class);
    List<CacheKey> list = new ArrayList<>();
    list.add(dummyCacheKey);
    MultiCacheKey multiKey = new MultiCacheKey(list);
    when(mCacheKeyFactory.getEncodedCacheKey(any(ImageRequest.class), any())).thenReturn(multiKey);
    mImagePipeline.evictFromDiskCache(uri);
    verify(mMainDiskStorageCache).remove(multiKey);
    verify(mSmallImageDiskStorageCache).remove(multiKey);
    verify(mDynamicBufferedDiskCache).remove(multiKey);
  }

  @Test
  public void testClearMemoryCaches() {
    String uriString = "http://dummy/string";
    Uri uri = Uri.parse(uriString);
    CacheKey dummyCacheKey = mock(CacheKey.class);

    mImagePipeline.clearMemoryCaches();

    ArgumentCaptor<Predicate> bitmapCachePredicateCaptor = ArgumentCaptor.forClass(Predicate.class);
    verify(mBitmapMemoryCache).removeAll(bitmapCachePredicateCaptor.capture());
    Predicate<CacheKey> bitmapMemoryCacheKeyPredicate = bitmapCachePredicateCaptor.getValue();
    BitmapMemoryCacheKey bitmapMemoryCacheKey1 = mock(BitmapMemoryCacheKey.class);
    BitmapMemoryCacheKey bitmapMemoryCacheKey2 = mock(BitmapMemoryCacheKey.class);
    when(bitmapMemoryCacheKey1.containsUri(uri)).thenReturn(true);
    when(bitmapMemoryCacheKey2.containsUri(uri)).thenReturn(false);
    assertThat(bitmapMemoryCacheKeyPredicate.apply(bitmapMemoryCacheKey1)).isTrue();
    assertThat(bitmapMemoryCacheKeyPredicate.apply(bitmapMemoryCacheKey2)).isTrue();
    assertThat(bitmapMemoryCacheKeyPredicate.apply(dummyCacheKey)).isTrue();

    ArgumentCaptor<Predicate> encodedMemoryCachePredicateCaptor =
        ArgumentCaptor.forClass(Predicate.class);
    verify(mEncodedMemoryCache).removeAll(encodedMemoryCachePredicateCaptor.capture());
    Predicate<CacheKey> encodedMemoryCacheKeyPredicate =
        encodedMemoryCachePredicateCaptor.getValue();
    SimpleCacheKey simpleCacheKey1 = new SimpleCacheKey(uriString);
    SimpleCacheKey simpleCacheKey2 = new SimpleCacheKey("rubbish");
    assertThat(encodedMemoryCacheKeyPredicate.apply(simpleCacheKey1)).isTrue();
    assertThat(encodedMemoryCacheKeyPredicate.apply(simpleCacheKey2)).isTrue();
    assertThat(encodedMemoryCacheKeyPredicate.apply(dummyCacheKey)).isTrue();
  }

  @Test
  public void testIsInDiskCacheFromMainDiskCache__Sync() {
    when(mImageRequest.getCacheChoice()).thenReturn(ImageRequest.CacheChoice.DEFAULT);
    CacheKey cacheKey = mock(DebuggingCacheKey.class);
    when(mMainDiskStorageCache.diskCheckSync(cacheKey)).thenReturn(true);
    when(mCacheKeyFactory.getEncodedCacheKey(any(ImageRequest.class), any())).thenReturn(cacheKey);
    assertThat(mImagePipeline.isInDiskCacheSync(mImageRequest)).isTrue();
  }

  @Test
  public void testIsInDiskCacheFromSmallDiskCache__Sync() {
    when(mImageRequest.getCacheChoice()).thenReturn(ImageRequest.CacheChoice.SMALL);
    CacheKey cacheKey = mock(DebuggingCacheKey.class);
    when(mSmallImageDiskStorageCache.diskCheckSync(cacheKey)).thenReturn(true);
    when(mCacheKeyFactory.getEncodedCacheKey(any(ImageRequest.class), any())).thenReturn(cacheKey);
    assertThat(mImagePipeline.isInDiskCacheSync(mImageRequest)).isTrue();
  }

  @Test
  public void testIsInDiskCacheFromDynamicDiskCache__Sync() {
    when(mImageRequest.getCacheChoice()).thenReturn(ImageRequest.CacheChoice.DYNAMIC);
    when(mImageRequest.getDiskCacheId()).thenReturn("dynamicId1");
    CacheKey cacheKey = mock(DebuggingCacheKey.class);
    when(mDynamicBufferedDiskCache.diskCheckSync(cacheKey)).thenReturn(true);
    when(mCacheKeyFactory.getEncodedCacheKey(any(ImageRequest.class), any())).thenReturn(cacheKey);
    assertThat(mImagePipeline.isInDiskCacheSync(mImageRequest)).isTrue();
  }

  @Test
  public void testIsInDiskCacheFromDynamicDiskCache__Sync_InvalidDiskCacheId() {
    when(mImageRequest.getCacheChoice()).thenReturn(ImageRequest.CacheChoice.DYNAMIC);
    when(mImageRequest.getDiskCacheId()).thenReturn("invalidDynamicId");
    CacheKey cacheKey = mock(DebuggingCacheKey.class);
    when(mDynamicBufferedDiskCache.diskCheckSync(cacheKey)).thenReturn(true);
    when(mCacheKeyFactory.getEncodedCacheKey(any(ImageRequest.class), any())).thenReturn(cacheKey);
    assertThat(mImagePipeline.isInDiskCacheSync(mImageRequest)).isFalse();
  }

  @Test
  public void testIsInDiskCacheFromMainDiskCache() {
    when(mImageRequest.getCacheChoice()).thenReturn(ImageRequest.CacheChoice.DEFAULT);
    CacheKey cacheKey = mock(DebuggingCacheKey.class);
    when(mMainDiskStorageCache.contains(cacheKey)).thenReturn(Task.forResult(true));

    when(mCacheKeyFactory.getEncodedCacheKey(any(ImageRequest.class), any())).thenReturn(cacheKey);
    assertThat(mImagePipeline.isInDiskCache(mImageRequest).getResult()).isTrue();
  }

  @Test
  public void testIsInDiskCacheFromSmallDiskCache() {
    when(mImageRequest.getCacheChoice()).thenReturn(ImageRequest.CacheChoice.SMALL);
    CacheKey cacheKey = mock(DebuggingCacheKey.class);

    when(mMainDiskStorageCache.contains(cacheKey)).thenReturn(Task.forResult(false));
    when(mSmallImageDiskStorageCache.contains(cacheKey)).thenReturn(Task.forResult(true));

    when(mCacheKeyFactory.getEncodedCacheKey(any(ImageRequest.class), any())).thenReturn(cacheKey);
    assertThat(mImagePipeline.isInDiskCache(mImageRequest).getResult()).isTrue();
  }

  @Test
  public void testIsInDiskCacheFromDynamicDiskCache() {
    when(mImageRequest.getCacheChoice()).thenReturn(ImageRequest.CacheChoice.DYNAMIC);
    CacheKey cacheKey = mock(DebuggingCacheKey.class);

    when(mMainDiskStorageCache.contains(cacheKey)).thenReturn(Task.forResult(false));
    when(mSmallImageDiskStorageCache.contains(cacheKey)).thenReturn(Task.forResult(false));
    when(mDynamicBufferedDiskCache.contains(cacheKey)).thenReturn(Task.forResult(false));
    when(mDynamicBufferedDiskCache2.contains(cacheKey)).thenReturn(Task.forResult(true));
    when(mDynamicBufferedDiskCache3.contains(cacheKey)).thenReturn(Task.forResult(false));

    when(mCacheKeyFactory.getEncodedCacheKey(any(ImageRequest.class), any())).thenReturn(cacheKey);
    assertThat(mImagePipeline.isInDiskCache(mImageRequest).getResult()).isTrue();
  }

  @Test
  public void testIsInDiskCacheFromDynamicDiskCache__SpecifiedDiskCacheId() {
    when(mImageRequest.getCacheChoice()).thenReturn(ImageRequest.CacheChoice.DYNAMIC);
    CacheKey cacheKey = mock(DebuggingCacheKey.class);

    when(mMainDiskStorageCache.contains(cacheKey)).thenReturn(Task.forResult(false));
    when(mSmallImageDiskStorageCache.contains(cacheKey)).thenReturn(Task.forResult(false));
    when(mDynamicBufferedDiskCache.contains(cacheKey)).thenReturn(Task.forResult(false));
    when(mDynamicBufferedDiskCache2.contains(cacheKey)).thenReturn(Task.forResult(false));
    when(mDynamicBufferedDiskCache3.contains(cacheKey)).thenReturn(Task.forResult(true));
    when(mImageRequest.getDiskCacheId()).thenReturn("dynamicId3");

    when(mCacheKeyFactory.getEncodedCacheKey(any(ImageRequest.class), any())).thenReturn(cacheKey);
    assertThat(mImagePipeline.isInDiskCache(mImageRequest).getResult()).isTrue();
  }

  @Test
  public void testClearDiskCaches() {
    mImagePipeline.clearDiskCaches();
    verify(mSmallImageDiskStorageCache).clearAll();
    verify(mDynamicBufferedDiskCache).clearAll();
  }

  private void verifyAllDynamicDiskCachesClearAll(VerificationMode verificationMode) {
    verify(mDynamicBufferedDiskCache, verificationMode).clearAll();
    verify(mDynamicBufferedDiskCache2, verificationMode).clearAll();
    verify(mDynamicBufferedDiskCache3, verificationMode).clearAll();
  }

  private void verifyOnlySpecifiedDynamicDiskCacheClearAll(String diskCacheId) {
    verify(mDynamicBufferedDiskCache, diskCacheId == "dynamicId1" ? times(1) : never()).clearAll();
    verify(mDynamicBufferedDiskCache2, diskCacheId == "dynamicId2" ? times(1) : never()).clearAll();
    verify(mDynamicBufferedDiskCache3, diskCacheId == "dynamicId3" ? times(1) : never()).clearAll();
  }

  @Test
  public void testClearSpecificDiskCaches__Small() {
    mImagePipeline.clearSpecificDiskCache(ImageRequest.CacheChoice.SMALL, null);
    verify(mSmallImageDiskStorageCache).clearAll();
    verify(mMainDiskStorageCache, never()).clearAll();
    verifyAllDynamicDiskCachesClearAll(never());
  }

  @Test
  public void testClearSpecificDiskCaches__Main() {
    mImagePipeline.clearSpecificDiskCache(ImageRequest.CacheChoice.DEFAULT, null);
    verify(mMainDiskStorageCache).clearAll();
    verify(mSmallImageDiskStorageCache, never()).clearAll();
    verifyAllDynamicDiskCachesClearAll(never());
  }

  @Test
  public void testClearSpecificDiskCaches__DynamicNoDiskCacheId() {
    mImagePipeline.clearSpecificDiskCache(ImageRequest.CacheChoice.DYNAMIC, null);
    verify(mSmallImageDiskStorageCache, never()).clearAll();
    verify(mMainDiskStorageCache, never()).clearAll();
    verifyAllDynamicDiskCachesClearAll(times(1));
  }

  @Test
  public void testClearSpecificDiskCaches__DynamicWithDiskCacheId() {
    mImagePipeline.clearSpecificDiskCache(ImageRequest.CacheChoice.DYNAMIC, "dynamicId1");
    verifyOnlySpecifiedDynamicDiskCacheClearAll("dynamicId1");
    verify(mSmallImageDiskStorageCache, never()).clearAll();
    verify(mMainDiskStorageCache, never()).clearAll();
  }

  @Test
  public void testDiskCachesSize() {
    mImagePipeline.getUsedDiskCacheSize();
    verify(mMainDiskStorageCache).getSize();
    verify(mSmallImageDiskStorageCache).getSize();
    verify(mDynamicBufferedDiskCache).getSize();
  }

  @Test
  public void testFetchAndPrefetchReuseGlobalAdapterWithoutSharingRequestContext() {
    Producer<CloseableReference<CloseableImage>> decoded = mock(Producer.class);
    Producer<CloseableReference<PooledByteBuffer>> encoded = mock(Producer.class);
    Producer<Void> prefetch = mock(Producer.class);
    when(mProducerSequenceFactory.getDecodedImageProducerSequence(mImageRequest))
        .thenReturn(decoded);
    when(mProducerSequenceFactory.getEncodedImageProducerSequence(mImageRequest))
        .thenReturn(encoded);
    when(mProducerSequenceFactory.getEncodedImagePrefetchProducerSequence(mImageRequest))
        .thenReturn(prefetch);
    Object encodedCaller = new Object();
    DataSource<CloseableReference<CloseableImage>> decodedDataSource =
        mImagePipeline.fetchDecodedImage(mImageRequest, mCallerContext);
    DataSource<CloseableReference<PooledByteBuffer>> encodedDataSource =
        mImagePipeline.fetchEncodedImage(mImageRequest, encodedCaller);
    DataSource<Void> prefetchDataSource =
        mImagePipeline.prefetchToDiskCache(mImageRequest, mCallerContext);
    try {
      ProducerContext decodedContext = captureContext(decoded);
      ProducerContext encodedContext = captureContext(encoded);
      ProducerContext prefetchContext = captureContext(prefetch);
      assertThat(decodedContext.getProducerListener())
          .isSameAs(encodedContext.getProducerListener());
      assertThat(decodedContext.getProducerListener())
          .isSameAs(prefetchContext.getProducerListener());
      assertThat(decodedContext).isNotSameAs(encodedContext).isNotSameAs(prefetchContext);
      assertThat(decodedContext.getId()).isEqualTo("0");
      assertThat(encodedContext.getId()).isEqualTo("1");
      assertThat(prefetchContext.getId()).isEqualTo("2");
      assertThat(encodedContext.getCallerContext()).isSameAs(encodedCaller);
      assertThat(decodedContext.isPrefetch()).isFalse();
      assertThat(prefetchContext.isPrefetch()).isTrue();
      decodedContext.putExtra("request-only", "decoded");
      assertThat(encodedContext.<String>getExtra("request-only")).isNull();
      assertThat(prefetchContext.<String>getExtra("request-only")).isNull();
      verify(mRequestListenerV2).onRequestStart(decodedContext);
      verify(mRequestListenerV2).onRequestStart(encodedContext);
      verify(mRequestListenerV2).onRequestStart(prefetchContext);

      decodedDataSource.close();
      assertThat(encodedDataSource.isClosed()).isFalse();
      assertThat(prefetchDataSource.isClosed()).isFalse();
      verify(mRequestListener1).onRequestCancellation("0");
      verify(mRequestListenerV2).onRequestCancellation(decodedContext);
    } finally {
      decodedDataSource.close();
      encodedDataSource.close();
      prefetchDataSource.close();
    }
  }

  @Test
  public void testRequestSpecificAdaptersRemainIsolatedAndPreserveListenerOrder() {
    Producer<CloseableReference<CloseableImage>> decoded = mock(Producer.class);
    when(mProducerSequenceFactory.getDecodedImageProducerSequence(mImageRequest))
        .thenReturn(decoded);
    RequestListener local = mock(RequestListener.class);
    RequestListener supplied = mock(RequestListener.class);
    List<DataSource<CloseableReference<CloseableImage>>> dataSources = new ArrayList<>();
    try {
      dataSources.add(mImagePipeline.fetchDecodedImage(mImageRequest, mCallerContext));
      when(mImageRequest.getRequestListener()).thenReturn(local);
      dataSources.add(mImagePipeline.fetchDecodedImage(mImageRequest, mCallerContext));
      when(mImageRequest.getRequestListener()).thenReturn(null);
      dataSources.add(mImagePipeline.fetchDecodedImage(mImageRequest, mCallerContext, supplied));
      when(mImageRequest.getRequestListener()).thenReturn(local);
      dataSources.add(mImagePipeline.fetchDecodedImage(mImageRequest, mCallerContext, supplied));
      when(mImageRequest.getRequestListener()).thenReturn(null);
      dataSources.add(mImagePipeline.fetchDecodedImage(mImageRequest, mCallerContext));

      ArgumentCaptor<ProducerContext> contexts = ArgumentCaptor.forClass(ProducerContext.class);
      verify(decoded, times(5)).produceResults(any(Consumer.class), contexts.capture());
      List<ProducerContext> values = contexts.getAllValues();
      assertThat(values.get(0).getProducerListener()).isSameAs(values.get(4).getProducerListener());
      for (int i = 1; i < 4; i++) {
        assertThat(values.get(i).getProducerListener())
            .isNotSameAs(values.get(0).getProducerListener());
        for (int j = 1; j < i; j++) {
          assertThat(values.get(i).getProducerListener())
              .isNotSameAs(values.get(j).getProducerListener());
        }
      }
      for (int i = 0; i < 5; i++) {
        ((RequestListener2) values.get(i).getProducerListener()).onRequestSuccess(values.get(i));
        verify(mRequestListener1).onRequestSuccess(mImageRequest, Integer.toString(i), false);
        verify(mRequestListenerV2).onRequestSuccess(values.get(i));
      }
      verify(local).onRequestSuccess(mImageRequest, "1", false);
      verify(local).onRequestSuccess(mImageRequest, "3", false);
      verify(local, never()).onRequestSuccess(mImageRequest, "0", false);
      verify(local, never()).onRequestSuccess(mImageRequest, "2", false);
      verify(local, never()).onRequestSuccess(mImageRequest, "4", false);
      verify(supplied).onRequestSuccess(mImageRequest, "2", false);
      verify(supplied).onRequestSuccess(mImageRequest, "3", false);
      verify(supplied, never()).onRequestSuccess(mImageRequest, "0", false);
      verify(supplied, never()).onRequestSuccess(mImageRequest, "1", false);
      verify(supplied, never()).onRequestSuccess(mImageRequest, "4", false);
      org.mockito.InOrder order = org.mockito.Mockito.inOrder(supplied, local, mRequestListenerV2);
      order.verify(supplied).onRequestStart(mImageRequest, mCallerContext, "3", false);
      order.verify(local).onRequestStart(mImageRequest, mCallerContext, "3", false);
      order.verify(mRequestListenerV2).onRequestStart(values.get(3));
    } finally {
      for (DataSource<?> dataSource : dataSources) {
        dataSource.close();
      }
    }
  }

  @Test
  public void testPrefetchWithSpecificListenerDoesNotReuseGlobalAdapter() {
    Producer<Void> prefetch = mock(Producer.class);
    when(mProducerSequenceFactory.getEncodedImagePrefetchProducerSequence(mImageRequest))
        .thenReturn(prefetch);
    RequestListener local = mock(RequestListener.class);
    DataSource<Void> first = mImagePipeline.prefetchToDiskCache(mImageRequest, mCallerContext);
    when(mImageRequest.getRequestListener()).thenReturn(local);
    DataSource<Void> second = mImagePipeline.prefetchToDiskCache(mImageRequest, mCallerContext);
    try {
      ArgumentCaptor<ProducerContext> contexts = ArgumentCaptor.forClass(ProducerContext.class);
      verify(prefetch, times(2)).produceResults(any(Consumer.class), contexts.capture());
      assertThat(contexts.getAllValues().get(0).getProducerListener())
          .isNotSameAs(contexts.getAllValues().get(1).getProducerListener());
      verify(local).onRequestStart(mImageRequest, mCallerContext, "1", true);
      verify(local, never()).onRequestStart(mImageRequest, mCallerContext, "0", true);
    } finally {
      first.close();
      second.close();
    }
  }

  @Test
  public void testCallerOwnedContextDoesNotAddLegacyPipelineListeners() {
    Producer<CloseableReference<CloseableImage>> decoded = mock(Producer.class);
    SettableProducerContext context =
        new SettableProducerContext(
            mImageRequest,
            "caller-owned",
            mRequestListenerV2,
            mCallerContext,
            ImageRequest.RequestLevel.FULL_FETCH,
            false,
            true,
            Priority.HIGH,
            mConfig);
    DataSource<CloseableReference<CloseableImage>> dataSource =
        mImagePipeline.submitFetchRequest(decoded, context, null);
    try {
      assertThat(dataSource.hasFailed()).isFalse();
      verify(mRequestListenerV2).onRequestStart(context);
      verifyNoMoreInteractions(mRequestListener1, mRequestListener2);
      assertThat(context.getProducerListener()).isSameAs(mRequestListenerV2);
    } finally {
      dataSource.close();
    }
    verify(mRequestListenerV2).onRequestCancellation(context);
    verifyNoMoreInteractions(mRequestListener1, mRequestListener2);
  }

  private <T> ProducerContext captureContext(Producer<T> producer) {
    ArgumentCaptor<ProducerContext> context = ArgumentCaptor.forClass(ProducerContext.class);
    verify(producer).produceResults(any(Consumer.class), context.capture());
    return context.getValue();
  }

  @Test
  public void testLocalRequestListenerIsCalled() {
    RequestListener localRequestListner = mock(RequestListener.class);
    when(mImageRequest.getRequestListener()).thenReturn(localRequestListner);

    Producer<CloseableReference<CloseableImage>> bitmapCacheSequence = mock(Producer.class);
    when(mProducerSequenceFactory.getDecodedImageProducerSequence(mImageRequest))
        .thenReturn(bitmapCacheSequence);
    mImagePipeline.fetchImageFromBitmapCache(mImageRequest, mCallerContext);

    verify(localRequestListner).onRequestStart(mImageRequest, mCallerContext, "0", false);
    verify(mRequestListener1).onRequestStart(mImageRequest, mCallerContext, "0", false);
    verify(mRequestListener2).onRequestStart(mImageRequest, mCallerContext, "0", false);
  }
}
