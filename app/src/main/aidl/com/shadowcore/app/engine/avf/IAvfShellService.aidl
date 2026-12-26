package com.shadowcore.app.engine.avf;

import com.shadowcore.app.engine.avf.IAvfOutputListener;

interface IAvfShellService {
    String probeCapabilities() = 1;
    boolean grantManageVmPermission(String packageName) = 2;
    int startVm(String veId, String configPath, IAvfOutputListener listener) = 3;
    boolean stopVm(String veId) = 4;
    boolean isVmRunning(String veId) = 5;
    String getRunningVmIds() = 6;
    boolean sendInput(String veId, String line) = 7;
    int stopAllVms() = 8;
    void destroy() = 16777114;
}
