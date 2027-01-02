#include <jni.h>
#include <libde265/de265.h>

#include <algorithm>
#include <cstdint>
#include <cstring>
#include <vector>

namespace {

constexpr int kMinHvccBytes = 23;
constexpr int kMaxHvccBytes = 65536;
constexpr int kMinSampleBytes = 4;
constexpr int kMaxSampleBytes = 4 * 1024 * 1024;
constexpr int kMaxPreviewDim = 2048;
constexpr int64_t kMaxPreviewPixels = 2500000LL;
constexpr int kMaxDecodedDim = 2176;
constexpr int kMaxHvccNalus = 64;
constexpr int kMaxSampleNalus = 4096;
constexpr int kMaxDecodeIterations = 4096;

constexpr uint8_t kAnnexBStartCode[4] = {0, 0, 0, 1};

struct DecoderGuard {
    de265_decoder_context* ctx = nullptr;
    ~DecoderGuard() {
        if (ctx != nullptr) {
            de265_free_decoder(ctx);
        }
    }
};

struct ByteArrayGuard {
    JNIEnv* env = nullptr;
    jbyteArray array = nullptr;
    jbyte* ptr = nullptr;
    ~ByteArrayGuard() {
        if (env != nullptr && array != nullptr && ptr != nullptr) {
            env->ReleaseByteArrayElements(array, ptr, JNI_ABORT);
        }
    }
};

inline uint8_t clampByte(double value) {
    if (value <= 0.0) return 0;
    if (value >= 255.0) return 255;
    return static_cast<uint8_t>(value + 0.5);
}

inline uint32_t readSampleU16(const uint8_t* ptr) {
    return (static_cast<uint32_t>(ptr[0]) << 8) | static_cast<uint32_t>(ptr[1]);
}

inline uint32_t readSampleN(const uint8_t* ptr, int size) {
    uint32_t value = 0;
    for (int i = 0; i < size; ++i) {
        value = (value << 8) | static_cast<uint32_t>(ptr[i]);
    }
    return value;
}

inline uint16_t readPixel16(const uint8_t* row, int index) {
    const size_t byteOff = static_cast<size_t>(index) * 2u;
    return static_cast<uint16_t>(
        static_cast<uint16_t>(row[byteOff]) | (static_cast<uint16_t>(row[byteOff + 1]) << 8)
    );
}

bool pushHvccParamSets(de265_decoder_context* ctx, const uint8_t* hvcc, size_t hvccLen, int& nalLenSizeOut) {
    if (hvccLen < static_cast<size_t>(kMinHvccBytes)) return false;
    const int nalLenSize = (hvcc[21] & 0x03) + 1;
    if (nalLenSize != 1 && nalLenSize != 2 && nalLenSize != 4) return false;
    nalLenSizeOut = nalLenSize;

    const int numArrays = hvcc[22];
    size_t pos = 23;
    int pushedNalus = 0;
    for (int a = 0; a < numArrays; ++a) {
        if (hvccLen - pos < 3) return false;
        const int numNalus = static_cast<int>(readSampleU16(hvcc + pos + 1));
        pos += 3;
        if (numNalus > kMaxHvccNalus - pushedNalus) return false;
        for (int n = 0; n < numNalus; ++n) {
            if (hvccLen - pos < 2) return false;
            const size_t nlen = static_cast<size_t>(readSampleU16(hvcc + pos));
            pos += 2;
            if (nlen == 0 || nlen > hvccLen - pos) return false;
            if (de265_push_data(ctx, kAnnexBStartCode, sizeof(kAnnexBStartCode), 0, nullptr) != DE265_OK) {
                return false;
            }
            if (de265_push_data(ctx, hvcc + pos, static_cast<int>(nlen), 0, nullptr) != DE265_OK) {
                return false;
            }
            pos += nlen;
            ++pushedNalus;
        }
    }
    return pushedNalus > 0;
}

bool pushSampleNalus(de265_decoder_context* ctx, const uint8_t* sample, size_t sampleLen, int nalLenSize) {
    size_t pos = 0;
    int pushedNalus = 0;
    while (pos < sampleLen) {
        if (sampleLen - pos < static_cast<size_t>(nalLenSize)) return false;
        if (pushedNalus >= kMaxSampleNalus) return false;
        const uint32_t nlen = readSampleN(sample + pos, nalLenSize);
        pos += static_cast<size_t>(nalLenSize);
        if (nlen == 0 || static_cast<size_t>(nlen) > sampleLen - pos) return false;
        if (de265_push_data(ctx, kAnnexBStartCode, sizeof(kAnnexBStartCode), 0, nullptr) != DE265_OK) {
            return false;
        }
        if (de265_push_data(ctx, sample + pos, static_cast<int>(nlen), 0, nullptr) != DE265_OK) {
            return false;
        }
        pos += static_cast<size_t>(nlen);
        ++pushedNalus;
    }
    if (pushedNalus == 0) return false;
    return de265_flush_data(ctx) == DE265_OK;
}

bool convertImageToArgb(
    const de265_image* img,
    int outW,
    int outH,
    int matrixCoefficients,
    bool fullRange,
    std::vector<jint>& pixelsOut
) {
    const int chroma = de265_get_chroma_format(img);
    if (chroma != de265_chroma_mono &&
        chroma != de265_chroma_420 &&
        chroma != de265_chroma_422 &&
        chroma != de265_chroma_444) {
        return false;
    }

    const int bppY = de265_get_bits_per_pixel(img, 0);
    if (bppY < 8 || bppY > 12) return false;
    const int bytesPerSample = (bppY > 8) ? 2 : 1;

    int strideY = 0;
    const uint8_t* planeY = de265_get_image_plane(img, 0, &strideY);
    if (planeY == nullptr || strideY < outW * bytesPerSample) return false;

    const uint8_t* planeU = nullptr;
    const uint8_t* planeV = nullptr;
    int strideU = 0;
    int strideV = 0;
    int chromaW = 0;
    int chromaH = 0;
    if (chroma != de265_chroma_mono) {
        const int bppU = de265_get_bits_per_pixel(img, 1);
        const int bppV = de265_get_bits_per_pixel(img, 2);
        if (bppU != bppY || bppV != bppY) return false;
        chromaW = de265_get_image_width(img, 1);
        chromaH = de265_get_image_height(img, 1);
        const int chromaW2 = de265_get_image_width(img, 2);
        const int chromaH2 = de265_get_image_height(img, 2);
        if (chromaW <= 0 || chromaH <= 0 || chromaW != chromaW2 || chromaH != chromaH2) return false;

        planeU = de265_get_image_plane(img, 1, &strideU);
        planeV = de265_get_image_plane(img, 2, &strideV);
        if (planeU == nullptr || planeV == nullptr) return false;
        if (strideU < chromaW * bytesPerSample || strideV < chromaW * bytesPerSample) return false;
    }

    // Matrix coefficients (ISO/IEC 23091-2): 1 = BT.709, 9 = BT.2020, 5/6/default = BT.601.
    double kr = 0.299;
    double kb = 0.114;
    if (matrixCoefficients == 1) {
        kr = 0.2126;
        kb = 0.0722;
    } else if (matrixCoefficients == 9) {
        kr = 0.2627;
        kb = 0.0593;
    }
    const double kg = 1.0 - kr - kb;
    const double crToR = 2.0 * (1.0 - kr) * 255.0;
    const double cbToB = 2.0 * (1.0 - kb) * 255.0;
    const double cbToG = -(2.0 * kb * (1.0 - kb) / kg) * 255.0;
    const double crToG = -(2.0 * kr * (1.0 - kr) / kg) * 255.0;

    const double maxSample = static_cast<double>((1 << bppY) - 1);
    const double chromaMid = static_cast<double>(1 << (bppY - 1));
    const double yOffset = fullRange ? 0.0 : static_cast<double>(16 << (bppY - 8));
    const double yRange = fullRange ? maxSample : static_cast<double>(219 << (bppY - 8));
    const double cRange = fullRange ? maxSample : static_cast<double>(224 << (bppY - 8));

    const int shiftX = (chroma == de265_chroma_420 || chroma == de265_chroma_422) ? 1 : 0;
    const int shiftY = (chroma == de265_chroma_420) ? 1 : 0;
    if (chroma != de265_chroma_mono) {
        const int maxCx = (outW - 1) >> shiftX;
        const int maxCy = (outH - 1) >> shiftY;
        if (maxCx >= chromaW || maxCy >= chromaH) return false;
    }

    pixelsOut.resize(static_cast<size_t>(outW) * static_cast<size_t>(outH));
    for (int y = 0; y < outH; ++y) {
        const uint8_t* yRow = planeY + static_cast<size_t>(y) * static_cast<size_t>(strideY);
        const int cy = y >> shiftY;
        const uint8_t* uRow = (chroma != de265_chroma_mono)
            ? planeU + static_cast<size_t>(cy) * static_cast<size_t>(strideU)
            : nullptr;
        const uint8_t* vRow = (chroma != de265_chroma_mono)
            ? planeV + static_cast<size_t>(cy) * static_cast<size_t>(strideV)
            : nullptr;
        jint* dstRow = pixelsOut.data() + static_cast<size_t>(y) * static_cast<size_t>(outW);

        for (int x = 0; x < outW; ++x) {
            const double yRaw = (bytesPerSample == 2)
                ? static_cast<double>(readPixel16(yRow, x))
                : static_cast<double>(yRow[x]);
            const double yNorm = (yRaw - yOffset) / yRange;

            if (chroma == de265_chroma_mono) {
                const uint8_t luma = clampByte(yNorm * 255.0);
                dstRow[x] = static_cast<jint>(
                    0xFF000000u |
                    (static_cast<uint32_t>(luma) << 16) |
                    (static_cast<uint32_t>(luma) << 8) |
                    static_cast<uint32_t>(luma)
                );
            } else {
                const int cx = x >> shiftX;
                const double cbRaw = (bytesPerSample == 2)
                    ? static_cast<double>(readPixel16(uRow, cx))
                    : static_cast<double>(uRow[cx]);
                const double crRaw = (bytesPerSample == 2)
                    ? static_cast<double>(readPixel16(vRow, cx))
                    : static_cast<double>(vRow[cx]);
                const double cbNorm = (cbRaw - chromaMid) / cRange;
                const double crNorm = (crRaw - chromaMid) / cRange;

                const double y255 = yNorm * 255.0;
                const uint8_t r = clampByte(y255 + crToR * crNorm);
                const uint8_t g = clampByte(y255 + cbToG * cbNorm + crToG * crNorm);
                const uint8_t b = clampByte(y255 + cbToB * cbNorm);
                dstRow[x] = static_cast<jint>(
                    0xFF000000u |
                    (static_cast<uint32_t>(r) << 16) |
                    (static_cast<uint32_t>(g) << 8) |
                    static_cast<uint32_t>(b)
                );
            }
        }
    }
    return true;
}

} // namespace

