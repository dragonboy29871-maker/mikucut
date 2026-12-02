package com.mikucut.shared.updates

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UpdatePolicyTest {
    private val release = ReleaseInfo("1.4.0", "stable", "1.2.0", "Fixes", "2026-12-02", emptyMap())
    @Test fun identifiesNewerRelease() { assertTrue(UpdatePolicy.isNewer("1.3.9", release)) }
    @Test fun rejectsUnsupportedInstalledVersion() { assertFalse(UpdatePolicy.isCompatible("1.1.0", release)) }
}
