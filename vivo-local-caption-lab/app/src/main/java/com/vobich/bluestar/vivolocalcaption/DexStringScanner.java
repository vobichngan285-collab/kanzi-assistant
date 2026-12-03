package com.vobich.bluestar.vivolocalcaption;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

final class DexStringScanner {
    static final class Credentials {
        final String appId;
        final String appKey;
        final String modelId;
        Credentials(String appId, String appKey, String modelId) {
            this.appId = appId;
            this.appKey = appKey;
            this.modelId = modelId;
        }
    }

    static Credentials extractModelDownloadCredentials(byte[] dex) {
        List<String> methodStrings = stringsInMethod(dex, "LQ5/q;", "e");
        String appId = null;
        String appKey = null;
        String modelId = null;
        Pattern idPattern = Pattern.compile("[A-Za-z0-9]{8}");
        Pattern keyPattern = Pattern.compile("[0-9a-fA-F]{40}");
        for (String value : methodStrings) {
            if ("visionaid_env".equals(value)) modelId = value;
            if (appId == null && idPattern.matcher(value).matches()) appId = value;
            if (appKey == null && keyPattern.matcher(value).matches()) appKey = value;
        }
        if (appId == null || appKey == null || modelId == null) {
            throw new IllegalStateException("无法从原始 APK 的模型下载初始化代码中定位模型 SDK 参数");
        }
        return new Credentials(appId, appKey, modelId);
    }

    private static List<String> stringsInMethod(byte[] dex, String classDescriptor, String methodName) {
        ByteBuffer b = ByteBuffer.wrap(dex).order(ByteOrder.LITTLE_ENDIAN);
        int stringCount = b.getInt(56);
        int stringOff = b.getInt(60);
        String[] strings = new String[stringCount];
        for (int i = 0; i < stringCount; i++) {
            int dataOff = b.getInt(stringOff + i * 4);
            int[] pos = new int[]{dataOff};
            readUleb(dex, pos);
            int start = pos[0];
            int end = start;
            while (end < dex.length && dex[end] != 0) end++;
            strings[i] = new String(dex, start, end - start, StandardCharsets.UTF_8);
        }

        int typeCount = b.getInt(64);
        int typeOff = b.getInt(68);
        String[] typeDescriptors = new String[typeCount];
        for (int i = 0; i < typeCount; i++) {
            int stringIndex = b.getInt(typeOff + i * 4);
            typeDescriptors[i] = strings[stringIndex];
        }

        int methodCount = b.getInt(88);
        int methodOff = b.getInt(92);
        int[] methodClass = new int[methodCount];
        String[] methodNames = new String[methodCount];
        for (int i = 0; i < methodCount; i++) {
            int off = methodOff + i * 8;
            methodClass[i] = Short.toUnsignedInt(b.getShort(off));
            int nameIndex = b.getInt(off + 4);
            methodNames[i] = strings[nameIndex];
        }

        int classCount = b.getInt(96);
        int classOff = b.getInt(100);
        for (int i = 0; i < classCount; i++) {
            int off = classOff + i * 32;
            int classIndex = b.getInt(off);
            if (classIndex < 0 || classIndex >= typeDescriptors.length) continue;
            if (!classDescriptor.equals(typeDescriptors[classIndex])) continue;
            int classDataOff = b.getInt(off + 24);
            if (classDataOff == 0) break;
            int[] p = new int[]{classDataOff};
            int staticFields = readUleb(dex, p);
            int instanceFields = readUleb(dex, p);
            int directMethods = readUleb(dex, p);
            int virtualMethods = readUleb(dex, p);
            for (int j = 0; j < staticFields + instanceFields; j++) {
                readUleb(dex, p);
                readUleb(dex, p);
            }
            List<Integer> codeOffsets = new ArrayList<>();
            for (int group = 0; group < 2; group++) {
                int count = group == 0 ? directMethods : virtualMethods;
                int methodIndex = 0;
                for (int j = 0; j < count; j++) {
                    methodIndex += readUleb(dex, p);
                    readUleb(dex, p);
                    int codeOffset = readUleb(dex, p);
                    if (methodIndex >= 0 && methodIndex < methodCount
                            && methodClass[methodIndex] == classIndex
                            && methodName.equals(methodNames[methodIndex])
                            && codeOffset != 0) {
                        codeOffsets.add(codeOffset);
                    }
                }
            }
            for (int codeOffset : codeOffsets) {
                List<String> found = stringsInCode(dex, codeOffset, strings);
                if (found.contains("visionaid_env")) return found;
            }
        }
        throw new IllegalStateException("未找到原始 APK 的模型下载初始化方法");
    }

