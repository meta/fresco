/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

package com.facebook.imagepipeline.decoder;

import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import com.facebook.common.internal.Preconditions;
import com.facebook.common.internal.Supplier;
import com.facebook.common.internal.Suppliers;
import com.facebook.common.references.CloseableReference;
import com.facebook.fresco.middleware.HasExtraData;
import com.facebook.imageformat.DefaultImageFormats;
import com.facebook.imageformat.ImageFormat;
import com.facebook.imagepipeline.common.ImageDecodeOptions;
import com.facebook.imagepipeline.common.TooManyBitmapsException;
import com.facebook.imagepipeline.image.CloseableImage;
import com.facebook.imagepipeline.image.CloseableStaticBitmap;
import com.facebook.imagepipeline.image.EncodedImage;
import com.facebook.imagepipeline.image.ImmutableQualityInfo;
import com.facebook.imagepipeline.image.QualityInfo;
import com.facebook.imagepipeline.platform.PlatformDecoder;
import com.facebook.imagepipeline.systrace.FrescoSystrace;
import com.facebook.imagepipeline.transformation.BitmapTransformation;
import com.facebook.imagepipeline.transformation.CircularTransformation;
import com.facebook.imagepipeline.transformation.TransformationUtils;
import com.facebook.infer.annotation.Nullsafe;
import java.util.Map;
import javax.annotation.Nullable;

/**
 * Decodes images.
 *
 * <p>ImageDecoder implements image type recognition and passes decode requests to specialized
 * methods implemented by subclasses.
 *
 * <p>On dalvik, it produces 'pinned' purgeable bitmaps.
 *
 * <p>Pinned purgeables behave as specified in {@link
 * android.graphics.BitmapFactory.Options#inPurgeable} with one modification. The bitmap is 'pinned'
 * so is never purged.
 *
 * <p>For API 21 and higher, this class produces standard Bitmaps, as purgeability is not supported
 * on the most recent versions of Android.
 */
@Nullsafe(Nullsafe.Mode.LOCAL)
public class DefaultImageDecoder implements ImageDecoder {
  private final @Nullable ImageDecoder mXmlDecoder;
  private final PlatformDecoder mPlatformDecoder;
  private final Supplier<Boolean> mEnableEncodedImageColorSpaceUsage;
  private final @Nullable BitmapTransformation mDefaultIntermediateTransformation;
  private final boolean mDecodeUnknownFormatWithPlatformDecoder;

  private final ImageDecoder mDefaultDecoder =
      new ImageDecoder() {
        @Override
        public @Nullable CloseableImage decode(
            EncodedImage encodedImage,
            int length,
            QualityInfo qualityInfo,
            ImageDecodeOptions options) {
          ImageFormat imageFormat = encodedImage.getImageFormat();
          ColorSpace colorSpace = null;
          if (mEnableEncodedImageColorSpaceUsage.get()) {
            colorSpace =
                options.colorSpace == null ? encodedImage.getColorSpace() : options.colorSpace;
          } else {
            colorSpace = options.colorSpace;
          }
          if (imageFormat == DefaultImageFormats.JPEG) {
            return decodeJpeg(encodedImage, length, qualityInfo, options, colorSpace);
          } else if (imageFormat == DefaultImageFormats.GIF
              || imageFormat == DefaultImageFormats.WEBP_ANIMATED) {
            return decodeAnimatedFormat(encodedImage, length, qualityInfo, options, imageFormat);
          } else if (imageFormat == DefaultImageFormats.BINARY_XML) {
            return decodeXml(encodedImage, length, qualityInfo, options);
          } else if (imageFormat == ImageFormat.UNKNOWN) {
            if (!mDecodeUnknownFormatWithPlatformDecoder) {
              throw new DecodeException("unknown image format", encodedImage);
            }
            // Only a failed platform decode is reported as a format rejection. Bitmap pool limits
            // and errors after a successful decode (for example in the bitmap transformation)
            // propagate as they are.
            CloseableReference<Bitmap> bitmapReference;
            try {
              bitmapReference =
                  mPlatformDecoder.decodeFromEncodedImageWithColorSpace(
                      encodedImage, options.bitmapConfig, null, options.colorSpace);
            } catch (TooManyBitmapsException e) {
              throw e;
            } catch (RuntimeException e) {
              throw new DecodeException("unknown image format", e, encodedImage);
            }
            if (bitmapReference == null) {
              throw new DecodeException("unknown image format", encodedImage);
            }
            return toCloseableStaticBitmap(encodedImage, options, bitmapReference);
          }
          return decodeStaticImage(encodedImage, options);
        }
      };

