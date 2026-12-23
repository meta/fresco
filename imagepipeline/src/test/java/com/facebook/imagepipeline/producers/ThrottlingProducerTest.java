/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.producers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.facebook.common.executors.CallerThreadExecutor;
import com.facebook.infer.annotation.Nullsafe;
import javax.annotation.Nullable;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.stubbing.Answer;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE)
@Nullsafe(Nullsafe.Mode.LOCAL)
public class ThrottlingProducerTest {
  private static final String PRODUCER_NAME = ThrottlingProducer.PRODUCER_NAME;
  private static final int MAX_SIMULTANEOUS_REQUESTS = 2;

  @Mock public Producer<Object> mInputProducer;
  @Mock public Exception mException;

  private final Consumer<Object>[] mConsumers = new Consumer[5];
  private final ProducerContext[] mProducerContexts = new ProducerContext[5];
  private final ProducerListener2[] mProducerListeners = new ProducerListener2[5];
  private final String[] mRequestIds = {"id0", "id1", "id2", "id3", "id4"};
  private final Consumer<Object>[] mThrottlerConsumers = new Consumer[5];
  private final Object[] mResults = new Object[5];
  private ThrottlingProducer<Object> mThrottlingProducer;

  @Before
  public void setUp() {
    MockitoAnnotations.initMocks(this);
    mThrottlingProducer =
        new ThrottlingProducer<Object>(
            MAX_SIMULTANEOUS_REQUESTS, CallerThreadExecutor.getInstance(), mInputProducer);
    for (int i = 0; i < 5; i++) {
      mConsumers[i] = mock(Consumer.class);
      mProducerContexts[i] = mock(ProducerContext.class);
      mProducerListeners[i] = mock(ProducerListener2.class);
      mResults[i] = mock(Object.class);
      when(mProducerContexts[i].getProducerListener()).thenReturn(mProducerListeners[i]);
      when(mProducerContexts[i].getId()).thenReturn(mRequestIds[i]);
      final int iFinal = i;
      doAnswer(
              new Answer() {
                @Nullable
                @Override
                public Object answer(InvocationOnMock invocation) throws Throwable {
                  mThrottlerConsumers[iFinal] = (Consumer<Object>) invocation.getArguments()[0];
                  return null;
                }
              })
          .when(mInputProducer)
          .produceResults(any(Consumer.class), eq(mProducerContexts[i]));
    }
  }

