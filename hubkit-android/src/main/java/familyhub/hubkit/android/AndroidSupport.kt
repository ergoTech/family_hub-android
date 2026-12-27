package familyhub.hubkit.android

import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast

/** Platform capabilities that decide which hub features this device can offer. */
object AndroidSupport {
    /** Keystore ECDH (`PURPOSE_AGREE_KEY`), which device keys need, exists only from API 31. */
    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
    fun supportsDeviceKeys(sdk: Int = Build.VERSION.SDK_INT): Boolean = sdk >= Build.VERSION_CODES.S
}
