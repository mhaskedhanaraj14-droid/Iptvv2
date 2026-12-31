# Keep Media3 reflection-instantiated MediaSource factories and HLS/DASH classes
-keep class androidx.media3.exoplayer.hls.HlsMediaSource$Factory { *; }
-keep class androidx.media3.exoplayer.hls.HlsMediaSource { *; }
-keep class androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory { *; }
-keep class androidx.media3.exoplayer.hls.HlsExtractorFactory { *; }
-keep class androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory { *; }
-keep class androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory { *; }

-keep class androidx.media3.exoplayer.dash.DashMediaSource$Factory {
    public <init>(androidx.media3.datasource.DataSource$Factory);
}
-keep class androidx.media3.exoplayer.source.DefaultMediaSourceFactory { *; }

# Keep Media3 extractor / decoder constructors accessed via reflection
-keepclassmembers class * extends androidx.media3.extractor.Extractor {
    public <init>();
}
-keepclassmembers class * implements androidx.media3.exoplayer.video.VideoDecoderOutputBufferRenderer {
    *;
}

# Suppress warnings for optional Media3 modules not bundled in this lightweight build
-dontwarn androidx.media3.exoplayer.smoothstreaming.**
-dontwarn androidx.media3.exoplayer.rtsp.**
-dontwarn androidx.media3.datasource.okhttp.**
-dontwarn androidx.media3.datasource.cronet.**
-dontwarn androidx.media3.cast.**
-dontwarn androidx.media3.decoder.av1.**
-dontwarn androidx.media3.decoder.ffmpeg.**
-dontwarn androidx.media3.decoder.flac.**
-dontwarn androidx.media3.decoder.opus.**
-dontwarn androidx.media3.decoder.vp9.**
-dontwarn com.google.common.util.concurrent.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**

# Preserve RecyclerView ViewHolder classes
-keepclassmembers class * extends androidx.recyclerview.widget.RecyclerView$ViewHolder {
    public <init>(android.view.View);
}
