package com.github.k1rakishou.chan.features.view.media.helper;

import android.os.Build;
import android.os.Handler;
import android.view.Surface;

import androidx.annotation.Keep;
import androidx.annotation.Nullable;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.LibraryLoader;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.decoder.CryptoConfig;
import androidx.media3.decoder.DecoderException;
import androidx.media3.decoder.DecoderInputBuffer;
import androidx.media3.decoder.SimpleDecoder;
import androidx.media3.decoder.VideoDecoderOutputBuffer;
import androidx.media3.exoplayer.RendererCapabilities;
import androidx.media3.exoplayer.video.DecoderVideoRenderer;
import androidx.media3.exoplayer.video.VideoRendererEventListener;

import com.github.k1rakishou.chan.BuildConfig;
import com.github.k1rakishou.core_logger.Logger;

import java.nio.ByteBuffer;
import java.util.Locale;
import java.util.Objects;

@UnstableApi
final class LibvpxVp8VideoRenderer extends DecoderVideoRenderer {
    private static final String NAME = "libvpx-vp8";
    private static final int BUFFER_COUNT = 4;
    private static final int DEFAULT_INPUT_SIZE = 256 * 1024;
    private static final LibraryLoader LIBRARY = new LibraryLoader("kuroba_vp8") {
        @Override
        protected void loadLibrary(String name) {
            System.loadLibrary(name);
        }
    };

    @Nullable private Vp8Decoder decoder;

    static boolean shouldUse() {
        return BuildConfig.APPLICATION_ID.endsWith(".experimental.test")
                && Build.VERSION.SDK_INT >= 37
                && "samsung".equalsIgnoreCase(Build.MANUFACTURER)
                && Build.MODEL.toUpperCase(Locale.ROOT).startsWith("SM-S928")
                && LIBRARY.isAvailable();
    }

    LibvpxVp8VideoRenderer(long allowedJoiningTimeMs, Handler handler,
                          VideoRendererEventListener listener, int maxDroppedFramesToNotify) {
        super(allowedJoiningTimeMs, handler, listener, maxDroppedFramesToNotify);
    }

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public @Capabilities int supportsFormat(Format format) {
        if (!MimeTypes.VIDEO_VP8.equals(format.sampleMimeType)
                || format.width > 8192 || format.height > 8192) {
            return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE);
        }
        if (format.drmInitData != null || format.cryptoType != C.CRYPTO_TYPE_NONE) {
            return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_DRM);
        }
        return RendererCapabilities.create(C.FORMAT_HANDLED);
    }

    @Override
    protected Vp8Decoder createDecoder(Format format, @Nullable CryptoConfig cryptoConfig)
            throws DecoderException {
        int threads = Math.min(4, Runtime.getRuntime().availableProcessors());
        long state = Vp8Decoder.open(threads);
        if (state == 0) {
            throw new DecoderException("Could not initialize libvpx VP8 decoder");
        }
        try {
            int inputSize = format.maxInputSize > 0 ? format.maxInputSize : DEFAULT_INPUT_SIZE;
            decoder = new Vp8Decoder(state, inputSize);
        } catch (RuntimeException | Error failure) {
            Vp8Decoder.close(state);
            throw failure;
        }
        Logger.d(NAME, "VP8_DIAGNOSTIC decoder initialized: name='" + NAME
                + "', threads=" + threads + ", size=" + format.width + "x" + format.height);
        return decoder;
    }

    @Override
    protected void setDecoderOutputMode(@C.VideoOutputMode int outputMode) {
        if (decoder != null) {
            decoder.outputMode = outputMode;
        }
    }

    @Override
    protected void renderOutputBufferToSurface(VideoDecoderOutputBuffer frame, Surface surface)
            throws DecoderException {
        if (decoder == null || !Vp8Decoder.render(decoder.state, surface,
                Objects.requireNonNull(frame.data), frame.width, frame.height)) {
            throw new DecoderException("Could not render libvpx VP8 frame to the surface");
        }
        frame.release();
    }

    @Keep
    private static final class Vp8Decoder
            extends SimpleDecoder<DecoderInputBuffer, VideoDecoderOutputBuffer, DecoderException> {
        private final long state;
        private volatile @C.VideoOutputMode int outputMode;

        Vp8Decoder(long state, int inputSize) {
            super(new DecoderInputBuffer[BUFFER_COUNT], new VideoDecoderOutputBuffer[BUFFER_COUNT]);
            this.state = state;
            setInitialInputBufferSize(inputSize);
        }

        @Override
        public String getName() {
            return NAME;
        }

        @Override
        protected DecoderInputBuffer createInputBuffer() {
            return new DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DIRECT);
        }

        @Override
        protected VideoDecoderOutputBuffer createOutputBuffer() {
            return new VideoDecoderOutputBuffer(this::releaseOutputBuffer);
        }

        @Override
        protected DecoderException createUnexpectedDecodeException(Throwable error) {
            return new DecoderException("Unexpected libvpx VP8 error", error);
        }

        @Nullable
        @Override
        protected DecoderException decode(
                DecoderInputBuffer input, VideoDecoderOutputBuffer output, boolean reset) {
            ByteBuffer encoded = Objects.requireNonNull(input.data);
            long dimensions = decodeFrame(state, encoded, encoded.position(), encoded.remaining(), reset);
            if (dimensions < 0) {
                return new DecoderException("libvpx VP8 failed to decode the packet");
            }
            if (dimensions == 0 || !isAtLeastOutputStartTimeUs(input.timeUs)) {
                // Invisible reference frames still enter the decoder so later frames can use them.
                output.shouldBeSkipped = true;
                return null;
            }
            int width = (int) (dimensions >>> 32);
            int height = (int) dimensions;
            output.init(input.timeUs, outputMode, null);
            output.format = input.format;
            if (!output.initForYuvFrame(width, height, width, (width + 1) / 2,
                    VideoDecoderOutputBuffer.COLORSPACE_UNKNOWN)
                    || !copyFrame(state, Objects.requireNonNull(output.data))) {
                return new DecoderException("Could not copy libvpx VP8 output planes");
            }
            return null;
        }

        @Override
        public void release() {
            super.release();
            close(state);
        }

        private static native long open(int threads);
        private static native long decodeFrame(long state, ByteBuffer encoded, int offset,
                                               int length, boolean reset);
        private static native boolean copyFrame(long state, ByteBuffer output);
        private static native boolean render(long state, Surface surface, ByteBuffer frame,
                                             int width, int height);
        private static native void close(long state);
    }
}
