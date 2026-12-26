package com.shadowcore.app.engine.avf;

oneway interface IAvfOutputListener {
    void onLine(String line, boolean isError);
    void onExit(int exitCode);
}
