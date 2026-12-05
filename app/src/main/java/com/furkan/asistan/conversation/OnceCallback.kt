package com.furkan.asistan.conversation

import java.util.concurrent.atomic.AtomicBoolean

/**
 * En fazla bir kez çalışan geri çağrı (REVIEW P1-16). Ses motorunun "bitti" sinyali ile
 * bekçi zamanlayıcısından hangisi önce gelirse o çalışır; diğeri yok sayılır. Android'e bağlı değil.
 */
class OnceCallback(private val action: () -> Unit) {
    private val fired = AtomicBoolean(false)

    /** İlk çağrıda action'ı çalıştırır ve true döner; sonrakiler false. */
    fun fire(): Boolean {
        if (!fired.compareAndSet(false, true)) return false
        action()
        return true
    }

    val hasFired: Boolean get() = fired.get()
}
