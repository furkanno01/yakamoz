package com.furkan.asistan.launch

import android.app.Activity
import android.app.KeyguardManager
import android.os.Bundle
import android.util.Log

/**
 * Telefon kilitliyken başka bir uygulamayı (Spotify, WhatsApp, harita) açmak gerekiyorsa
 * ekranı yakar ve sistemin kilit açma istemini (yüz / parmak izi / PIN) gösterir.
 * Kilit açılınca ya da vazgeçilince kendini kapatır; bekleyen işi ToolExecutor sürdürür.
 */
class UnlockActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        val km = getSystemService(KeyguardManager::class.java)
        if (km == null || !km.isKeyguardLocked) { finish(); return }
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { Log.i(TAG, "kilit açıldı"); finish() }
            override fun onDismissCancelled() { Log.i(TAG, "kilit açma iptal"); finish() }
            override fun onDismissError() { Log.w(TAG, "kilit açma hatası"); finish() }
        })
    }

    companion object { private const val TAG = "Asistan" }
}
