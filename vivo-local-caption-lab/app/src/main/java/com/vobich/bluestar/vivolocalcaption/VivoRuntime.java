package com.vobich.bluestar.vivolocalcaption;

import android.content.Context;
import android.net.Uri;
import dalvik.system.DexClassLoader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class VivoRuntime {
    private final Context context;
    private File originalApk;
    private File nativeDir;
    private DexClassLoader classLoader;

    VivoRuntime(Context context) {
        this.context = context.getApplicationContext();
    }

    synchronized void importApk(Uri uri) throws Exception {
        File root = new File(context.getFilesDir(), "vivo-runtime");
        if (!root.exists() && !root.mkdirs()) throw new IllegalStateException("无法创建运行目录");
        File target = new File(root, "vivo-visionaid-original.apk");
        try (InputStream in = context.getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(target)) {
            if (in == null) throw new IllegalStateException("无法读取所选 APK");
            byte[] buffer = new byte[1024 * 1024];
            int n;
            long total = 0;
            while ((n = in.read(buffer)) >= 0) {
                if (n == 0) continue;
                total += n;
                if (total > 250L * 1024L * 1024L) throw new IllegalStateException("APK 文件超过 250MB");
                out.write(buffer, 0, n);
            }
        }
        if (!target.setReadOnly()) throw new IllegalStateException("无法将动态加载的 APK 设置为只读");
        this.originalApk = target;
        extractNativeLibraries();
        File optimized = new File(root, "dex-opt");
        if (!optimized.exists() && !optimized.mkdirs()) throw new IllegalStateException("无法创建 DEX 优化目录");
        this.classLoader = new DexClassLoader(
                target.getAbsolutePath(),
                optimized.getAbsolutePath(),
                nativeDir.getAbsolutePath(),
                context.getClassLoader()
        );
    }

    private void extractNativeLibraries() throws Exception {
        String abi = "arm64-v8a";
        boolean found = false;
        try (ZipFile zip = new ZipFile(originalApk)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.getName().startsWith("lib/" + abi + "/") && entry.getName().endsWith(".so")) {
                    found = true;
                    break;
                }
            }
            if (!found) throw new IllegalStateException("原始 APK 没有 arm64-v8a 原生库");
            File root = new File(context.getFilesDir(), "vivo-runtime");
            nativeDir = new File(root, "native");
            if (!nativeDir.exists() && !nativeDir.mkdirs()) throw new IllegalStateException("无法创建 native 目录");
            entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String prefix = "lib/" + abi + "/";
                if (!entry.getName().startsWith(prefix) || !entry.getName().endsWith(".so")) continue;
                String name = entry.getName().substring(prefix.length());
                File outFile = new File(nativeDir, name);
                try (InputStream in = zip.getInputStream(entry);
                     FileOutputStream out = new FileOutputStream(outFile)) {
                    byte[] buffer = new byte[256 * 1024];
                    int n;
                    while ((n = in.read(buffer)) >= 0) {
                        if (n > 0) out.write(buffer, 0, n);
                    }
                }
                outFile.setReadable(true, true);
                outFile.setExecutable(true, true);
            }
        }
    }

    synchronized String probeNativeSdk() throws Exception {
        if (classLoader == null) throw new IllegalStateException("请先导入 vivo 看见原始 APK");
        Class<?> helper = classLoader.loadClass("LU5.b");
        int platform = ((Number) helper.getMethod("k").invoke(null)).intValue();
        Class<?> imageCaption = classLoader.loadClass("com.vivo.vag.imagecaption.ImageCaption");
        int support = ((Number) imageCaption.getMethod("vivoAIVcaIsSupportPlatform", int.class)
                .invoke(null, platform)).intValue();
        long handle = ((Number) imageCaption.getMethod("vivoAIVcaCreate").invoke(null)).longValue();
        long released = -1L;
        if (handle != 0L) {
            released = ((Number) imageCaption.getMethod("vivoAIVcaRelease", long.class)
                    .invoke(null, handle)).longValue();
        }
        return "原生 SDK 加载成功\n"
                + "设备平台枚举值：" + platform + "\n"
                + "ImageCaption 平台支持返回值：" + support + "\n"
                + "创建句柄：" + handle + "\n"
                + "释放句柄返回值：" + released + "\n"
                + "Native 库目录：" + nativeDir.getAbsolutePath();
    }

    synchronized ClassLoader getClassLoader() {
        if (classLoader == null) throw new IllegalStateException("请先导入 vivo 看见原始 APK");
        return classLoader;
    }

    synchronized File getOriginalApk() {
        return originalApk;
    }

    synchronized File getModelRoot() {
        File root = new File(context.getFilesDir(), "vivo-local-model");
        if (!root.exists()) root.mkdirs();
        return root;
    }
}
