package io.github.andrewgoal.m3uplayer.simple;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.SurfaceView;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.exoplayer.DecoderReuseEvaluation;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.upstream.BandwidthMeter;
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter;
import androidx.media3.exoplayer.source.LoadEventInfo;
import androidx.media3.exoplayer.source.MediaLoadData;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;

/**
 * 原生播放：SurfaceView + ExoPlayer（Media3）。
 *
 * 用 ExoPlayer 一个引擎覆盖所有源：
 *   - mp4 / ts 直连
 *   - m3u8：TS 分片、fMP4（#EXT-X-MAP）都支持
 * 全部走系统 MediaCodec 硬解，不碰 WebView 的合成管线。
 *
 * ExoPlayer 是单线程对象，所有调用都在主线程；解码/下载由它自己的线程做。
 */
final class NativePlayer {

    interface Listener {
        /** type: ready / playing / paused / ended / error / buffering；a: 时长(ms) 或 1/0 */
        void onState(String type, long a);

        /** 每 500ms 汇报一次进度和网速（字节/秒），页面不用自己轮询。 */
        void onTick(long position, long duration, boolean playing, long bytesPerSecond);
    }

    private final Context context;
    private final SurfaceView surfaceView;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());

    private ExoPlayer player;
    private long lastDuration = 0;
    private int liveRetries = 0;
    /** 平滑后的实际下载速度（字节/秒）：优先用带宽估算，它一有样本就更新。 */
    private volatile long speedBps = 0;
    private volatile long meterBps = 0;
    private DefaultBandwidthMeter bandwidthMeter;

    /** 落盘日志：死机重启后还能把最后几十行捞出来（logcat 在重启后就没了）。 */
    private final File logFile;
    private static final long LOG_MAX_BYTES = 512 * 1024;

    private void log(String message) {
        try {
            if (logFile.length() > LOG_MAX_BYTES) logFile.delete();
            String line = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date())
                    + " up=" + (SystemClock.elapsedRealtime() / 1000) + "s "
                    + message + "\n";
            FileOutputStream out = new FileOutputStream(logFile, true);
            out.write(line.getBytes("UTF-8"));
            out.flush();
            out.getFD().sync();
            out.close();
        } catch (Exception ignored) { }
    }

    private final AnalyticsListener networkStats = new AnalyticsListener() {
        @Override
        public void onLoadCompleted(EventTime eventTime, LoadEventInfo info, MediaLoadData data) {
            // 只统计媒体分片：播放列表/init 分片只有几 KB，会把速度拉低成误导性的数字
            if (info == null || info.bytesLoaded < 65536 || info.loadDurationMs <= 0) return;
            long sample = info.bytesLoaded * 1000 / info.loadDurationMs;
            long previous = speedBps;
            speedBps = previous == 0 ? sample : (previous * 3 + sample) / 4;
        }

        @Override
        public void onLoadError(EventTime eventTime, LoadEventInfo info, MediaLoadData data,
                                java.io.IOException error, boolean wasCanceled) {
            log("load error type=" + (data == null ? "?" : data.dataType)
                    + " " + error.getClass().getSimpleName() + ": " + error.getMessage());
        }

        @Override
        public void onVideoInputFormatChanged(EventTime eventTime, Format format,
                                              DecoderReuseEvaluation reuse) {
            log("video " + format.codecs
                    + " " + format.width + "x" + format.height
                    + " fps=" + format.frameRate
                    + " bitrate=" + format.bitrate
                    + " color=" + format.colorInfo);
        }

        @Override
        public void onAudioInputFormatChanged(EventTime eventTime, Format format,
                                              DecoderReuseEvaluation reuse) {
            log("audio " + format.codecs + " ch=" + format.channelCount
                    + " sr=" + format.sampleRate);
        }

        @Override
        public void onVideoDecoderInitialized(EventTime eventTime, String decoderName,
                                              long initializedTimestampMs, long initializationDurationMs) {
            log("video decoder " + decoderName + " init=" + initializationDurationMs + "ms");
        }

        @Override
        public void onVideoDecoderReleased(EventTime eventTime, String decoderName) {
            log("video decoder released " + decoderName);
        }

        @Override
        public void onAudioDecoderInitialized(EventTime eventTime, String decoderName,
                                              long initializedTimestampMs, long initializationDurationMs) {
            log("audio decoder " + decoderName);
        }

        @Override
        public void onRenderedFirstFrame(EventTime eventTime, Object output, long renderTimeMs) {
            log("first frame");
        }
    };

    private final Player.Listener events = new Player.Listener() {
        @Override
        public void onPlaybackStateChanged(int state) {
            log("state=" + state);
            if (state == Player.STATE_BUFFERING) {
                emit("buffering", 1);
            } else if (state == Player.STATE_READY) {
                liveRetries = 0;
                lastDuration = normalizeDuration(player == null ? 0 : player.getDuration());
                emit("ready", lastDuration);
                emit("buffering", 0);
                if (player != null && player.isPlaying()) emit("playing", 0);
            } else if (state == Player.STATE_ENDED) {
                emit("ended", 0);
            }
        }

        @Override
        public void onIsPlayingChanged(boolean isPlaying) {
            log("isPlaying=" + isPlaying);
            if (isPlaying) {
                emit("playing", 0);
                return;
            }
            // 只有「准备好之后用户按了暂停」才算暂停；
            // 起播/缓冲阶段 isPlaying 也会变 false，那是缓冲，不是暂停
            if (player == null || player.getPlaybackState() != Player.STATE_READY) return;
            boolean pausedByUser = !player.getPlayWhenReady();
            if (pausedByUser) emit("paused", 0);
        }

        @Override
        public void onPlayerError(PlaybackException error) {
            log("error code=" + error.errorCode + " " + error.getMessage());
            // 直播起播慢于分片窗口（BEHIND_LIVE_WINDOW）时，重新 prepare 会回到直播边缘。
            // 只重试一次，别把真的播不了拖成死循环。
            if (player != null
                    && error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW
                    && liveRetries < 1) {
                liveRetries += 1;
                try {
                    player.prepare();
                    player.setPlayWhenReady(true);
                    return;
                } catch (Exception ignored) { }
            }
            emit("error", 0);
        }
    };

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (player == null) return;
            listener.onTick(player.getCurrentPosition(), lastDuration, player.isPlaying(), bandwidthBytes());
            main.postDelayed(this, 500);
        }
    };

    NativePlayer(Context context, SurfaceView surfaceView, Listener listener) {
        this.context = context;
        this.surfaceView = surfaceView;
        this.listener = listener;
        this.logFile = new File(context.getFilesDir(), "player.log");
    }

    /** 带宽估算优先（一直有数），没有就退回分片实测。 */
    private long bandwidthBytes() {
        return meterBps > 0 ? meterBps : speedBps;
    }

    private static long normalizeDuration(long duration) {
        return duration == C.TIME_UNSET || duration <= 0 ? 0 : duration;
    }

    void open(String url, boolean hls) {
        log("open hls=" + hls + " " + url);
        stop();
        try {
            MediaItem.Builder item = new MediaItem.Builder().setUri(Uri.parse(url));
            if (hls) {
                item.setMimeType(MimeTypes.APPLICATION_M3U8);
                // 这个源的分片窗口只有 ~24 秒：默认从“直播边缘-3 个分片”起播（约 15 秒），
                // 网速一慢就滑到窗口外，分片过期返回 502，表现为画面来回跳。
                // 贴近直播边缘起播，给窗口留出更多余量。
                item.setLiveTargetOffsetMs(5000);
            }

            meterBps = 0;
            bandwidthMeter = new DefaultBandwidthMeter.Builder(context).build();
            bandwidthMeter.addEventListener(new android.os.Handler(android.os.Looper.getMainLooper()),
                    new BandwidthMeter.EventListener() {
                        @Override
                        public void onBandwidthSample(int elapsedMs, long bytes, long bitrateEstimate) {
                            if (bitrateEstimate > 0) meterBps = bitrateEstimate / 8;
                        }
                    });

            ExoPlayer created = new ExoPlayer.Builder(context)
                    .setBandwidthMeter(bandwidthMeter)
                    .build();
            created.setVideoSurfaceView(surfaceView);
            created.addListener(events);
            created.addAnalyticsListener(networkStats);
            created.setMediaItem(item.build());
            created.setVolume(1f);
            created.prepare();
            created.setPlayWhenReady(true);
            player = created;
            lastDuration = 0;
            speedBps = 0;
            liveRetries = 0;
            main.removeCallbacks(ticker);
            main.post(ticker);
        } catch (Exception error) {
            log("open failed " + error);
            emit("error", 0);
        }
    }

    void play() {
        if (player == null) return;
        try {
            player.setPlayWhenReady(true);
        } catch (Exception ignored) { }
    }

    void pause() {
        if (player == null) return;
        try {
            player.setPlayWhenReady(false);
        } catch (Exception ignored) { }
    }

    void seek(long ms) {
        if (player == null || ms < 0) return;
        try {
            long target = ms;
            if (lastDuration > 0) target = Math.min(target, lastDuration);
            player.seekTo(target);
        } catch (Exception ignored) { }
    }

    void stop() {
        main.removeCallbacks(ticker);
        if (player == null) return;
        log("stop");
        try {
            player.setPlayWhenReady(false);
            player.stop();
            player.release();
        } catch (Exception ignored) { }
        player = null;
    }

    void destroy() {
        stop();
    }

    private void emit(String type, long value) {
        listener.onState(type, value);
    }
}
