package com.ontu.shizuku;

import android.os.IBinder;
import android.os.ParcelFileDescriptor;

interface IOntuPrivilegedService {
    void destroy() = 16777114;

    boolean grantAppPermissions(String packageName) = 1;
    String configureBluetoothCodec(String deviceAddress, int codecType, int sampleRate, int bitsPerSample, int ldacQuality) = 2;
    String getForegroundPackageName() = 3;
    int[] getActiveExternalAudioSessionIds(String selfPackageName) = 4;
    String getActiveBluetoothCodecSummary() = 5;
    int getUid() = 6;

    // v1.0.1 Zero-Echo Exclusive Loopback (ROUTE_FLAG_LOOP_BACK without RENDER) & media.audio_policy discovery
    ParcelFileDescriptor startExclusiveLoopback(IBinder clientToken, int sampleRate) = 7;
    void stopExclusiveLoopback() = 8;
    String getLastLoopbackError() = 9;
    int[] getActiveExternalAudioSessionIdsV2(String selfPackageName, int selfUid) = 10;
}