  @Nullable private final Map<ImageFormat, ImageDecoder> mCustomDecoders;

  public DefaultImageDecoder(
      @Nullable final ImageDecoder xmlDecoder, final PlatformDecoder platformDecoder) {
    this(xmlDecoder, platformDecoder, null);
  }

  public DefaultImageDecoder(
      @Nullable final ImageDecoder xmlDecoder,
      final PlatformDecoder platformDecoder,
      @Nullable Map<ImageFormat, ImageDecoder> customDecoders) {
    this(xmlDecoder, platformDecoder, customDecoders, Suppliers.BOOLEAN_FALSE);
  }

  public DefaultImageDecoder(
      @Nullable final ImageDecoder xmlDecoder,
      final PlatformDecoder platformDecoder,
      @Nullable Map<ImageFormat, ImageDecoder> customDecoders,
      @Nullable final BitmapTransformation defaultIntermediateTransformation) {
    this(
        xmlDecoder,
        platformDecoder,
        customDecoders,
        Suppliers.BOOLEAN_FALSE,
        defaultIntermediateTransformation);
  }

  public DefaultImageDecoder(
      @Nullable final ImageDecoder xmlDecoder,
      final PlatformDecoder platformDecoder,
      @Nullable Map<ImageFormat, ImageDecoder> customDecoders,
      final Supplier<Boolean> enableEncodedImageColorSpaceUsage) {
    this(xmlDecoder, platformDecoder, customDecoders, enableEncodedImageColorSpaceUsage, null);
  }

  public DefaultImageDecoder(
      @Nullable final ImageDecoder xmlDecoder,
      final PlatformDecoder platformDecoder,
      @Nullable Map<ImageFormat, ImageDecoder> customDecoders,
      final Supplier<Boolean> enableEncodedImageColorSpaceUsage,
      @Nullable final BitmapTransformation defaultIntermediateTransformation) {
    this(
        xmlDecoder,
        platformDecoder,
        customDecoders,
        enableEncodedImageColorSpaceUsage,
        defaultIntermediateTransformation,
        false);
  }

  /**
   * @param decodeUnknownFormatWithPlatformDecoder if true, images of unknown format are passed to
   *     the platform decoder instead of failing with a {@link DecodeException}
   */
  public DefaultImageDecoder(
      @Nullable final ImageDecoder xmlDecoder,
      final PlatformDecoder platformDecoder,
      @Nullable Map<ImageFormat, ImageDecoder> customDecoders,
      final Supplier<Boolean> enableEncodedImageColorSpaceUsage,
      @Nullable final BitmapTransformation defaultIntermediateTransformation,
      final boolean decodeUnknownFormatWithPlatformDecoder) {
    mXmlDecoder = xmlDecoder;
    mPlatformDecoder = platformDecoder;
    mCustomDecoders = customDecoders;
    mEnableEncodedImageColorSpaceUsage = enableEncodedImageColorSpaceUsage;
    mDefaultIntermediateTransformation = defaultIntermediateTransformation;
    mDecodeUnknownFormatWithPlatformDecoder = decodeUnknownFormatWithPlatformDecoder;
  }

