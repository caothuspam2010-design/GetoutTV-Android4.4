package com.linor.vn.getout.network;

import android.os.Build;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.security.KeyManagementException;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.X509TrustManager;
import okhttp3.ConnectionSpec;
import okhttp3.OkHttpClient;
import okhttp3.TlsVersion;

public class TLSSocketFactory extends SSLSocketFactory {

    private final SSLSocketFactory internalSSLSocketFactory;

    public TLSSocketFactory() throws KeyManagementException, NoSuchAlgorithmException {
        SSLContext context;
        try {
            context = SSLContext.getInstance("TLS", "Conscrypt");
        } catch (Exception e) {
            context = SSLContext.getInstance("TLS");
        }
        context.init(null, new javax.net.ssl.TrustManager[]{
                new X509TrustManager() {
                    public void checkClientTrusted(java.security.cert.X509Certificate[] chain, String authType) {}
                    public void checkServerTrusted(java.security.cert.X509Certificate[] chain, String authType) {}
                    public java.security.cert.X509Certificate[] getAcceptedIssuers() {
                        return new java.security.cert.X509Certificate[]{};
                    }
                }
        }, new java.security.SecureRandom());
        internalSSLSocketFactory = context.getSocketFactory();
    }

    public static OkHttpClient.Builder enableTls12(OkHttpClient.Builder client) {
        try {
            TLSSocketFactory tlsSocketFactory = new TLSSocketFactory();
            client.sslSocketFactory(tlsSocketFactory, new X509TrustManager() {
                public void checkClientTrusted(java.security.cert.X509Certificate[] chain, String authType) {}
                public void checkServerTrusted(java.security.cert.X509Certificate[] chain, String authType) {}
                public java.security.cert.X509Certificate[] getAcceptedIssuers() {
                    return new java.security.cert.X509Certificate[]{};
                }
            });

            client.hostnameVerifier(new HostnameVerifier() {
                @Override
                public boolean verify(String hostname, SSLSession session) {
                    return true;
                }
            });

            ConnectionSpec cs = new ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
                    .allEnabledTlsVersions()
                    .allEnabledCipherSuites()
                    .build();

            List<ConnectionSpec> specs = new ArrayList<>();
            specs.add(cs);
            specs.add(ConnectionSpec.COMPATIBLE_TLS);
            specs.add(ConnectionSpec.CLEARTEXT);

            client.connectionSpecs(specs);
        } catch (Exception exc) {
            exc.printStackTrace();
        }
        return client;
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
        return enableTLSOnSocket(internalSSLSocketFactory.createSocket());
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

    private Socket enableTLSOnSocket(Socket socket) {
        return enableTLSOnSocket(socket, null);
    }

    private Socket enableTLSOnSocket(Socket socket, String host) {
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
                        // Exclude SCSV (causes inappropriate_fallback on TLS 1.3 CDNs) and weak/null ciphers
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
