/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.producers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyBoolean;
import static org.mockito.Mockito.anyInt;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.nullable;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import android.media.ExifInterface;
import android.net.Uri;
import com.facebook.common.internal.Suppliers;
import com.facebook.common.memory.ByteArrayPool;
import com.facebook.common.memory.PooledByteBuffer;
import com.facebook.common.references.CloseableReference;
import com.facebook.fresco.middleware.HasExtraData;
import com.facebook.imageformat.DefaultImageFormats;
import com.facebook.imagepipeline.common.ImageDecodeOptions;
import com.facebook.imagepipeline.common.Priority;
import com.facebook.imagepipeline.common.ResizeOptions;
import com.facebook.imagepipeline.core.CloseableReferenceFactory;
import com.facebook.imagepipeline.core.DownsampleMode;
import com.facebook.imagepipeline.core.ImagePipelineConfig;
import com.facebook.imagepipeline.core.ImagePipelineExperiments;
import com.facebook.imagepipeline.debug.NoOpCloseableReferenceLeakTracker;
import com.facebook.imagepipeline.decoder.ImageDecoder;
import com.facebook.imagepipeline.decoder.ProgressiveJpegConfig;
import com.facebook.imagepipeline.decoder.ProgressiveJpegParser;
import com.facebook.imagepipeline.decoder.SimpleProgressiveJpegConfig;
import com.facebook.imagepipeline.image.CloseableImage;
import com.facebook.imagepipeline.image.EncodedImage;
import com.facebook.imagepipeline.image.ImmutableQualityInfo;
import com.facebook.imagepipeline.request.ImageRequest;
import com.facebook.imagepipeline.request.ImageRequestBuilder;
import com.facebook.infer.annotation.Nullsafe;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import javax.annotation.Nullable;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.mockito.MockitoAnnotations;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE)
@Nullsafe(Nullsafe.Mode.LOCAL)
public class DecodeProducerTest {

  private static final ImageDecodeOptions IMAGE_DECODE_OPTIONS =
      ImageDecodeOptions.newBuilder().setMinDecodeIntervalMs(100).build();
  private static final int PREVIEW_SCAN = 2;
  private static final int IGNORED_SCAN = 3;
  private static final int GOOD_ENOUGH_SCAN = 5;
  private static final int IMAGE_WIDTH = 200;
  private static final int IMAGE_HEIGHT = 100;
  private static final int IMAGE_SIZE = 1000;
  private static final int IMAGE_ROTATION_ANGLE = 0;
  private static final int IMAGE_EXIF_ORIENTATION = ExifInterface.ORIENTATION_NORMAL;
  private static final int MAX_BITMAP_SIZE = 2024;

  @Mock public ByteArrayPool mByteArrayPool;
  @Mock public Executor mExecutor;
  @Mock public ImageDecoder mImageDecoder;
  private ProgressiveJpegConfig mProgressiveJpegConfig;
  @Mock public Producer mInputProducer;

  private ImageRequest mImageRequest;
  private String mRequestId;
  private CloseableReference<PooledByteBuffer> mByteBufferRef;
  private EncodedImage mEncodedImage;
  @Mock public ProducerListener2 mProducerListener;
  private SettableProducerContext mProducerContext;
  @Mock public Consumer mConsumer;

  @Mock public ProgressiveJpegParser mProgressiveJpegParser;
  @Mock public JobScheduler mJobScheduler;

  @Mock public ImagePipelineConfig mConfig;
  @Mock public ImagePipelineExperiments mPipelineExperiments;

  private DecodeProducer mDecodeProducer;

  private MockedStatic<ProgressiveJpegParser> mockedProgressiveJpegParser;
  private MockedStatic<JobScheduler> mockedJobScheduler;
  private MockedConstruction<ProgressiveJpegParser> mockedConstructionProgressiveJpegParser;
  private MockedConstruction<JobScheduler> mockedConstructionJobScheduler;
  private JobScheduler.JobRunnable mJobRunnable;

  @Before
  public void setUp() throws Exception {
    mockedJobScheduler = mockStatic(JobScheduler.class);
    mockedProgressiveJpegParser = mockStatic(ProgressiveJpegParser.class);
    MockitoAnnotations.initMocks(this);
    mProgressiveJpegConfig =
        new SimpleProgressiveJpegConfig(
            new SimpleProgressiveJpegConfig.DynamicValueConfig() {
              @Override
              public List<Integer> getScansToDecode(ImageRequest imageRequest) {
                return Arrays.asList(PREVIEW_SCAN, GOOD_ENOUGH_SCAN);
              }

              @Override
              public int getGoodEnoughScanNumber(ImageRequest imageRequest) {
                return GOOD_ENOUGH_SCAN;
              }
            });

    mockedConstructionProgressiveJpegParser =
        mockConstruction(
            ProgressiveJpegParser.class,
            (mock, context) -> {
              mProgressiveJpegParser = mock;
            });
    mockedConstructionJobScheduler =
        mockConstruction(
            JobScheduler.class,
            (mock, context) -> {
              mJobRunnable = (JobScheduler.JobRunnable) context.arguments().get(1);
              mJobScheduler = mock;
            });

    when(mConfig.getExperiments()).thenReturn(mPipelineExperiments);
    // The mock would otherwise return false, i.e. the opposite of the production default.
    when(mPipelineExperiments.getScheduleLastResultImmediately()).thenReturn(true);

    createDecodeProducer();

    PooledByteBuffer pooledByteBuffer = mockPooledByteBuffer(IMAGE_SIZE);
    mByteBufferRef = CloseableReference.of(pooledByteBuffer);
    mEncodedImage = new EncodedImage(mByteBufferRef);
    mEncodedImage.setImageFormat(DefaultImageFormats.JPEG);
    mEncodedImage.setWidth(IMAGE_WIDTH);
    mEncodedImage.setHeight(IMAGE_HEIGHT);
    mEncodedImage.setRotationAngle(IMAGE_ROTATION_ANGLE);
    mEncodedImage.setExifOrientation(IMAGE_EXIF_ORIENTATION);
  }