  /**
   * Decodes image.
   *
   * @param encodedImage input image (encoded bytes plus meta data)
   * @param length if image type supports decoding incomplete image then determines where the image
   *     data should be cut for decoding.
   * @param qualityInfo quality information for the image
   * @param options options that can change decode behavior
   */
  @Override
  public @Nullable CloseableImage decode(
      final EncodedImage encodedImage,
      final int length,
      final QualityInfo qualityInfo,
      final ImageDecodeOptions options) {
    if (options.customImageDecoder == null) {
      // Parses metadata if not parsed yet, so selection uses the parsed format.
      encodedImage.getImageFormat();
    }
    ImageDecoder decoder;
    final boolean tracedSelectDecoder = FrescoSystrace.isTracing();
    if (tracedSelectDecoder) {
      FrescoSystrace.beginSection("DefaultImageDecoder#selectDecoder");
    }
    try {
      decoder =
          ImageDecoderSelection.getImageDecoder(
              encodedImage, options, mCustomDecoders, mDefaultDecoder);
    } finally {
      if (tracedSelectDecoder) {
        FrescoSystrace.endSection();
      }
    }
    final boolean tracedDecode = FrescoSystrace.isTracing();
    if (tracedDecode) {
      FrescoSystrace.beginSection("DefaultImageDecoder#decode");
    }
    try {
      return decoder.decode(encodedImage, length, qualityInfo, options);
    } finally {
      if (tracedDecode) {
        FrescoSystrace.endSection();
      }
    }
  }

  private @Nullable CloseableImage decodeAnimatedFormat(
      final EncodedImage encodedImage,
      final int length,
      final QualityInfo qualityInfo,
      final ImageDecodeOptions options,
      final ImageFormat imageFormat) {

    if (encodedImage.getWidth() == EncodedImage.UNKNOWN_WIDTH
        || encodedImage.getHeight() == EncodedImage.UNKNOWN_HEIGHT) {
      throw new DecodeException(
          imageFormat.getName() + " image width or height is incorrect", encodedImage);
    }

    if (mCustomDecoders != null) {
      ImageDecoder animatedDecoder = mCustomDecoders.get(imageFormat);
      if (!options.forceStaticImage && animatedDecoder != null) {
        final boolean tracedDecodeAnimated = FrescoSystrace.isTracing();
        if (tracedDecodeAnimated) {
          FrescoSystrace.beginSection("DefaultImageDecoder#decodeAnimated");
        }
        try {
          return animatedDecoder.decode(encodedImage, length, qualityInfo, options);
        } finally {
          if (tracedDecodeAnimated) {
            FrescoSystrace.endSection();
          }
        }
      }
    }
    return decodeStaticImage(encodedImage, options);
  }

  /**
   * @param encodedImage input image (encoded bytes plus meta data)
   * @return a CloseableStaticBitmap
   */
  public CloseableStaticBitmap decodeStaticImage(
      final EncodedImage encodedImage, ImageDecodeOptions options) {
    final boolean tracedDecodeStaticImage = FrescoSystrace.isTracing();
    if (tracedDecodeStaticImage) {
      FrescoSystrace.beginSection("DefaultImageDecoder#decodeStaticImage");
    }
    try {
      return toCloseableStaticBitmap(
          encodedImage,
          options,
          mPlatformDecoder.decodeFromEncodedImageWithColorSpace(
              encodedImage, options.bitmapConfig, null, options.colorSpace));
    } finally {
      if (tracedDecodeStaticImage) {
        FrescoSystrace.endSection();
      }
    }
  }

  /**
   * Applies the request's transformation to a decoded bitmap and wraps it; closes the reference.
   * Throws a {@link NullPointerException} if {@code bitmapReference} is null.
   */
  private CloseableStaticBitmap toCloseableStaticBitmap(
      final EncodedImage encodedImage,
      ImageDecodeOptions options,
      @Nullable CloseableReference<Bitmap> bitmapReference) {
    try {
      boolean didApplyTransformation;
      final boolean tracedApplyTransformation = FrescoSystrace.isTracing();
      if (tracedApplyTransformation) {
        FrescoSystrace.beginSection("DefaultImageDecoder#applyTransformation");
      }
      try {
        didApplyTransformation =
            TransformationUtils.maybeApplyTransformation(
                options.bitmapTransformation, bitmapReference);
      } finally {
        if (tracedApplyTransformation) {
          FrescoSystrace.endSection();
        }
      }

      Preconditions.checkNotNull(bitmapReference);
      CloseableStaticBitmap closeableStaticBitmap =
          CloseableStaticBitmap.of(
              bitmapReference,
              ImmutableQualityInfo.FULL_QUALITY,
              encodedImage.getRotationAngle(),
              encodedImage.getExifOrientation());

      closeableStaticBitmap.putExtra(
          HasExtraData.KEY_IS_ROUNDED,
          didApplyTransformation && options.bitmapTransformation instanceof CircularTransformation);

      return closeableStaticBitmap;
    } finally {
      CloseableReference.closeSafely(bitmapReference);
    }
  }