  @Test
  public void testThrottling() {
    // First two requests are passed on immediately
    mThrottlingProducer.produceResults(mConsumers[0], mProducerContexts[0]);
    assertThat(mThrottlerConsumers[0]).isNotNull();
    verify(mProducerListeners[0]).onProducerStart(mProducerContexts[0], PRODUCER_NAME);
    verify(mProducerListeners[0])
        .onProducerFinishWithSuccess(mProducerContexts[0], PRODUCER_NAME, null);

    mThrottlingProducer.produceResults(mConsumers[1], mProducerContexts[1]);
    assertThat(mThrottlerConsumers[1]).isNotNull();
    verify(mProducerListeners[1]).onProducerStart(mProducerContexts[1], PRODUCER_NAME);
    verify(mProducerListeners[1])
        .onProducerFinishWithSuccess(mProducerContexts[1], PRODUCER_NAME, null);

    // Third and fourth requests are queued up
    mThrottlingProducer.produceResults(mConsumers[2], mProducerContexts[2]);
    assertThat(mThrottlerConsumers[2]).isNull();
    verify(mProducerListeners[2]).onProducerStart(mProducerContexts[2], PRODUCER_NAME);
    verify(mProducerListeners[2], never())
        .onProducerFinishWithSuccess(mProducerContexts[2], PRODUCER_NAME, null);

    mThrottlingProducer.produceResults(mConsumers[3], mProducerContexts[3]);
    assertThat(mThrottlerConsumers[3]).isNull();
    verify(mProducerListeners[3]).onProducerStart(mProducerContexts[3], PRODUCER_NAME);
    verify(mProducerListeners[3], never())
        .onProducerFinishWithSuccess(mProducerContexts[3], PRODUCER_NAME, null);

    // First request fails, third request is kicked off, fourth request remains in queue
    mThrottlerConsumers[0].onFailure(mException);
    verify(mConsumers[0]).onFailure(mException);
    assertThat(mThrottlerConsumers[2]).isNotNull();
    verify(mProducerListeners[2])
        .onProducerFinishWithSuccess(mProducerContexts[2], PRODUCER_NAME, null);
    assertThat(mThrottlerConsumers[3]).isNull();
    verify(mProducerListeners[3], never())
        .onProducerFinishWithSuccess(mProducerContexts[3], PRODUCER_NAME, null);

    // Fifth request is queued up
    mThrottlingProducer.produceResults(mConsumers[4], mProducerContexts[4]);
    assertThat(mThrottlerConsumers[4]).isNull();
    verify(mProducerListeners[4]).onProducerStart(mProducerContexts[4], PRODUCER_NAME);
    verify(mProducerListeners[4], never())
        .onProducerFinishWithSuccess(mProducerContexts[4], PRODUCER_NAME, null);

    // Second request gives intermediate result, no new request is kicked off
    Object intermediateResult = mock(Object.class);
    mThrottlerConsumers[1].onNewResult(intermediateResult, Consumer.NO_FLAGS);
    verify(mConsumers[1]).onNewResult(intermediateResult, Consumer.NO_FLAGS);
    assertThat(mThrottlerConsumers[3]).isNull();
    assertThat(mThrottlerConsumers[4]).isNull();

    // Third request finishes, fourth request is kicked off
    mThrottlerConsumers[2].onNewResult(mResults[2], Consumer.IS_LAST);
    verify(mConsumers[2]).onNewResult(mResults[2], Consumer.IS_LAST);
    assertThat(mThrottlerConsumers[3]).isNotNull();
    verify(mProducerListeners[3])
        .onProducerFinishWithSuccess(mProducerContexts[3], PRODUCER_NAME, null);
    assertThat(mThrottlerConsumers[4]).isNull();

    // Second request is cancelled, fifth request is kicked off
    mThrottlerConsumers[1].onCancellation();
    verify(mConsumers[1]).onCancellation();
    assertThat(mThrottlerConsumers[4]).isNotNull();
    verify(mProducerListeners[4])
        .onProducerFinishWithSuccess(mProducerContexts[4], PRODUCER_NAME, null);

    // Fourth and fifth requests finish
    mThrottlerConsumers[3].onNewResult(mResults[3], Consumer.IS_LAST);
    mThrottlerConsumers[4].onNewResult(mResults[4], Consumer.IS_LAST);
  }

  @Test
  public void testNoThrottlingAfterRequestsFinish() {
    // First two requests are passed on immediately
    mThrottlingProducer.produceResults(mConsumers[0], mProducerContexts[0]);
    assertThat(mThrottlerConsumers[0]).isNotNull();
    verify(mProducerListeners[0]).onProducerStart(mProducerContexts[0], PRODUCER_NAME);
    verify(mProducerListeners[0])
        .onProducerFinishWithSuccess(mProducerContexts[0], PRODUCER_NAME, null);

    mThrottlingProducer.produceResults(mConsumers[1], mProducerContexts[1]);
    assertThat(mThrottlerConsumers[1]).isNotNull();
    verify(mProducerListeners[1]).onProducerStart(mProducerContexts[1], PRODUCER_NAME);
    verify(mProducerListeners[1])
        .onProducerFinishWithSuccess(mProducerContexts[1], PRODUCER_NAME, null);

    // First two requests finish
    mThrottlerConsumers[0].onNewResult(mResults[3], Consumer.IS_LAST);
    mThrottlerConsumers[1].onNewResult(mResults[4], Consumer.IS_LAST);

    // Next two requests are passed on immediately
    mThrottlingProducer.produceResults(mConsumers[2], mProducerContexts[2]);
    assertThat(mThrottlerConsumers[2]).isNotNull();
    verify(mProducerListeners[2]).onProducerStart(mProducerContexts[2], PRODUCER_NAME);
    verify(mProducerListeners[2])
        .onProducerFinishWithSuccess(mProducerContexts[2], PRODUCER_NAME, null);

    mThrottlingProducer.produceResults(mConsumers[3], mProducerContexts[3]);
    assertThat(mThrottlerConsumers[3]).isNotNull();
    verify(mProducerListeners[3]).onProducerStart(mProducerContexts[3], PRODUCER_NAME);
    verify(mProducerListeners[3])
        .onProducerFinishWithSuccess(mProducerContexts[3], PRODUCER_NAME, null);

    // Next two requests finish
    mThrottlerConsumers[2].onNewResult(mResults[3], Consumer.IS_LAST);
    mThrottlerConsumers[3].onNewResult(mResults[4], Consumer.IS_LAST);
  }
}