  private void createDecodeProducer() {
    mDecodeProducer =
        new DecodeProducer(
            mByteArrayPool,
            mExecutor,
            mImageDecoder,
            mProgressiveJpegConfig,
            DownsampleMode.AUTO, /* Set downsampleMode to AUTO */
            false, /* Set resizeAndRotateForNetwork to false */
            false, /* We don't cancel when the request is cancelled */
            mInputProducer,
            MAX_BITMAP_SIZE,
            new CloseableReferenceFactory(new NoOpCloseableReferenceLeakTracker()),
            null,
            Suppliers.BOOLEAN_FALSE,
            null);
  }

  private static EncodedImage mockEncodedJpeg(CloseableReference<PooledByteBuffer> ref) {
    final EncodedImage encodedImage = new EncodedImage(ref);
    encodedImage.setImageFormat(DefaultImageFormats.JPEG);
    encodedImage.setWidth(IMAGE_WIDTH);
    encodedImage.setHeight(IMAGE_HEIGHT);
    return encodedImage;
  }

  @After
  public void tearDownStaticMocks() {
    mockedProgressiveJpegParser.close();
    mockedJobScheduler.close();
    mockedConstructionProgressiveJpegParser.close();
    mockedConstructionJobScheduler.close();
  }

  @Test
  public void testNewResult_Final() {
    setupNetworkUri();
    Consumer<EncodedImage> consumer = produceResults();

    when(mJobScheduler.updateJob(mEncodedImage, Consumer.IS_LAST)).thenReturn(true);
    consumer.onNewResult(mEncodedImage, Consumer.IS_LAST);

    verify(mJobScheduler).updateJob(mEncodedImage, Consumer.IS_LAST);
    verify(mJobScheduler).scheduleJob();
    verifyNoMoreInteractions(mProgressiveJpegParser);
  }

  @Test
  public void testNewResult_Final_Local() {
    setupLocalUri();
    Consumer<EncodedImage> consumer = produceResults();

    when(mJobScheduler.updateJob(mEncodedImage, Consumer.IS_LAST)).thenReturn(true);
    consumer.onNewResult(mEncodedImage, Consumer.IS_LAST);

    verify(mJobScheduler).updateJob(mEncodedImage, Consumer.IS_LAST);
    verify(mJobScheduler).scheduleJob();
    verifyNoMoreInteractions(mProgressiveJpegParser);
  }

  @Test
  public void testNewResult_Intermediate_NonJPEG() {
    mEncodedImage.setImageFormat(DefaultImageFormats.WEBP_SIMPLE);
    setupNetworkUri();
    Consumer<EncodedImage> consumer = produceResults();

    when(mJobScheduler.updateJob(mEncodedImage, Consumer.NO_FLAGS)).thenReturn(true);
    consumer.onNewResult(mEncodedImage, Consumer.NO_FLAGS);

    InOrder inOrder = inOrder(mJobScheduler);
    inOrder.verify(mJobScheduler).updateJob(mEncodedImage, Consumer.NO_FLAGS);
    inOrder.verify(mJobScheduler).scheduleJob();
    verifyNoMoreInteractions(mProgressiveJpegParser);
  }

  @Test
  public void testNewResult_Intermediate_Local() {
    setupLocalUri();
    Consumer<EncodedImage> consumer = produceResults();

    when(mJobScheduler.updateJob(mEncodedImage, Consumer.NO_FLAGS)).thenReturn(true);
    consumer.onNewResult(mEncodedImage, Consumer.NO_FLAGS);

    verify(mJobScheduler, never()).updateJob(mEncodedImage, Consumer.NO_FLAGS);
    verify(mProgressiveJpegParser, never()).parseMoreData(mEncodedImage);
    verify(mJobScheduler, never()).scheduleJob();
  }

  @Test
  public void testNewResult_Placeholder() {
    setupNetworkUri();
    Consumer<EncodedImage> consumer = produceResults();

    when(mJobScheduler.updateJob(mEncodedImage, Consumer.IS_PLACEHOLDER)).thenReturn(true);
    consumer.onNewResult(mEncodedImage, Consumer.IS_PLACEHOLDER);

    verify(mJobScheduler, times(1)).updateJob(mEncodedImage, Consumer.IS_PLACEHOLDER);
    verify(mProgressiveJpegParser, never()).parseMoreData(mEncodedImage);
    verify(mJobScheduler, times(1)).scheduleJob();
  }

