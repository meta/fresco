/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.decoder

import android.graphics.Bitmap
import com.facebook.common.internal.Suppliers
import com.facebook.common.memory.PooledByteBuffer
import com.facebook.common.references.CloseableReference
import com.facebook.common.references.ResourceReleaser
import com.facebook.fresco.middleware.HasExtraData
import com.facebook.imageformat.DefaultImageFormats
import com.facebook.imageformat.ImageFormat
import com.facebook.imagepipeline.common.ImageDecodeOptions
import com.facebook.imagepipeline.common.TooManyBitmapsException
import com.facebook.imagepipeline.image.CloseableStaticBitmap
import com.facebook.imagepipeline.image.EncodedImage
import com.facebook.imagepipeline.image.ImmutableQualityInfo
import com.facebook.imagepipeline.image.QualityInfo
import com.facebook.imagepipeline.platform.PlatformDecoder
import com.facebook.imagepipeline.testing.TrivialPooledByteBuffer
import com.facebook.imagepipeline.transformation.BitmapTransformation
import com.facebook.imagepipeline.transformation.CircularTransformation
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DefaultImageDecoderTest {

  private lateinit var platformDecoder: PlatformDecoder
  private lateinit var decoder: DefaultImageDecoder
  private lateinit var encodedImage: EncodedImage
  private lateinit var bitmap: Bitmap
  private lateinit var bitmapRef: CloseableReference<Bitmap>
  private val bitmapReleaser = ResourceReleaser<Bitmap> {}

  @Before
  fun setUp() {
    platformDecoder = mock()
    decoder = DefaultImageDecoder(null, platformDecoder)

    bitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
    bitmapRef = CloseableReference.of(bitmap, bitmapReleaser)

    val byteBuffer = TrivialPooledByteBuffer(ByteArray(256))
    encodedImage = EncodedImage(CloseableReference.of<PooledByteBuffer>(byteBuffer))

    whenever(
        platformDecoder.decodeJPEGFromEncodedImageWithColorSpace(
            any(),
            any(),
            anyOrNull(),
            any(),
            anyOrNull(),
        ),
    )
        .thenReturn(bitmapRef.clone())
  }

  @After
  fun tearDown() {
    bitmapRef.close()
    encodedImage.close()
  }

  @Test
  fun decodeJpeg_intermediateQuality_withIntermediateTransformation_appliesBothTransformations() {
    val regularTransformation = mock<BitmapTransformation>()
    val intermediateTransformation = mock<BitmapTransformation>()
    val options =
        ImageDecodeOptions.newBuilder()
            .setBitmapTransformation(regularTransformation)
            .setIntermediateImageBitmapTransformation(intermediateTransformation)
            .build()
    val quality = ImmutableQualityInfo.of(1, false, false)

    decoder.decodeJpeg(encodedImage, 256, quality, options, null)

    verify(regularTransformation).transform(any())
    verify(intermediateTransformation).transform(any<Bitmap>(), any<QualityInfo>())
  }

  @Test
  fun decodeJpeg_fullQuality_withIntermediateTransformation_skipsIntermediateTransformation() {
    val regularTransformation = mock<BitmapTransformation>()
    val intermediateTransformation = mock<BitmapTransformation>()
    val options =
        ImageDecodeOptions.newBuilder()
            .setBitmapTransformation(regularTransformation)
            .setIntermediateImageBitmapTransformation(intermediateTransformation)
            .build()

    decoder.decodeJpeg(encodedImage, 256, ImmutableQualityInfo.FULL_QUALITY, options, null)

    verify(regularTransformation).transform(any())
    verify(intermediateTransformation, never()).transform(any())
  }

  @Test
  fun decodeJpeg_intermediateQuality_noIntermediateTransformation_appliesOnlyRegular() {
    val regularTransformation = mock<BitmapTransformation>()
    val options =
        ImageDecodeOptions.newBuilder().setBitmapTransformation(regularTransformation).build()
    val quality = ImmutableQualityInfo.of(1, false, false)

    decoder.decodeJpeg(encodedImage, 256, quality, options, null)

    verify(regularTransformation).transform(any())
  }

  @Test
  fun decodeJpeg_onlyIntermediateTransformation_intermediateQuality_appliesTransformation() {
    val intermediateTransformation = mock<BitmapTransformation>()
    val options =
        ImageDecodeOptions.newBuilder()
            .setIntermediateImageBitmapTransformation(intermediateTransformation)
            .build()
    val quality = ImmutableQualityInfo.of(1, false, false)

    decoder.decodeJpeg(encodedImage, 256, quality, options, null)

    verify(intermediateTransformation).transform(any<Bitmap>(), any<QualityInfo>())
  }

  @Test
  fun decodeJpeg_onlyIntermediateTransformation_fullQuality_doesNotApplyTransformation() {
    val intermediateTransformation = mock<BitmapTransformation>()
    val options =
        ImageDecodeOptions.newBuilder()
            .setIntermediateImageBitmapTransformation(intermediateTransformation)
            .build()

    decoder.decodeJpeg(encodedImage, 256, ImmutableQualityInfo.FULL_QUALITY, options, null)

    verify(intermediateTransformation, never()).transform(any())
  }

  @Test
  fun decodeJpeg_circularTransformation_withIntermediate_setsIsRoundedBasedOnRegularOnly() {
    val circularTransformation =
        mock<BitmapTransformation>(extraInterfaces = arrayOf(CircularTransformation::class))
    val intermediateTransformation = mock<BitmapTransformation>()
    val options =
        ImageDecodeOptions.newBuilder()
            .setBitmapTransformation(circularTransformation)
            .setIntermediateImageBitmapTransformation(intermediateTransformation)
            .build()
    val quality = ImmutableQualityInfo.of(1, false, false)

    val result = decoder.decodeJpeg(encodedImage, 256, quality, options, null)

    assertThat(result.getExtra<Boolean>(HasExtraData.KEY_IS_ROUNDED)).isTrue()
  }

  // The regular transformation (e.g. crop/resize) must run before the intermediate one (e.g.
  // blur). Progressive blur depends on this: blur a cropped image, not crop a blurred one.
  @Test
  fun decodeJpeg_intermediateQuality_appliesRegularBeforeIntermediateTransformation() {
    val regularTransformation = mock<BitmapTransformation>()
    val intermediateTransformation = mock<BitmapTransformation>()
    val options =
        ImageDecodeOptions.newBuilder()
            .setBitmapTransformation(regularTransformation)
            .setIntermediateImageBitmapTransformation(intermediateTransformation)
            .build()
    val quality = ImmutableQualityInfo.of(1, false, false)

    decoder.decodeJpeg(encodedImage, 256, quality, options, null)

    inOrder(regularTransformation, intermediateTransformation) {
      verify(regularTransformation).transform(any<Bitmap>())
      verify(intermediateTransformation).transform(any<Bitmap>(), any<QualityInfo>())
    }
  }

  @Test
  fun decode_formatRegistered_usesRegisteredDecoder() {
    val registeredDecoder = mock<ImageDecoder>()
    val decoderWithCustom = DefaultImageDecoder(
        null,
        platformDecoder,
        mapOf(DefaultImageFormats.JPEG to registeredDecoder),
    )
    val jpegImage = jpegEncodedImage()
    val quality = ImmutableQualityInfo.FULL_QUALITY
    val options = ImageDecodeOptions.defaults()

    decoderWithCustom.decode(jpegImage, 64, quality, options)

    verify(registeredDecoder).decode(jpegImage, 64, quality, options)
    verify(platformDecoder, never())
        .decodeJPEGFromEncodedImageWithColorSpace(any(), any(), anyOrNull(), any(), anyOrNull())
    jpegImage.close()
  }

  @Test
  fun decode_requestDecoderSet_winsOverRegisteredDecoder() {
    val registeredDecoder = mock<ImageDecoder>()
    val requestDecoder = mock<ImageDecoder>()
    val decoderWithCustom = DefaultImageDecoder(
        null,
        platformDecoder,
        mapOf(DefaultImageFormats.JPEG to registeredDecoder),
    )
    val jpegImage = jpegEncodedImage()
    val quality = ImmutableQualityInfo.FULL_QUALITY
    val options = ImageDecodeOptions.newBuilder().setCustomImageDecoder(requestDecoder).build()

    decoderWithCustom.decode(jpegImage, 64, quality, options)

    verify(requestDecoder).decode(jpegImage, 64, quality, options)
    verify(registeredDecoder, never()).decode(any(), any(), any(), any())
    jpegImage.close()
  }

  @Test
  fun decode_formatNotRegistered_usesDefaultJpegDecode() {
    val registeredDecoder = mock<ImageDecoder>()
    val decoderWithCustom = DefaultImageDecoder(
        null,
        platformDecoder,
        mapOf(DefaultImageFormats.PNG to registeredDecoder),
    )
    val jpegImage = jpegEncodedImage()

    decoderWithCustom.decode(
        jpegImage,
        64,
        ImmutableQualityInfo.FULL_QUALITY,
        ImageDecodeOptions.defaults(),
    )

    verify(registeredDecoder, never()).decode(any(), any(), any(), any())
    verify(platformDecoder)
        .decodeJPEGFromEncodedImageWithColorSpace(any(), any(), anyOrNull(), any(), anyOrNull())
    jpegImage.close()
  }

  @Test
  fun decode_formatSetButMetadataNotParsed_usesParsedFormat() {
    val customFormat = ImageFormat("CUSTOM", "custom")
    val customDecoder = mock<ImageDecoder>()
    val jpegDecoder = mock<ImageDecoder>()
    val decoderWithCustom = DefaultImageDecoder(
        null,
        platformDecoder,
        mapOf(customFormat to customDecoder, DefaultImageFormats.JPEG to jpegDecoder),
    )
    val jpegImage = jpegEncodedImage()
    jpegImage.imageFormat = customFormat
    val quality = ImmutableQualityInfo.FULL_QUALITY
    val options = ImageDecodeOptions.defaults()

    decoderWithCustom.decode(jpegImage, 64, quality, options)

    verify(jpegDecoder).decode(jpegImage, 64, quality, options)
    verify(customDecoder, never()).decode(any(), any(), any(), any())
    assertThat(EncodedImage.isMetaDataAvailable(jpegImage)).isTrue()
    jpegImage.close()
  }

  @Test
  fun decode_requestDecoderSet_doesNotParseMetadata() {
    val requestDecoder = mock<ImageDecoder>()
    val jpegImage = jpegEncodedImage()
    val options = ImageDecodeOptions.newBuilder().setCustomImageDecoder(requestDecoder).build()

    decoder.decode(jpegImage, 64, ImmutableQualityInfo.FULL_QUALITY, options)

    assertThat(jpegImage.storedImageFormat).isSameAs(ImageFormat.UNKNOWN)
    assertThat(EncodedImage.isMetaDataAvailable(jpegImage)).isFalse()
    jpegImage.close()
  }

  @Test(expected = DecodeException::class)
  fun decode_unknownFormat_stillThrowsDecodeException() {
    val decoderWithCustom =
        DefaultImageDecoder(null, platformDecoder, mapOf(DefaultImageFormats.JPEG to mock()))

    decoderWithCustom.decode(
        encodedImage,
        256,
        ImmutableQualityInfo.FULL_QUALITY,
        ImageDecodeOptions.defaults(),
    )
  }

  @Test
  fun decode_unknownFormat_platformDecodeOptionOff_throwsDecodeExceptionWithoutPlatformDecode() {
    val error = runCatching {
      unknownFormatDecoder(decodeUnknownFormatWithPlatformDecoder = false)
          .decode(
              encodedImage,
              256,
              ImmutableQualityInfo.FULL_QUALITY,
              ImageDecodeOptions.defaults(),
          )
    }
        .exceptionOrNull()

    assertThat(error).isInstanceOf(DecodeException::class.java)
    verify(platformDecoder, never())
        .decodeFromEncodedImageWithColorSpace(any(), any(), anyOrNull(), anyOrNull())
  }

  @Test
  fun decode_unknownFormat_platformDecodeOptionOn_usesPlatformDecoder() {
    whenever(
        platformDecoder.decodeFromEncodedImageWithColorSpace(
            any(),
            any(),
            anyOrNull(),
            anyOrNull(),
        ),
    )
        .thenReturn(bitmapRef.clone())
    val refCountBeforeDecode = bitmapRef.underlyingReferenceTestOnly.refCountTestOnly

    val result =
        unknownFormatDecoder(decodeUnknownFormatWithPlatformDecoder = true)
            .decode(
                encodedImage,
                256,
                ImmutableQualityInfo.FULL_QUALITY,
                ImageDecodeOptions.defaults(),
            )

    assertThat(result).isInstanceOf(CloseableStaticBitmap::class.java)
    assertThat((result as CloseableStaticBitmap).underlyingBitmap).isSameAs(bitmap)
    result.close()
    assertThat(bitmapRef.underlyingReferenceTestOnly.refCountTestOnly)
        .isEqualTo(refCountBeforeDecode - 1)
  }

  @Test
  fun decode_unknownFormat_platformDecodeOptionOn_platformThrows_throwsDecodeExceptionWithCause() {
    val platformError = IllegalArgumentException()
    whenever(
        platformDecoder.decodeFromEncodedImageWithColorSpace(
            any(),
            any(),
            anyOrNull(),
            anyOrNull(),
        ),
    )
        .thenThrow(platformError)

    val error = runCatching {
      unknownFormatDecoder(decodeUnknownFormatWithPlatformDecoder = true)
          .decode(
              encodedImage,
              256,
              ImmutableQualityInfo.FULL_QUALITY,
              ImageDecodeOptions.defaults(),
          )
    }
        .exceptionOrNull()

    assertThat(error).isInstanceOf(DecodeException::class.java)
    assertThat(error?.message).isEqualTo("unknown image format")
    assertThat(error?.cause).isSameAs(platformError)
    assertThat((error as DecodeException).encodedImage).isSameAs(encodedImage)
  }

  @Test
  fun decode_unknownFormat_platformDecodeOptionOn_platformReturnsNull_throwsDecodeException() {
    whenever(
        platformDecoder.decodeFromEncodedImageWithColorSpace(
            any(),
            any(),
            anyOrNull(),
            anyOrNull(),
        ),
    )
        .thenReturn(null)

    val error = runCatching {
      unknownFormatDecoder(decodeUnknownFormatWithPlatformDecoder = true)
          .decode(
              encodedImage,
              256,
              ImmutableQualityInfo.FULL_QUALITY,
              ImageDecodeOptions.defaults(),
          )
    }
        .exceptionOrNull()

    assertThat(error).isInstanceOf(DecodeException::class.java)
    assertThat(error?.message).isEqualTo("unknown image format")
    assertThat(error?.cause).isNull()
    verify(platformDecoder)
        .decodeFromEncodedImageWithColorSpace(any(), any(), anyOrNull(), anyOrNull())
  }

  @Test
  fun decode_unknownFormat_platformDecodeOptionOn_bitmapPoolFull_propagatesPoolError() {
    val poolError = TooManyBitmapsException("pool full")
    whenever(
        platformDecoder.decodeFromEncodedImageWithColorSpace(
            any(),
            any(),
            anyOrNull(),
            anyOrNull(),
        ),
    )
        .thenThrow(poolError)

    val error = runCatching {
      unknownFormatDecoder(decodeUnknownFormatWithPlatformDecoder = true)
          .decode(
              encodedImage,
              256,
              ImmutableQualityInfo.FULL_QUALITY,
              ImageDecodeOptions.defaults(),
          )
    }
        .exceptionOrNull()

    assertThat(error).isSameAs(poolError)
  }

  @Test
  fun decode_unknownFormat_platformDecodeOptionOn_transformationThrows_propagatesTransformationError() {
    val transformationError = IllegalStateException("transformation failed")
    val transformation = mock<BitmapTransformation>()
    whenever(transformation.transform(any())).thenThrow(transformationError)
    whenever(
        platformDecoder.decodeFromEncodedImageWithColorSpace(
            any(),
            any(),
            anyOrNull(),
            anyOrNull(),
        ),
    )
        .thenReturn(bitmapRef.clone())
    val refCountBeforeDecode = bitmapRef.underlyingReferenceTestOnly.refCountTestOnly

    val error = runCatching {
      unknownFormatDecoder(decodeUnknownFormatWithPlatformDecoder = true)
          .decode(
              encodedImage,
              256,
              ImmutableQualityInfo.FULL_QUALITY,
              ImageDecodeOptions.newBuilder().setBitmapTransformation(transformation).build(),
          )
    }
        .exceptionOrNull()

    assertThat(error).isSameAs(transformationError)
    assertThat(bitmapRef.underlyingReferenceTestOnly.refCountTestOnly)
        .isEqualTo(refCountBeforeDecode - 1)
  }

  @Test
  fun decode_platformDecodeOptionOn_knownFormatsUnchanged() {
    val pngDecoder = mock<ImageDecoder>()
    val decoderWithOption = DefaultImageDecoder(
        null,
        platformDecoder,
        mapOf(DefaultImageFormats.PNG to pngDecoder),
        Suppliers.BOOLEAN_FALSE,
        null,
        true,
    )
    val jpegImage = jpegEncodedImage()

    val result =
        decoderWithOption.decode(
            jpegImage,
            64,
            ImmutableQualityInfo.FULL_QUALITY,
            ImageDecodeOptions.defaults(),
        )

    verify(pngDecoder, never()).decode(any(), any(), any(), any())
    verify(platformDecoder)
        .decodeJPEGFromEncodedImageWithColorSpace(any(), any(), anyOrNull(), any(), anyOrNull())
    verify(platformDecoder, never())
        .decodeFromEncodedImageWithColorSpace(any(), any(), anyOrNull(), anyOrNull())
    result?.close()
    jpegImage.close()
  }

  @Test
  fun decode_unknownFormat_platformDecodeOptionOn_registeredDecoderForUnknownWins() {
    val unknownDecoder = mock<ImageDecoder>()
    val decoderWithOption = DefaultImageDecoder(
        null,
        platformDecoder,
        mapOf(ImageFormat.UNKNOWN to unknownDecoder),
        Suppliers.BOOLEAN_FALSE,
        null,
        true,
    )
    val quality = ImmutableQualityInfo.FULL_QUALITY
    val options = ImageDecodeOptions.defaults()

    decoderWithOption.decode(encodedImage, 256, quality, options)

    verify(unknownDecoder).decode(encodedImage, 256, quality, options)
    verify(platformDecoder, never())
        .decodeFromEncodedImageWithColorSpace(any(), any(), anyOrNull(), anyOrNull())
  }

  @Test
  fun decode_unknownFormat_platformDecodeOptionOn_requestDecoderWins() {
    val requestDecoder = mock<ImageDecoder>()
    val quality = ImmutableQualityInfo.FULL_QUALITY
    val options = ImageDecodeOptions.newBuilder().setCustomImageDecoder(requestDecoder).build()

    unknownFormatDecoder(decodeUnknownFormatWithPlatformDecoder = true)
        .decode(encodedImage, 256, quality, options)

    verify(requestDecoder).decode(encodedImage, 256, quality, options)
    verify(platformDecoder, never())
        .decodeFromEncodedImageWithColorSpace(any(), any(), anyOrNull(), anyOrNull())
  }

  private fun unknownFormatDecoder(
      decodeUnknownFormatWithPlatformDecoder: Boolean,
  ) = DefaultImageDecoder(
      null,
      platformDecoder,
      mapOf(DefaultImageFormats.JPEG to mock()),
      Suppliers.BOOLEAN_FALSE,
      null,
      decodeUnknownFormatWithPlatformDecoder,
  )

  private fun jpegEncodedImage(): EncodedImage {
    val bytes = requireNotNull(
        DefaultImageDecoderTest::class.java.getResourceAsStream("images/image.jpg"),
    ) {
      "Could not find test resource: images/image.jpg"
    }
        .use { it.readBytes() }
    return CloseableReference.of<PooledByteBuffer>(TrivialPooledByteBuffer(bytes)).use {
      EncodedImage(it)
    }
  }
}
