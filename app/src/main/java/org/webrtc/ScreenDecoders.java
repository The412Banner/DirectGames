package org.webrtc;

import android.graphics.ImageFormat;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaCrypto;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.Surface;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.HashMap;

/**
 * The phone's video decoder, drawing straight onto the screen: WebRTC would have each picture in a texture
 * first and draw that. In WebRTC's package, as it is built around its own AndroidVideoDecoder. From the native
 * player of Even Better Xcloud (The412Banner, GPL-3.0).
 */
public class ScreenDecoders implements VideoDecoderFactory {
    public interface Size { void is(int width, int height); }
    /** A picture was handed over to be shown, at this time (nanoseconds). */
    public interface Shown { void at(long time); }

    private final HardwareVideoDecoderFactory usual;
    private final EglBase.Context egl;
    private final Size size;
    private Surface screen;
    private Decoder now;
    /** Takes the pictures nobody sees while the app is not in front. */
    private ImageReader nowhere;
    private HandlerThread drain;
    private volatile int width, height;

    private final HashMap<Long, Long> since = new HashMap<>();
    private double spent;
    private int decoded;
    private final Shown shown;

    public ScreenDecoders(EglBase.Context egl, Size size, Shown shown) {
        this.shown = shown;
        this.usual = new HardwareVideoDecoderFactory(egl);
        this.egl = egl;
        this.size = size;
    }

    /** Null while there is no screen; then before its callback returns. */
    public synchronized void screen(Surface s) {
        screen = s;
        if (now == null) return;
        try {
            now.raw.setOutputSurface(target());
        } catch (RuntimeException e) {
            Logging.w("ScreenDecoders", "another screen refused: " + e);
        }
    }

    private Surface target() {
        if (screen != null) return screen;
        if (nowhere == null) {
            drain = new HandlerThread("stream-nowhere");
            drain.start();
            nowhere = ImageReader.newInstance(Math.max(width, 16), Math.max(height, 16), ImageFormat.PRIVATE, 3);
            nowhere.setOnImageAvailableListener(r -> { Image i = r.acquireLatestImage(); if (i != null) i.close(); }, new Handler(drain.getLooper()));
        }
        return nowhere.getSurface();
    }

    /** Milliseconds one picture took to decode since this was last asked; -1: there was none. */
    public double decoding() {
        synchronized (since) {
            double ms = decoded > 0 ? spent / decoded : -1;
            spent = 0; decoded = 0;
            return ms;
        }
    }

    public synchronized void release() {
        if (nowhere != null) { nowhere.close(); nowhere = null; }
        if (drain != null) { drain.quitSafely(); drain = null; }
    }

    @Override public VideoCodecInfo[] getSupportedCodecs() { return usual.getSupportedCodecs(); }

    @Override
    public VideoDecoder createDecoder(VideoCodecInfo info) {
        VideoCodecMimeType type;
        try { type = VideoCodecMimeType.valueOf(info.getName()); } catch (IllegalArgumentException e) { return null; }
        MediaCodecInfo codec = null;
        for (MediaCodecInfo i : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (!i.isEncoder() && MediaCodecUtils.codecSupportsType(i, type) && MediaCodecUtils.isHardwareAccelerated(i)) { codec = i; break; }
        }
        Integer colour = codec == null ? null : MediaCodecUtils.selectColorFormat(MediaCodecUtils.DECODER_COLOR_FORMATS, codec.getCapabilitiesForType(type.mimeType()));
        return colour == null ? null : new AndroidVideoDecoder(name -> new Decoder(MediaCodec.createByCodecName(name)), codec.getName(), type, colour, egl);
    }

    private class Decoder implements MediaCodecWrapper {
        final MediaCodec raw;
        Decoder(MediaCodec raw) { this.raw = raw; }