  @Test
  public void testNewResult_Intermediate_pJPEG() {
    setupNetworkUri();
    Consumer<EncodedImage> consumer = produceResults();

    InOrder inOrder = inOrder(mJobScheduler, mProgressiveJpegParser);

    ArgumentCaptor<EncodedImage> argumentCaptor = ArgumentCaptor.forClass(EncodedImage.class);

    // preview scan; schedule
    when(mJobScheduler.updateJob(mEncodedImage, Consumer.NO_FLAGS)).thenReturn(true);
    when(mProgressiveJpegParser.parseMoreData(any(EncodedImage.class))).thenReturn(true);
    when(mProgressiveJpegParser.getBestScanNumber()).thenReturn(PREVIEW_SCAN);
    consumer.onNewResult(mEncodedImage, Consumer.NO_FLAGS);
    inOrder.verify(mJobScheduler).updateJob(mEncodedImage, Consumer.NO_FLAGS);
    inOrder.verify(mProgressiveJpegParser).parseMoreData(argumentCaptor.capture());
    inOrder.verify(mJobScheduler).scheduleJob();
    assertThat(((EncodedImage) argumentCaptor.getValue()).getUnderlyingReferenceTestOnly())
        .isSameAs(mByteBufferRef.getUnderlyingReferenceTestOnly());

    // no data parsed; ignore
    PooledByteBuffer pooledByteBuffer2 = mockPooledByteBuffer(210);
    CloseableReference<PooledByteBuffer> ref2 = CloseableReference.of(pooledByteBuffer2);
    EncodedImage encodedImage2 = mockEncodedJpeg(ref2);
    when(mJobScheduler.updateJob(encodedImage2, Consumer.NO_FLAGS)).thenReturn(true);
    when(mProgressiveJpegParser.parseMoreData(encodedImage2)).thenReturn(false);
    when(mProgressiveJpegParser.getBestScanNumber()).thenReturn(PREVIEW_SCAN);
    consumer.onNewResult(encodedImage2, Consumer.NO_FLAGS);
    inOrder.verify(mJobScheduler).updateJob(encodedImage2, Consumer.NO_FLAGS);
    inOrder.verify(mProgressiveJpegParser).parseMoreData(argumentCaptor.capture());
    inOrder.verify(mJobScheduler, never()).scheduleJob();
    assertThat(((EncodedImage) argumentCaptor.getValue()).getUnderlyingReferenceTestOnly())
        .isSameAs(ref2.getUnderlyingReferenceTestOnly());

    // same scan; ignore
    PooledByteBuffer pooledByteBuffer3 = mockPooledByteBuffer(220);
    CloseableReference<PooledByteBuffer> ref3 = CloseableReference.of(pooledByteBuffer3);
    EncodedImage encodedImage3 = mockEncodedJpeg(ref3);
    when(mJobScheduler.updateJob(encodedImage3, Consumer.NO_FLAGS)).thenReturn(true);
    when(mProgressiveJpegParser.parseMoreData(encodedImage3)).thenReturn(true);
    when(mProgressiveJpegParser.getBestScanNumber()).thenReturn(PREVIEW_SCAN);
    consumer.onNewResult(encodedImage3, Consumer.NO_FLAGS);
    inOrder.verify(mJobScheduler).updateJob(encodedImage3, Consumer.NO_FLAGS);
    inOrder.verify(mProgressiveJpegParser).parseMoreData(argumentCaptor.capture());
    inOrder.verify(mJobScheduler, never()).scheduleJob();
    assertThat(((EncodedImage) argumentCaptor.getValue()).getUnderlyingReferenceTestOnly())
        .isSameAs(ref3.getUnderlyingReferenceTestOnly());

    // scan not for decode; ignore
    PooledByteBuffer pooledByteBuffer4 = mockPooledByteBuffer(300);
    CloseableReference<PooledByteBuffer> ref4 = CloseableReference.of(pooledByteBuffer4);
    EncodedImage encodedImage4 = mockEncodedJpeg(ref4);
    when(mJobScheduler.updateJob(encodedImage4, Consumer.NO_FLAGS)).thenReturn(true);
    when(mProgressiveJpegParser.parseMoreData(encodedImage4)).thenReturn(true);
    when(mProgressiveJpegParser.getBestScanNumber()).thenReturn(IGNORED_SCAN);
    consumer.onNewResult(encodedImage4, Consumer.NO_FLAGS);
    inOrder.verify(mJobScheduler).updateJob(encodedImage4, Consumer.NO_FLAGS);
    inOrder.verify(mProgressiveJpegParser).parseMoreData(argumentCaptor.capture());
    inOrder.verify(mJobScheduler, never()).scheduleJob();
    assertThat(((EncodedImage) argumentCaptor.getValue()).getUnderlyingReferenceTestOnly())
        .isSameAs(ref4.getUnderlyingReferenceTestOnly());

    // good-enough scan; schedule
    PooledByteBuffer pooledByteBuffer5 = mockPooledByteBuffer(500);
    CloseableReference<PooledByteBuffer> ref5 = CloseableReference.of(pooledByteBuffer5);
    EncodedImage encodedImage5 = mockEncodedJpeg(ref5);
    when(mJobScheduler.updateJob(encodedImage5, Consumer.NO_FLAGS)).thenReturn(true);
    when(mProgressiveJpegParser.parseMoreData(encodedImage5)).thenReturn(true);
    when(mProgressiveJpegParser.getBestScanNumber()).thenReturn(GOOD_ENOUGH_SCAN);
    consumer.onNewResult(encodedImage5, Consumer.NO_FLAGS);
    inOrder.verify(mJobScheduler).updateJob(encodedImage5, Consumer.NO_FLAGS);
    inOrder.verify(mProgressiveJpegParser).parseMoreData(argumentCaptor.capture());
    inOrder.verify(mJobScheduler).scheduleJob();
    assertThat(((EncodedImage) argumentCaptor.getValue()).getUnderlyingReferenceTestOnly())
        .isSameAs(ref5.getUnderlyingReferenceTestOnly());
  }

