package dev.husoelrey.tetherguard

import android.app.Application
import dev.husoelrey.tetherguard.service.TetherGuardController
import dev.husoelrey.tetherguard.web.LocalWebServer

class TetherGuardApp : Application() {
  lateinit var controller: TetherGuardController
    private set

  override fun onCreate() {
    super.onCreate()
    controller = TetherGuardController(
      appContext = applicationContext,
      webServerFactory = { ctrl ->
        LocalWebServer(ctrl) {
          assets.open("web/index.html").bufferedReader().use { it.readText() }
        }
      }
    )
  }
}
