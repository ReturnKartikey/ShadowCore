package com.shadowcore.app.engine.avf

import org.json.JSONObject

/**
 * Structured capability report returned by [AvfShellUserService.probeCapabilities].
 */
data class AvfLiveCapabilities(
    val uid: Int,
    val vmBinaryExists: Boolean,
    val vmBinaryPath: String,
    val kvmExists: Boolean,
    val gunyahExists: Boolean,
    val gzvmExists: Boolean,
    val selinuxMode: String,
    val vmListExitCode: Int,
    val vmListOutput: String,
    val vmCapabilityExitCode: Int,
    val vmCapabilityOutput: String,
) {
    val privilegeLabel: String
        get() = when (uid) {
            0 -> "root (uid 0)"
            2000 -> "ADB shell (uid 2000)"
            else -> "uid $uid"
        }

    companion object {
        fun parseJson(raw: String): Result<AvfLiveCapabilities> = runCatching {
            val obj = JSONObject(raw)
            AvfLiveCapabilities(
                uid = obj.optInt("uid", -1),
                vmBinaryExists = obj.optBoolean("vmBinaryExists", false),
                vmBinaryPath = obj.optString("vmBinaryPath", "/apex/com.android.virt/bin/vm"),
                kvmExists = obj.optBoolean("kvmExists", false),
                gunyahExists = obj.optBoolean("gunyahExists", false),
                gzvmExists = obj.optBoolean("gzvmExists", false),
                selinuxMode = obj.optString("selinuxMode", "unknown"),
                vmListExitCode = obj.optInt("vmListExitCode", -1),
                vmListOutput = obj.optString("vmListOutput", ""),
                vmCapabilityExitCode = obj.optInt("vmCapabilityExitCode", -1),
                vmCapabilityOutput = obj.optString("vmCapabilityOutput", ""),
            )
        }
    }
}
