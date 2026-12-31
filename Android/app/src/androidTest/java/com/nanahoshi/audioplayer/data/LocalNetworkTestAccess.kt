package com.nanahoshi.audioplayer.data

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals

/** Run only the loopback fixture with local-network access. Never change the package grant. */
internal suspend fun <T> withLanPermission(block: suspend () -> T): T {
    if (Build.VERSION.SDK_INT < 37) return block()
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val permission = Manifest.permission.ACCESS_LOCAL_NETWORK
    val context = instrumentation.targetContext
    val before = context.checkSelfPermission(permission)
    if (before == PackageManager.PERMISSION_GRANTED) return block()

    val automation = instrumentation.uiAutomation
    automation.adoptShellPermissionIdentity(permission)
    try {
        assertEquals("Loopback fixture requires local network access",
            PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(permission))
        return block()
    } finally {
        automation.dropShellPermissionIdentity()
        assertEquals("Test must restore the initial permission", before, context.checkSelfPermission(permission))
    }
}
