package com.linor.vn.getout.update;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import com.linor.vn.getout.BuildConfig;
import com.linor.vn.getout.network.ApiClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Verified GitHub OTA Auto-Updater compatible with Android TV 4.4 KitKat (API 19) through Android 14+.
 * Uses strict verified Conscrypt TLS (System CAs + bundled modern Root CAs) and optional SHA-256 verification.
 */
public final class AppUpdater {
    private static final String TAG = "GetoutUpdater";

    public static final String GITHUB_OWNER = "caothuspam2010-design";
    public static final String GITHUB_REPO = "GetoutTV-Android4.4";
    public static final String GITHUB_REPO_URL = "https://github.com/" + GITHUB_OWNER + "/" + GITHUB_REPO;

    private static final String VERSION_JSON_RAW_URL =
            "https://raw.githubusercontent.com/" + GITHUB_OWNER + "/" + GITHUB_REPO + "/main/version.json";
    private static final String VERSION_JSON_CDN_URL =
            "https://cdn.jsdelivr.net/gh/" + GITHUB_OWNER + "/" + GITHUB_REPO + "@main/version.json";
    private static final String GITHUB_LATEST_RELEASE_API =
            "https://api.github.com/repos/" + GITHUB_OWNER + "/" + GITHUB_REPO + "/releases/latest";

    private static final String USER_AGENT = "GetoutTV/" + BuildConfig.VERSION_NAME + " (Android)";
    private static final long MIN_VALID_APK_BYTES = 512 * 1024L;

    public static final class UpdateInfo {
        public final int versionCode;
        @NonNull
        public final String versionName;
        @NonNull
        public final String apkUrl;
        @NonNull
        public final String changelog;
        public final boolean forceUpdate;
        @NonNull
        public final String sha256;

        public UpdateInfo(
                int versionCode,
                @NonNull String versionName,
                @NonNull String apkUrl,
                @NonNull String changelog,
                boolean forceUpdate) {
            this(versionCode, versionName, apkUrl, changelog, forceUpdate, "");
        }

        public UpdateInfo(
                int versionCode,
                @NonNull String versionName,
                @NonNull String apkUrl,
                @NonNull String changelog,
                boolean forceUpdate,
                @NonNull String sha256) {
            this.versionCode = versionCode;
            this.versionName = versionName;
            this.apkUrl = apkUrl;
            this.changelog = changelog;
            this.forceUpdate = forceUpdate;
            this.sha256 = sha256.trim().toLowerCase(Locale.ROOT);
        }

        public boolean isNewerThan(int currentVersionCode, @Nullable String currentVersionName) {
            if (versionCode > 0) {
                return versionCode > currentVersionCode;
            }
            return compareSemVer(versionName, currentVersionName) > 0;
        }
    }

    public interface CheckCallback {
        void onResult(@NonNull UpdateInfo info);
        void onError(@NonNull String message);
    }

    public interface DownloadCallback {
        void onProgress(long downloadedBytes, long totalBytes);
        void onSuccess(@NonNull File apkFile);
        void onError(@NonNull String message);
    }

    private final ExecutorService executor;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile AtomicBoolean downloadCancelFlag;
    private volatile Future<?> downloadFuture;

