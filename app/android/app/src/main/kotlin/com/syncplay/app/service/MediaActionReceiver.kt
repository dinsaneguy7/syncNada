package com.syncplay.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class MediaActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val svcIntent = Intent(context, MediaService::class.java).apply {
            this.action = action
            putExtras(intent)
        }
        runCatching { context.startService(svcIntent) }
    }
}
