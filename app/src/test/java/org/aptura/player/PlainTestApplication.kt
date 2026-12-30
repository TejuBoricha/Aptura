package org.aptura.player

import android.app.Application
import org.aptura.player.core.platform.AppText

/** Default Robolectric Application (see `src/test/resources/robolectric.properties`): no process-start side effects. */
class PlainTestApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AppText.init(this)
    }
}
