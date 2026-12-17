package com.linor.vn.getout.ui;

import android.app.Activity;
import android.content.DialogInterface;
import android.os.Build;
import android.util.Log;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;

import com.linor.vn.getout.BuildConfig;
import com.linor.vn.getout.R;
import com.linor.vn.getout.update.AppUpdater;
import com.linor.vn.getout.util.AppPreferences;

import java.io.File;
import java.util.Locale;

/**
 * Encapsulates GitHub OTA update checks, SHA-256 verified APK downloads, and TV dialogs.
 */
public final class UpdateController {
    private static final String TAG = "UpdateController";

    public interface Host {
        boolean isNetworkConnected();
        boolean isPlayerOpen();
        void onUpdateBadgeChanged(boolean hasNewUpdate);
    }

    private final Activity activity;
    private final Host host;
    private final AppUpdater appUpdater;
    private AlertDialog activeUpdateDialog;
    private File pendingInstallApkFile;
    private boolean isCheckingUpdate = false;
    private int skippedUpdateVersionCode = -1;

    public UpdateController(@NonNull Activity activity, @NonNull Host host) {
        this.activity = activity;
        this.host = host;
        this.appUpdater = new AppUpdater();
    }

    public void checkForUpdate(final boolean silentAuto) {
        if (activity.isFinishing()) return;
        if (silentAuto && !AppPreferences.getInstance(activity).isAutoUpdateEnabled()) {
            return;
        }
        if (isCheckingUpdate) {
            if (!silentAuto) {
                Toast.makeText(activity, "Đang kiểm tra bản cập nhật...", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (silentAuto && !host.isNetworkConnected()) {
            return;
        }

        isCheckingUpdate = true;
        if (!silentAuto) {
            showCheckingUpdateDialog();
        }

        appUpdater.checkForUpdate(new AppUpdater.CheckCallback() {
            @Override
            public void onResult(@NonNull AppUpdater.UpdateInfo info) {
                isCheckingUpdate = false;
                if (activity.isFinishing()) return;
                if (!silentAuto) {
                    dismissActiveDialog();
                }

                boolean hasNew = info.isNewerThan(BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME);
                host.onUpdateBadgeChanged(hasNew);

                if (hasNew) {
                    if (silentAuto) {
                        if (!info.forceUpdate && info.versionCode > 0 && info.versionCode == skippedUpdateVersionCode) {
                            return;
                        }
                        if (host.isPlayerOpen()) {
                            Toast.makeText(activity,
                                    "Có bản cập nhật mới v" + info.versionName + " — chọn mục Cập nhật để cài đặt",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        startApkDownloadAndInstall(info, true);
                    } else {
                        showUpdateAvailableDialog(info);
                    }
                } else if (!silentAuto) {
                    showUpToDateDialog(info);
                }
            }

            @Override
            public void onError(@NonNull String message) {
                isCheckingUpdate = false;
                if (activity.isFinishing()) return;
                if (!silentAuto) {
                    dismissActiveDialog();
                    AlertDialog.Builder builder = new AlertDialog.Builder(activity, R.style.Theme_Getout_Dialog);
                    builder.setTitle("Không kiểm tra được cập nhật");
                    builder.setMessage("Không thể kết nối GitHub (HTTPS xác thực) để kiểm tra phiên bản mới.\n\nChi tiết: " + message);
                    builder.setPositiveButton("Thử lại", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            checkForUpdate(false);
                        }
                    });
                    builder.setNegativeButton("Đóng", null);
                    activeUpdateDialog = builder.show();
                }
            }
        });
    }

    public void onResume() {
        if (pendingInstallApkFile != null && pendingInstallApkFile.exists()) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || activity.getPackageManager().canRequestPackageInstalls()) {
                File apk = pendingInstallApkFile;
                pendingInstallApkFile = null;
                launchApkInstaller(apk);
            }
        }
    }

    public void shutdown() {
        dismissActiveDialog();
        appUpdater.shutdown();
    }

    private void showCheckingUpdateDialog() {
        dismissActiveDialog();
        float d = activity.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding((int) (22 * d), (int) (18 * d), (int) (22 * d), (int) (18 * d));

        ProgressBar pb = new ProgressBar(activity);
        box.addView(pb, new LinearLayout.LayoutParams((int) (34 * d), (int) (34 * d)));

        TextView tv = new TextView(activity);
        tv.setText("Đang kiểm tra bản cập nhật mới từ GitHub...");
        tv.setTextColor(0xFFFFFFFF);
        tv.setTextSize(14.5f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = (int) (14 * d);
        box.addView(tv, lp);

        AlertDialog.Builder builder = new AlertDialog.Builder(activity, R.style.Theme_Getout_Dialog);
        builder.setTitle("Cập nhật Getout TV");
        builder.setView(box);
        builder.setCancelable(true);
        activeUpdateDialog = builder.show();
    }

    private void showUpdateAvailableDialog(@NonNull final AppUpdater.UpdateInfo info) {
        dismissActiveDialog();
        StringBuilder msg = new StringBuilder();
        msg.append("Phiên bản hiện tại: v").append(BuildConfig.VERSION_NAME)
                .append(" (Build ").append(BuildConfig.VERSION_CODE).append(")\n");
        msg.append("Phiên bản mới: v").append(info.versionName);
        if (info.versionCode > 0) {
            msg.append(" (Build ").append(info.versionCode).append(")");
        }
        if (!info.sha256.isEmpty()) {
            msg.append("\nBảo mật: HTTPS xác thực + kiểm tra SHA-256");
        }
        if (!info.changelog.isEmpty()) {
            msg.append("\n\nThay đổi mới:\n").append(info.changelog);
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(activity, R.style.Theme_Getout_Dialog);
        builder.setTitle("Có bản cập nhật mới!");
        builder.setMessage(msg.toString());
        builder.setCancelable(!info.forceUpdate);
        builder.setPositiveButton("Tải & Cài đặt ngay", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                startApkDownloadAndInstall(info, false);
            }
        });
        if (!info.forceUpdate) {
            builder.setNegativeButton("Để sau", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    skippedUpdateVersionCode = info.versionCode;
                }
            });
        }
        activeUpdateDialog = builder.show();
    }

    private void showUpToDateDialog(@NonNull final AppUpdater.UpdateInfo info) {
        dismissActiveDialog();
        boolean autoEnabled = AppPreferences.getInstance(activity).isAutoUpdateEnabled();
        StringBuilder msg = new StringBuilder();
        msg.append("Ứng dụng đang ở phiên bản mới nhất!\n\n");
        msg.append("• Hiện tại: v").append(BuildConfig.VERSION_NAME)
                .append(" (Build ").append(BuildConfig.VERSION_CODE).append(")\n");
        msg.append("• Trên GitHub: v").append(info.versionName);
        if (info.versionCode > 0) {
            msg.append(" (Build ").append(info.versionCode).append(")");
        }
        msg.append("\n• Bảo mật OTA: HTTPS xác thực")
                .append(!info.sha256.isEmpty() ? " + SHA-256" : "");
        msg.append("\n• Tự động cập nhật: ").append(autoEnabled ? "Đang bật" : "Đang tắt (bật lại trong Cài đặt)");
        if (!info.changelog.isEmpty()) {
            msg.append("\n\nGhi chú phiên bản:\n").append(info.changelog);
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(activity, R.style.Theme_Getout_Dialog);
        builder.setTitle("Đã là bản mới nhất");
        builder.setMessage(msg.toString());
        builder.setPositiveButton("Đóng", null);
        if (!info.apkUrl.isEmpty()) {
            builder.setNeutralButton("Tải lại & Cài lại", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    startApkDownloadAndInstall(info, false);
                }
            });
        }
        activeUpdateDialog = builder.show();
    }

    private void startApkDownloadAndInstall(@NonNull final AppUpdater.UpdateInfo info, final boolean isAuto) {
        if (activity.isFinishing()) return;
        dismissActiveDialog();

        float d = activity.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) (22 * d), (int) (14 * d), (int) (22 * d), (int) (12 * d));

        if (!info.changelog.isEmpty()) {
            TextView tvNotes = new TextView(activity);
            tvNotes.setText(info.changelog);
            tvNotes.setTextColor(0xFFCBD5E1);
            tvNotes.setTextSize(13f);
            tvNotes.setPadding(0, 0, 0, (int) (12 * d));
            box.addView(tvNotes);
        }

        final ProgressBar progressBar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setIndeterminate(true);
        progressBar.setMax(100);
        box.addView(progressBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final TextView tvProgress = new TextView(activity);
        tvProgress.setText("Đang kết nối tới GitHub Releases (HTTPS xác thực)...");
        tvProgress.setTextColor(0xFF00E5FF);
        tvProgress.setTextSize(13.5f);
        LinearLayout.LayoutParams tpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tpLp.topMargin = (int) (8 * d);
        box.addView(tvProgress, tpLp);

        AlertDialog.Builder builder = new AlertDialog.Builder(activity, R.style.Theme_Getout_Dialog);
        builder.setTitle((isAuto ? "Tự động cập nhật lên v" : "Đang tải Getout TV v") + info.versionName);
        builder.setView(box);
        builder.setCancelable(false);
        if (!info.forceUpdate) {
            builder.setNegativeButton("Hủy / Để sau", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    skippedUpdateVersionCode = info.versionCode;
                    appUpdater.cancelDownload();
                }
            });
        }
        activeUpdateDialog = builder.show();

        appUpdater.downloadApk(activity, info.apkUrl, info.sha256, new AppUpdater.DownloadCallback() {
            @Override
            public void onProgress(long downloadedBytes, long totalBytes) {
                if (activity.isFinishing()) return;
                if (totalBytes > 0) {
                    int pct = (int) Math.min(100L, (downloadedBytes * 100L) / totalBytes);
                    progressBar.setIndeterminate(false);
                    progressBar.setProgress(pct);
                    tvProgress.setText(String.format(Locale.ROOT,
                            "Đang tải: %d%% (%.1f / %.1f MB)",
                            pct, downloadedBytes / 1048576.0, totalBytes / 1048576.0));
                } else {
                    progressBar.setIndeterminate(true);
                    tvProgress.setText(String.format(Locale.ROOT,
                            "Đang tải: %.1f MB...", downloadedBytes / 1048576.0));
                }
            }

            @Override
            public void onSuccess(@NonNull File apkFile) {
                if (activity.isFinishing()) return;
                dismissActiveDialog();
                launchApkInstaller(apkFile);
            }

            @Override
            public void onError(@NonNull String message) {
                if (activity.isFinishing()) return;
                dismissActiveDialog();
                AlertDialog.Builder errBuilder = new AlertDialog.Builder(activity, R.style.Theme_Getout_Dialog);
                errBuilder.setTitle("Tải bản cập nhật thất bại");
                errBuilder.setMessage("Không thể tải hoặc xác thực file APK từ GitHub.\n\nChi tiết: " + message);
                errBuilder.setPositiveButton("Thử lại", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        startApkDownloadAndInstall(info, false);
                    }
                });
                errBuilder.setNegativeButton("Đóng", null);
                activeUpdateDialog = errBuilder.show();
            }
        });
    }

    private void launchApkInstaller(@NonNull File apkFile) {
        try {
            boolean launched = AppUpdater.installApk(activity, apkFile);
            if (!launched) {
                pendingInstallApkFile = apkFile;
                Toast.makeText(activity,
                        "Vui lòng bật cho phép cài đặt ứng dụng cho Getout TV rồi nhấn Quay lại",
                        Toast.LENGTH_LONG).show();
            } else {
                pendingInstallApkFile = null;
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to launch APK installer", e);
            Toast.makeText(activity, "Lỗi mở trình cài đặt APK: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void dismissActiveDialog() {
        if (activeUpdateDialog != null) {
            try {
                if (activeUpdateDialog.isShowing()) {
                    activeUpdateDialog.dismiss();
                }
            } catch (Exception ignored) {
            }
            activeUpdateDialog = null;
        }
    }
}
