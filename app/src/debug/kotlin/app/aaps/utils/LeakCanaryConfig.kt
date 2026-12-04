package app.aaps.utils

import app.aaps.core.interfaces.utils.fabric.FabricPrivacy

/**
 * Debug builds are also installed on daily-use phones. LeakCanary is deliberately
 * not bundled, so this remains a no-op just like the release implementation.
 */
fun configureLeakCanary(isEnabled: Boolean = false, fabricPrivacy: FabricPrivacy? = null) {
    // Intentionally empty.
}
