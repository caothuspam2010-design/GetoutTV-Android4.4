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
import java.security.cert.CertPath;
import java.security.cert.CertPathValidator;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateFactory;
import java.security.cert.CertificateNotYetValidException;
import java.security.cert.PKIXParameters;
import java.security.cert.TrustAnchor;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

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
 * - enableVerifiedTls12(): strict cryptographic certificate chain & hostname verification using
 *   Android system Root CAs + bundled modern Root CAs (ISRG Root X1, Sectigo E46/R46, DigiCert G2...).
 *   Also tolerates Android TV box wall-clock drift (e.g. dead CMOS battery / unsynced NTP) by
 *   validating the full PKIX signature chain against the bundled Root CAs at the leaf's validity window.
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
     * Validates cryptographic chain against System CAs and bundled modern Root CAs while preserving
     * OkHttp's strict default hostname verifier (no TrustAll, no cleartext).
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
        final List<X509Certificate> bundledCerts = loadBundledRootCaCerts(context);
        if (bundledCerts.isEmpty()) {
            return systemTm;
        }
        KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        int idx = 0;
        for (X509Certificate cert : bundledCerts) {
            ks.setCertificateEntry("ota_ca_" + (idx++), cert);
        }
        X509TrustManager bundledTm = createTrustManagerForKeyStore(ks);
        Log.i(TAG, "Loaded " + bundledCerts.size() + " bundled OTA Root CAs for verified HTTPS on Android 4.4+");
        return new CompositeX509TrustManager(systemTm, bundledTm, bundledCerts);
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

    private static List<X509Certificate> loadBundledRootCaCerts(@Nullable Context context) {
        List<X509Certificate> result = new ArrayList<>();
        if (context == null) {
            return result;
        }
        try (InputStream is = context.getApplicationContext().getResources().openRawResource(R.raw.ota_root_cas)) {
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            Collection<? extends Certificate> certs = cf.generateCertificates(is);
            if (certs != null) {
                for (Certificate cert : certs) {
                    if (cert instanceof X509Certificate) {
                        result.add((X509Certificate) cert);
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to load bundled OTA Root CAs: " + t.getMessage());
        }
        return result;
    }

    private static final class CompositeX509TrustManager implements X509TrustManager {
        private final X509TrustManager primary;
        private final X509TrustManager secondary;
        private final Set<TrustAnchor> bundledAnchors;
        private final X509Certificate[] mergedIssuers;

        CompositeX509TrustManager(X509TrustManager primary,
                                  X509TrustManager secondary,
                                  List<X509Certificate> bundledCerts) {
            this.primary = primary;
            this.secondary = secondary;
            this.bundledAnchors = new HashSet<>();
            for (X509Certificate cert : bundledCerts) {
                this.bundledAnchors.add(new TrustAnchor(cert, null));
            }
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
                return;
            } catch (CertificateException ignoredPrimary) {
            }

            try {
                secondary.checkServerTrusted(chain, authType);
                return;
            } catch (CertificateException secondaryErr) {
                // On Android TV 4.4 boxes with drifted wall clocks (unsynced NTP / dead CMOS battery),
                // certificates can fail with NotYetValid/Expired even when cryptographically valid under our pinned Root CAs.
                if (chain != null && chain.length > 0 && isClockDriftException(secondaryErr)) {
                    try {
                        verifyPkixChainAtLeafValidity(chain, bundledAnchors);
                        Log.w(TAG, "Device clock drift detected; verified cryptographic PKIX chain against bundled Root CAs");
                        return;
                    } catch (Exception pkixErr) {
                        Log.e(TAG, "Clock-drift PKIX verification rejected untrusted chain: " + pkixErr.getMessage());
                    }
                }
                throw secondaryErr;
            }
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return mergedIssuers.clone();
        }
    }

    /**
     * Verifies full cryptographic X.509 PKIX signature chain against pinned TrustAnchors at a timestamp
     * inside the leaf certificate's own validity window (protects against untrusted/MITM certs even if TV clock is off).
     */
    static void verifyPkixChainAtLeafValidity(X509Certificate[] chain, Set<TrustAnchor> anchors) throws Exception {
        if (chain == null || chain.length == 0 || anchors == null || anchors.isEmpty()) {
            throw new CertificateException("Empty certificate chain or trust anchors");
        }
        Date leafStart = chain[0].getNotBefore();
        Date leafEnd = chain[0].getNotAfter();
        if (leafStart == null || leafEnd == null || leafEnd.before(leafStart)) {
            throw new CertificateException("Malformed leaf certificate validity window");
        }
        long midMillis = leafStart.getTime() + ((leafEnd.getTime() - leafStart.getTime()) / 2L);
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        CertPath certPath = cf.generateCertPath(Arrays.asList(chain));
        PKIXParameters params = new PKIXParameters(anchors);
        params.setRevocationEnabled(false);
        params.setDate(new Date(midMillis));
        CertPathValidator validator = CertPathValidator.getInstance("PKIX");
        validator.validate(certPath, params);
    }

    private static boolean isClockDriftException(Throwable err) {
        Throwable cur = err;
        int depth = 0;
        while (cur != null && depth < 10) {
            if (cur instanceof CertificateNotYetValidException || cur instanceof CertificateExpiredException) {
                return true;
            }
            String msg = cur.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase(java.util.Locale.ROOT);
                if (lower.contains("not yet valid") || lower.contains("not valid until")
                        || lower.contains("expired") || lower.contains("timestamp")) {
                    return true;
                }
            }
            if (cur.getCause() == cur) break;
            cur = cur.getCause();
            depth++;
        }
        return false;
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
