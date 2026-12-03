package com.vobich.bluestar.vivolocalcaption;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.OutputStream;
import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int REQ_APK = 1001;
    private static final int REQ_EXPORT = 1002;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private VivoRuntime runtime;
    private ModelDownloadProbe downloader;
    private TextView status;
    private TextView logView;
    private final StringBuilder log = new StringBuilder();
    private Button probeButton;
    private Button downloadButton;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        runtime = new VivoRuntime(this);
        buildUi();
        append("BlueStar Vivo Local Caption Probe 0.0.1\n"
                + "本实验只研究 vivo 看见 APK 内的本地 ImageCaptionSDK 与本地模型包。\n"
                + "不调用云端视觉问答，不修改蓝星正式版或离线版。\n"
                + "模型下载仅用于取得本地推理权重；下载完成后，下一阶段验证离线推理。\n");
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(14), dp(14), dp(24));
        scroll.addView(root);
        setContentView(scroll);

        TextView title = new TextView(this);
        title.setText("BlueStar · vivo 本地视觉模型探测");
        title.setTextSize(22);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("ImageCaptionSDK / VCAP / 本地模型包");
        subtitle.setTextSize(14);
        root.addView(subtitle);

        status = new TextView(this);
        status.setText("请先导入之前上传的 vivo 看见原始 APK（base.apk）。");
        status.setTextSize(14);
        status.setPadding(0, dp(12), 0, dp(12));
        root.addView(status);

        root.addView(makeButton("1. 导入 vivo 看见原始 APK", this::chooseApk));
        probeButton = makeButton("2. 检查本机 ImageCaption 原生 SDK", this::probeNative);
        probeButton.setEnabled(false);
        root.addView(probeButton);
        downloadButton = makeButton("3. 获取本地视觉模型包", this::downloadModel);
        downloadButton.setEnabled(false);
        root.addView(downloadButton);
        root.addView(makeButton("4. 扫描本地模型文件", this::scanFiles));
        root.addView(makeButton("导出实验日志 TXT", this::exportLog));

        TextView logTitle = new TextView(this);
        logTitle.setText("实验日志");
        logTitle.setTextSize(18);
        logTitle.setPadding(0, dp(16), 0, dp(6));
        root.addView(logTitle);

        logView = new TextView(this);
        logView.setTextSize(12);
        logView.setTextIsSelectable(true);
        logView.setPadding(dp(8), dp(8), dp(8), dp(8));
        root.addView(logView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private Button makeButton(String text, Runnable action) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private void chooseApk() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/vnd.android.package-archive");
        startActivityForResult(intent, REQ_APK);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_APK) {
            status.setText("正在导入原始 APK 并准备本地运行环境…");
            worker.execute(() -> {
                try {
                    runtime.importApk(uri);
                    main.post(() -> {
                        status.setText("原始 APK 已导入。可以检查本地原生 SDK。");
                        probeButton.setEnabled(true);
                        downloadButton.setEnabled(true);
                        append("原始 APK 导入完成。");
                    });
                } catch (Throwable t) {
                    main.post(() -> {
                        status.setText("APK 导入失败：" + t.getMessage());
                        append("APK 导入失败：" + describe(t));
                    });
                }
            });
        } else if (requestCode == REQ_EXPORT) {
            worker.execute(() -> {
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out != null) out.write(log.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    main.post(() -> append("实验日志已导出。"));
                } catch (Throwable t) {
                    main.post(() -> append("日志导出失败：" + describe(t)));
                }
            });
        }
    }

    private void probeNative() {
        status.setText("正在加载原生 SDK 并检查设备平台…");
        worker.execute(() -> {
            try {
                String result = runtime.probeNativeSdk();
                main.post(() -> {
                    status.setText("原生 SDK 探测完成。");
                    append(result);
                });
            } catch (Throwable t) {
                main.post(() -> {
                    status.setText("原生 SDK 探测失败。");
                    append("原生 SDK 探测失败：" + describe(t));
                });
            }
        });
    }

    private void downloadModel() {
        status.setText("正在初始化 vivo 本地模型下载 SDK…");
        worker.execute(() -> {
            try {
                downloader = new ModelDownloadProbe(this, runtime, this::append);
                downloader.start();
                main.post(() -> status.setText("模型包查询/下载任务已启动，等待 SDK 回调。"));
            } catch (Throwable t) {
                main.post(() -> {
                    status.setText("本地模型包获取失败。");
                    append("模型包获取失败：" + describe(t));
                });
            }
        });
    }

    private void scanFiles() {
        File root = runtime.getModelRoot();
        StringBuilder result = new StringBuilder("模型目录：").append(root.getAbsolutePath()).append('\n');
        walk(root, result, 0);
        append(result.toString());
    }

    private void walk(File file, StringBuilder result, int depth) {
        if (file == null || !file.exists() || depth > 8) return;
        if (file.isFile()) {
            result.append(file.getAbsolutePath()).append("  ").append(file.length()).append(" bytes\n");
            return;
        }
        File[] children = file.listFiles();
        if (children == null) return;
        for (File child : children) walk(child, result, depth + 1);
    }

    private void exportLog() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TITLE, "BlueStar_Vivo_Local_Caption_Probe_0.0.1.txt");
        startActivityForResult(intent, REQ_EXPORT);
    }

    private void append(String text) {
        main.post(() -> {
            log.append("\n").append(text).append("\n");
            if (logView != null) logView.setText(log.toString());
        });
    }

    private static String describe(Throwable t) {
        Throwable current = t;
        while (current.getCause() != null) current = current.getCause();
        return current.getClass().getSimpleName() + ": " + current.getMessage();
    }

    @Override protected void onDestroy() {
        worker.shutdown();
        super.onDestroy();
    }
}
