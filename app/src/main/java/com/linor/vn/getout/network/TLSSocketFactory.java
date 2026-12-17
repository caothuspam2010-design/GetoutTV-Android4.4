package com.linor.vn.getout.network;

import android.content.Context;
import android.util.Log;

import androidx.annotation.Nullable;

import com.linor.vn.getout.R;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.security.KeyManagementException;
import java.security.KeyStore;
import java.security.NoSuchAlgorithmException;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

import okhttp3.ConnectionSpec;
import okhttp3.OkHttpClient;

/**
 * Conscrypt-backed TLS 1.3/1.2 socket factory for Android 4.4 KitKat+.
 * - enableTls12(): relaxed trust for third-party IPTV/live streaming CDNs.
 * - enableVerifiedTls12(): strict certificate chain & hostname verification using
 *   Android system Root CAs + bundled modern Root CAs (ISRG Root X1, Sectigo E46/R46, DigiCert G2...)
 *   so GitHub OTA updates & remote configs verify securely even on 2013 Android 4.4 KitKat devices.
 */
public class TLSSocketFactory extends SSLSocketFactory {
    private static final String TAG = "GetOutTLS";

    private final SSLSocketFactory internalSSLSocketFactory;

    public TLSSocketFactory() throws KeyManagementException, NoSuchAlgorithmException {
        this(createRelaxedTrustManager());
    }

    public TLSSocketFactory(X509TrustManager trustManager) throws KeyManagementException, NoSuchAlgorithmException {
        SSLContext context;
        try {
            context = SSLContext.getInstance("TLS", "Conscrypt");
        } catch (Exception e) {
            context = SSLContext.getInstance("TLS");
        }
        context.init(null, new TrustManager[]{trustManager}, new java.security.SecureRandom());
        internalSSLSocketFactory = context.getSocketFactory();
    }

