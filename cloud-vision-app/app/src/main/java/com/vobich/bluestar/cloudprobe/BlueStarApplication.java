package com.vobich.bluestar.cloudprobe;
public final class BlueStarApplication extends android.app.Application {
    @Override public void onCreate(){super.onCreate();CloudImageUpload.init(this);}
}
