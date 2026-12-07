#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <jni.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#include "vpx/vp8dx.h"
#include "vpx/vpx_decoder.h"

// Android ImageFormat.YV12 stores Y, V, then U. Each chroma stride is rounded up to 16.
static const int kYv12 = 0x32315659;

typedef struct {
    vpx_codec_ctx_t decoder;
    bool decoder_open;
    unsigned int threads;
    const vpx_image_t *image;
    ANativeWindow *window;
    jweak surface;
    int window_width;
    int window_height;
} Vp8State;

#define JNI_VP8(name) Java_com_github_k1rakishou_chan_features_view_media_helper_LibvpxVp8VideoRenderer_00024Vp8Decoder_##name

static Vp8State *state_from(jlong handle) {
    return (Vp8State *)(intptr_t)handle;
}

static bool reset_decoder(Vp8State *state) {
    if (state->decoder_open) {
        vpx_codec_destroy(&state->decoder);
    }
    const vpx_codec_dec_cfg_t config = { .threads = state->threads };
    state->image = NULL;
    state->decoder_open = vpx_codec_dec_init(&state->decoder, vpx_codec_vp8_dx(), &config, 0)
            == VPX_CODEC_OK;
    return state->decoder_open;
}

static void copy_plane(uint8_t *dest, int dest_stride, const uint8_t *source, int source_stride,
                       int width, int height) {
    for (int row = 0; row < height; row++) {
        memcpy(dest + (size_t)row * dest_stride, source + (size_t)row * source_stride, width);
    }
}

JNIEXPORT jlong JNICALL JNI_VP8(open)(JNIEnv *env, jclass type, jint threads) {
    Vp8State *state = calloc(1, sizeof(*state));
    if (!state) {
        return 0;
    }
    state->threads = (unsigned int)threads;
    if (!reset_decoder(state)) {
        free(state);
        return 0;
    }
    return (jlong)(intptr_t)state;
}

JNIEXPORT jlong JNICALL JNI_VP8(decodeFrame)(JNIEnv *env, jclass type, jlong handle,
                                          jobject encoded, jint offset, jint length, jboolean reset) {
    Vp8State *state = state_from(handle);
    const uint8_t *bytes = (*env)->GetDirectBufferAddress(env, encoded);
    jlong capacity = (*env)->GetDirectBufferCapacity(env, encoded);
    if (!bytes || offset < 0 || length <= 0 || (jlong)offset + length > capacity
            || (reset && !reset_decoder(state)) || !state->decoder_open) {
        return -1;
    }
    if (vpx_codec_decode(&state->decoder, bytes + offset, (unsigned int)length, NULL, 0)
            != VPX_CODEC_OK) {
        return -1;
    }
    vpx_codec_iter_t iterator = NULL;
    state->image = vpx_codec_get_frame(&state->decoder, &iterator);
    if (!state->image) {
        return 0;
    }
    if (state->image->fmt != VPX_IMG_FMT_I420) {
        return -1;
    }
    return ((jlong)state->image->d_w << 32) | state->image->d_h;
}

JNIEXPORT jboolean JNICALL JNI_VP8(copyFrame)(JNIEnv *env, jclass type, jlong handle, jobject output) {
    const vpx_image_t *image = state_from(handle)->image;
    uint8_t *bytes = (*env)->GetDirectBufferAddress(env, output);
    int width = (int)image->d_w;
    int height = (int)image->d_h;
    int chroma_width = (width + 1) / 2;
    int chroma_height = (height + 1) / 2;
    size_t luma_size = (size_t)width * height;
    size_t chroma_size = (size_t)chroma_width * chroma_height;
    if (!bytes || (*env)->GetDirectBufferCapacity(env, output) < (jlong)(luma_size + 2 * chroma_size)) {
        return JNI_FALSE;
    }
    copy_plane(bytes, width, image->planes[VPX_PLANE_Y], image->stride[VPX_PLANE_Y], width, height);
    copy_plane(bytes + luma_size, chroma_width, image->planes[VPX_PLANE_U], image->stride[VPX_PLANE_U],
               chroma_width, chroma_height);
    copy_plane(bytes + luma_size + chroma_size, chroma_width, image->planes[VPX_PLANE_V],
               image->stride[VPX_PLANE_V], chroma_width, chroma_height);
    return JNI_TRUE;
}

static void release_surface(JNIEnv *env, Vp8State *state) {
    if (state->window) {
        ANativeWindow_release(state->window);
        state->window = NULL;
    }
    if (state->surface) {
        (*env)->DeleteWeakGlobalRef(env, state->surface);
        state->surface = NULL;
    }
    state->window_width = 0;
    state->window_height = 0;
}

static bool configure_surface(JNIEnv *env, Vp8State *state, jobject surface, int width, int height) {
    if (!state->window || !(*env)->IsSameObject(env, state->surface, surface)) {
        release_surface(env, state);
        state->window = ANativeWindow_fromSurface(env, surface);
        if (!state->window) {
            return false;
        }
        state->surface = (*env)->NewWeakGlobalRef(env, surface);
    }
    if (state->window_width != width || state->window_height != height) {
        if (ANativeWindow_setBuffersGeometry(state->window, width, height, kYv12) != 0) {
            return false;
        }
        state->window_width = width;
        state->window_height = height;
    }
    return true;
}

JNIEXPORT jboolean JNICALL JNI_VP8(render)(JNIEnv *env, jclass type, jlong handle, jobject surface,
                                        jobject frame, jint width, jint height) {
    Vp8State *state = state_from(handle);
    const uint8_t *i420 = (*env)->GetDirectBufferAddress(env, frame);
    int chroma_width = (width + 1) / 2;
    int chroma_height = (height + 1) / 2;
    int surface_width = chroma_width * 2;
    int surface_height = chroma_height * 2;
    if (!i420 || !configure_surface(env, state, surface, surface_width, surface_height)) {
        return JNI_FALSE;
    }

    ANativeWindow_Buffer buffer;
    if (ANativeWindow_lock(state->window, &buffer, NULL) != 0) {
        return JNI_FALSE;
    }
    if (!buffer.bits || buffer.format != kYv12 || buffer.stride < surface_width
            || buffer.height < surface_height) {
        ANativeWindow_unlockAndPost(state->window);
        return JNI_FALSE;
    }

    uint8_t *y = buffer.bits;
    int chroma_stride = ((buffer.stride / 2) + 15) & ~15;
    uint8_t *v = y + (size_t)buffer.stride * buffer.height;
    uint8_t *u = v + (size_t)chroma_stride * (buffer.height / 2);
    const uint8_t *source_u = i420 + (size_t)width * height;
    const uint8_t *source_v = source_u + (size_t)chroma_width * chroma_height;

    copy_plane(y, buffer.stride, i420, width, width, height);
    if (width != surface_width) {
        for (int row = 0; row < height; row++) {
            uint8_t *line = y + (size_t)row * buffer.stride;
            line[width] = line[width - 1];
        }
    }
    if (height != surface_height) {
        memcpy(y + (size_t)height * buffer.stride, y + (size_t)(height - 1) * buffer.stride, surface_width);
    }
    copy_plane(v, chroma_stride, source_v, chroma_width, chroma_width, chroma_height);
    copy_plane(u, chroma_stride, source_u, chroma_width, chroma_width, chroma_height);
    return ANativeWindow_unlockAndPost(state->window) == 0 ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL JNI_VP8(close)(JNIEnv *env, jclass type, jlong handle) {
    Vp8State *state = state_from(handle);
    release_surface(env, state);
    if (state->decoder_open) {
        vpx_codec_destroy(&state->decoder);
    }
    free(state);
}
