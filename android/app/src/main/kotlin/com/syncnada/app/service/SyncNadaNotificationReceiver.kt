package com.syncnada.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class SyncNadaNotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val serviceIntent = Intent(context, SyncNadaService::class.java).apply {
            this.action = action
            putExtras(intent)
        }
        context.startService(serviceIntent)
    }
}
