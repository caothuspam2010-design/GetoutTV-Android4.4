package com.linor.vn.getout;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.core.app.ActivityManagerCompat;

import com.bumptech.glide.Glide;
import com.bumptech.glide.GlideBuilder;
import com.bumptech.glide.Registry;
import com.bumptech.glide.annotation.GlideModule;
import com.bumptech.glide.integration.okhttp3.OkHttpUrlLoader;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.engine.bitmap_recycle.LruBitmapPool;
import com.bumptech.glide.load.engine.cache.InternalCacheDiskCacheFactory;
import com.bumptech.glide.load.engine.cache.LruResourceCache;
import com.bumptech.glide.load.model.GlideUrl;
import com.bumptech.glide.module.AppGlideModule;
import com.bumptech.glide.request.RequestOptions;
import com.linor.vn.getout.network.ApiClient;

import java.io.InputStream;

/**
 * Configures Glide to route all image requests over OkHttp + Conscrypt (TLS 1.2/1.3)
 * and enforces strict RAM / disk cache caps for 1GB RAM Android 4.4 TV boxes.
 */
@GlideModule
public final class GetOutGlideModule extends AppGlideModule {

    @Override
    public void applyOptions(@NonNull Context context, @NonNull GlideBuilder builder) {
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        boolean isLowRam = Build.VERSION.SDK_INT <= Build.VERSION_CODES.KITKAT
                || (am != null && ActivityManagerCompat.isLowRamDevice(am))
                || Runtime.getRuntime().maxMemory() <= 192L * 1024L * 1024L;

        // Explicit byte limits override android:largeHeap scaling
        long memoryCacheBytes = isLowRam ? 8L * 1024L * 1024L : 12L * 1024L * 1024L;
        long bitmapPoolBytes = isLowRam ? 4L * 1024L * 1024L : 8L * 1024L * 1024L;

        builder.setMemoryCache(new LruResourceCache(memoryCacheBytes));
        builder.setBitmapPool(new LruBitmapPool(bitmapPoolBytes));
        builder.setDiskCache(new InternalCacheDiskCacheFactory(context, 24L * 1024L * 1024L));
        builder.setDefaultRequestOptions(
                new RequestOptions()
                        .format(DecodeFormat.PREFER_RGB_565)
                        .diskCacheStrategy(DiskCacheStrategy.ALL)
        );
    }

    @Override
    public void registerComponents(@NonNull Context context, @NonNull Glide glide, @NonNull Registry registry) {
        registry.replace(
                GlideUrl.class,
                InputStream.class,
                new OkHttpUrlLoader.Factory(ApiClient.getOkHttpClient())
        );
    }

    @Override
    public boolean isManifestParsingEnabled() {
        return false;
    }
}
