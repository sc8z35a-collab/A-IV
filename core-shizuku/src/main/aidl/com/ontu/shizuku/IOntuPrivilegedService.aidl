package com.ontu.shizuku;

interface IOntuPrivilegedService {
    void destroy() = 16777114;

    boolean grantAppPermissions(String packageName) = 1;
    String configureBluetoothCodec(String deviceAddress, int codecType, int sampleRate, int bitsPerSample, int ldacQuality) = 2;
    String getForegroundPackageName() = 3;
    int[] getActiveExternalAudioSessionIds(String selfPackageName) = 4;
    String getActiveBluetoothCodecSummary() = 5;
    int getUid() = 6;
}