    public AppUpdater() {
        this.executor = Executors.newSingleThreadExecutor(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "GetoutUpdater");
                t.setDaemon(true);
                return t;
            }
        });
    }

    public void checkForUpdate(@NonNull final CheckCallback callback) {
        executor.submit(new Runnable() {
            @Override
            public void run() {
                String lastError = "Không thể kết nối tới GitHub";
                long ts = System.currentTimeMillis();

                // 1. Primary: raw.githubusercontent.com/main/version.json (verified TLS + cache-busted)
                try {
                    String json = fetchTextVerified(VERSION_JSON_RAW_URL + "?t=" + ts);
                    UpdateInfo info = parseVersionJson(json);
                    if (info != null) {
                        postCheckResult(callback, info);
                        return;
                    }
                } catch (Exception e) {
                    lastError = describeException(e);
                    Log.w(TAG, "Raw version.json check failed: " + lastError);
                }

                // 2. Fallback CDN: jsDelivr mirror of version.json
                try {
                    String json = fetchTextVerified(VERSION_JSON_CDN_URL);
                    UpdateInfo info = parseVersionJson(json);
                    if (info != null) {
                        postCheckResult(callback, info);
                        return;
                    }
                } catch (Exception e) {
                    lastError = describeException(e);
                    Log.w(TAG, "jsDelivr version.json check failed: " + lastError);
                }

                // 3. Fallback: GitHub Releases latest API
                try {
                    String json = fetchTextVerified(GITHUB_LATEST_RELEASE_API);
                    UpdateInfo info = parseGitHubReleaseJson(json);
                    if (info != null) {
                        postCheckResult(callback, info);
                        return;
                    }
                } catch (Exception e) {
                    lastError = describeException(e);
                    Log.w(TAG, "GitHub Release API check failed: " + lastError);
                }

                postCheckError(callback, lastError);
            }
        });
    }

    public void downloadApk(
            @NonNull Context context,
            @NonNull final String apkUrl,
            @NonNull final DownloadCallback callback) {
        downloadApk(context, apkUrl, "", callback);
    }

    public void downloadApk(
            @NonNull Context context,
            @NonNull final String apkUrl,
            @Nullable final String expectedSha256,
            @NonNull final DownloadCallback callback) {
        cancelDownload();
        final AtomicBoolean cancelFlag = new AtomicBoolean(false);
        downloadCancelFlag = cancelFlag;
        final Context appContext = context.getApplicationContext();

        downloadFuture = executor.submit(new Runnable() {
            @Override
            public void run() {
                File partFile = null;
                try {
                    if (!apkUrl.startsWith("https://")) {
                        throw new IOException("Chỉ cho phép tải bản cập nhật qua HTTPS an toàn");
                    }

                    File dir = resolveUpdatesDir(appContext);
                    if (!dir.exists() && !dir.mkdirs()) {
                        throw new IOException("Không tạo được thư mục tải bản cập nhật");
                    }
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
                        //noinspection ResultOfMethodCallIgnored
                        dir.setExecutable(true, false);
                        //noinspection ResultOfMethodCallIgnored
                        dir.setReadable(true, false);
                    }

                    File finalFile = new File(dir, "GetOutTV-update.apk");
                    partFile = new File(dir, "GetOutTV-update.apk.part");
                    if (partFile.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        partFile.delete();
                    }

                    IOException lastIo = null;
                    boolean ok = false;
                    for (int attempt = 0; attempt < 2 && !ok; attempt++) {
                        if (cancelFlag.get()) return;
                        OkHttpClient baseClient = (attempt == 0)
                                ? ApiClient.getSecureOkHttpClient()
                                : ApiClient.getSecureFallbackOkHttpClient();
                        OkHttpClient dlClient = baseClient.newBuilder()
                                .connectTimeout(15, TimeUnit.SECONDS)
                                .readTimeout(45, TimeUnit.SECONDS)
                                .followRedirects(true)
                                .followSslRedirects(true)
                                .build();

                        Request req = new Request.Builder()
                                .url(apkUrl)
                                .header("User-Agent", USER_AGENT)
                                .header("Accept", "*/*")
                                .build();

                        try (Response resp = dlClient.newCall(req).execute()) {
                            if (!resp.isSuccessful() || resp.body() == null) {
                                lastIo = new IOException("HTTP " + resp.code());
                                continue;
                            }
                            ResponseBody body = resp.body();
                            long totalBytes = body.contentLength();
                            long downloaded = 0L;
                            long lastReportMs = 0L;
                            byte[] buf = new byte[16 * 1024];

                            try (InputStream is = body.byteStream();
                                 FileOutputStream fos = new FileOutputStream(partFile)) {
                                int n;
                                while ((n = is.read(buf)) != -1) {
                                    if (cancelFlag.get()) {
                                        return;
                                    }
                                    fos.write(buf, 0, n);
                                    downloaded += n;
                                    long now = System.currentTimeMillis();
                                    if (now - lastReportMs >= 150L) {
                                        lastReportMs = now;
                                        postProgress(callback, downloaded, totalBytes, cancelFlag);
                                    }
                                }
                                fos.flush();
                            }

                            if (cancelFlag.get()) return;
                            if (totalBytes > 0 && downloaded < totalBytes) {
                                lastIo = new IOException("Tải chưa hoàn tất (" + downloaded + "/" + totalBytes + ")");
                                continue;
                            }
                            if (!verifyDownloadedApk(appContext, partFile)) {
                                lastIo = new IOException("File APK tải về bị lỗi hoặc sai gói ứng dụng");
                                continue;
                            }
                            if (expectedSha256 != null && !expectedSha256.trim().isEmpty()) {
                                String actualSha = computeFileSha256(partFile);
                                if (!matchesExpectedSha256(actualSha, expectedSha256)) {
                                    Log.e(TAG, "APK SHA-256 mismatch! expected=" + expectedSha256 + " actual=" + actualSha);
                                    lastIo = new IOException("Mã kiểm tra SHA-256 không khớp (file APK có thể bị lỗi/giả mạo)");
                                    continue;
                                }
                                Log.i(TAG, "APK SHA-256 verified: " + actualSha);
                            }

                            if (finalFile.exists()) {
                                //noinspection ResultOfMethodCallIgnored
                                finalFile.delete();
                            }
                            if (!partFile.renameTo(finalFile)) {
                                throw new IOException("Không thể lưu file APK cập nhật");
                            }
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
                                //noinspection ResultOfMethodCallIgnored
                                finalFile.setReadable(true, false);
                            }

                            final long finalSize = downloaded;
                            final long finalTotal = totalBytes > 0 ? totalBytes : finalSize;
                            ok = true;
                            mainHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (!cancelFlag.get()) {
                                        callback.onProgress(finalSize, finalTotal);
                                        callback.onSuccess(finalFile);
                                    }
                                }
                            });
                        } catch (IOException ioe) {
                            lastIo = ioe;
                            Log.w(TAG, "Verified APK download attempt " + (attempt + 1) + " failed: " + ioe.getMessage());
                        }
                    }

                    if (!ok && !cancelFlag.get()) {
                        if (partFile.exists()) {
                            //noinspection ResultOfMethodCallIgnored
                            partFile.delete();
                        }
                        postDownloadError(callback,
                                lastIo != null ? describeException(lastIo) : "Tải file APK thất bại",
                                cancelFlag);
                    }
                } catch (Exception e) {
                    if (partFile != null && partFile.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        partFile.delete();
                    }
                    if (!cancelFlag.get()) {
                        postDownloadError(callback, describeException(e), cancelFlag);
                    }
                }
            }
        });
    }

    public void cancelDownload() {
        if (downloadCancelFlag != null) {
            downloadCancelFlag.set(true);
        }
        if (downloadFuture != null) {
            downloadFuture.cancel(true);
        }
    }

    public void shutdown() {
        cancelDownload();
        executor.shutdownNow();
        mainHandler.removeCallbacksAndMessages(null);
    }

    public static boolean installApk(@NonNull Activity activity, @NonNull File apkFile) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!activity.getPackageManager().canRequestPackageInstalls()) {
                Intent permIntent = new Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName()));
                permIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                activity.startActivity(permIntent);
                return false;
            }
        }

        Uri apkUri;
        Intent intent = new Intent(Intent.ACTION_VIEW);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            apkUri = FileProvider.getUriForFile(
                    activity,
                    BuildConfig.APPLICATION_ID + ".fileprovider",
                    apkFile);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } else {
            //noinspection ResultOfMethodCallIgnored
            apkFile.setReadable(true, false);
            apkUri = Uri.fromFile(apkFile);
        }
        intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        activity.startActivity(intent);
        return true;
    }

    @Nullable
    public static UpdateInfo parseVersionJson(@Nullable String jsonText) {
        if (jsonText == null || jsonText.trim().isEmpty()) {
            return null;
        }
        try {
            String clean = jsonText.trim();
            if (clean.startsWith("\uFEFF")) {
                clean = clean.substring(1).trim();
            }
            JSONObject obj = new JSONObject(clean);
            int versionCode = obj.optInt("versionCode", -1);
            String versionName = obj.optString("versionName", "").trim();
            String apkUrl = obj.optString("apkUrl", "").trim();
            String changelog = obj.optString("changelog", "").trim();
            boolean forceUpdate = obj.optBoolean("forceUpdate", false);
            String sha256 = obj.optString("sha256", "").trim();
            if (versionCode <= 0 || versionName.isEmpty() || apkUrl.isEmpty()) {
                return null;
            }
            return new UpdateInfo(versionCode, versionName, apkUrl, changelog, forceUpdate, sha256);
        } catch (Exception e) {
            return null;
        }
    }

    @Nullable
    public static UpdateInfo parseGitHubReleaseJson(@Nullable String jsonText) {
        if (jsonText == null || jsonText.trim().isEmpty()) {
            return null;
        }
        try {
            JSONObject obj = new JSONObject(jsonText.trim());
            String tag = obj.optString("tag_name", "").trim();
            String body = obj.optString("body", "").trim();
            String apkUrl = "";
            JSONArray assets = obj.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject asset = assets.optJSONObject(i);
                    if (asset == null) continue;
                    String name = asset.optString("name", "").toLowerCase(Locale.ROOT);
                    String dl = asset.optString("browser_download_url", "").trim();
                    if (name.endsWith(".apk") && !dl.isEmpty()) {
                        apkUrl = dl;
                        break;
                    }
                }
            }
            if (tag.isEmpty() || apkUrl.isEmpty()) {
                return null;
            }
            String cleanVer = tag.startsWith("v") || tag.startsWith("V") ? tag.substring(1) : tag;
            return new UpdateInfo(0, cleanVer, apkUrl, body, false, "");
        } catch (Exception e) {
            return null;
        }
    }

    @NonNull
    public static String computeFileSha256(@NonNull File file) throws IOException {
        try (FileInputStream fis = new FileInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = fis.read(buf)) != -1) {
                md.update(buf, 0, n);
            }
            byte[] digest = md.digest();
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            }
            return sb.toString();
        } catch (IOException ioe) {
            throw ioe;
        } catch (Exception e) {
            throw new IOException("Không tính được SHA-256", e);
        }
    }

    public static boolean matchesExpectedSha256(@Nullable String actualHex, @Nullable String expectedHex) {
        if (expectedHex == null || expectedHex.trim().isEmpty()) {
            return true;
        }
        if (actualHex == null || actualHex.trim().isEmpty()) {
            return false;
        }
        return actualHex.trim().equalsIgnoreCase(expectedHex.trim());
    }

    static int compareSemVer(@Nullable String remote, @Nullable String current) {
        int[] r = parseSemVerParts(remote);
        int[] c = parseSemVerParts(current);
        for (int i = 0; i < 3; i++) {
            if (r[i] != c[i]) {
                return Integer.compare(r[i], c[i]);
            }
        }
        return 0;
    }

    private static int[] parseSemVerParts(@Nullable String v) {
        int[] parts = new int[]{0, 0, 0};
        if (v == null) return parts;
        String clean = v.trim();
        if (clean.startsWith("v") || clean.startsWith("V")) {
            clean = clean.substring(1);
        }
        int dash = clean.indexOf('-');
        if (dash >= 0) {
            clean = clean.substring(0, dash);
        }
        String[] segs = clean.split("\\.");
        for (int i = 0; i < Math.min(3, segs.length); i++) {
            try {
                parts[i] = Integer.parseInt(segs[i].replaceAll("[^0-9]", ""));
            } catch (Exception ignored) {
            }
        }
        return parts;
    }

    private String fetchTextVerified(String url) throws IOException {
        IOException lastIo = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            OkHttpClient base = (attempt == 0)
                    ? ApiClient.getSecureOkHttpClient()
                    : ApiClient.getSecureFallbackOkHttpClient();
            OkHttpClient client = base.newBuilder()
                    .connectTimeout(8, TimeUnit.SECONDS)
                    .readTimeout(12, TimeUnit.SECONDS)
                    .build();
            Request req = new Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .header("Cache-Control", "no-cache")
                    .header("Accept", "application/json")
                    .build();
            try (Response resp = client.newCall(req).execute()) {
                if (resp.isSuccessful() && resp.body() != null) {
                    return resp.body().string();
                }
                lastIo = new IOException("HTTP " + resp.code());
            } catch (IOException ioe) {
                lastIo = ioe;
            }
        }
        throw (lastIo != null) ? lastIo : new IOException("Không tải được thông tin phiên bản");
    }

    private static boolean verifyDownloadedApk(Context context, File file) {
        if (file == null || !file.exists() || file.length() < MIN_VALID_APK_BYTES) {
            return false;
        }
        byte[] header = new byte[4];
        try (FileInputStream fis = new FileInputStream(file)) {
            if (fis.read(header) != 4
                    || header[0] != 0x50 || header[1] != 0x4B
                    || header[2] != 0x03 || header[3] != 0x04) {
                return false;
            }
        } catch (IOException e) {
            return false;
        }
        try {
            PackageManager pm = context.getPackageManager();
            PackageInfo info = pm.getPackageArchiveInfo(file.getAbsolutePath(), 0);
            return info != null && context.getPackageName().equals(info.packageName);
        } catch (Throwable ignored) {
            return true;
        }
    }

    @NonNull
    private static File resolveUpdatesDir(@NonNull Context context) {
        File ext = context.getExternalFilesDir("updates");
        if (ext != null) {
            return ext;
        }
        return new File(context.getCacheDir(), "updates");
    }

    private static String describeException(Throwable e) {
        if (e == null) return "Lỗi không xác định";
        String msg = e.getMessage();
        return (msg != null && !msg.trim().isEmpty()) ? msg : e.getClass().getSimpleName();
    }

    private void postCheckResult(final CheckCallback callback, final UpdateInfo info) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                callback.onResult(info);
            }
        });
    }

    private void postCheckError(final CheckCallback callback, final String message) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                callback.onError(message);
            }
        });
    }

    private void postProgress(final DownloadCallback callback, final long dl, final long total, final AtomicBoolean cancelFlag) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!cancelFlag.get()) {
                    callback.onProgress(dl, total);
                }
            }
        });
    }

    private void postDownloadError(final DownloadCallback callback, final String message, final AtomicBoolean cancelFlag) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!cancelFlag.get()) {
                    callback.onError(message);
                }
            }
        });
    }
}
