package com.vobich.bluestar.vivolocalcaption;

import android.content.Context;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class ModelDownloadProbe {
    interface Logger { void log(String message); }

    private final Context context;
    private final VivoRuntime runtime;
    private final Logger logger;
    private Object helper;
    private Object queryProxy;
    private Object downloadProxy;

    ModelDownloadProbe(Context context, VivoRuntime runtime, Logger logger) {
        this.context = context.getApplicationContext();
        this.runtime = runtime;
        this.logger = logger;
    }

    void start() throws Exception {
        ClassLoader loader = runtime.getClassLoader();
        File apk = runtime.getOriginalApk();
        DexStringScanner.Credentials credentials = extractCredentials(apk);
        logger.log("已从原始 APK 的模型下载初始化方法中读取 SDK 配置；不读取设备 IMEI、序列号或 GAID。");

        Class<?> helperClass = loader.loadClass("com.vivo.modelsdk.ModelUpgradeHelper");
        Class<?> identifierClass = loader.loadClass("com.vivo.modelsdk.common.interfaces.IIdentifier");
        Object identifier = Proxy.newProxyInstance(loader, new Class<?>[]{identifierClass},
                new IdentifierHandler());
        helper = helperClass.getMethod("getInstance").invoke(null);
        Method initialize = helperClass.getMethod("initialize",
                Context.class, identifierClass, String.class, String.class);
        initialize.invoke(helper, context, identifier, credentials.appId, credentials.appKey);

        File downloadDir = new File(runtime.getModelRoot(), "download");
        if (!downloadDir.exists() && !downloadDir.mkdirs()) {
            throw new IllegalStateException("无法创建模型下载目录");
        }
        helperClass.getMethod("setDownloadPath", String.class)
                .invoke(helper, downloadDir.getAbsolutePath());
        helperClass.getMethod("registerModel", String.class)
                .invoke(helper, credentials.modelId);

        Class<?> queryInfoClass = loader.loadClass(
                "com.vivo.modelsdk.common.upgraderequest.model.ModelQueryInfo");
        Object queryInfo = queryInfoClass.getConstructor(String.class, long.class)
                .newInstance(credentials.modelId, 0L);
        Class<?> queryListenerClass = loader.loadClass(
                "com.vivo.modelsdk.common.interfaces.OnSingleModelQueryListener");
        queryProxy = Proxy.newProxyInstance(loader, new Class<?>[]{queryListenerClass},
                new QueryHandler(loader, helperClass));
        boolean started = (Boolean) helperClass.getMethod("doQueryProgress",
                queryInfoClass, boolean.class, queryListenerClass)
                .invoke(helper, queryInfo, true, queryProxy);
        logger.log("本地模型包版本查询已提交，SDK 返回：" + started
                + "\n模型 ID：" + credentials.modelId
                + "\n下载目录：" + downloadDir.getAbsolutePath());
    }

    private DexStringScanner.Credentials extractCredentials(File apk) throws Exception {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(apk)) {
            java.util.zip.ZipEntry entry = zip.getEntry("classes4.dex");
            if (entry == null) throw new IllegalStateException("原始 APK 缺少 classes4.dex");
            try (java.io.InputStream in = zip.getInputStream(entry);
                 java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
                byte[] buffer = new byte[128 * 1024];
                int n;
                while ((n = in.read(buffer)) >= 0) if (n > 0) out.write(buffer, 0, n);
                return DexStringScanner.extractModelDownloadCredentials(out.toByteArray());
            }
        }
    }

    private final class IdentifierHandler implements InvocationHandler {
        @Override public Object invoke(Object proxy, Method method, Object[] args) {
            String name = method.getName();
            if ("getGaidLimited".equals(name)) return true;
            if ("getGaid".equals(name) || "getGuid".equals(name) || "getImei".equals(name)
                    || "getSn".equals(name) || "getVaid".equals(name)) return "";
            if ("toString".equals(name)) return "BlueStarLocalModelIdentifier(minimal)";
            if ("hashCode".equals(name)) return System.identityHashCode(proxy);
            if ("equals".equals(name)) return proxy == (args == null ? null : args[0]);
            return defaultValue(method.getReturnType());
        }
    }

    private final class QueryHandler implements InvocationHandler {
        private final ClassLoader loader;
        private final Class<?> helperClass;
        QueryHandler(ClassLoader loader, Class<?> helperClass) {
            this.loader = loader;
            this.helperClass = helperClass;
        }
        @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if (!"onQueryResult".equals(method.getName())) return defaultValue(method.getReturnType());
            Object resultCode = args == null || args.length < 1 ? null : args[0];
            Object info = args == null || args.length < 2 ? null : args[1];
            boolean success = false;
            if (resultCode != null) {
                try {
                    success = (Boolean) resultCode.getClass().getMethod("isSuccess").invoke(resultCode);
                } catch (Throwable ignored) {}
            }
            logger.log("模型版本查询回调：success=" + success
                    + "\n结果：" + String.valueOf(resultCode)
                    + "\n模型信息：" + String.valueOf(info));
            if (!success || info == null) return null;
            String infoText = String.valueOf(info);
            if (infoText.contains("needUpdate=false")) {
                logger.log("服务端报告当前模型无需更新；继续检查下载目录中的已有模型文件。");
                scanModelFiles();
                return null;
            }
            Class<?> listenerClass = loader.loadClass(
                    "com.vivo.modelsdk.common.interfaces.OnDownloadListener");
            downloadProxy = Proxy.newProxyInstance(loader, new Class<?>[]{listenerClass},
                    new DownloadHandler());
            boolean started = (Boolean) helperClass.getMethod("doDownloadProgress",
                    loader.loadClass("com.vivo.modelsdk.upmode.ModelUpdateInfo"),
                    listenerClass).invoke(helper, info, downloadProxy);
            logger.log("模型包下载任务已提交，SDK 返回：" + started);
            return null;
        }
    }

    private final class DownloadHandler implements InvocationHandler {
        @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            if ("onProgress".equals(name)) {
                logger.log("模型包下载进度：" + (args == null ? "" : args[0]) + "%");
            } else if ("onDownloadStart".equals(name)) {
                logger.log("模型包开始下载。");
            } else if ("onDownloadResume".equals(name)) {
                logger.log("模型包下载已恢复。");
            } else if ("onDownloadPaused".equals(name)) {
                logger.log("模型包下载暂停：" + (args == null ? "" : args[0]));
            } else if ("onDownloadResult".equals(name)) {
                Object result = args == null || args.length < 1 ? null : args[0];
                Object description = args == null || args.length < 2 ? null : args[1];
                boolean success = false;
                if (result != null) {
                    try {
                        success = (Boolean) result.getClass().getMethod("isSuccess").invoke(result);
                    } catch (Throwable ignored) {}
                }
                logger.log("模型包下载结果：success=" + success + "\n" + String.valueOf(result)
                        + "\n文件描述：" + String.valueOf(description));
                if (success && description != null) {
                    String path = String.valueOf(description.getClass()
                            .getMethod("getFilePath").invoke(description));
                    logger.log("模型 SDK 返回的文件路径：" + path);
                    File downloaded = new File(path);
                    if (downloaded.isFile()) {
                        File target = new File(runtime.getModelRoot(), downloaded.getName());
                        if (!downloaded.getAbsolutePath().equals(target.getAbsolutePath())) {
                            copy(downloaded, target);
                        } else {
                            target = downloaded;
                        }
                        logger.log("本地模型包已保存：" + target.getAbsolutePath()
                                + "（" + target.length() + " bytes）");
                        extractIfArchive(target);
                    } else if (downloaded.isDirectory()) {
                        logger.log("模型 SDK 返回目录：" + downloaded.getAbsolutePath());
                    } else {
                        logger.log("SDK 返回的文件路径当前不可见或尚未落盘；保留原始路径用于下一轮诊断。");
                    }
                }
                scanModelFiles();
            }
            return defaultValue(method.getReturnType());
        }
    }

    private void extractIfArchive(File file) {
        if (!file.isFile() || !file.getName().toLowerCase().endsWith(".zip")) return;
        File dest = new File(runtime.getModelRoot(), "extracted");
        if (!dest.exists()) dest.mkdirs();
        int extracted = 0;
        try (ZipInputStream in = new ZipInputStream(new FileInputStream(file))) {
            ZipEntry entry;
            byte[] buffer = new byte[256 * 1024];
            while ((entry = in.getNextEntry()) != null) {
                File out = new File(dest, entry.getName());
                String root = dest.getCanonicalPath() + File.separator;
                if (!out.getCanonicalPath().startsWith(root)) {
                    throw new IllegalStateException("ZIP 内含越界路径，已停止解压");
                }
                if (entry.isDirectory()) {
                    out.mkdirs();
                } else {
                    File parent = out.getParentFile();
                    if (parent != null) parent.mkdirs();
                    try (FileOutputStream output = new FileOutputStream(out)) {
                        int n;
                        while ((n = in.read(buffer)) >= 0) if (n > 0) output.write(buffer, 0, n);
                    }
                    extracted++;
                }
                in.closeEntry();
            }
            logger.log("模型 ZIP 解压完成，文件数：" + extracted + "\n解压目录：" + dest.getAbsolutePath());
        } catch (Throwable t) {
            logger.log("ZIP 解压未完成：" + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private void scanModelFiles() {
        File root = runtime.getModelRoot();
        List<String> lines = new ArrayList<>();
        walk(root, lines, 0);
        logger.log("本地模型文件清单：\n" + (lines.isEmpty() ? "（暂未发现文件）" : String.join("\n", lines)));
    }

    private void walk(File file, List<String> lines, int depth) {
        if (file == null || !file.exists() || depth > 8) return;
        if (file.isFile()) {
            lines.add(file.getAbsolutePath() + "  " + file.length() + " bytes");
            return;
        }
        File[] children = file.listFiles();
        if (children == null) return;
        for (File child : children) walk(child, lines, depth + 1);
    }

    private static void copy(File source, File target) throws Exception {
        File parent = target.getParentFile();
        if (parent != null) parent.mkdirs();
        try (FileInputStream in = new FileInputStream(source);
             FileOutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[256 * 1024];
            int n;
            while ((n = in.read(buffer)) >= 0) if (n > 0) out.write(buffer, 0, n);
        }
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive() || type == void.class) return null;
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        return null;
    }
}
