package com.linor.vn.getout;

import android.content.Context;
import androidx.multidex.MultiDex;
import androidx.multidex.MultiDexApplication;
import com.bumptech.glide.Glide;

public class GetOutApplication extends MultiDexApplication {
    private static volatile boolean conscryptActive = false;
    private static volatile String tlsEngineStatus = "System TLS";

    public static boolean isConscryptActive() {
        return conscryptActive;
    }

    public static String getTlsEngineStatus() {
        return tlsEngineStatus;
    }

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        try {
            MultiDex.install(this);
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        final Thread.UncaughtExceptionHandler defaultHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread thread, Throwable throwable) {
                android.util.Log.e("GetOutCrash", "FATAL CRASH: " + throwable.getMessage(), throwable);
                if (defaultHandler != null) {
                    defaultHandler.uncaughtException(thread, throwable);
                }
            }
        });

        try {
            java.security.Security.insertProviderAt(org.conscrypt.Conscrypt.newProvider(), 1);
            conscryptActive = true;
            tlsEngineStatus = "Conscrypt BoringSSL (TLS 1.3/1.2)";
            android.util.Log.i("GetOutTLS", "Conscrypt BoringSSL provider installed");
        } catch (Throwable t) {
            conscryptActive = false;
            tlsEngineStatus = "System TLS (" + t.getClass().getSimpleName() + ")";
            android.util.Log.w("GetOutTLS", "Conscrypt unavailable: " + t.getMessage());
        }

        com.linor.vn.getout.network.ApiClient.init(this);

        try {
            com.linor.vn.getout.network.TLSSocketFactory factory = new com.linor.vn.getout.network.TLSSocketFactory();
            javax.net.ssl.HttpsURLConnection.setDefaultSSLSocketFactory(factory);
            javax.net.ssl.HttpsURLConnection.setDefaultHostnameVerifier(new javax.net.ssl.HostnameVerifier() {
                @Override
                public boolean verify(String hostname, javax.net.ssl.SSLSession session) {
                    return true;
                }
            });
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        try {
            Glide.get(this).trimMemory(level);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        try {
            Glide.get(this).clearMemory();
        } catch (Throwable ignored) {
        }
    }
}
