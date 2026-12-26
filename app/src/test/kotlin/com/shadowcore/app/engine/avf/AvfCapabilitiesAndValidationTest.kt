package com.shadowcore.app.engine.avf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AvfCapabilitiesAndValidationTest {

    @Test
    fun parseJson_parsesValidProbeReportAndLabelsPrivilege() {
        val raw = """
            {
              "uid": 2000,
              "vmBinaryExists": true,
              "vmBinaryPath": "/apex/com.android.virt/bin/vm",
              "kvmExists": false,
              "gunyahExists": true,
              "gzvmExists": false,
              "selinuxMode": "Enforcing",
              "vmListExitCode": 0,
              "vmListOutput": "[]",
              "vmCapabilityExitCode": 0,
              "vmCapabilityOutput": "NON_PROTECTED_VM"
            }
        """.trimIndent()

        val result = AvfLiveCapabilities.parseJson(raw)
        assertTrue(result.isSuccess)
        val caps = result.getOrThrow()
        assertEquals("ADB shell (uid 2000)", caps.privilegeLabel)
        assertTrue(caps.vmBinaryExists)
        assertTrue(caps.gunyahExists)
        assertEquals("Enforcing", caps.selinuxMode)
        assertEquals("NON_PROTECTED_VM", caps.vmCapabilityOutput)
    }

    @Test
    fun parseJson_rejectsMalformedJson() {
        assertTrue(AvfLiveCapabilities.parseJson("{broken").isFailure)
    }

    @Test
    fun privilegeLabel_formatsRootAndRegularUid() {
        val base = AvfLiveCapabilities(0, true, "/vm", false, false, false, "Enforcing", 0, "", 0, "")
        assertEquals("root (uid 0)", base.privilegeLabel)
        assertEquals("uid 10342", base.copy(uid = 10342).privilegeLabel)
    }

    @Test
    fun validationHelpers_blockInjectionAndInvalidPaths() {
        assertTrue(AvfShellUserService.isValidPackageName("com.shadowcore.app.debug"))
        assertFalse(AvfShellUserService.isValidPackageName("com.bad;rm -rf /"))
        assertFalse(AvfShellUserService.isValidPackageName("notapackage"))

        assertTrue(AvfShellUserService.isValidConfigPath("/data/user/0/com.shadowcore.app.debug/files/vms/ve1/vm_config.json"))
        assertFalse(AvfShellUserService.isValidConfigPath("relative/vm_config.json"))
        assertFalse(AvfShellUserService.isValidConfigPath("/tmp/config.sh"))
        assertFalse(AvfShellUserService.isValidConfigPath("/tmp/a\u0000b.json"))
    }
}
