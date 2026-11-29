package com.example.batch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Handles the "Stop Batch" action button on the persistent Auto Batch Clone notification.
 */
class BatchStopReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent?) {
    if (intent?.action == ACTION_STOP_BATCH || intent == null) {
      BatchCloneManager.stopBatch(context)
    }
  }

  companion object {
    const val ACTION_STOP_BATCH = "com.example.batch.ACTION_STOP_BATCH"
  }
}