  @Test
  public void testSkipNonJpegIntermediateScheduling_webpIntermediate_flagOff_schedules() {
    mEncodedImage.setImageFormat(DefaultImageFormats.WEBP_SIMPLE);
    setupNetworkUri();
    Consumer<EncodedImage> consumer = produceResults();

    when(mJobScheduler.updateJob(mEncodedImage, Consumer.NO_FLAGS)).thenReturn(true);
    consumer.onNewResult(mEncodedImage, Consumer.NO_FLAGS);

    verify(mJobScheduler).scheduleJob();
  }

  @Test
  public void testSkipNonJpegIntermediateScheduling_webpIntermediate_flagOn_notScheduled() {
    when(mPipelineExperiments.getSkipNonJpegIntermediateDecodeScheduling()).thenReturn(true);
    mEncodedImage.setImageFormat(DefaultImageFormats.WEBP_SIMPLE);
    setupNetworkUri();
    Consumer<EncodedImage> consumer = produceResults();

    when(mJobScheduler.updateJob(mEncodedImage, Consumer.NO_FLAGS)).thenReturn(true);
    consumer.onNewResult(mEncodedImage, Consumer.NO_FLAGS);

    verify(mJobScheduler, never()).scheduleJob();
  }

  @Test
  public void testSkipNonJpegIntermediateScheduling_webpFinal_flagOn_schedules() {
    when(mPipelineExperiments.getSkipNonJpegIntermediateDecodeScheduling()).thenReturn(true);
    mEncodedImage.setImageFormat(DefaultImageFormats.WEBP_SIMPLE);
    setupNetworkUri();
    Consumer<EncodedImage> consumer = produceResults();

    when(mJobScheduler.updateJob(mEncodedImage, Consumer.IS_LAST)).thenReturn(true);
    consumer.onNewResult(mEncodedImage, Consumer.IS_LAST);

    verify(mJobScheduler).scheduleJob();
  }

  @Test
  public void testSkipNonJpegIntermediateScheduling_jpegIntermediate_flagOn_schedules() {
    when(mPipelineExperiments.getSkipNonJpegIntermediateDecodeScheduling()).thenReturn(true);
    setupNetworkUri();
    Consumer<EncodedImage> consumer = produceResults();

    when(mJobScheduler.updateJob(mEncodedImage, Consumer.NO_FLAGS)).thenReturn(true);
    when(mProgressiveJpegParser.parseMoreData(any(EncodedImage.class))).thenReturn(true);
    when(mProgressiveJpegParser.getBestScanNumber()).thenReturn(GOOD_ENOUGH_SCAN);
    consumer.onNewResult(mEncodedImage, Consumer.NO_FLAGS);

    verify(mJobScheduler).scheduleJob();
  }

  @Test
  public void
      testSkipNonJpegIntermediateScheduling_webpMultipleChunks_flagOff_everyChunkSchedules() {
    mEncodedImage.setImageFormat(DefaultImageFormats.WEBP_SIMPLE);
    setupNetworkUri();
    Consumer<EncodedImage> consumer = produceResults();

    when(mJobScheduler.updateJob(any(EncodedImage.class), anyInt())).thenReturn(true);
    consumer.onNewResult(mEncodedImage, Consumer.NO_FLAGS);
    consumer.onNewResult(mEncodedImage, Consumer.NO_FLAGS);
    consumer.onNewResult(mEncodedImage, Consumer.NO_FLAGS);
    consumer.onNewResult(mEncodedImage, Consumer.IS_LAST);

    verify(mJobScheduler, times(4)).scheduleJob();
  }

  @Test
  public void testSkipNonJpegIntermediateScheduling_webpMultipleChunks_flagOn_onlyFinalSchedules() {
    when(mPipelineExperiments.getSkipNonJpegIntermediateDecodeScheduling()).thenReturn(true);
    mEncodedImage.setImageFormat(DefaultImageFormats.WEBP_SIMPLE);
    setupNetworkUri();
    Consumer<EncodedImage> consumer = produceResults();

    when(mJobScheduler.updateJob(any(EncodedImage.class), anyInt())).thenReturn(true);
    consumer.onNewResult(mEncodedImage, Consumer.NO_FLAGS);
    consumer.onNewResult(mEncodedImage, Consumer.NO_FLAGS);
    consumer.onNewResult(mEncodedImage, Consumer.NO_FLAGS);
    consumer.onNewResult(mEncodedImage, Consumer.IS_LAST);

    verify(mJobScheduler, times(1)).scheduleJob();
  }

