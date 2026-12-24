package dev.junjo.anchor.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.junjo.anchor.data.CounterStore

/** Handles "+30 Refilled" and "Got it" actions from low-stock counter notifications. */
class CounterActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(CounterStore.EXTRA_COUNTER_ID) ?: return
        when (intent.action) {
            CounterStore.ACTION_REFILL -> {
                CounterStore.refill(id)
                CounterStore.cancelNotification(context, id)
            }
            CounterStore.ACTION_DISMISS -> {
                CounterStore.cancelNotification(context, id)
            }
        }
    }
}