        @Override
        public void configure(MediaFormat format, Surface texture, MediaCrypto crypto, int flags) {
            width = format.getInteger(MediaFormat.KEY_WIDTH);
            height = format.getInteger(MediaFormat.KEY_HEIGHT);
            synchronized (ScreenDecoders.this) {
                now = this;
                // Each picture at once and not only when the next has come; a decoder that does not know these goes without.
                MediaFormat fast = MediaFormat.createVideoFormat(format.getString(MediaFormat.KEY_MIME), width, height);
                if (format.containsKey(MediaFormat.KEY_COLOR_FORMAT)) fast.setInteger(MediaFormat.KEY_COLOR_FORMAT, format.getInteger(MediaFormat.KEY_COLOR_FORMAT));
                if (Build.VERSION.SDK_INT >= 30) fast.setInteger(MediaFormat.KEY_LOW_LATENCY, 1);
                fast.setInteger(MediaFormat.KEY_PRIORITY, 0);
                fast.setInteger("vendor.qti-ext-dec-low-latency.enable", 1);
                fast.setInteger("vendor.qti-ext-dec-picture-order.enable", 1);
                try {
                    raw.configure(fast, target(), crypto, flags);
                } catch (RuntimeException e) {
                    Logging.w("ScreenDecoders", "not the fast way: " + e);
                    raw.configure(format, target(), crypto, flags);
                }
            }
            size.is(width, height);
        }

        // WebRTC lets one picture into its texture and drops all others until that one comes back, which it never does.
        @Override public void releaseOutputBuffer(int index, boolean render) { raw.releaseOutputBuffer(index, true); shown.at(System.nanoTime()); }

        @Override
        public void queueInputBuffer(int index, int offset, int length, long time, int flags) {
            synchronized (since) {
                if (since.size() > 64) since.clear();
                since.put(time, SystemClock.elapsedRealtimeNanos());
            }
            raw.queueInputBuffer(index, offset, length, time, flags);
        }

        @Override
        public int dequeueOutputBuffer(MediaCodec.BufferInfo info, long wait) {
            int index = raw.dequeueOutputBuffer(info, wait);
            if (index >= 0) synchronized (since) {
                Long at = since.remove(info.presentationTimeUs);
                if (at != null) { spent += (SystemClock.elapsedRealtimeNanos() - at) / 1e6; decoded++; }
            }
            return index;
        }

        @Override
        public MediaFormat getOutputFormat() {
            MediaFormat f = raw.getOutputFormat();
            if (f.containsKey(MediaFormat.KEY_WIDTH) && f.containsKey(MediaFormat.KEY_HEIGHT)) {
                boolean cut = f.containsKey("crop-right") && f.containsKey("crop-bottom");
                width = cut ? f.getInteger("crop-right") - f.getInteger("crop-left") + 1 : f.getInteger(MediaFormat.KEY_WIDTH);
                height = cut ? f.getInteger("crop-bottom") - f.getInteger("crop-top") + 1 : f.getInteger(MediaFormat.KEY_HEIGHT);
                size.is(width, height);
            }
            return f;
        }

        @Override public void release() { synchronized (ScreenDecoders.this) { if (now == this) now = null; } raw.release(); }
        @Override public void flush() { synchronized (since) { since.clear(); } raw.flush(); }
        @Override public void start() { raw.start(); }
        @Override public void stop() { raw.stop(); }
        @Override public int dequeueInputBuffer(long wait) { return raw.dequeueInputBuffer(wait); }
        @Override public MediaFormat getInputFormat() { return raw.getInputFormat(); }
        @Override public MediaFormat getOutputFormat(int index) { return raw.getOutputFormat(index); }
        @Override public ByteBuffer getInputBuffer(int index) { return raw.getInputBuffer(index); }
        @Override public ByteBuffer getOutputBuffer(int index) { return raw.getOutputBuffer(index); }
        @Override public Surface createInputSurface() { return raw.createInputSurface(); }
        @Override public void setParameters(Bundle p) { raw.setParameters(p); }
        @Override public MediaCodecInfo getCodecInfo() { return raw.getCodecInfo(); }
    }
}