  @Test
  public void
      testSkipNonJpegIntermediateScheduling_expectationChange_flagOff_schedulesUnconditionally() {
    mEncodedImage.setImageFormat(DefaultImageFormats.WEBP_SIMPLE);
    setupNetworkUri();
    mProducerContext.setIsIntermediateResultExpected(false);
    Consumer<EncodedImage> consumer = produceResults();

    when(mJobScheduler.updateJob(mEncodedImage, Consumer.NO_FLAGS)).thenReturn(true);
    consumer.onNewResult(mEncodedImage, Consumer.NO_FLAGS);
    verify(mJobScheduler, never()).scheduleJob();

    mProducerContext.setIsIntermediateResultExpected(true);

    verify(mJobScheduler).scheduleJob();
    verify(mJobScheduler, never()).scheduleJobIfImageFormat(any());
  }

  @Test
  public void testSkipNonJpegIntermediateScheduling_expectationChange_flagOn_checksImageFormat() {
    when(mPipelineExperiments.getSkipNonJpegIntermediateDecodeScheduling()).thenReturn(true);
    mEncodedImage.setImageFormat(DefaultImageFormats.WEBP_SIMPLE);
    setupNetworkUri();
    mProducerContext.setIsIntermediateResultExpected(false);
    Consumer<EncodedImage> consumer = produceResults();

    when(mJobScheduler.updateJob(mEncodedImage, Consumer.NO_FLAGS)).thenReturn(true);
    consumer.onNewResult(mEncodedImage, Consumer.NO_FLAGS);
    verify(mJobScheduler, never()).scheduleJob();

    mProducerContext.setIsIntermediateResultExpected(true);

    verify(mJobScheduler).scheduleJobIfImageFormat(DefaultImageFormats.JPEG);
    verify(mJobScheduler, never()).scheduleJob();
  }

  @Test
  public void testFailure() {
    setupNetworkUri();
    Consumer<EncodedImage> consumer = produceResults();

    Exception exception = mock(Exception.class);
    consumer.onFailure(exception);
    verify(mConsumer).onFailure(exception);
  }

  @Test
  public void testCancellation() {
    setupNetworkUri();
    Consumer<EncodedImage> consumer = produceResults();

    consumer.onCancellation();
    verify(mConsumer).onCancellation();
  }

  @Test
  public void testDecode_Final() throws Exception {
    setupNetworkUri();
    produceResults();
    JobScheduler.JobRunnable jobRunnable = getJobRunnable();

    jobRunnable.run(mEncodedImage, Consumer.IS_LAST);

    InOrder inOrder = inOrder(mProducerListener, mImageDecoder);
    inOrder
        .verify(mProducerListener)
        .onProducerStart(mProducerContext, DecodeProducer.PRODUCER_NAME);
    inOrder
        .verify(mImageDecoder)
        .decode(mEncodedImage, IMAGE_SIZE, ImmutableQualityInfo.FULL_QUALITY, IMAGE_DECODE_OPTIONS);
    inOrder
        .verify(mProducerListener)
        .onProducerFinishWithSuccess(
            eq(mProducerContext), eq(DecodeProducer.PRODUCER_NAME), nullable(Map.class));
    verify(mProducerListener, never())
        .onUltimateProducerReached(eq(mProducerContext), anyString(), anyBoolean());
  }

  @Test
  public void testDecode_Intermediate_pJPEG() throws Exception {
    setupNetworkUri();
    produceResults();
    JobScheduler.JobRunnable jobRunnable = getJobRunnable();

    when(mProgressiveJpegParser.isJpeg()).thenReturn(true);
    when(mProgressiveJpegParser.getBestScanEndOffset()).thenReturn(200);
    when(mProgressiveJpegParser.getBestScanNumber()).thenReturn(PREVIEW_SCAN);
    jobRunnable.run(mEncodedImage, Consumer.NO_FLAGS);

    InOrder inOrder = inOrder(mProducerListener, mImageDecoder);
    inOrder
        .verify(mProducerListener)
        .onProducerStart(mProducerContext, DecodeProducer.PRODUCER_NAME);
    inOrder
        .verify(mImageDecoder)
        .decode(
            mEncodedImage,
            200,
            ImmutableQualityInfo.of(PREVIEW_SCAN, false, false),
            IMAGE_DECODE_OPTIONS);
    inOrder
        .verify(mProducerListener)
        .onProducerFinishWithSuccess(
            eq(mProducerContext), eq(DecodeProducer.PRODUCER_NAME), nullable(Map.class));
    inOrder.verifyNoMoreInteractions();
  }

