package com.leavecheck.app.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.leavecheck.app.data.PlaceRepository

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_MARK_ALL_PACKED) {
            val placeId = intent.getStringExtra(EXTRA_PLACE_ID) ?: return
            PlaceRepository(context).markAllItemsPacked(placeId)
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(DepartureMonitorService.ALERT_NOTIFICATION_ID)
        }
    }

    companion object {
        const val ACTION_MARK_ALL_PACKED = "com.leavecheck.app.MARK_ALL_PACKED"
        const val EXTRA_PLACE_ID = "extra_place_id"
    }
}
