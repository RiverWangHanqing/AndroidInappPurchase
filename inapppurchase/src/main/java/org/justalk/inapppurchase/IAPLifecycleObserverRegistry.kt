package org.justalk.inapppurchase

import android.os.Handler
import android.os.Looper
import androidx.annotation.AnyThread
import androidx.annotation.MainThread
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner

internal class IAPLifecycleObserverRegistry<K> {

    private val observerMap = mutableMapOf<K, Pair<Lifecycle, DefaultLifecycleObserver>>()

    @MainThread
    fun add(key: K, lifecycleOwner: LifecycleOwner, onDestroyed: () -> Unit) {
        val lifecycle = lifecycleOwner.lifecycle
        val observer = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                remove(key)
                onDestroyed()
            }
        }
        observerMap[key] = lifecycle to observer
        lifecycle.addObserver(observer)
    }

    @MainThread
    fun remove(key: K) {
        observerMap.remove(key)?.also { (lifecycle, observer) -> lifecycle.removeObserver(observer) }
    }

    @AnyThread
    fun clear() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            Handler(Looper.getMainLooper()).post { clear() }
            return
        }
        observerMap.values.forEach { (lifecycle, observer) -> lifecycle.removeObserver(observer) }
        observerMap.clear()
    }

}