  @Test
  public void testDecodeFailure_recordsFailedIntermediateScan() throws Exception {
    setupNetworkUri();
    Consumer<EncodedImage> consumer = produceResults();
    RuntimeException exception = new RuntimeException("intermediate decode failed");

    when(mJobScheduler.updateJob(mEncodedImage, Consumer.NO_FLAGS)).thenReturn(true);
    when(mProgressiveJpegParser.parseMoreData(mEncodedImage)).thenReturn(true);
    when(mProgressiveJpegParser.getBestScanNumber()).thenReturn(PREVIEW_SCAN);
    when(mProgressiveJpegParser.getBestScanEndOffset()).thenReturn(200);
    when(mImageDecoder.decode(
            mEncodedImage,
            200,
            mProgressiveJpegConfig.getQualityInfo(mImageRequest, PREVIEW_SCAN),
            IMAGE_DECODE_OPTIONS))
        .thenThrow(exception);

    consumer.onNewResult(mEncodedImage, Consumer.NO_FLAGS);
    getJobRunnable().run(mEncodedImage, Consumer.NO_FLAGS);

    assertThat((Integer) mProducerContext.getExtra(HasExtraData.KEY_FAILED_SCAN_NUMBER))
        .isEqualTo(PREVIEW_SCAN);
    assertThat((Boolean) mProducerContext.getExtra(HasExtraData.KEY_FAILED_SCAN_IS_INTERMEDIATE))
        .isEqualTo(true);
    assertThat((Integer) mProducerContext.getExtra(HasExtraData.KEY_FIRST_FAILED_SCAN_NUMBER))
        .isEqualTo(PREVIEW_SCAN);
    assertThat((Integer) mProducerContext.getExtra(HasExtraData.KEY_FAILED_SCAN_COUNT))
        .isEqualTo(1);
    assertThat((Integer) mProducerContext.getExtra(HasExtraData.KEY_FAILED_SCAN_END_OFFSET))
        .isEqualTo(200);
    assertThat((String) mProducerContext.getExtra(HasExtraData.KEY_FAILED_SCAN_ERROR_CLASS))
        .isEqualTo(RuntimeException.class.getName());
    verify(mConsumer).onFailure(exception);
  }

  @Test
  public void testDecodeFailure_recoveryEnabled_waitsForFinalScan() throws Exception {
    setupNetworkUri();
    mProgressiveJpegConfig = spy(mProgressiveJpegConfig);
    when(mProgressiveJpegConfig.recoverFromIntermediateDecodeFailure(mImageRequest))
        .thenReturn(true);
    createDecodeProducer();
    Consumer<EncodedImage> consumer = produceResults();
    RuntimeException exception = new RuntimeException("intermediate decode failed");

    when(mJobScheduler.updateJob(mEncodedImage, Consumer.NO_FLAGS)).thenReturn(true);
    when(mProgressiveJpegParser.parseMoreData(mEncodedImage)).thenReturn(true);
    when(mProgressiveJpegParser.getBestScanNumber()).thenReturn(PREVIEW_SCAN);
    when(mProgressiveJpegParser.getBestScanEndOffset()).thenReturn(200);
    when(mImageDecoder.decode(
            mEncodedImage,
            200,
            mProgressiveJpegConfig.getQualityInfo(mImageRequest, PREVIEW_SCAN),
            IMAGE_DECODE_OPTIONS))
        .thenThrow(exception);

    consumer.onNewResult(mEncodedImage, Consumer.NO_FLAGS);
    getJobRunnable().run(mEncodedImage, Consumer.NO_FLAGS);
    verify(mConsumer, never()).onFailure(any());

    EncodedImage finalEncodedImage = mockEncodedJpeg(mByteBufferRef.clone());
    getJobRunnable().run(finalEncodedImage, Consumer.IS_LAST);

    verify(mImageDecoder)
        .decode(
            finalEncodedImage, IMAGE_SIZE, ImmutableQualityInfo.FULL_QUALITY, IMAGE_DECODE_OPTIONS);
    verify(mConsumer, never()).onFailure(any());
  }

  @Test
  public void testDecodeFailure_recoveryEnabled_doesNotSuppressFinalFailure() throws Exception {
    setupNetworkUri();
    mProgressiveJpegConfig = spy(mProgressiveJpegConfig);
    when(mProgressiveJpegConfig.recoverFromIntermediateDecodeFailure(mImageRequest))
        .thenReturn(true);
    createDecodeProducer();
    produceResults();
    RuntimeException exception = new RuntimeException("final decode failed");
    when(mImageDecoder.decode(
            mEncodedImage, IMAGE_SIZE, ImmutableQualityInfo.FULL_QUALITY, IMAGE_DECODE_OPTIONS))
        .thenThrow(exception);

    getJobRunnable().run(mEncodedImage, Consumer.IS_LAST);

    verify(mConsumer).onFailure(exception);
  }

