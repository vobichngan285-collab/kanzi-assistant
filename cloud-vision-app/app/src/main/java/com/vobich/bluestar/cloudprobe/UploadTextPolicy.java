package com.vobich.bluestar.cloudprobe;

/** Only the upload selection changes. Blank text is never transmitted. */
public final class UploadTextPolicy {
    private UploadTextPolicy() {}
    public static boolean keep(boolean nonBlank, float confidence, boolean allText) {
        return nonBlank && (allText || confidence >= 0.5f);
    }
}
