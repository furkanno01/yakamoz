package com.furkan.asistan.launch

import android.app.PendingIntent
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.furkan.asistan.service.AssistantService
import com.furkan.asistan.settings.AppSettings
import com.furkan.asistan.ui.MainActivity

/** Hızlı ayarlar düğmesi: "Hey Asistan" uyandırma kelimesini aç/kapat. */
class WakeTileService : TileService() {

    override fun onStartListening() = refresh()

    override fun onClick() {
        val settings = AppSettings(this)
        if (settings.wakeEnabled) {
            settings.wakeEnabled = false
            AssistantService.stop(this)
            refresh()
        } else {
            // Mikrofon servisi ön plandaki ekrandan başlatılmalı (Android 14+): uygulamayı açıp orada aç
            val pi = PendingIntent.getActivity(
                this, 7,
                Intent(this, MainActivity::class.java).setAction(LaunchActions.ENABLE_WAKE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            startActivityAndCollapse(pi)
        }
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val on = AppSettings(this).wakeEnabled
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = if (on) "Dinliyor" else "Kapalı"
        tile.updateTile()
    }
}