  @Test
  public void testDecodeOutOfMemory_recoveryEnabled_waitsForFinalScan() throws Exception {
    setupNetworkUri();
    mProgressiveJpegConfig = spy(mProgressiveJpegConfig);
    when(mProgressiveJpegConfig.recoverFromIntermediateDecodeFailure(mImageRequest))
        .thenReturn(true);
    createDecodeProducer();
    Consumer<EncodedImage> consumer = produceResults();
    List<Object> delivered = new ArrayList<>();
    doAnswer(
            invocation -> {
              CloseableReference<?> result = invocation.getArgument(0);
              delivered.add(invocation.getArgument(1));
              delivered.add(result != null ? result.get() : null);
              return null;
            })
        .when(mConsumer)
        .onNewResult(any(), anyInt());
    OutOfMemoryError error = new OutOfMemoryError("intermediate decode failed");
    stubIntermediateDecode(error);

    consumer.onNewResult(mEncodedImage, Consumer.NO_FLAGS);
    getJobRunnable().run(mEncodedImage, Consumer.NO_FLAGS);
    assertThat(delivered).isEmpty();
    verify(mConsumer, never()).onFailure(any());
    assertThat((Integer) mProducerContext.getExtra(HasExtraData.KEY_FAILED_SCAN_COUNT))
        .isEqualTo(1);
    assertThat((String) mProducerContext.getExtra(HasExtraData.KEY_FAILED_SCAN_ERROR_CLASS))
        .isEqualTo(OutOfMemoryError.class.getName());

    EncodedImage finalEncodedImage = mockEncodedJpeg(mByteBufferRef.clone());
    CloseableImage finalImage = mock(CloseableImage.class);
    when(finalImage.getQualityInfo()).thenReturn(ImmutableQualityInfo.FULL_QUALITY);
    when(mImageDecoder.decode(
            finalEncodedImage, IMAGE_SIZE, ImmutableQualityInfo.FULL_QUALITY, IMAGE_DECODE_OPTIONS))
        .thenReturn(finalImage);
    getJobRunnable().run(finalEncodedImage, Consumer.IS_LAST);

    assertThat(delivered).containsExactly(Consumer.IS_LAST, finalImage);
    assertThat(((CloseableImage) delivered.get(1)).getQualityInfo().isOfFullQuality()).isTrue();
    verify(mConsumer, never()).onFailure(any());
  }

  @Test
  public void testDecodeOutOfMemory_recoveryDisabled_isRethrown() throws Exception {
    setupNetworkUri();
    Consumer<EncodedImage> consumer = produceResults();
    OutOfMemoryError error = new OutOfMemoryError("intermediate decode failed");
    stubIntermediateDecode(error);

    consumer.onNewResult(mEncodedImage, Consumer.NO_FLAGS);
    Throwable thrown = null;
    try {
      getJobRunnable().run(mEncodedImage, Consumer.NO_FLAGS);
    } catch (OutOfMemoryError e) {
      thrown = e;
    }

    assertThat(thrown).isSameAs(error);
    verify(mConsumer, never()).onFailure(any());
  }

  @Test
  public void testFinalDecodeOutOfMemory_recoveryEnabled_isRethrown() throws Exception {
    setupNetworkUri();
    mProgressiveJpegConfig = spy(mProgressiveJpegConfig);
    when(mProgressiveJpegConfig.recoverFromIntermediateDecodeFailure(mImageRequest))
        .thenReturn(true);
    createDecodeProducer();
    produceResults();
    OutOfMemoryError error = new OutOfMemoryError("final decode failed");
    when(mImageDecoder.decode(
            mEncodedImage, IMAGE_SIZE, ImmutableQualityInfo.FULL_QUALITY, IMAGE_DECODE_OPTIONS))
        .thenThrow(error);

    Throwable thrown = null;
    try {
      getJobRunnable().run(mEncodedImage, Consumer.IS_LAST);
    } catch (OutOfMemoryError e) {
      thrown = e;
    }

    assertThat(thrown).isSameAs(error);
    verify(mConsumer, never()).onFailure(any());
  }

  private void stubIntermediateDecode(Throwable failure) {
    when(mJobScheduler.updateJob(mEncodedImage, Consumer.NO_FLAGS)).thenReturn(true);
    when(mProgressiveJpegParser.parseMoreData(mEncodedImage)).thenReturn(true);
    when(mProgressiveJpegParser.getBestScanNumber()).thenReturn(PREVIEW_SCAN);
    when(mProgressiveJpegParser.getBestScanEndOffset()).thenReturn(200);
    when(mImageDecoder.decode(
            mEncodedImage,
            200,
            mProgressiveJpegConfig.getQualityInfo(mImageRequest, PREVIEW_SCAN),
            IMAGE_DECODE_OPTIONS))
        .thenThrow(failure);
  }

  @Test
  public void testDecode_Failure() throws Exception {
    setupNetworkUri();
    produceResults();
    JobScheduler.JobRunnable jobRunnable = getJobRunnable();

    Exception exception = new RuntimeException();
    when(mImageDecoder.decode(
            mEncodedImage, IMAGE_SIZE, ImmutableQualityInfo.FULL_QUALITY, IMAGE_DECODE_OPTIONS))
        .thenThrow(exception);
    jobRunnable.run(mEncodedImage, Consumer.IS_LAST);

    InOrder inOrder = inOrder(mProducerListener, mImageDecoder);
    inOrder
        .verify(mProducerListener)
        .onProducerStart(mProducerContext, DecodeProducer.PRODUCER_NAME);
    inOrder
        .verify(mImageDecoder)
        .decode(mEncodedImage, IMAGE_SIZE, ImmutableQualityInfo.FULL_QUALITY, IMAGE_DECODE_OPTIONS);
    inOrder
        .verify(mProducerListener)
        .onProducerFinishWithFailure(
            eq(mProducerContext),
            eq(DecodeProducer.PRODUCER_NAME),
            eq(exception),
            nullable(Map.class));
    verify(mProducerListener, never())
        .onUltimateProducerReached(eq(mProducerContext), anyString(), anyBoolean());
  }