extern "C" JNIEXPORT jintArray JNICALL
Java_com_sonycompanion_app_media_HeifDe265Decoder_nativeDecodeHevcPreview(
    JNIEnv* env,
    jclass /* clazz */,
    jbyteArray hvccArray,
    jbyteArray sampleArray,
    jint expectedWidth,
    jint expectedHeight,
    jint matrixCoefficients,
    jboolean fullRange,
    jintArray outDims
) {
    if (hvccArray == nullptr || sampleArray == nullptr || outDims == nullptr) return nullptr;
    if (env->GetArrayLength(outDims) < 2) return nullptr;

    if (expectedWidth < 1 || expectedWidth > kMaxPreviewDim ||
        expectedHeight < 1 || expectedHeight > kMaxPreviewDim) {
        return nullptr;
    }
    if (static_cast<int64_t>(expectedWidth) * static_cast<int64_t>(expectedHeight) > kMaxPreviewPixels) {
        return nullptr;
    }

    const jsize hvccLen = env->GetArrayLength(hvccArray);
    const jsize sampleLen = env->GetArrayLength(sampleArray);
    if (hvccLen < kMinHvccBytes || hvccLen > kMaxHvccBytes) return nullptr;
    if (sampleLen < kMinSampleBytes || sampleLen > kMaxSampleBytes) return nullptr;

    ByteArrayGuard hvccGuard{env, hvccArray, env->GetByteArrayElements(hvccArray, nullptr)};
    if (hvccGuard.ptr == nullptr) return nullptr;
    ByteArrayGuard sampleGuard{env, sampleArray, env->GetByteArrayElements(sampleArray, nullptr)};
    if (sampleGuard.ptr == nullptr) return nullptr;

    DecoderGuard decoder{de265_new_decoder()};
    if (decoder.ctx == nullptr) return nullptr;

    // Single-threaded decoder with conservative limits (no worker threads started).
    de265_set_limit_TID(decoder.ctx, 0);
    de265_set_parameter_bool(decoder.ctx, DE265_DECODER_PARAM_BOOL_SEI_CHECK_HASH, 0);
    de265_set_parameter_bool(decoder.ctx, DE265_DECODER_PARAM_SUPPRESS_FAULTY_PICTURES, 1);

    int nalLenSize = 4;
    if (!pushHvccParamSets(
            decoder.ctx,
            reinterpret_cast<const uint8_t*>(hvccGuard.ptr),
            static_cast<size_t>(hvccLen),
            nalLenSize
        )) {
        return nullptr;
    }
    if (!pushSampleNalus(
            decoder.ctx,
            reinterpret_cast<const uint8_t*>(sampleGuard.ptr),
            static_cast<size_t>(sampleLen),
            nalLenSize
        )) {
        return nullptr;
    }

    int more = 1;
    const de265_image* img = nullptr;
    for (int iter = 0; iter < kMaxDecodeIterations && more != 0; ++iter) {
        const de265_error err = de265_decode(decoder.ctx, &more);
        img = de265_get_next_picture(decoder.ctx);
        if (img != nullptr) break;
        if (err != DE265_OK && err != DE265_ERROR_WAITING_FOR_INPUT_DATA) {
            break;
        }
    }
    if (img == nullptr) return nullptr;

    const int iw = de265_get_image_width(img, 0);
    const int ih = de265_get_image_height(img, 0);
    if (iw < 1 || iw > kMaxDecodedDim || ih < 1 || ih > kMaxDecodedDim) return nullptr;

    const int outW = std::min(iw, static_cast<int>(expectedWidth));
    const int outH = std::min(ih, static_cast<int>(expectedHeight));
    if (outW < 1 || outH < 1 || static_cast<int64_t>(outW) * static_cast<int64_t>(outH) > kMaxPreviewPixels) {
        return nullptr;
    }

    std::vector<jint> pixels;
    if (!convertImageToArgb(img, outW, outH, static_cast<int>(matrixCoefficients), fullRange == JNI_TRUE, pixels)) {
        return nullptr;
    }

    const jsize pixelCount = static_cast<jsize>(pixels.size());
    jintArray result = env->NewIntArray(pixelCount);
    if (result == nullptr) return nullptr;
    env->SetIntArrayRegion(result, 0, pixelCount, pixels.data());
    jint dims[2] = {static_cast<jint>(outW), static_cast<jint>(outH)};
    env->SetIntArrayRegion(outDims, 0, 2, dims);
    return result;
}
