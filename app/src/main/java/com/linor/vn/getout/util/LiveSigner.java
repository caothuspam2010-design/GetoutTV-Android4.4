package com.linor.vn.getout.util;

import java.net.URI;
import java.security.MessageDigest;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class LiveSigner {

    private static final byte[] HMAC_KEY = new byte[] {
            (byte) 41, (byte) -35, (byte) -47, (byte) 124, (byte) 110, (byte) 63, (byte) -81, (byte) -76,
            (byte) -121, (byte) 2, (byte) 63, (byte) 63, (byte) 14, (byte) -57, (byte) 60, (byte) 44,
            (byte) 17, (byte) -29, (byte) -92, (byte) 65, (byte) -18, (byte) 117, (byte) 104, (byte) 47,
            (byte) 1, (byte) 18, (byte) -63, (byte) 73, (byte) -71, (byte) 18, (byte) -105, (byte) 56
    };

    public static String signUrl(String url) {
        if (url == null || !url.contains("launchpad2.app") || !url.contains("/live/")) {
            return url;
        }

        try {
            long timestamp = System.currentTimeMillis() / 1000L;
            String cleanUrl = url;
            if (cleanUrl.contains("?")) {
                cleanUrl = cleanUrl.substring(0, cleanUrl.indexOf('?'));
            }
            if (cleanUrl.contains("#")) {
                cleanUrl = cleanUrl.substring(0, cleanUrl.indexOf('#'));
            }

            URI uri = new URI(cleanUrl);
            String path = uri.getRawPath();
            if (path == null) {
                path = "";
            }

            int liveIdx = path.indexOf("/live/");
            String relPath = liveIdx >= 0 ? path.substring(liveIdx + "/live/".length()) : path;

            String message = relPath + "|" + timestamp + "|";
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(HMAC_KEY, "HmacSHA256"));
            byte[] hash = mac.doFinal(message.getBytes("UTF-8"));

            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format(Locale.ROOT, "%02x", b));
            }
            String signature = sb.toString();

            return cleanUrl + "?k=1&t=" + timestamp + "&s=" + signature;
        } catch (Exception e) {
            e.printStackTrace();
            return url;
        }
    }
}