  @Test
  public void testDecode_WhenSmartResizingEnabledAndLocalUri_ThenPerformDownsampling()
      throws Exception {
    int resizedWidth = 10;
    int resizedHeight = 10;
    setupLocalUri(ResizeOptions.forDimensions(resizedWidth, resizedHeight));

    produceResults();
    JobScheduler.JobRunnable jobRunnable = getJobRunnable();

    jobRunnable.run(mEncodedImage, Consumer.IS_LAST);

    // The sample size was modified, which means Downsampling has been performed
    assertThat(mEncodedImage.getSampleSize()).isNotEqualTo(EncodedImage.DEFAULT_SAMPLE_SIZE);
  }

  @Test
  public void testDecode_WhenDownsampleOverrideProvidedAndLocalUri_ThenPerformNoDownsampling()
      throws Exception {
    int resizedWidth = 10;
    int resizedHeight = 10;
    setupLocalUri(ResizeOptions.forDimensions(resizedWidth, resizedHeight), DownsampleMode.NEVER);

    produceResults();
    JobScheduler.JobRunnable jobRunnable = getJobRunnable();

    jobRunnable.run(mEncodedImage, Consumer.IS_LAST);

    // The sample size was not modified, which means Downsampling has not been performed
    assertThat(mEncodedImage.getSampleSize()).isEqualTo(EncodedImage.DEFAULT_SAMPLE_SIZE);
  }

  @Test
  public void testDecode_WhenSmartResizingEnabledAndNetworkUri_ThenPerformNoDownsampling()
      throws Exception {
    int resizedWidth = 10;
    int resizedHeight = 10;
    setupNetworkUri(ResizeOptions.forDimensions(resizedWidth, resizedHeight));

    produceResults();
    JobScheduler.JobRunnable jobRunnable = getJobRunnable();

    jobRunnable.run(mEncodedImage, Consumer.IS_LAST);

    // The sample size was not modified, which means Downsampling has not been performed
    assertThat(mEncodedImage.getSampleSize()).isEqualTo(EncodedImage.DEFAULT_SAMPLE_SIZE);
  }

  @Test
  public void testDecode_WhenDownsampleOverrideProvidedAndNetworkUri_ThenPerformNoDownsampling()
      throws Exception {
    int resizedWidth = 10;
    int resizedHeight = 10;
    setupNetworkUri(
        ResizeOptions.forDimensions(resizedWidth, resizedHeight), DownsampleMode.ALWAYS);

    produceResults();
    JobScheduler.JobRunnable jobRunnable = getJobRunnable();

    jobRunnable.run(mEncodedImage, Consumer.IS_LAST);

    // The sample size was not modified, which means Downsampling has not been performed
    assertThat(mEncodedImage.getSampleSize()).isEqualTo(EncodedImage.DEFAULT_SAMPLE_SIZE);
  }

  private void setupImageRequest(String requestId, ImageRequest imageRequest) {
    mImageRequest = imageRequest;
    mRequestId = requestId;
    mProducerContext =
        new SettableProducerContext(
            mImageRequest,
            mRequestId,
            mProducerListener,
            mock(Object.class),
            ImageRequest.RequestLevel.FULL_FETCH,
            /* isPrefetch */ false,
            /* isIntermediateResultExpected */ true,
            Priority.MEDIUM,
            mConfig);
  }

  private void setupNetworkUri() {
    setupNetworkUri(null, null);
  }

  private void setupNetworkUri(@Nullable ResizeOptions resizeOptions) {
    setupNetworkUri(resizeOptions, null);
  }

  private void setupNetworkUri(
      @Nullable ResizeOptions resizeOptions, @Nullable DownsampleMode downsampleOverride) {
    setupImageRequest(
        "networkRequest1",
        ImageRequestBuilder.newBuilderWithSource(Uri.parse("http://www.fb.com/image"))
            .setProgressiveRenderingEnabled(true)
            .setImageDecodeOptions(IMAGE_DECODE_OPTIONS)
            .setResizeOptions(resizeOptions)
            .setDownsampleOverride(downsampleOverride)
            .build());
  }

  private void setupLocalUri() {
    setupLocalUri(null, null);
  }

  private void setupLocalUri(@Nullable ResizeOptions resizeOptions) {
    setupLocalUri(resizeOptions, null);
  }

  private void setupLocalUri(
      @Nullable ResizeOptions resizeOptions, @Nullable DownsampleMode downsampleOverride) {
    setupImageRequest(
        "localRequest1",
        ImageRequestBuilder.newBuilderWithSource(Uri.parse("file://path/image"))
            .setProgressiveRenderingEnabled(true) // this should be ignored
            .setImageDecodeOptions(IMAGE_DECODE_OPTIONS)
            .setResizeOptions(resizeOptions)
            .setDownsampleOverride(downsampleOverride)
            .build());
  }

  private Consumer<EncodedImage> produceResults() {
    mDecodeProducer.produceResults(mConsumer, mProducerContext);
    ArgumentCaptor<Consumer> consumerCaptor = ArgumentCaptor.forClass(Consumer.class);
    verify(mInputProducer).produceResults(consumerCaptor.capture(), eq(mProducerContext));
    return consumerCaptor.getValue();
  }

  private JobScheduler.JobRunnable getJobRunnable() throws Exception {
    return mJobRunnable;
  }

  private static PooledByteBuffer mockPooledByteBuffer(int size) {
    PooledByteBuffer pooledByteBuffer = mock(PooledByteBuffer.class);
    when(pooledByteBuffer.size()).thenReturn(size);
    return pooledByteBuffer;
  }
}
