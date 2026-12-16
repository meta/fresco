/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

#include <gtest/gtest.h>

#include <algorithm>
#include <cstdint>
#include <cstdlib>
#include <vector>

// The static resizeJpeg / rotateJpeg are the code under test.
#include "jpeg_codec.cpp"

jmethodID midInputStreamRead = nullptr;
jmethodID midInputStreamSkip = nullptr;
jmethodID midOutputStreamWrite = nullptr;
jmethodID midOutputStreamWriteWithBounds = nullptr;
jclass jRuntimeExceptionclass = nullptr;

namespace facebook::imagepipeline::jpeg {
namespace {

using Bytes = std::vector<uint8_t>;

struct Segment {
  uint8_t marker;
  Bytes payload;
};

// APPn segments before the first SOS.
std::vector<Segment> appSegments(const Bytes& jpeg) {
  std::vector<Segment> out;
  size_t i = 2;
  while (i + 4 <= jpeg.size() && jpeg[i] == 0xFF) {
    const uint8_t marker = jpeg[i + 1];
    if (marker == 0xDA || marker == 0xD9) {
      break;
    }
    const size_t length = (jpeg[i + 2] << 8) | jpeg[i + 3];
    if (marker >= 0xE0 && marker <= 0xEF) {
      out.push_back(
          {marker, Bytes(jpeg.begin() + i + 4, jpeg.begin() + i + 2 + length)});
    }
    i += 2 + length;
  }
  return out;
}

std::vector<Bytes> payloadsOf(const Bytes& jpeg, uint8_t marker) {
  std::vector<Bytes> out;
  for (const auto& segment : appSegments(jpeg)) {
    if (segment.marker == marker) {
      out.push_back(segment.payload);
    }
  }
  return out;
}

// Chunk 1 carries the profile's data colour space at header bytes 16-19.
Bytes iccChunk(
    uint8_t index,
    uint8_t count,
    size_t size,
    const char* colorSpace = "RGB ") {
  Bytes chunk = {'I', 'C', 'C', '_', 'P', 'R', 'O', 'F', 'I', 'L', 'E', 0};
  chunk.push_back(index);
  chunk.push_back(count);
  for (size_t k = 0; k < size; ++k) {
    chunk.push_back(static_cast<uint8_t>((k * 7 + index) & 0xFF));
  }
  if (index == 1) {
    std::copy(colorSpace, colorSpace + 4, chunk.begin() + 14 + 16);
  }
  return chunk;
}

// Component count from the first SOF segment.
int componentCount(const Bytes& jpeg) {
  size_t i = 2;
  while (i + 10 <= jpeg.size() && jpeg[i] == 0xFF) {
    const uint8_t marker = jpeg[i + 1];
    if (marker >= 0xC0 && marker <= 0xC2) {
      return jpeg[i + 9];
    }
    i += 2 + ((jpeg[i + 2] << 8) | jpeg[i + 3]);
  }
  return -1;
}

// APP2 that is not ICC: an MPF index header (CIPA DC-007) or FlashPix data.
Bytes otherApp2(const char* signature, size_t signatureSize) {
  Bytes segment(signature, signature + signatureSize);
  const Bytes body = {'M', 'M', 0, 42, 0, 0, 0, 8, 0, 0, 0, 0};
  segment.insert(segment.end(), body.begin(), body.end());
  return segment;
}

Bytes mpfApp2() {
  return otherApp2("MPF", 4);
}

Bytes flashPixApp2() {
  return otherApp2("FPXR", 5);
}

// Big-endian TIFF with one IFD0 entry: Orientation (0x0112) = 6.
Bytes exifOrientation6() {
  return {'E',  'x',  'i', 'f', 0, 0, 'M', 'M', 0, 42, 0, 0, 0, 8, 0, 1,
          0x01, 0x12, 0,   3,   0, 0, 0,   1,   0, 6,  0, 0, 0, 0, 0, 0};
}

// 64x48 RGB (or grayscale) JPEG carrying APP1 EXIF (orientation 6) and the
// given APP2s.
Bytes makeJpeg(const std::vector<Bytes>& app2s, bool gray = false) {
  jpeg_compress_struct cinfo{};
  jpeg_error_mgr jerr{};
  cinfo.err = jpeg_std_error(&jerr);
  jpeg_create_compress(&cinfo);
  unsigned char* out = nullptr;
  unsigned long outSize = 0;
  jpeg_mem_dest(&cinfo, &out, &outSize);
  cinfo.image_width = 64;
  cinfo.image_height = 48;
  cinfo.input_components = gray ? 1 : 3;
  cinfo.in_color_space = gray ? JCS_GRAYSCALE : JCS_RGB;
  jpeg_set_defaults(&cinfo);
  jpeg_set_quality(&cinfo, 90, TRUE);
  jpeg_start_compress(&cinfo, TRUE);
  const Bytes exif = exifOrientation6();
  jpeg_write_marker(&cinfo, JPEG_APP0 + 1, exif.data(), exif.size());
  for (const auto& app2 : app2s) {
    jpeg_write_marker(&cinfo, JPEG_APP0 + 2, app2.data(), app2.size());
  }
  Bytes row(64 * 3);
  while (cinfo.next_scanline < cinfo.image_height) {
    for (int x = 0; x < 64; ++x) {
      if (gray) {
        row[x] = static_cast<uint8_t>(x * 4);
        continue;
      }
      row[x * 3] = static_cast<uint8_t>(x * 4);
      row[x * 3 + 1] = static_cast<uint8_t>(cinfo.next_scanline * 5);
      row[x * 3 + 2] = 200;
    }
    JSAMPROW rows[1] = {row.data()};
    jpeg_write_scanlines(&cinfo, rows, 1);
  }
  jpeg_finish_compress(&cinfo);
  Bytes jpeg(out, out + outSize);
  jpeg_destroy_compress(&cinfo);
  free(out);
  return jpeg;
}

Bytes resize(const Bytes& input, bool keepIccProfile) {
  JpegMemorySource source;
  source.setBuffer(Bytes(input));
  JpegMemoryDestination destination;
  resizeJpeg(
      nullptr,
      source.public_fields,
      destination.public_fields,
      ScaleFactor{4, 8},
      85,
      keepIccProfile);
  return destination.buffer;
}

Bytes rotate(const Bytes& input, bool keepIccProfile) {
  JpegMemorySource source;
  source.setBuffer(Bytes(input));
  JpegMemoryDestination destination;
  rotateJpeg(
      nullptr,
      source.public_fields,
      destination.public_fields,
      RotationType::ROTATE_90,
      keepIccProfile);
  return destination.buffer;
}

constexpr uint8_t kApp1 = 0xE1;
constexpr uint8_t kApp2 = 0xE2;

TEST(JpegCodecIccTest, fixtureHasExifAndIcc) {
  const Bytes input = makeJpeg({iccChunk(1, 1, 3000)});
  EXPECT_EQ(1u, payloadsOf(input, kApp1).size());
  EXPECT_EQ(1u, payloadsOf(input, kApp2).size());
}

TEST(JpegCodecIccTest, resizeKeepsTheIccProfileWhenAsked) {
  const Bytes input = makeJpeg({iccChunk(1, 1, 3000)});
  const Bytes output = resize(input, true);
  ASSERT_GT(output.size(), 2u);
  EXPECT_EQ(payloadsOf(input, kApp2), payloadsOf(output, kApp2));
  EXPECT_TRUE(payloadsOf(output, kApp1).empty());
}

TEST(JpegCodecIccTest, resizeDropsTheIccProfileByDefault) {
  const Bytes input = makeJpeg({iccChunk(1, 1, 3000)});
  const Bytes output = resize(input, false);
  ASSERT_GT(output.size(), 2u);
  EXPECT_TRUE(payloadsOf(output, kApp2).empty());
  EXPECT_TRUE(payloadsOf(output, kApp1).empty());
}

TEST(JpegCodecIccTest, rotateKeepsTheIccProfileButNotTheOrientation) {
  const Bytes input = makeJpeg({iccChunk(1, 1, 3000)});
  const Bytes output = rotate(input, true);
  ASSERT_GT(output.size(), 2u);
  EXPECT_EQ(payloadsOf(input, kApp2), payloadsOf(output, kApp2));
  // A copied EXIF orientation 6 would rotate the rotated pixels again.
  EXPECT_TRUE(payloadsOf(output, kApp1).empty());
}

TEST(JpegCodecIccTest, rotateDropsTheIccProfileByDefault) {
  const Bytes input = makeJpeg({iccChunk(1, 1, 3000)});
  const Bytes output = rotate(input, false);
  ASSERT_GT(output.size(), 2u);
  EXPECT_TRUE(payloadsOf(output, kApp2).empty());
  EXPECT_TRUE(payloadsOf(output, kApp1).empty());
}

TEST(JpegCodecIccTest, resizeThenRotateKeepsAMultiChunkProfileInOrder) {
  const Bytes input = makeJpeg({iccChunk(1, 2, 65000), iccChunk(2, 2, 1200)});
  const Bytes output = rotate(resize(input, true), true);
  ASSERT_GT(output.size(), 2u);
  EXPECT_EQ(payloadsOf(input, kApp2), payloadsOf(output, kApp2));
  EXPECT_TRUE(payloadsOf(output, kApp1).empty());
}

// ICC chunks interleaved with an MPF index and FlashPix data, as in a Samsung
// multi-picture or Ultra HDR JPEG.
Bytes makeJpegWithMpfAndFlashPix() {
  return makeJpeg(
      {iccChunk(1, 2, 65000), mpfApp2(), iccChunk(2, 2, 1200), flashPixApp2()});
}

const std::vector<Bytes> kIccOnly = {
    iccChunk(1, 2, 65000),
    iccChunk(2, 2, 1200)};

TEST(JpegCodecIccTest, fixtureHasIccMpfAndFlashPix) {
  EXPECT_EQ(4u, payloadsOf(makeJpegWithMpfAndFlashPix(), kApp2).size());
}

TEST(JpegCodecIccTest, resizeKeepsOnlyTheIccApp2InOrder) {
  const Bytes output = resize(makeJpegWithMpfAndFlashPix(), true);
  ASSERT_GT(output.size(), 2u);
  EXPECT_EQ(kIccOnly, payloadsOf(output, kApp2));
  EXPECT_TRUE(payloadsOf(output, kApp1).empty());
}

TEST(JpegCodecIccTest, rotateKeepsOnlyTheIccApp2InOrder) {
  const Bytes output = rotate(makeJpegWithMpfAndFlashPix(), true);
  ASSERT_GT(output.size(), 2u);
  EXPECT_EQ(kIccOnly, payloadsOf(output, kApp2));
  EXPECT_TRUE(payloadsOf(output, kApp1).empty());
}

TEST(JpegCodecIccTest, resizeAndRotateDropEveryApp2ByDefault) {
  const Bytes input = makeJpegWithMpfAndFlashPix();
  const Bytes resized = resize(input, false);
  const Bytes rotated = rotate(input, false);
  ASSERT_GT(resized.size(), 2u);
  ASSERT_GT(rotated.size(), 2u);
  EXPECT_TRUE(payloadsOf(resized, kApp2).empty());
  EXPECT_TRUE(payloadsOf(rotated, kApp2).empty());
}

// Grayscale JPEG with a GRAY profile. Resize encodes RGB, so the profile would
// mistag the output; rotate keeps one component, so the profile still fits.
Bytes makeGrayJpegWithGrayIcc() {
  return makeJpeg({iccChunk(1, 1, 3000, "GRAY")}, true);
}

TEST(JpegCodecIccTest, fixtureIsGrayWithAGrayProfile) {
  const Bytes input = makeGrayJpegWithGrayIcc();
  EXPECT_EQ(1, componentCount(input));
  ASSERT_EQ(1u, payloadsOf(input, kApp2).size());
  const Bytes icc = payloadsOf(input, kApp2)[0];
  EXPECT_EQ(
      Bytes({'G', 'R', 'A', 'Y'}), Bytes(icc.begin() + 30, icc.begin() + 34));
}

TEST(JpegCodecIccTest, resizeDropsANonRgbProfile) {
  const Bytes output = resize(makeGrayJpegWithGrayIcc(), true);
  ASSERT_GT(output.size(), 2u);
  EXPECT_EQ(3, componentCount(output));
  EXPECT_TRUE(payloadsOf(output, kApp2).empty());
}

TEST(JpegCodecIccTest, rotateKeepsANonRgbProfile) {
  const Bytes input = makeGrayJpegWithGrayIcc();
  const Bytes output = rotate(input, true);
  ASSERT_GT(output.size(), 2u);
  EXPECT_EQ(1, componentCount(output));
  EXPECT_EQ(payloadsOf(input, kApp2), payloadsOf(output, kApp2));
}

} // namespace
} // namespace facebook::imagepipeline::jpeg