    private static List<String> stringsInCode(byte[] dex, int codeOffset, String[] strings) {
        ByteBuffer b = ByteBuffer.wrap(dex).order(ByteOrder.LITTLE_ENDIAN);
        int insnsSize = b.getInt(codeOffset + 12);
        int start = codeOffset + 16;
        List<String> out = new ArrayList<>();
        int i = 0;
        while (i < insnsSize) {
            int unit = Short.toUnsignedInt(b.getShort(start + i * 2));
            int op = unit & 0xff;
            if (op == 0x1a && i + 1 < insnsSize) {
                int index = Short.toUnsignedInt(b.getShort(start + (i + 1) * 2));
                if (index < strings.length) out.add(strings[index]);
            } else if (op == 0x1b && i + 2 < insnsSize) {
                int lo = Short.toUnsignedInt(b.getShort(start + (i + 1) * 2));
                int hi = Short.toUnsignedInt(b.getShort(start + (i + 2) * 2));
                int index = lo | (hi << 16);
                if (index >= 0 && index < strings.length) out.add(strings[index]);
            }
            i += instructionWidth(unit, op, i, insnsSize, b, start);
        }
        return out;
    }

    private static int instructionWidth(int unit, int op, int index, int count,
                                        ByteBuffer b, int start) {
        if (op == 0x00 && unit == 0x0100 && index + 1 < count) {
            int size = Short.toUnsignedInt(b.getShort(start + (index + 1) * 2));
            return Math.max(1, 4 + size * 2);
        }
        if (op == 0x00 && unit == 0x0200 && index + 1 < count) {
            int size = Short.toUnsignedInt(b.getShort(start + (index + 1) * 2));
            return Math.max(1, 2 + size * 4);
        }
        if (op == 0x00 && unit == 0x0300 && index + 1 < count) {
            int size = Short.toUnsignedInt(b.getShort(start + (index + 1) * 2));
            return Math.max(1, 4 + size * 2);
        }
        if (op == 0x02 || op == 0x05 || op == 0x08 || op == 0x13 || op == 0x15
                || op == 0x16 || op == 0x19 || op == 0x1a || op == 0x1c
                || op == 0x1f || op == 0x20 || op == 0x22 || op == 0x23
                || op == 0x29) return 2;
        if (op == 0x03 || op == 0x06 || op == 0x09 || op == 0x14 || op == 0x17
                || op == 0x1b || op == 0x24 || op == 0x25 || op == 0x26
                || op == 0x2a || op == 0x2b || op == 0x2c) return 3;
        if (op == 0x18) return 5;
        if (op >= 0x44 && op <= 0x6d) return 2;
        if ((op >= 0x6e && op <= 0x72) || (op >= 0x74 && op <= 0x78)) return 3;
        if (op == 0xfa || op == 0xfb) return 4;
        if (op == 0xfc || op == 0xfd) return 3;
        if (op == 0xfe || op == 0xff) return 2;
        return 1;
    }

    private static int readUleb(byte[] data, int[] position) {
        int result = 0;
        int shift = 0;
        while (true) {
            int value = data[position[0]++] & 0xff;
            result |= (value & 0x7f) << shift;
            if ((value & 0x80) == 0) return result;
            shift += 7;
            if (shift > 28) throw new IllegalArgumentException("Invalid DEX ULEB128");
        }
    }
}
