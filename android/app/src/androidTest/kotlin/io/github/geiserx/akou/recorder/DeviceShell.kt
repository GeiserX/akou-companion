// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.geiserx.akou.recorder

import android.app.Instrumentation
import android.os.ParcelFileDescriptor

/** Runs [cmd] as the shell and waits for its end. */
internal fun Instrumentation.shell(cmd: String) {
    ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand(cmd)).use { it.readBytes() }
}

/** Grants the app [permission] through the shell: `UiAutomation.grantRuntimePermission` needs API 28. */
internal fun Instrumentation.grant(permission: String) = shell("pm grant ${targetContext.packageName} $permission")