  /**
   * Decodes a partial jpeg.
   *
   * @param encodedImage input image (encoded bytes plus meta data)
   * @param length amount of currently available data in bytes
   * @param qualityInfo quality info for the image
   * @return a CloseableStaticBitmap
   */
  public CloseableStaticBitmap decodeJpeg(
      final EncodedImage encodedImage,
      int length,
      QualityInfo qualityInfo,
      ImageDecodeOptions options,
      @Nullable ColorSpace colorSpace) {
    CloseableReference<Bitmap> bitmapReference = null;
    final boolean tracedDecodeJpeg = FrescoSystrace.isTracing();
    if (tracedDecodeJpeg) {
      FrescoSystrace.beginSection("DefaultImageDecoder#decodeJpeg");
    }
    try {
      bitmapReference =
          mPlatformDecoder.decodeJPEGFromEncodedImageWithColorSpace(
              encodedImage, options.bitmapConfig, null, length, colorSpace);
      boolean didApplyTransformation;
      final boolean tracedApplyTransformation = FrescoSystrace.isTracing();
      if (tracedApplyTransformation) {
        FrescoSystrace.beginSection("DefaultImageDecoder#applyTransformation");
      }
      try {
        didApplyTransformation =
            TransformationUtils.maybeApplyTransformation(
                options.bitmapTransformation, bitmapReference);
      } finally {
        if (tracedApplyTransformation) {
          FrescoSystrace.endSection();
        }
      }

      // Apply intermediate-only transformation (e.g., blur for progressive preview).
      // Per-request transformation takes priority; fall back to pipeline-level default.
      if (!qualityInfo.isOfFullQuality()) {
        BitmapTransformation intermediateTransformation =
            options.intermediateImageBitmapTransformation != null
                ? options.intermediateImageBitmapTransformation
                : mDefaultIntermediateTransformation;
        final boolean tracedApplyIntermediateTransformation = FrescoSystrace.isTracing();
        if (tracedApplyIntermediateTransformation) {
          FrescoSystrace.beginSection("DefaultImageDecoder#applyIntermediateTransformation");
        }
        try {
          TransformationUtils.maybeApplyTransformation(
              intermediateTransformation, bitmapReference, qualityInfo);
        } finally {
          if (tracedApplyIntermediateTransformation) {
            FrescoSystrace.endSection();
          }
        }
      }

      Preconditions.checkNotNull(bitmapReference);
      CloseableStaticBitmap closeableStaticBitmap =
          CloseableStaticBitmap.of(
              bitmapReference,
              qualityInfo,
              encodedImage.getRotationAngle(),
              encodedImage.getExifOrientation());

      closeableStaticBitmap.putExtra(
          HasExtraData.KEY_IS_ROUNDED,
          didApplyTransformation && options.bitmapTransformation instanceof CircularTransformation);

      return closeableStaticBitmap;
    } finally {
      if (tracedDecodeJpeg) {
        FrescoSystrace.endSection();
      }
      CloseableReference.closeSafely(bitmapReference);
    }
  }

  /**
   * Decodes a binary xml resource.
   *
   * @param encodedImage input image (encoded bytes plus meta data)
   * @param length amount of currently available data in bytes
   * @param qualityInfo quality info for the image
   * @return a CloseableXml
   */
  private @Nullable CloseableImage decodeXml(
      final EncodedImage encodedImage,
      final int length,
      final QualityInfo qualityInfo,
      final ImageDecodeOptions options) {
    if (mXmlDecoder != null) {
      final boolean tracedDecodeXml = FrescoSystrace.isTracing();
      if (tracedDecodeXml) {
        FrescoSystrace.beginSection("DefaultImageDecoder#decodeXml");
      }
      try {
        return mXmlDecoder.decode(encodedImage, length, qualityInfo, options);
      } finally {
        if (tracedDecodeXml) {
          FrescoSystrace.endSection();
        }
      }
    }
    return null;
  }
}
