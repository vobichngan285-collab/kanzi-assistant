package com.vobich.bluestar.cloudprobe;

public final class UploadTextPolicyTest {
    private static void check(boolean actual, boolean expected) { if(actual != expected) throw new AssertionError("selection mismatch"); }
    public static void main(String[] args) {
        for(float c: new float[]{0f,0.49f,0.5f,0.99f,Float.NaN}) {
            check(UploadTextPolicy.keep(false,c,false),false);
            check(UploadTextPolicy.keep(false,c,true),false);
            check(UploadTextPolicy.keep(true,c,true),true);
            check(UploadTextPolicy.keep(true,c,false),c>=0.5f);
        }
        System.out.println("PASS all-nonblank and legacy filtering selection");
    }
}
