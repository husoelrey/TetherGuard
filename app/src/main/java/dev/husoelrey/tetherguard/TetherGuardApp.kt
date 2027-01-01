package dev.husoelrey.tetherguard

import android.app.Application
import dev.husoelrey.tetherguard.service.TetherGuardController

class TetherGuardApp : Application() {
  lateinit var controller: TetherGuardController
    private set

  override fun onCreate() {
    super.onCreate()
    controller = TetherGuardController(applicationContext)
  }
}