    private static X509TrustManager createRelaxedTrustManager() {
        return new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) {
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };
    }

    /**
     * Relaxed TLS 1.3/1.2 for live IPTV/sports media streams whose CDNs frequently rotate or self-sign certs.
     */
    public static OkHttpClient.Builder enableTls12(OkHttpClient.Builder client) {
        try {
            X509TrustManager trustAll = createRelaxedTrustManager();
            TLSSocketFactory tlsSocketFactory = new TLSSocketFactory(trustAll);
            client.sslSocketFactory(tlsSocketFactory, trustAll);
            client.hostnameVerifier(new HostnameVerifier() {
                @Override
                public boolean verify(String hostname, SSLSession session) {
                    return true;
                }
            });
            applyConnectionSpecs(client, true);
        } catch (Exception exc) {
            Log.w(TAG, "enableTls12 failed", exc);
        }
        return client;
    }

    /**
     * Strict verified TLS 1.3/1.2 for GitHub OTA updates (version.json, sources.json, Release APK).
     * Validates certificate chain against both Android system CAs and bundled modern Root CAs
     * while preserving OkHttp's default strict hostname verifier (no TrustAll, no cleartext).
     */
    public static OkHttpClient.Builder enableVerifiedTls12(OkHttpClient.Builder client, @Nullable Context context) {
        try {
            X509TrustManager compositeTm = buildVerifiedTrustManager(context);
            TLSSocketFactory tlsSocketFactory = new TLSSocketFactory(compositeTm);
            client.sslSocketFactory(tlsSocketFactory, compositeTm);
            applyConnectionSpecs(client, false);
        } catch (Exception exc) {
            Log.e(TAG, "enableVerifiedTls12 failed", exc);
        }
        return client;
    }

    private static void applyConnectionSpecs(OkHttpClient.Builder client, boolean allowCleartext) {
        ConnectionSpec modern = new ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
                .allEnabledTlsVersions()
                .allEnabledCipherSuites()
                .build();
        List<ConnectionSpec> specs = new ArrayList<>();
        specs.add(modern);
        specs.add(ConnectionSpec.COMPATIBLE_TLS);
        if (allowCleartext) {
            specs.add(ConnectionSpec.CLEARTEXT);
        }
        client.connectionSpecs(specs);
    }

    private static X509TrustManager buildVerifiedTrustManager(@Nullable Context context) throws Exception {
        final X509TrustManager systemTm = createTrustManagerForKeyStore(null);
        final X509TrustManager bundledTm = loadBundledRootCaTrustManager(context);
        if (bundledTm == null) {
            return systemTm;
        }
        return new CompositeX509TrustManager(systemTm, bundledTm);
    }

    private static X509TrustManager createTrustManagerForKeyStore(@Nullable KeyStore keyStore) throws Exception {
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(keyStore);
        for (TrustManager tm : tmf.getTrustManagers()) {
            if (tm instanceof X509TrustManager) {
                return (X509TrustManager) tm;
            }
        }
        throw new IllegalStateException("No X509TrustManager found");
    }

    @Nullable
    private static X509TrustManager loadBundledRootCaTrustManager(@Nullable Context context) {
        if (context == null) {
            return null;
        }
        try (InputStream is = context.getApplicationContext().getResources().openRawResource(R.raw.ota_root_cas)) {
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            Collection<? extends Certificate> certs = cf.generateCertificates(is);
            if (certs == null || certs.isEmpty()) {
                return null;
            }
            KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
            ks.load(null, null);
            int idx = 0;
            for (Certificate cert : certs) {
                ks.setCertificateEntry("ota_ca_" + (idx++), cert);
            }
            Log.i(TAG, "Loaded " + idx + " bundled OTA Root CAs for verified HTTPS on Android 4.4+");
            return createTrustManagerForKeyStore(ks);
        } catch (Throwable t) {
            Log.w(TAG, "Failed to load bundled OTA Root CAs: " + t.getMessage());
            return null;
        }
    }

    private static final class CompositeX509TrustManager implements X509TrustManager {
        private final X509TrustManager primary;
        private final X509TrustManager secondary;
        private final X509Certificate[] mergedIssuers;

        CompositeX509TrustManager(X509TrustManager primary, X509TrustManager secondary) {
            this.primary = primary;
            this.secondary = secondary;
            List<X509Certificate> issuers = new ArrayList<>();
            if (primary.getAcceptedIssuers() != null) {
                issuers.addAll(Arrays.asList(primary.getAcceptedIssuers()));
            }
            if (secondary.getAcceptedIssuers() != null) {
                issuers.addAll(Arrays.asList(secondary.getAcceptedIssuers()));
            }
            this.mergedIssuers = issuers.toArray(new X509Certificate[0]);
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            try {
                primary.checkClientTrusted(chain, authType);
            } catch (CertificateException firstErr) {
                secondary.checkClientTrusted(chain, authType);
            }
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            try {
                primary.checkServerTrusted(chain, authType);
            } catch (CertificateException firstErr) {
                secondary.checkServerTrusted(chain, authType);
            }
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return mergedIssuers.clone();
        }
    }

    @Override
    public String[] getDefaultCipherSuites() {
        return internalSSLSocketFactory.getDefaultCipherSuites();
    }

    @Override
    public String[] getSupportedCipherSuites() {
        return internalSSLSocketFactory.getSupportedCipherSuites();
    }

    @Override
    public Socket createSocket() throws IOException {
        return enableTLSOnSocket(internalSSLSocketFactory.createSocket(), null);
    }

    @Override
    public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
        return enableTLSOnSocket(internalSSLSocketFactory.createSocket(s, host, port, autoClose), host);
    }

    @Override
    public Socket createSocket(String host, int port) throws IOException, UnknownHostException {
        return enableTLSOnSocket(internalSSLSocketFactory.createSocket(host, port), host);
    }

    @Override
    public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException, UnknownHostException {
        return enableTLSOnSocket(internalSSLSocketFactory.createSocket(host, port, localHost, localPort), host);
    }

    @Override
    public Socket createSocket(InetAddress host, int port) throws IOException {
        return enableTLSOnSocket(internalSSLSocketFactory.createSocket(host, port), null);
    }

    @Override
    public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
        return enableTLSOnSocket(internalSSLSocketFactory.createSocket(address, port, localAddress, localPort), null);
    }

    private Socket enableTLSOnSocket(Socket socket, @Nullable String host) {
        if (socket instanceof SSLSocket) {
            SSLSocket ssl = (SSLSocket) socket;
            if (host != null && !host.isEmpty()) {
                try {
                    java.lang.reflect.Method setHostname = ssl.getClass().getMethod("setHostname", String.class);
                    setHostname.invoke(ssl, host);
                } catch (Exception ignored) {
                }
            }
            try {
                String[] supportedProtocols = ssl.getSupportedProtocols();
                if (supportedProtocols != null && supportedProtocols.length > 0) {
                    List<String> enabled = new ArrayList<>();
                    for (String p : supportedProtocols) {
                        if ("TLSv1.3".equals(p) || "TLSv1.2".equals(p)
                                || "TLSv1.1".equals(p) || "TLSv1".equals(p)) {
                            enabled.add(p);
                        }
                    }
                    if (!enabled.isEmpty()) {
                        ssl.setEnabledProtocols(enabled.toArray(new String[0]));
                    }
                }
            } catch (Exception ignored) {
            }
            try {
                String[] supported = ssl.getSupportedCipherSuites();
                if (supported != null && supported.length > 0) {
                    List<String> filtered = new ArrayList<>(supported.length);
                    for (String cipher : supported) {
                        if (!cipher.contains("SCSV")
                                && !cipher.contains("_NULL_")
                                && !cipher.contains("_anon_")
                                && !cipher.contains("EXPORT")) {
                            filtered.add(cipher);
                        }
                    }
                    if (!filtered.isEmpty()) {
                        ssl.setEnabledCipherSuites(filtered.toArray(new String[0]));
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return socket;
    }
}
